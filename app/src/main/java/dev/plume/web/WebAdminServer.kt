package dev.plume.web

import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.plume.quiz.QuestionBank
import dev.plume.quiz.QuizDeviceOwner
import dev.plume.quiz.QuizPrefs
import dev.plume.quiz.QuizScheduler
import dev.plume.quiz.QuizStats
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A small built-in admin console for the LAN: one page, password-protected, no external libraries.
 * Serves the control page and a few JSON endpoints. Runs while the launcher is alive.
 */
object WebAdminServer {
    private const val PREFS = "web_admin"
    private const val KEY_HASH = "password_hash"
    private const val KEY_SALT = "password_salt"
    private const val KEY_SESSIONS = "sessions"
    private const val COOKIE = "session"
    private const val SESSION_MS = 24L * 60 * 60 * 1000
    private const val MIN_PASSWORD = 6
    private const val MAX_BODY = 64L * 1024
    private const val MAX_IMPORT_BODY = 8L * 1024 * 1024
    private const val MAX_IMPORT_QUESTIONS = 5000
    private const val MAX_IMPORT_ERRORS = 20

    /** Connections served at the same time. More than a phone and a tablet never need. */
    private const val MAX_CONNECTIONS = 6

    /** How long one request may take before its socket is closed. A question import over slow Wi-Fi fits. */
    private const val REQUEST_DEADLINE_MS = 60_000L

    /** A client that connects and then says nothing costs at most this long. */
    private const val READ_TIMEOUT_MS = 15_000

    // Logins live on disk as well as in memory: an app update or a background restart kills the
    // process, and before this the phone's still-valid 24-hour cookie pointed at a session nobody
    // knew any more — the console said "not logged in" right after every update.
    private val sessions = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val random = SecureRandom()
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var app: Context? = null

    /**
     * One worker per connection and a hard deadline for each.
     *
     * A single accept thread used to run one request at a time, and a socket has no write timeout:
     * a phone that asked for a large answer and then stopped reading (`/api/questions` is megabytes)
     * blocked that write for good, and with it every later request. The console stayed on "listening"
     * and answered nothing until the app was restarted — seen on the test TV on 11-22, after which the
     * only way back was a restart. Now a stuck client costs one worker until its deadline closes the
     * socket, and the accept loop keeps serving.
     */
    private val workers = java.util.concurrent.Executors.newCachedThreadPool { r ->
        Thread(r, "web-admin-req").apply { isDaemon = true }
    }
    private val deadlines = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "web-admin-watch").apply { isDaemon = true }
    }
    private val active = java.util.concurrent.atomic.AtomicInteger()

    @Volatile private var server: ServerSocket? = null
    @Volatile private var running = false

    val port: Int get() = server?.localPort ?: 8081

    fun start(context: Context) {
        if (running) return
        val app = context.applicationContext
        server = try {
            ServerSocket(8081)
        } catch (_: IOException) {
            try {
                ServerSocket(0) // 8081 busy: any free port, the settings row shows it
            } catch (second: IOException) {
                // GrowQuiz: the parents' console is the only way to reach this TV's settings; if it
                // cannot listen at all, the report must say so instead of nobody knowing.
                dev.plume.DiagLog.event("web_admin_fail", second.message ?: second.javaClass.simpleName)
                null
            }
        }
        if (server == null) return
        running = true
        this.app = app
        loadSessions(app)
        Thread({ serve(app) }, "web-admin").start()
    }

    fun stop() {
        running = false
        try {
            server?.close()
        } catch (_: IOException) {
        }
        server = null
        sessions.clear()
        saveSessions()
        app = null
    }

    fun lanIp(): String = runCatching { localIpAddress().orEmpty() }.getOrDefault("")

    fun url(): String {
        val address = localIpAddress() ?: return "http://localhost:$port"
        return "http://$address:$port"
    }

    // ---- one-off QR unlock: the TV's password dialog can be answered from a phone instead ----

    private const val UNLOCK_MS = 3L * 60 * 1000
    private const val UNLOCK_TRIES = 5

    @Volatile private var unlockToken: String? = null
    @Volatile private var unlockDone: (() -> Unit)? = null
    private var unlockAt = 0L
    // Requests run on their own threads now, so the try counter must count atomically — otherwise
    // two wrong passwords at the same moment can buy a third try.
    private val unlockFails = java.util.concurrent.atomic.AtomicInteger()

    /**
     * Starts a one-off unlock session while the TV's password dialog is up and returns its token.
     * The token goes into the QR's URL; anyone on the LAN who can see the screen can reach the page,
     * but the password is still the only way through, and [endUnlock] kills it the moment the dialog goes away.
     */
    @Synchronized fun beginUnlock(onUnlock: () -> Unit): String {
        val token = randomHex(16)
        unlockToken = token
        unlockDone = onUnlock
        unlockAt = System.currentTimeMillis()
        unlockFails.set(0)
        return token
    }

    /** The dialog went away (accepted, cancelled, dismissed): the QR on screen must stop working at once. */
    @Synchronized fun endUnlock() {
        unlockToken = null
        unlockDone = null
    }

    /** The URL the QR on the TV's password dialog encodes: this LAN page takes the password from a phone. */
    fun unlockUrl(token: String) = url() + "/unlock?t=" + token

    /** Whether the TV has a LAN address the phone can reach; the QR is pointless on localhost. */
    fun hasLanUrl(): Boolean = !url().startsWith("http://localhost")

    /** True once the family has set the admin password; the TV-side settings entries gate on this too. */
    fun hasPassword(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_HASH, null) != null

    /** Checks a password against the stored salted hash (used by the on-TV unlock dialog). */
    fun verifyPassword(context: Context, password: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val salt = prefs.getString(KEY_SALT, null) ?: return false
        val stored = prefs.getString(KEY_HASH, null) ?: return false
        return sha256(salt + password) == stored
    }

    @Volatile private var bank: QuestionBank? = null

    /** One bank per server run; mutations reload it, and disabled state lives in shared preferences. */
    private fun bank(context: Context): QuestionBank = synchronized(this) {
        bank ?: QuestionBank(context.applicationContext).also { bank = it }
    }

    private fun serve(context: Context) {
        val socket = server ?: return
        while (running) {
            val client = try {
                socket.accept()
            } catch (_: IOException) {
                return
            }
            if (active.get() >= MAX_CONNECTIONS) {
                // A phone that opens a dozen tabs must not cost the TV a dozen threads (or the memory
                // of a dozen question lists). The browser retries; the console is a one-parent page.
                runCatching { client.close() }
                continue
            }
            active.incrementAndGet()
            workers.execute {
                // Closing the socket is the only way to abort a write to a client that stopped
                // reading: Socket has no write timeout. It also ends the worker, which then frees
                // its slot.
                val deadline = deadlines.schedule(
                    { runCatching { client.close() } },
                    REQUEST_DEADLINE_MS,
                    java.util.concurrent.TimeUnit.MILLISECONDS,
                )
                try {
                    client.soTimeout = READ_TIMEOUT_MS
                    handle(client, context)
                } catch (_: Exception) {
                } finally {
                    deadline.cancel(false)
                    runCatching { client.close() }
                    active.decrementAndGet()
                }
            }
        }
    }

    private fun handle(socket: Socket, context: Context) {
        val input = BufferedInputStream(socket.getInputStream())
        val out = socket.getOutputStream()
        val request = readLine(input) ?: return
        val method = request.substringBefore(' ').uppercase()
        val target = request.substringAfter(' ').substringBefore(' ')
        val path = target.substringBefore('?')
        val query = parseQuery(target.substringAfter('?', ""))
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val key = line.substringBefore(':').trim().lowercase()
            val value = line.substringAfter(':').trim()
            headers[key] = value
        }
        // Question bank imports carry whole files, so they get a much larger body budget.
        val bodyLimit = if (path == "/api/questions/import") MAX_IMPORT_BODY else MAX_BODY
        val body = if (method == "POST") readBody(input, headers["content-length"]?.toLongOrNull() ?: 0L, bodyLimit) else ""

        when {
            path == "/" && method == "GET" -> {
                val page = context.assets.open("web_admin.html").use { it.readBytes() }.toString(Charsets.UTF_8)
                reply(out, 200, "text/html; charset=utf-8", page)
            }

            // The standalone bulk-import page; like /stats it checks the session itself and sends
            // the visitor to the console to log in when the cookie is missing.
            path == "/import" && method == "GET" -> {
                val page = context.assets.open("web_import.html").use { it.readBytes() }.toString(Charsets.UTF_8)
                reply(out, 200, "text/html; charset=utf-8", page)
            }

            // The standalone learning report; the page itself asks /api/stats and sends the visitor
            // to the console to log in when the session cookie is missing.
            path == "/stats" && method == "GET" -> {
                val page = context.assets.open("web_stats.html").use { it.readBytes() }.toString(Charsets.UTF_8)
                reply(out, 200, "text/html; charset=utf-8", page)
            }

            // The learning report data: one trailing time window, everything the page shows in one reply.
            path == "/api/stats" && method == "GET" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val range = query["range"]?.takeIf { it in QuizStats.RANGE_DAYS.keys } ?: "month"
                val ledger = dev.plume.quiz.QuizLedger(context)
                val report = QuizStats.build(
                    range,
                    ledger.attempts(),
                    dev.plume.TvWatch.minutesByDay(context),
                    System.currentTimeMillis(),
                )
                val score = ledger.score()
                val tier = dev.plume.quiz.QuizRules.tierIndex(score)
                val rank = tier / dev.plume.quiz.QuizRules.STAGES_PER_RANK
                val nextTier = (tier + 1).coerceAtMost(dev.plume.quiz.QuizRules.TIER_COUNT - 1)
                val level = JSONObject()
                    .put("score", score)
                    .put("tier", tier)
                    .put("name", dev.plume.quiz.QuizRules.tierName(tier))
                    .put("rank", dev.plume.quiz.QuizRules.RANKS[rank])
                    .put("stage", tier % dev.plume.quiz.QuizRules.STAGES_PER_RANK + 1)
                    .put("icon", dev.plume.quiz.QuizRules.RANK_ICONS[rank])
                    .put("color", "#%06x".format(0xFFFFFF and dev.plume.quiz.QuizRules.RANK_COLORS[rank]))
                    .put("nextAt", dev.plume.quiz.QuizRules.tierFloor(nextTier))
                    .put("prevAt", dev.plume.quiz.QuizRules.tierFloor(tier))
                    .put("nextName", if (tier >= dev.plume.quiz.QuizRules.TIER_COUNT - 1) "" else dev.plume.quiz.QuizRules.tierName(tier + 1))
                val totals = JSONObject()
                    .put("attempts", report.attempts)
                    .put("correct", report.correct)
                    .put("wrong", report.wrong)
                    .put("repeatWrong", report.repeatWrong)
                    .put("accuracy", if (report.attempts > 0) report.correct.toDouble() / report.attempts else 0.0)
                    .put("scoreDelta", report.scoreDelta)
                    .put("activeDays", report.activeDays)
                    .put("tvMinutes", report.tvMs / 60_000L)
                val trend = JSONArray()
                for (bucket in report.buckets) {
                    val point = JSONObject()
                        .put("label", bucket.label)
                        .put("attempts", bucket.attempts)
                        .put("correct", bucket.correct)
                        .put("wrong", bucket.wrong)
                        .put("tvMinutes", bucket.tvMs / 60_000L)
                    if (bucket.attempts > 0) point.put("accuracy", bucket.correct.toDouble() / bucket.attempts)
                    trend.put(point)
                }
                val cats = JSONArray()
                for (cat in report.categories) {
                    cats.put(
                        JSONObject()
                            .put("name", cat.name)
                            .put("attempts", cat.attempts)
                            .put("correct", cat.correct)
                            .put("wrong", cat.wrong)
                            .put("accuracy", if (cat.attempts > 0) cat.correct.toDouble() / cat.attempts else 0.0),
                    )
                }
                // The wrong list reads better with the question text; the bank knows the ids.
                val wrongs = JSONArray()
                if (report.wrongs.isNotEmpty()) {
                    val known = bank(context).list().associateBy { it.id }
                    for (wrong in report.wrongs) {
                        wrongs.put(
                            JSONObject()
                                .put("id", wrong.id)
                                .put("category", wrong.category)
                                .put("count", wrong.count)
                                .put("question", known[wrong.id]?.prompt ?: wrong.id),
                        )
                    }
                }
                val json = JSONObject()
                    .put("ok", true)
                    .put("range", report.range)
                    .put("since", report.sinceMs)
                    .put("level", level)
                    .put("totals", totals)
                    .put("trend", trend)
                    .put("categories", cats)
                    .put("wrongs", wrongs)
                reply(out, 200, "application/json; charset=utf-8", json.toString())
            }

            // The page the phone lands on after scanning the TV password dialog's QR. Open to anyone
            // on the LAN who can see the TV: the one-off token in the URL is the ticket, and it dies
            // with the dialog. No session, no cookies, nothing persists after the unlock.
            path == "/unlock" && method == "GET" -> {
                reply(out, 200, "text/html; charset=utf-8", UNLOCK_PAGE)
            }

            path == "/api/unlock" && method == "POST" -> {
                val json = JSONObject(body.ifEmpty { "{}" })
                val token = json.optString("t")
                val password = json.optString("p")
                val pending = unlockToken
                val done = unlockDone
                when {
                    pending == null || token != pending || done == null || System.currentTimeMillis() - unlockAt > UNLOCK_MS -> {
                        endUnlock()
                        reply(out, 403, "application/json; charset=utf-8", """{"ok":false,"error":"expired"}""")
                    }
                    verifyPassword(context, password) -> {
                        endUnlock() // one shot: the token never works twice
                        reply(out, 200, "application/json; charset=utf-8", ok())
                        main.post(done) // the dialog dismisses itself and the settings open, as if typed on the TV
                    }
                    unlockFails.incrementAndGet() >= UNLOCK_TRIES -> {
                        endUnlock()
                        reply(out, 429, "application/json; charset=utf-8", """{"ok":false,"error":"too-many"}""")
                    }
                    else -> reply(out, 401, "application/json; charset=utf-8", """{"ok":false,"error":"wrong","tries":${UNLOCK_TRIES - unlockFails.get()}}""")
                }
            }

            path == "/api/status" && method == "GET" -> {
                val token = cookie(headers)
                val authed = valid(token)
                val prefs = QuizPrefs(context)
                val json = if (authed) {
                    JSONObject()
                        .put("initialized", initialized(context))
                        .put("authenticated", true)
                        .put("age", prefs.age)
                        .put("interval", prefs.intervalMinutes)
                        .put("enabled", prefs.enabled)
                        .put("voice", prefs.voice)
                        .put("bootQuiz", prefs.bootQuiz)
                        .put("restGuard", prefs.restGuard)
                        .put("restForced", prefs.restForced)
                        .put("quizActive", prefs.quizActive)
                        // "A skipped question comes back": the switch, and the evidence it works.
                        .put("snapBack", prefs.snapBack)
                        .put("snapOkAt", prefs.snapOkAt)
                        .put("snapOkCount", prefs.snapOkCount)
                        .put("popupBlockedAt", prefs.popupLoggedFor)
                        .put("overlay", android.provider.Settings.canDrawOverlays(context))
                        .put("a11y", dev.plume.HomeOverride.running != null)
                        // GrowQuiz: day-one reports showed nearly every Android 12+ TV without the
                        // exact-alarm grant, and most TVs with the home service never switched on.
                        // The console needs both facts apart from "bound right now".
                        .put("a11yEnabled", dev.plume.DeviceProbe.a11yEnabled(context))
                        .put("exactAlarm", dev.plume.DeviceProbe.exactAlarm(context))
                        // "The question arrives on time" needs five grants on a phone or tablet; the
                        // console lists what is still open so a parent can see it before walking to
                        // the device (see quiz/QuizLock and quiz/QuizReady).
                        .put("guardMissing", JSONArray(dev.plume.quiz.QuizReady.missingKeys(context)))
                        .put("thinkSeconds", prefs.thinkSeconds)
                        .put("wrongStreak", prefs.wrongStreak)
                        .put("restUntil", prefs.restUntil)
                        // GrowQuiz: the schedule's rest, and the watch counter it hangs on. The console
                        // shows the plan and how far into the current stretch the child is.
                        .put("restAuto", prefs.restAuto)
                        .put("restPlanEnabled", prefs.restScheduleEnabled)
                        .put("restEvery", prefs.restEveryMinutes)
                        .put("restLength", prefs.restLengthMinutes)
                        .put("watchStreakMs", dev.plume.TvWatch.streakMs())
                        .put("watchTodayMs", dev.plume.TvWatch.todayMs(context))
                        .put("watchSource", dev.plume.TvWatch.source)
                        .put(
                            "restRemainingMs",
                            if (dev.plume.quiz.QuizLock.restOwed(
                                    prefs.restGuard, prefs.restForced, prefs.restUntil, System.currentTimeMillis(),
                                )) {
                                (prefs.restUntil - System.currentTimeMillis()).coerceAtLeast(0L)
                            } else 0L,
                        )
                        .put("categories", JSONArray(prefs.categories.toList()))
                        .put("next", prefs.nextTriggerAt)
                        .put("owner", QuizDeviceOwner.isOwner(context))
                        // The parents exited to the TV's own desktop from here or from the TV: the switch
                        // on the phone shows it, and takes the desktop back (see DesktopExit).
                        .put("exited", dev.plume.DesktopExit.exited(context))
                        // The console's environment check hides the rows the platform cannot grant
                        // (see EnvCheck): it needs to know which Android this is. The form decides
                        // whether a fix is an adb command (TV: settings pages may not exist) or a
                        // settings path (phone/tablet: every page is there).
                        .put("sdk", android.os.Build.VERSION.SDK_INT)
                        .put("form", dev.plume.DeviceProbe.form(context))
                        .put("vendor", dev.plume.Vendor.current)
                        .put("model", android.os.Build.MODEL)
                        .put("appVersion", runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }.getOrDefault(""))
                        .put("deviceCode", dev.plume.ReportUpload.shortCode(context))
                        .put("lanIp", lanIp())
                        .also { obj ->
                            val formNow = dev.plume.DeviceProbe.form(context)
                            val tvNow = formNow != dev.plume.DeviceForm.PHONE && formNow != dev.plume.DeviceForm.TABLET
                            val bgSnap = runCatching { dev.plume.BgHealth.snapshot(context) }.getOrNull()
                            val (lastUpAt, lastUpOk) = dev.plume.ReportUpload.lastUploadStatus(context)
                            obj.put("batteryFree", dev.plume.quiz.QuizReady.batteryFree(context))
                                .put("bgRestricted", bgSnap?.bgRestricted ?: false)
                                .put("frequentBgKills", bgSnap?.frequentKills ?: false)
                                .put("bootStarts", bgSnap?.bootStarts ?: 0)
                                .put("lastExitReason", bgSnap?.lastExitReason.orEmpty())
                                .put("offlineVoiceReady", runCatching { dev.plume.voice.Voice.hasOfflineBackup(context) }.getOrDefault(false))
                                .put("vendorBgGuide", dev.plume.EnvCheck.vendorBgGuide(dev.plume.Vendor.current, tvNow))
                                .put("vendorAdbGuide", dev.plume.EnvCheck.vendorAdbGuide(dev.plume.Vendor.current))
                                .put("lastUploadAt", lastUpAt)
                                .put("lastUploadOk", lastUpOk)
                        }
                        .put("crash", dev.plume.CrashLog.peek(context) ?: "")
                        .also { dev.plume.voice.Voice.warm(context) }
                        .put("tts", dev.plume.quiz.TtsProbe.describe())
                        // The built-in voice: which one answers, and how far the download is. The
                        // console starts it with /api/voice_install and polls this until "ready".
                        .put("voiceCloud", dev.plume.voice.Voice.usesCloud())
                        .put("voiceEmbedded", dev.plume.voice.Voice.usesEmbedded())
                        .put(
                            "pack",
                            when (dev.plume.voice.PackStore.state().stage) {
                                dev.plume.voice.PackStore.Stage.DOWNLOADING -> "downloading"
                                dev.plume.voice.PackStore.Stage.UNPACKING -> "unpacking"
                                dev.plume.voice.PackStore.Stage.FAILED -> "failed"
                                else -> if (dev.plume.voice.PackStore.ready(context) != null) "ready" else "none"
                            },
                        )
                        .put("packPct", dev.plume.voice.PackStore.state().progress)
                        // The console's test button treats "sent to the engine" as "not yet heard":
                        // wait for this stamp to move so both cloud and bundled voices confirm real playback.
                        .put("ttsPlayedAt", dev.plume.voice.Voice.playedAt())
                        .put("onlineBank", onlineBankJson(context, prefs.age))
                        .put("blockedAppCount", dev.plume.quiz.AppBlock.blockedPackages(context).size)
                        .put("appBlockHits", dev.plume.quiz.AppBlock.hitCount(context))
                        .put("appBlockLastAt", dev.plume.quiz.AppBlock.lastHitAt(context))
                        .put("appBlockLastName", dev.plume.quiz.AppBlock.lastHitName(context))
                } else {
                    JSONObject()
                        .put("initialized", initialized(context))
                        .put("authenticated", false)
                }
                reply(out, 200, "application/json; charset=utf-8", json.toString())
            }

            path == "/api/setup" && method == "POST" -> {
                if (initialized(context)) return reply(out, 400, "application/json; charset=utf-8", error("already initialized"))
                val password = JSONObject(body.ifEmpty { "{}" }).optString("password")
                if (password.length < MIN_PASSWORD) return reply(out, 400, "application/json; charset=utf-8", error("password too short"))
                val salt = randomHex(16)
                val hash = sha256(salt + password)
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_SALT, salt)
                    .putString(KEY_HASH, hash)
                    .commit()
                val token = newSession()
                reply(out, 200, "application/json; charset=utf-8", ok(), cookie = sessionCookie(token))
            }

            path == "/api/login" && method == "POST" -> {
                if (!initialized(context)) return reply(out, 400, "application/json; charset=utf-8", error("not initialized"))
                val password = JSONObject(body.ifEmpty { "{}" }).optString("password")
                val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val salt = prefs.getString(KEY_SALT, null) ?: return reply(out, 500, "application/json; charset=utf-8", error("server error"))
                val stored = prefs.getString(KEY_HASH, null) ?: return reply(out, 500, "application/json; charset=utf-8", error("server error"))
                if (sha256(salt + password) != stored) return reply(out, 401, "application/json; charset=utf-8", error("wrong password"))
                val token = newSession()
                reply(out, 200, "application/json; charset=utf-8", ok(), cookie = sessionCookie(token))
            }

            path == "/api/logout" && method == "POST" -> {
                val token = cookie(headers)
                if (token != null && sessions.remove(token) != null) saveSessions()
                reply(out, 200, "application/json; charset=utf-8", ok(), cookie = clearCookie())
            }

            path == "/api/password_change" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val json = JSONObject(body.ifEmpty { "{}" })
                val old = json.optString("old")
                val fresh = json.optString("new")
                if (!verifyPassword(context, old)) return reply(out, 403, "application/json; charset=utf-8", error("wrong password"))
                if (fresh.length < MIN_PASSWORD) return reply(out, 400, "application/json; charset=utf-8", error("password too short"))
                val salt = randomHex(16)
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_SALT, salt)
                    .putString(KEY_HASH, sha256(salt + fresh))
                    .commit()
                reply(out, 200, "application/json; charset=utf-8", ok())
            }

            path == "/api/settings" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val json = JSONObject(body.ifEmpty { "{}" })
                val age = json.optInt("age", -1)
                val interval = json.optInt("interval", -1)
                val enabled = json.optBoolean("enabled", true)
                if (age !in 5..15) return reply(out, 400, "application/json; charset=utf-8", error("invalid age"))
                if (interval !in 1..1440) return reply(out, 400, "application/json; charset=utf-8", error("invalid interval"))
                val prefs = QuizPrefs(context)
                val voice = if (json.has("voice")) json.optBoolean("voice") else prefs.voice
                val bootQuiz = if (json.has("bootQuiz")) json.optBoolean("bootQuiz") else prefs.bootQuiz
                val categories = json.optJSONArray("categories")?.let { arr ->
                    (0 until arr.length()).map { arr.getString(it) }.filter { it.isNotBlank() }.toSet()
                } ?: prefs.categories
                prefs.save(age, interval, enabled, categories, voice)
                prefs.bootQuiz = bootQuiz
                if (json.has("restGuard")) prefs.restGuard = json.optBoolean("restGuard")
                if (json.has("snapBack")) prefs.snapBack = json.optBoolean("snapBack")
                if (json.has("thinkSeconds")) prefs.thinkSeconds = json.optInt("thinkSeconds", prefs.thinkSeconds)
                QuizScheduler.reschedule(context)
                QuizDeviceOwner.configure(context)
                dev.plume.quiz.QuizGuardService.sync(context)
                reply(out, 200, "application/json; charset=utf-8", ok())
            }

            path == "/api/rest/start" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val minutes = JSONObject(body.ifEmpty { "{}" }).optInt("minutes", -1)
                if (minutes !in 1..240) return reply(out, 400, "application/json; charset=utf-8", error("minutes must be in 1..240"))
                val until = QuizPrefs(context).startForcedRest(minutes)
                // A rest is a rest: whether the parent started it or the schedule did, the next
                // stretch counts from zero.
                dev.plume.TvWatch.resetStreak(context)
                dev.plume.quiz.QuizGuardService.sync(context)
                dev.plume.DiagLog.event("rest_forced", "$minutes min")
                main.post { dev.plume.quiz.QuizAlarmReceiver.openQuiz(context, resting = true) }
                reply(out, 200, "application/json; charset=utf-8", JSONObject().put("ok", true).put("restUntil", until).toString())
            }

            // The schedule: after [every] minutes of continuous watching, rest for [length] minutes.
            // Any field left out keeps its value. Setting the plan starts the count over: the first
            // rest comes a full period after the parents set it, not thirty seconds later.
            path == "/api/rest/schedule" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val json = JSONObject(body.ifEmpty { "{}" })
                val every = if (json.has("every")) json.optInt("every", -1) else null
                val length = if (json.has("length")) json.optInt("length", -1) else null
                if (every != null && every !in dev.plume.quiz.WatchRules.EVERY_MIN..dev.plume.quiz.WatchRules.EVERY_MAX) {
                    return reply(out, 400, "application/json; charset=utf-8", error("every must be in 5..180"))
                }
                if (length != null && length !in dev.plume.quiz.WatchRules.LENGTH_MIN..dev.plume.quiz.WatchRules.LENGTH_MAX) {
                    return reply(out, 400, "application/json; charset=utf-8", error("length must be in 1..60"))
                }
                val prefs = QuizPrefs(context)
                if (json.has("enabled")) prefs.restScheduleEnabled = json.optBoolean("enabled", false)
                every?.let { prefs.restEveryMinutes = it }
                length?.let { prefs.restLengthMinutes = it }
                if (json.has("enabled") || every != null) dev.plume.TvWatch.resetStreak(context)
                dev.plume.DiagLog.event(
                    "rest_plan",
                    if (prefs.restScheduleEnabled) "on" else "off",
                    mapOf("every" to prefs.restEveryMinutes.toString(), "length" to prefs.restLengthMinutes.toString()),
                )
                dev.plume.quiz.QuizGuardService.sync(context)
                reply(
                    out, 200, "application/json; charset=utf-8",
                    JSONObject().put("ok", true)
                        .put("enabled", prefs.restScheduleEnabled)
                        .put("every", prefs.restEveryMinutes)
                        .put("length", prefs.restLengthMinutes)
                        .toString(),
                )
            }

            path == "/api/rest/clear" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                QuizPrefs(context).clearRest() // ends the enforced rest and wipes the anti-guess counters
                dev.plume.quiz.QuizGuardService.sync(context)
                reply(out, 200, "application/json; charset=utf-8", ok())
            }

            // Give the TV back to the family from the phone: the same thing as the settings row on the
            // TV, without walking over to it. The quiz keeps its schedule; the console turns that off.
            path == "/api/launcher/exit" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val done = onMain { dev.plume.DesktopExit.exit(context) }
                val json = JSONObject().put("ok", done).put("exited", dev.plume.DesktopExit.exited(context))
                if (!done) json.put("error", "电视上找不到自带的桌面")
                reply(out, 200, "application/json; charset=utf-8", json.toString())
            }

            // Back the other way: Plume takes the Home key again.
            path == "/api/launcher/resume" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val done = onMain { dev.plume.DesktopExit.resume(context) }
                val json = JSONObject().put("ok", done).put("exited", dev.plume.DesktopExit.exited(context))
                if (!done) json.put("error", "需要在电视的「设置 → 无障碍」里开启宝贝成长桌面的服务")
                reply(out, 200, "application/json; charset=utf-8", json.toString())
            }

            path == "/api/categories" && method == "GET" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val b = bank(context)
                val age = query["age"]?.toIntOrNull()
                val questions = b.list(age = age)
                val disabled = b.disabledIds()
                val arr = JSONArray()
                for (name in b.categories(age)) {
                    val inCategory = if (name == QuestionBank.CUSTOM_CATEGORY) {
                        questions.filter { it.custom }
                    } else {
                        questions.filter { it.category == name }
                    }
                    arr.put(
                        JSONObject()
                            .put("name", name)
                            .put("count", inCategory.size)
                            .put("disabled", inCategory.count { it.id in disabled }),
                    )
                }
                val json = JSONObject()
                    .put("ok", true)
                    .put("categories", arr)
                    .put("selected", JSONArray(QuizPrefs(context).categories.toList()))
                reply(out, 200, "application/json; charset=utf-8", json.toString())
            }

            path == "/api/questions" && method == "GET" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val b = bank(context)
                val age = query["age"]?.toIntOrNull()
                val category = query["category"]?.takeIf { it.isNotEmpty() }
                val onlyDisabled = when (query["state"]) {
                    "enabled" -> false
                    "disabled" -> true
                    else -> null
                }
                val items = b.list(age, category, onlyDisabled)
                val pageSize = query["pageSize"]?.toIntOrNull()?.coerceIn(1, 100)
                val requestedPage = query["page"]?.toIntOrNull()?.coerceAtLeast(1)
                val page: Int
                val paged: List<dev.plume.quiz.Question>
                if (pageSize != null && requestedPage != null) {
                    val lastPage = maxOf(1, (items.size + pageSize - 1) / pageSize)
                    page = requestedPage.coerceAtMost(lastPage)
                    paged = items.drop((page - 1) * pageSize).take(pageSize)
                } else {
                    page = 1
                    paged = items
                }
                val disabled = b.disabledIds()
                val arr = JSONArray()
                for (q in paged) {
                    arr.put(
                        JSONObject()
                            .put("id", q.id)
                            .put("age", q.age)
                            .put("category", q.category)
                            .put("question", q.prompt)
                            .put("options", JSONArray(q.options))
                            .put("answerIndex", q.answerIndex)
                            .put("explanation", q.explanation)
                            .put("custom", q.custom)
                            .put("online", q.online)
                            .put("overridden", b.isOverridden(q.id))
                            .put("correct", b.correctCount(q.id))
                            .put("enabled", q.id !in disabled),
                    )
                }
                val json = JSONObject()
                    .put("ok", true)
                    .put("total", items.size)
                    .put("page", page)
                    .put("pageSize", pageSize ?: items.size)
                    .put("questions", arr)
                reply(out, 200, "application/json; charset=utf-8", json.toString())
            }

            // Bulk import of an AI-generated question file. Every row is validated first; a single
            // bad row fails the whole file with a row-by-row report, so a half-imported bank never happens.
            path == "/api/questions/import" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                if (body.isEmpty()) return reply(out, 400, "application/json; charset=utf-8", error("请求体为空，或文件超过 8 MB 上限"))
                val root = try {
                    JSONObject(body)
                } catch (_: Exception) {
                    return reply(out, 400, "application/json; charset=utf-8", error("文件内容不是有效的 JSON"))
                }
                val array = root.optJSONArray("questions")
                    ?: return reply(out, 400, "application/json; charset=utf-8", error("文件缺少 questions 数组"))
                when {
                    array.length() == 0 ->
                        return reply(out, 400, "application/json; charset=utf-8", error("文件里没有任何题目"))
                    array.length() > MAX_IMPORT_QUESTIONS ->
                        return reply(out, 400, "application/json; charset=utf-8", error("一次最多导入 $MAX_IMPORT_QUESTIONS 题，本文件有 ${array.length()} 题，请拆分后再传"))
                }
                val replace = root.optString("mode") == "replace"
                val drafts = ArrayList<QuestionBank.CustomDraft>(array.length())
                val errors = JSONArray()
                var failures = 0
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index)
                    val failure = when {
                        item == null -> "不是 JSON 对象"
                        else -> validateImport(item)
                    }
                    if (failure != null) {
                        failures++
                        if (errors.length() < MAX_IMPORT_ERRORS) {
                            errors.put(JSONObject().put("row", index + 1).put("reason", failure))
                        }
                    } else {
                        val optionsJson = item!!.getJSONArray("options")
                        drafts += QuestionBank.CustomDraft(
                            age = item.getInt("age"),
                            category = item.getString("category"),
                            prompt = item.getString("question"),
                            options = List(4) { optionsJson.getString(it) },
                            answerIndex = item.getInt("answerIndex"),
                            explanation = item.optString("explanation"),
                        )
                    }
                }
                if (failures > 0) {
                    val json = JSONObject()
                        .put("ok", false)
                        .put("error", "$failures 道题格式不正确，整批未导入")
                        .put("total", array.length())
                        .put("failed", failures)
                        .put("errors", errors)
                    return reply(out, 400, "application/json; charset=utf-8", json.toString())
                }
                val result = bank(context).importCustom(drafts, replace)
                val json = JSONObject()
                    .put("ok", true)
                    .put("imported", result.imported)
                    .put("skipped", result.skipped)
                    .put("replace", replace)
                reply(out, 200, "application/json; charset=utf-8", json.toString())
            }

            path == "/api/question/update" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val id = JSONObject(body.ifEmpty { "{}" }).optString("id").trim()
                if (id.isEmpty()) return reply(out, 400, "application/json; charset=utf-8", error("id required"))
                val (draft, failure) = parseDraft(body)
                if (draft == null) return reply(out, 400, "application/json; charset=utf-8", error(failure ?: "invalid question"))
                val b = bank(context)
                val target = b.list().firstOrNull { it.id == id }
                    ?: return reply(out, 404, "application/json; charset=utf-8", error("question not found"))
                // Custom questions are rewritten in place; bundled ones get an override so the original stays intact.
                val saved = if (target.custom) {
                    b.updateCustom(id, draft.age, draft.category, draft.prompt, draft.options, draft.answerIndex, draft.explanation)
                } else {
                    b.saveOverride(id, draft.age, draft.category, draft.prompt, draft.options, draft.answerIndex, draft.explanation)
                }
                if (!saved) return reply(out, 400, "application/json; charset=utf-8", error("update failed"))
                reply(out, 200, "application/json; charset=utf-8", ok())
            }

            path == "/api/question/revert" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val id = JSONObject(body.ifEmpty { "{}" }).optString("id")
                if (!bank(context).removeOverride(id)) {
                    return reply(out, 400, "application/json; charset=utf-8", error("only overridden bundled questions can be reverted"))
                }
                reply(out, 200, "application/json; charset=utf-8", ok())
            }

            path == "/api/question/delete" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val id = JSONObject(body.ifEmpty { "{}" }).optString("id")
                if (!bank(context).deleteCustom(id)) {
                    return reply(out, 400, "application/json; charset=utf-8", error("only custom questions can be deleted"))
                }
                reply(out, 200, "application/json; charset=utf-8", ok())
            }

            path == "/api/questions/state" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val json = JSONObject(body.ifEmpty { "{}" })
                val idsJson = json.optJSONArray("ids")
                    ?: return reply(out, 400, "application/json; charset=utf-8", error("ids required"))
                val enabled = json.optBoolean("enabled", true)
                val ids = (0 until idsJson.length()).map { idsJson.getString(it) }
                bank(context).setDisabled(ids, !enabled)
                reply(out, 200, "application/json; charset=utf-8", JSONObject().put("ok", true).put("count", ids.size).toString())
            }

            path == "/api/questions/state_all" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val json = JSONObject(body.ifEmpty { "{}" })
                val enabled = json.optBoolean("enabled", true)
                val age = if (json.has("age")) json.optInt("age") else null
                val category = json.optString("category").ifEmpty { null }
                bank(context).setAllDisabled(!enabled, age, category)
                reply(out, 200, "application/json; charset=utf-8", ok())
            }

            path == "/api/questions/sync" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val started = dev.plume.quiz.OnlineBankStore.syncNow(context)
                val st = onlineBankJson(context, QuizPrefs(context).age)
                reply(out, 200, "application/json; charset=utf-8", JSONObject().put("ok", true).put("started", started).put("onlineBank", st).toString())
            }

            path == "/api/apps" && method == "GET" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val apps = dev.plume.quiz.AppBlock.listControllableApps(context)
                val arr = JSONArray()
                for (item in apps) {
                    arr.put(
                        JSONObject()
                            .put("pkg", item.pkg)
                            .put("name", item.label)
                            .put("version", item.version)
                            .put("blocked", item.blocked)
                            .put("system", item.isSystem)
                            .put("game", item.isGame),
                    )
                }
                val json = JSONObject()
                    .put("ok", true)
                    .put("total", apps.size)
                    .put("blockedCount", apps.count { it.blocked })
                    .put("hitCount", dev.plume.quiz.AppBlock.hitCount(context))
                    .put("lastHitAt", dev.plume.quiz.AppBlock.lastHitAt(context))
                    .put("lastHitName", dev.plume.quiz.AppBlock.lastHitName(context))
                    .put("a11y", dev.plume.HomeOverride.running != null)
                    .put("a11yEnabled", dev.plume.DeviceProbe.a11yEnabled(context))
                    .put("overlay", android.provider.Settings.canDrawOverlays(context))
                    .put("apps", arr)
                reply(out, 200, "application/json; charset=utf-8", json.toString())
            }

            path == "/api/apps/icon" && method == "GET" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val pkg = query["pkg"]?.trim().orEmpty()
                val png = if (pkg.isNotEmpty()) dev.plume.quiz.AppBlock.iconPng(context, pkg) else null
                if (png == null || png.isEmpty()) {
                    return reply(out, 404, "application/json; charset=utf-8", error("icon not found"))
                }
                replyBytes(out, 200, "image/png", png, extraHeader = "Cache-Control: private, max-age=3600")
            }

            path == "/api/apps/state" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val json = JSONObject(body.ifEmpty { "{}" })
                val blocked = json.optBoolean("blocked", true)
                val pkgs = ArrayList<String>()
                json.optJSONArray("pkgs")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { pkgs += it }
                    }
                }
                json.optString("pkg").trim().takeIf { it.isNotEmpty() }?.let { pkgs += it }
                if (pkgs.isEmpty()) return reply(out, 400, "application/json; charset=utf-8", error("pkgs required"))
                val updated = dev.plume.quiz.AppBlock.setBlocked(context, pkgs, blocked)
                if (blocked) {
                    main.post { dev.plume.quiz.AppBlock.enforceIfForeground(context) }
                }
                reply(
                    out,
                    200,
                    "application/json; charset=utf-8",
                    JSONObject()
                        .put("ok", true)
                        .put("count", pkgs.size)
                        .put("blockedCount", updated.size)
                        .toString(),
                )
            }

            path == "/api/start" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                // A parent-started question also works while timed questions are off. quizActive keeps
                // Home locked and distinguishes it from the off switch, which clears this same flag.
                QuizPrefs(context).quizActive = true
                dev.plume.quiz.QuizGuardService.sync(context)
                main.post { dev.plume.quiz.QuizAlarmReceiver.openQuiz(context) }
                reply(out, 200, "application/json; charset=utf-8", ok())
            }

            path == "/api/tts_test" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                dev.plume.voice.Voice.warm(context)
                val spoke = dev.plume.quiz.TtsProbe.speak("语音测试：宝贝你好，我是你的答题小助手")
                val json = JSONObject().put("ok", true).put("spoke", spoke)
                    .put("engine", dev.plume.voice.Voice.describe())
                reply(out, 200, "application/json; charset=utf-8", json.toString())
            }

            // The built-in voice is downloaded onto the TV, so the phone only asks for it and then
            // watches /api/status: a 28 MB pack must not be held by a browser tab that may close.
            path == "/api/voice_install" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val stage = dev.plume.voice.PackStore.state().stage
                if (stage == dev.plume.voice.PackStore.Stage.DOWNLOADING ||
                    stage == dev.plume.voice.PackStore.Stage.UNPACKING ||
                    dev.plume.voice.EmbeddedTts.isLoading()
                ) {
                    return reply(out, 200, "application/json; charset=utf-8", JSONObject().put("ok", true).put("started", false).toString())
                }
                main.post {
                    Thread {
                        val pack = dev.plume.voice.PackStore.offered(context).firstOrNull()
                        if (pack == null) dev.plume.DiagLog.event("voice_install_fail", "no manifest")
                        else dev.plume.voice.PackStore.install(context, pack)
                    }.start()
                }
                reply(out, 200, "application/json; charset=utf-8", JSONObject().put("ok", true).put("started", true).toString())
            }

            path == "/api/voice_use" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val json = JSONObject(body.ifEmpty { "{}" })
                if (json.has("cloud")) dev.plume.voice.Voice.preferCloud(context, json.optBoolean("cloud", true))
                if (json.has("on")) dev.plume.voice.Voice.preferEmbedded(context, json.optBoolean("on", true))
                reply(out, 200, "application/json; charset=utf-8", ok())
            }

            path == "/api/diag/upload" && method == "POST" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val note = runCatching { JSONObject(body.ifEmpty { "{}" }).optString("note").take(200) }.getOrDefault("")
                val res = dev.plume.ReportUpload.uploadNow(context, note)
                val json = JSONObject()
                    .put("ok", res.ok)
                    .put("deviceCode", res.deviceCode)
                    .put("eventCount", res.eventCount)
                    .put("error", res.error)
                    .put("sentAt", res.sentAt)
                reply(out, 200, "application/json; charset=utf-8", json.toString())
            }

            path == "/api/diag/export" && method == "GET" -> {
                if (!valid(cookie(headers))) return reply(out, 401, "application/json; charset=utf-8", error("not logged in"))
                val code = dev.plume.ReportUpload.shortCode(context)
                val (json, _) = dev.plume.ReportUpload.buildReportJson(context, manual = true, userNote = "web_export")
                replyBytes(
                    out, 200, "application/json; charset=utf-8",
                    json.toByteArray(Charsets.UTF_8),
                    extraHeader = "Content-Disposition: attachment; filename=\"growquiz-diag-$code.json\"",
                )
            }

            else -> reply(out, if (method == "GET" || method == "POST") 404 else 405, "application/json; charset=utf-8", error("not found"))
        }
    }

    private fun initialized(context: Context): Boolean = hasPassword(context)

    private fun onlineBankJson(context: Context, age: Int): JSONObject {
        val st = dev.plume.quiz.OnlineBankStore.status(context, age)
        return JSONObject()
            .put("syncing", st.syncing)
            .put("lastSyncAt", st.lastSyncAt)
            .put("version", st.version)
            .put("semester", st.semester)
            .put("teachingWeek", st.teachingWeek)
            .put("progressPct", st.progressPct)
            .put("totalCount", st.totalCount)
            .put("ageCount", st.ageCount)
            .put("lastError", st.lastError)
    }

    /** Validated question fields used by the update endpoint. */
    private data class QuestionDraft(
        val age: Int,
        val category: String,
        val prompt: String,
        val options: List<String>,
        val answerIndex: Int,
        val explanation: String,
    )

    /** Parses a question body; on failure returns null draft plus an error message. */
    private fun parseDraft(body: String): Pair<QuestionDraft?, String?> {
        val json = JSONObject(body.ifEmpty { "{}" })
        val age = json.optInt("age", -1)
        val category = json.optString("category").trim()
        val prompt = json.optString("question").trim()
        val optionsJson = json.optJSONArray("options")
        val answerIndex = json.optInt("answerIndex", -1)
        val explanation = json.optString("explanation").trim()
        val options = optionsJson?.let { arr -> List(arr.length()) { arr.optString(it).trim() } }.orEmpty()
        val failure = when {
            age !in 5..15 -> "invalid age"
            category.isEmpty() -> "category required"
            prompt.isEmpty() -> "question required"
            options.size != 4 || options.any { it.isEmpty() } || options.toSet().size != 4 -> "four distinct options required"
            answerIndex !in 0..3 -> "answer index out of range"
            else -> null
        }
        return if (failure != null) {
            null to failure
        } else {
            QuestionDraft(age, category, prompt, options, answerIndex, explanation) to null
        }
    }

    /**
     * Field-level check of one imported question; returns a parent-readable Chinese reason on
     * failure, null when the row is clean. Mirrors [QuestionBank]'s own validation.
     */
    private fun validateImport(item: JSONObject): String? {
        if (!item.has("age") || item.optInt("age", -1) !in 5..15) return "age 必须是 5–15 的整数"
        if (item.optString("category").trim().isEmpty()) return "category 不能为空"
        if (item.optString("question").trim().isEmpty()) return "question 不能为空"
        val options = item.optJSONArray("options")
            ?: return "options 必须是 4 个互不相同的选项"
        val texts = List(options.length()) { options.optString(it).trim() }
        if (texts.size != 4 || texts.any { it.isEmpty() } || texts.toSet().size != 4) {
            return "options 必须是 4 个互不相同的选项"
        }
        if (item.optInt("answerIndex", -1) !in 0..3) return "answerIndex 必须是 0–3（0 代表第一个选项）"
        return null
    }

    private fun parseQuery(raw: String): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        return raw.split('&')
            .filter { it.contains('=') }
            .associate {
                URLDecoder.decode(it.substringBefore('='), Charsets.UTF_8.name()) to
                    URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8.name())
            }
    }

    private fun newSession(): String {
        val token = randomHex(32)
        sessions[token] = System.currentTimeMillis() + SESSION_MS
        saveSessions()
        return token
    }

    /** Reads back the console logins that were still valid when the previous process ended. */
    private fun loadSessions(context: Context) {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SESSIONS, null) ?: return
        val now = System.currentTimeMillis()
        runCatching {
            val stored = JSONObject(raw)
            for (token in stored.keys()) {
                val expiry = stored.optLong(token, 0L)
                if (expiry > now) sessions[token] = expiry
            }
        }
    }

    /** Writes the live logins to disk so the next process keeps them; expired ones are dropped. */
    private fun saveSessions() {
        val context = app ?: return
        val now = System.currentTimeMillis()
        val stored = JSONObject()
        for ((token, expiry) in sessions) {
            if (expiry > now) stored.put(token, expiry)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SESSIONS, stored.toString()).apply()
    }

    private fun valid(token: String?): Boolean {
        if (token == null) return false
        val expiry = sessions[token] ?: return false
        if (expiry < System.currentTimeMillis()) {
            sessions.remove(token)
            return false
        }
        return true
    }

    private fun cookie(headers: Map<String, String>): String? {
        val raw = headers["cookie"] ?: return null
        return raw.split(';')
            .map { it.trim() }
            .firstOrNull { it.startsWith("$COOKIE=") }
            ?.substringAfter('=')
    }

    private fun sessionCookie(token: String) =
        "$COOKIE=$token; Path=/; HttpOnly; SameSite=Strict; Max-Age=${SESSION_MS / 1000}"

    private fun clearCookie() = "$COOKIE=; Path=/; HttpOnly; SameSite=Strict; Max-Age=0"

    private fun ok() = JSONObject().put("ok", true).toString()

    /**
     * Runs [block] on the main thread and waits briefly for its answer. Leaving the launcher starts an
     * activity, which only the main thread may do; the console still needs to say whether it worked.
     */
    private fun onMain(block: () -> Boolean): Boolean {
        val done = CountDownLatch(1)
        val result = AtomicBoolean(false)
        main.post {
            result.set(runCatching(block).getOrDefault(false))
            done.countDown()
        }
        done.await(3, TimeUnit.SECONDS)
        return result.get()
    }

    private fun error(message: String) = JSONObject().put("ok", false).put("error", message).toString()

    private fun sha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun randomHex(bytes: Int): String {
        val data = ByteArray(bytes)
        random.nextBytes(data)
        return data.joinToString("") { "%02x".format(it) }
    }

    private fun localIpAddress(): String? {
        val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
        var fallback: String? = null
        for (nif in interfaces) {
            if (!nif.isUp || nif.isLoopback) continue
            for (address in Collections.list(nif.inetAddresses)) {
                if (address.isLoopbackAddress || address !is java.net.Inet4Address) continue
                if (address.isSiteLocalAddress) return address.hostAddress
                // Not a classic LAN range (some VMs and hotel networks use one): still the best guess.
                if (fallback == null) fallback = address.hostAddress
            }
        }
        return fallback
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (sb.length < 8192) {
            val c = input.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
        }
        throw IOException("header line too long")
    }

    private fun readBody(input: InputStream, length: Long, limit: Long): String {
        if (length <= 0L || length > limit) return ""
        val buffer = ByteArray(length.toInt())
        var read = 0
        while (read < buffer.size) {
            val n = input.read(buffer, read, buffer.size - read)
            if (n < 0) break
            read += n
        }
        return String(buffer, 0, read, Charsets.UTF_8)
    }

    private fun reply(out: OutputStream, status: Int, type: String, body: String, cookie: String? = null) {
        replyBytes(out, status, type, body.toByteArray(Charsets.UTF_8), cookie = cookie)
    }

    private fun replyBytes(
        out: OutputStream,
        status: Int,
        type: String,
        bytes: ByteArray,
        cookie: String? = null,
        extraHeader: String? = null,
    ) {
        val head = StringBuilder()
            .append("HTTP/1.1 $status ${if (status == 200) "OK" else "Error"}\r\n")
            .append("Content-Type: $type\r\n")
            .append("Content-Length: ${bytes.size}\r\n")
            .append("Connection: close\r\n")
        cookie?.let { head.append("Set-Cookie: $it\r\n") }
        extraHeader?.let { head.append("$it\r\n") }
        head.append("\r\n")
        out.write(head.toString().toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    /** The phone side of the TV's password dialog: one input, one button, nothing else. */
    private val UNLOCK_PAGE = """
<!doctype html>
<html lang="zh"><head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>输入管理密码</title>
<style>
  body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;
       background:#0e1933;color:#cbdaf3;font-family:system-ui,-apple-system,"PingFang SC","Microsoft YaHei",sans-serif}
  .card{width:min(92vw,360px);background:#14233f;border:1px solid #27446c;border-radius:18px;padding:28px 24px;box-sizing:border-box}
  h1{font-size:20px;margin:0 0 6px;color:#fff}
  p{font-size:13px;margin:0 0 18px;color:#7d94b8}
  input{width:100%;box-sizing:border-box;font-size:18px;padding:14px;border-radius:12px;border:1px solid #27446c;
        background:#0c182e;color:#fff;outline:none}
  input:focus{border-color:#ffd166}
  button{width:100%;margin-top:14px;font-size:17px;padding:14px 0;border:0;border-radius:26px;
         background:#ffd166;color:#1a2332;font-weight:600}
  button:disabled{background:#27446c;color:#7d94b8}
  .msg{margin-top:14px;font-size:14px;min-height:20px;text-align:center}
  .err{color:#ff8a80}.ok{color:#a0ebbe}
</style></head>
<body><div class="card">
  <h1>输入管理密码</h1>
  <p>这是电视上密码框的扫码入口，输入正确后电视会自动解锁。</p>
  <input id="p" type="password" autocomplete="off" placeholder="管理密码">
  <button id="go">确认解锁</button>
  <div id="m" class="msg"></div>
</div>
<script>
const t = new URLSearchParams(location.search).get('t') || '';
const el = document.getElementById('p'), go = document.getElementById('go'), m = document.getElementById('m');
async function submit() {
  go.disabled = true; m.className = 'msg'; m.textContent = '';
  try {
    const r = await fetch('/api/unlock', {method:'POST', headers:{'Content-Type':'application/json'},
      body: JSON.stringify({t: t, p: el.value})});
    const j = await r.json();
    if (j.ok) { m.className = 'msg ok'; m.textContent = '已解锁，回到电视即可'; el.value = ''; return; }
    if (j.error === 'expired') { m.className = 'msg err'; m.textContent = '二维码已失效，请回电视重新扫码'; el.value = ''; return; }
    if (j.error === 'too-many') { m.className = 'msg err'; m.textContent = '尝试次数过多，请回电视重新扫码'; el.value = ''; return; }
    m.className = 'msg err'; m.textContent = '密码错误，还可尝试 ' + j.tries + ' 次'; el.value = ''; el.focus();
  } catch (e) { m.className = 'msg err'; m.textContent = '连接失败，确认手机和电视在同一 Wi-Fi'; }
  go.disabled = false;
}
go.onclick = submit;
el.addEventListener('keydown', e => { if (e.key === 'Enter') submit(); });
</script>
</body></html>
"""
}
