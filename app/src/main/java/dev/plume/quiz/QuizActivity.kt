package dev.plume.quiz

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import dev.plume.Qr
import dev.plume.QuizReturn
import dev.plume.voice.Voice

/** Full-screen, remote-first quiz. A wrong answer speaks the explanation before advancing to a different question. */
class QuizActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var questionText: TextView
    private lateinit var progressText: TextView
    private lateinit var feedbackText: TextView
    private lateinit var answerButtons: List<Button>
    private var bank: QuestionBank? = null
    private var current: Question? = null

    /** The next question, drawn while this one is on screen so its voice can be synthesised in time. */
    private var pending: Question? = null
    private var solved = false
        set(value) {
            field = value
            sessionSolved = value
        }
    private var coveredPkg: String? = null
    private var changing = false
    private var explaining = false
    private var explainToken = 0
    private var explainRetries = 0
    private var pendingRestMinutes = 0
    private var lockActive = false
    private lateinit var answerGrid: GridLayout
    private var restPanel: LinearLayout? = null // admin address + QR, visible only while resting

    // GrowQuiz: the console's address as a QR in the bottom-right corner, always visible while a
    // question is up. A parent can pick up a phone and change the quiz settings without walking to
    // the TV. It never takes focus, so the remote still starts on the first answer button.
    private lateinit var adminQr: ImageView
    private var qrShown = false

    // GrowQuiz: every size below is drawn for a 1280x720 dp canvas. Smaller screens scale the whole
    // page down by the same factor (paddings, text, button heights), so the question, the four answers
    // and the feedback line all fit without scrolling even on a low-resolution box.
    private var uiScale = 1f

    // GrowQuiz: the growth badge (rank, stage, points) sits above the question and updates after every answer.
    private var ledger: QuizLedger? = null
    private lateinit var rootLayout: FrameLayout
    private lateinit var levelBadge: TextView
    private lateinit var levelScore: TextView

    // GrowQuiz: answers cannot be blurted. The buttons respond only after MIN_THINK_MS of reading time.
    private var thinkReadyAt = 0L
    private var thinkLoop: Runnable? = null

    // GrowQuiz: too many wrong answers in a row mean a forced rest, so blind guessing never pays off.
    private var restLoop: Runnable? = null
    private var restSessionForced = false // parent-timed rest ends back at the video, not with a question
    private var restSessionAuto = false // ...and the schedule's rest says why it came

    // GrowQuiz: while a question or a rest is up, a watchdog brings the quiz back to the front every
    // second if anything else stole it (Netflix-style remote keys, notifications, other apps).
    private var inForeground = false

    // GrowQuiz: parents can switch the watchdog off from the web console, and they can see proof that it
    // works. [snapPendingAt] is set when a comeback is on its way; if the page is in front again a few
    // seconds later, the comeback worked and the time is kept for the console.
    private var snapPendingAt = 0L
    private var snapPrefs: QuizPrefs? = null

    // GrowQuiz: consecutive comeback attempts that did not bring the page back. A few in a row mean
    // this firmware keeps the quiz behind something else — the fact parents call "答题不在最前端".
    private var snapMisses = 0
    private var snapLossNoted = false

    // GrowQuiz: attempts since the page last lost the front, and when the last one was made. A page
    // that cannot come back (no "display over other apps" grant) must not relaunch every second — the
    // delay grows per attempt, see QuizLock.retryDelay.
    private var reclaimAttempt = 0
    private var lastComeBackAt = 0L
    private var stormNoted = false
    private val stableForegroundReset = Runnable {
        if (inForeground && !isFinishing && !isDestroyed) {
            reclaimAttempt = 0
            stormNoted = false
        }
    }

    // GrowQuiz: one focus-loss event per episode. Pulling the shade down is not an escape by itself —
    // the app the child then opens pauses this page, which is what brings it back — but how often it
    // happens tells us whether a phone's shade is being used to get out.
    private var focusLossNoted = false

    // GrowQuiz: why a page died is not visible from "quiz_abandoned" alone — a swipe out of Recents,
    // a Home press, a system kill and an update install all end the same way. These three values are
    // what the event now carries: the page's age, whether the parent left it on purpose, and how long
    // it had already been in the background when it went (see onDestroy).
    private var openedAt = 0L
    private var leftByUser = false
    private var lastPauseAt = 0L
    private var lastResumeAt = 0L
    private var lastPauseLogAt = 0L
    private var lastReuseLogAt = 0L

    private val guardLoop: Runnable = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed || solved) return
            val prefs = snapPrefs
            if (prefs != null && !prefs.enabled && !QuizLock.sessionActive(
                    quizActive = prefs.quizActive,
                    restGuard = prefs.restGuard,
                    restUntil = prefs.restUntil,
                    now = System.currentTimeMillis(),
                    restForced = prefs.restForced,
                )) {
                closeSession("quiz_cancelled")
                return
            }
            if (!inForeground) {
                comeBack()
                // Only count missed reclaims while the screen is on: turning a tablet screen off
                // leaves the activity paused by design and must not report false foreground_lost.
                if (snapPrefs?.snapBack != false && screenInteractive() && ++snapMisses == 10 && !snapLossNoted) {
                    // Ten seconds without regaining the front: report once per episode, not per tick.
                    snapLossNoted = true
                    dev.plume.DiagLog.event(
                        "foreground_lost", "",
                        mapOf(
                            "overlay" to Settings.canDrawOverlays(this@QuizActivity).toString(),
                            "attempts" to reclaimAttempt.toString(),
                        ),
                    )
                }
            } else {
                QuizMediaControl.ensurePausedWhileActive(this@QuizActivity)
            }
            ui.postDelayed(this, GUARD_POLL_MS)
        }
    }

    /**
     * Brings this page back over whatever took the screen. Android 10 and newer drop an activity start
     * from the background, so this works in two cases only: while the app still has a window on screen
     * (the moment it gets covered, see [onPause]) and when the app holds "display over other apps" (see
     * the manifest). Nothing here needs the accessibility service.
     */
    private fun screenInteractive(): Boolean =
        getSystemService(android.os.PowerManager::class.java)?.isInteractive ?: true

    private fun comeBack() {
        if (snapPrefs?.snapBack == false) return // the parents turned it off in the web console
        if (!screenInteractive()) return // the screen is off: the child is not looking at anything
        // Rate limited: a page the firmware keeps down would otherwise start an activity every second,
        // which drains the battery and never succeeds faster.
        val now = SystemClock.elapsedRealtime()
        if (now - lastComeBackAt < QuizLock.retryDelay(reclaimAttempt)) return
        lastComeBackAt = now
        reclaimAttempt++
        if (reclaimAttempt == QuizLock.RECLAIM_STORM_THRESHOLD && !stormNoted) {
            stormNoted = true
            dev.plume.DiagLog.event(
                "quiz_reclaim_storm",
                coveredPkg ?: dev.plume.QuizReturn.peekLastPkg(this),
                mapOf(
                    "attempts" to reclaimAttempt.toString(),
                    "overlay" to Settings.canDrawOverlays(this).toString(),
                ),
            )
        }
        markExpectedIntent()
        try {
            startActivity(
                Intent(this@QuizActivity, QuizActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
                ),
            )
            snapPendingAt = now
        } catch (e: Exception) {
            android.util.Log.w("GrowQuiz", "guard relaunch failed", e)
            dev.plume.DiagLog.event("snapback_fail", e.message ?: e.javaClass.simpleName)
        }
    }

    /** The page is in front again: a comeback that just started has worked. Recorded for the console. */
    private fun noteSnapBack() {
        val started = snapPendingAt
        if (started == 0L) return
        snapPendingAt = 0L
        if (SystemClock.elapsedRealtime() - started > SNAP_OK_MS) return // too late to be our doing
        snapMisses = 0
        snapLossNoted = false
        dev.plume.DiagLog.event("snapback_ok")
        snapPrefs?.apply {
            snapOkAt = System.currentTimeMillis()
            snapOkCount = snapOkCount + 1
        }
    }

    // GrowQuiz: the question is read aloud for children who cannot read yet, then repeated every 20 seconds.
    // The voice itself lives behind Voice and is warmed when the desktop comes up, so a question is
    // spoken at once instead of waiting for a model to load.
    private var ttsNoted = false // the "no TTS engine" toast shows once
    private var ttsRetries = 0 // short retries while the engine is still loading, capped by TTS_RETRY_LIMIT
    private var lastSpeakStartedAt = 0L
    private var waitingForSpeechEnd = false
    private var repeatDeferredNoted = false
    private val speakLoop: Runnable = object : Runnable {
        override fun run() {
            // A tablet with its screen off must stay silent. onResume restarts the loop when visible.
            if (!QuizLock.shouldNarrate(screenInteractive(), inForeground)) return
            if (waitingForSpeechEnd) {
                val elapsed = SystemClock.elapsedRealtime() - lastSpeakStartedAt
                if (!QuizLock.shouldRepeatNarration(Voice.isSpeaking(), elapsed)) {
                    if (!repeatDeferredNoted) {
                        repeatDeferredNoted = true
                        dev.plume.DiagLog.event("tts_repeat_deferred")
                    }
                    ui.postDelayed(this, 2_000L)
                    return
                }
                // Wait a full quiet READ_REPEAT_MS after narration finishes before repeating.
                waitingForSpeechEnd = false
                ui.postDelayed(this, READ_REPEAT_MS)
                return
            }
            if (Voice.isUnusable()) {
                ttsMissing() // no engine on this TV: say so once and stop trying
                return
            }
            if (!Voice.isReady()) {
                // Still loading: try again shortly. Waiting for the 20 s repeat would leave the first
                // question silent, which is what "读题有延迟" looked like.
                if (ttsRetries++ < TTS_RETRY_LIMIT) ui.postDelayed(this, TTS_RETRY_MS)
                return
            }
            speakQuestion()
            lastSpeakStartedAt = SystemClock.elapsedRealtime()
            waitingForSpeechEnd = true
            repeatDeferredNoted = false
            ui.postDelayed(this, 2_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sessionSolved = false
        expectedIntentAt = 0L
        openedAt = SystemClock.elapsedRealtime()
        // GrowQuiz: remember what this page covers. When the question is over, the desktop hands it
        // back if the TV's memory manager took the player during a long question (see QuizReturn).
        coveredPkg = QuizReturn.capture(this)
        // Android 13+ routes Back through OnBackInvokedDispatcher; with targetSdk 36 the legacy
        // onBackPressed() override is never called and Back finishes the page (first seen on an
        // Android 17 phone: the quiz task was simply gone, quiz_abandoned with finishing=true).
        // A registered callback owns Back again. Below 33 the override at the bottom still serves.
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) { blockBack() }
        }
        Voice.warm(this) // already warm from the desktop; a no-op when it is
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(createContent())
        immersive()
        QuizMediaControl.acquireAndPause(this, coveredPkg) // stop the video that is playing before the first question is read out
        snapPrefs = QuizPrefs(applicationContext) // the console may switch the watchdog off mid-question
        // A question or a rest is open from now on: a power cut leaves this flag set, and the
        // launcher brings the page back after the next power-on (see MainActivity.onResume).
        snapPrefs?.quizActive = true
        // GrowQuiz: pairs with the alarm's alarm_fired; a fired alarm without this event soon after
        // means the firmware dropped the pop-up (see QuizAlarmReceiver).
        dev.plume.DiagLog.event("quiz_open")
        // Proof the pop-up made it onto the screen; the alarm audit compares against this stamp.
        snapPrefs?.lastQuizOpenAt = System.currentTimeMillis()
        // The alarm also posts a full-screen notification as its fallback path; the page is up now.
        getSystemService(android.app.NotificationManager::class.java)?.cancel(QuizAlarmReceiver.NOTIFICATION_ID)
        ledger = QuizLedger(applicationContext)
        refreshLevel()
        if (QuizDeviceOwner.configure(this)) {
            startLockTask()
            lockActive = true
        }
        Thread {
            val loaded = QuestionBank(applicationContext)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                bank = loaded
                showNextQuestion()
            }
        }.start()
    }

    /** No voice at all on this device: say so once, instead of reading nothing in silence. */
    private fun ttsMissing() {
        if (isFinishing || ttsNoted) return
        if (!QuizPrefs(this).voice) return // narration is off anyway: no engine toast would only confuse
        ttsNoted = true
        dev.plume.DiagLog.event("tts_missing", Voice.describe())
        // The voice can now be loaded from the app itself, so the toast says where instead of only why.
        Toast.makeText(this, "本机没有可用的语音引擎。请在桌面右上角「环境检测」里加载内置语音，约 28 MB", Toast.LENGTH_LONG).show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Consume our internal launch marker; a routine newIntent is never a child snap-back.
        expectedIntentAt = 0L
        val now = SystemClock.elapsedRealtime()
        val shouldLogReuse = now - lastReuseLogAt >= REUSE_LOG_GAP_MS
        if (shouldLogReuse || coveredPkg == null) {
            QuizReturn.capture(this)?.let { coveredPkg = it }
        }
        // GrowQuiz: the alarm brings this page back instead of building it again, so onCreate's
        // quiz_open never runs. Nine hours on a tablet showed the cost: 150 quiz_popup_blocked
        // lines, each followed by the snapback_ok only a live page writes. The page was up; the
        // audit had no proof. Stamp the pop-up here as well, and mark it "reuse" so a report can
        // still tell a rebuilt page from one that came back from memory.
        QuizPrefs(this).lastQuizOpenAt = System.currentTimeMillis()
        if (shouldLogReuse) {
            lastReuseLogAt = now
            dev.plume.DiagLog.event("quiz_open", "", mapOf("reuse" to "1"))
        }
        // A parent-forced rest takes over immediately; an anti-guess rest waits while the wrong
        // answer's explanation is still speaking, then takes over when showNextQuestion() runs.
        if (QuizLock.shouldInterruptForRest(restRemaining() > 0L, explaining, QuizPrefs(this).restForced)) {
            showRestScreen()
            QuizMediaControl.acquireAndPause(this, coveredPkg)
            return
        }
        if (solved) {
            solved = false
            changing = false
            explaining = false
            QuizMediaControl.acquireAndPause(this, coveredPkg)
            bank?.let { showNextQuestion() }
        } else {
            QuizMediaControl.acquireAndPause(this, coveredPkg)
        }
    }

    override fun onResume() {
        super.onResume()
        inForeground = true
        isForeground = true
        lastResumeAt = SystemClock.elapsedRealtime()
        if (!solved && !isFinishing) {
            QuizMediaControl.acquireAndPause(this, coveredPkg)
        }
        // The page is visible: this is the moment a foreground-service start is one the firmware
        // answers, so the guard is put back here instead of from a background wake-up (see
        // QuizGuardService.sync). Idempotent: a running guard is left alone.
        QuizGuardService.sync(this)
        if (explaining && !solved) {
            startWrongExplanation() // finish speaking the explanation before switching questions
        } else if (!changing && !solved) {
            startReading() // resume narration only on the visible, bright page
        }
        ui.removeCallbacks(stableForegroundReset)
        ui.postDelayed(stableForegroundReset, QuizLock.STABLE_FOREGROUND_MS)
        noteSnapBack() // a comeback that was on its way has arrived: that is the proof the console shows
        ui.removeCallbacks(guardLoop) // one watchdog, started here, re-posted by itself
        ui.postDelayed(guardLoop, GUARD_POLL_MS)
    }

    /**
     * Split screen is the one way out that [onPause] never sees: the page stays visible and resumed in
     * its half while the child uses the other half. The manifest refuses to be resizeable, and this is
     * the second line for firmwares that split anyway.
     */
    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean) {
        super.onMultiWindowModeChanged(isInMultiWindowMode)
        if (isInMultiWindowMode && !solved) {
            dev.plume.DiagLog.event("quiz_multiwindow")
            comeBack()
        }
    }

    override fun onPause() {
        super.onPause()
        inForeground = false
        isForeground = false
        ui.removeCallbacks(stableForegroundReset)
        val now = SystemClock.elapsedRealtime()
        lastPauseAt = now
        explainToken++ // pause any post-explanation advance; onResume replays the explanation if still owed
        stopReading() // screen-off and covered pages never keep talking over the family's other audio
        // A singleTask relaunch initiated by our own alarm/rest/HomeOverride pauses briefly before
        // onNewIntent; skipping comeBack() avoids bouncing ourselves and faking snapback_ok.
        if (QuizLock.isExpectedSelfPause(expectedIntentAt, now)) return
        // Back at once, without waiting for the next tick of the loop: at this instant the page still has
        // a window on screen, which is the one case Android still allows a start from the background. It
        // beats the loop by up to a second on TVs without "display over other apps".
        if (!isFinishing && !solved) {
            if (now - lastPauseLogAt >= PAUSE_LOG_GAP_MS) {
                lastPauseLogAt = now
                dev.plume.DiagLog.event(
                    "quiz_pause_escape",
                    "",
                    mapOf(
                        "sinceResumeMs" to (if (lastResumeAt > 0L) (now - lastResumeAt).toString() else "-1"),
                        "covered" to (coveredPkg ?: dev.plume.QuizReturn.peekLastPkg(this)),
                        "overlay" to Settings.canDrawOverlays(this).toString(),
                        "attempt" to reclaimAttempt.toString(),
                    ),
                )
            }
            comeBack()
        }
    }

    private fun createContent(): View {
        val dm = resources.displayMetrics
        uiScale = minOf(dm.widthPixels / dm.density / 1280f, dm.heightPixels / dm.density / 720f, 1f)
            .coerceAtLeast(0.5f)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(16, 42, 67)) }
        rootLayout = root
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(52), dp(28), dp(52), dp(24))
        }
        val levelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(6))
        }
        levelBadge = TextView(this).apply {
            textSize = 16f * uiScale
            setTextColor(Color.rgb(16, 42, 67))
            setPadding(dp(16), dp(5), dp(16), dp(5))
            background = GradientDrawable().apply { cornerRadius = dp(20).toFloat() }
        }
        levelScore = text("积分 --", 15f, Color.rgb(184, 199, 217))
        levelRow.addView(levelBadge)
        levelRow.addView(levelScore, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(12)
        })
        progressText = text("成长问答 · 正在准备题目", 18f, Color.rgb(255, 209, 102)).apply {
            gravity = Gravity.CENTER
        }
        questionText = text("请稍候…", 32f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            minHeight = dp(118)
            maxLines = 4
        }
        feedbackText = text("用遥控器方向键选择，按确认键作答", 18f, Color.rgb(184, 199, 217)).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
        }
        answerGrid = GridLayout(this).apply {
            columnCount = 2
            rowCount = 2
        }
        answerButtons = List(4) { index ->
            Button(this).apply {
                textSize = 21f * uiScale
                setTextColor(Color.rgb(16, 42, 67))
                isAllCaps = false
                gravity = Gravity.CENTER
                minHeight = dp(88)
                background = answerBackground()
                setOnClickListener { answer(index) }
                setOnFocusChangeListener { view, focused ->
                    view.animate().scaleX(if (focused) 1.025f else 1f).scaleY(if (focused) 1.025f else 1f).setDuration(100).start()
                }
                answerGrid.addView(this, GridLayout.LayoutParams().apply {
                    width = 0
                    height = ViewGroup.LayoutParams.WRAP_CONTENT
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(dp(10), dp(10), dp(10), dp(10))
                })
            }
        }
        // GrowQuiz: while the child rests, the parents see where to go to lift the rest early.
        restPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
            addView(text("家长打开手机管理后台，可提前解除休息：", 16f, Color.rgb(184, 199, 217)))
            val adminUrl = dev.plume.web.WebAdminServer.url()
            if (dev.plume.web.WebAdminServer.hasLanUrl()) {
                addView(ImageView(this@QuizActivity).apply {
                    try { setImageBitmap(Qr.bitmap(adminUrl, dp(140))) } catch (e: Exception) {}
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(10)
                })
            }
            addView(text(adminUrl, 18f, Color.rgb(255, 209, 102)).apply {
                setPadding(0, dp(10), 0, 0)
            })
        }
        content.addView(levelRow)
        content.addView(progressText)
        content.addView(questionText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.85f))
        content.addView(restPanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        content.addView(answerGrid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.35f))
        // GrowQuiz: the console QR sits in the bottom-right corner, in its own row so it can never
        // cover an answer button and never steals focus from the remote. The feedback line keeps the
        // rest of the row and stays centred in what is left.
        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bottomRow.addView(feedbackText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // A size in real pixels, not dp: the QR must stay scannable on a small 720p box, where the
        // page is scaled down as a whole.
        val qrPx = (minOf(dm.widthPixels, dm.heightPixels) * 0.155f).toInt().coerceIn(96, 260)
        val qrPad = dp(5)
        adminQr = ImageView(this).apply {
            visibility = View.GONE
            isFocusable = false
            isFocusableInTouchMode = false
            isClickable = false
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "手机扫码打开管理后台"
            setPadding(qrPad, qrPad, qrPad, qrPad)
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(10).toFloat()
            }
            if (dev.plume.web.WebAdminServer.hasLanUrl()) {
                try {
                    // One module is drawn on a whole number of pixels, so the code stays sharp:
                    // a resampled QR is the usual reason a phone camera refuses to read it.
                    setImageBitmap(Qr.bitmap(dev.plume.web.WebAdminServer.url(), qrPx - qrPad * 2))
                    qrShown = true
                } catch (e: Exception) {
                    dev.plume.DiagLog.event("quiz_qr_fail", e.message ?: e.javaClass.simpleName)
                }
            }
        }
        bottomRow.addView(adminQr, LinearLayout.LayoutParams(qrPx, qrPx).apply { marginStart = dp(14) })
        content.addView(bottomRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return root
    }

    private fun showNextQuestion() {
        if (restRemaining() > 0L) {
            showRestScreen()
            return
        }
        val quiz = bank ?: return
        changing = false
        explaining = false
        pendingRestMinutes = 0
        answerGrid.visibility = View.VISIBLE
        restPanel?.visibility = View.GONE
        if (qrShown) adminQr.visibility = View.VISIBLE
        val prefs = QuizPrefs(this)
        // The question drawn last time is used only when it still fits the settings a parent may have
        // changed in between; otherwise it is dropped and one is drawn now.
        val early = pending?.takeIf {
            it.id != current?.id && it.age == prefs.age &&
                (it.custom || prefs.categories.isEmpty() || it.category in prefs.categories)
        }
        pending = null
        val next = early ?: quiz.next(prefs.age, prefs.categories, current?.id)
        current = next
        val tag = if (prefs.verifyPending) "验证题 · " else ""
        progressText.text = "$tag${next.age} 岁 · ${next.category} · 答对后即可返回"
        questionText.text = next.prompt
        feedbackText.setTextColor(Color.rgb(184, 199, 217))
        answerButtons.forEachIndexed { index, button ->
            button.text = "${'A' + index}  ${next.options[index]}"
            button.isEnabled = true
            button.backgroundTintList = null
        }
        answerButtons.first().requestFocus()
        startThinkWindow()
        startReading()
        if (prefs.voice) {
            Voice.warmClip(
                SpeechText.forExplanation(next, Voice.isBilingual()),
                offlineWhenIdle = !voiceAppliesTo(next),
            )
        }
    }

    /**
     * The buttons stay focusable for the remote, but [answer] ignores presses until the configured
     * think time has passed. A countdown in the feedback line tells the child why.
     */
    private fun startThinkWindow() {
        thinkLoop?.let { ui.removeCallbacks(it) }
        val seconds = QuizPrefs(this).thinkSeconds
        thinkReadyAt = System.currentTimeMillis() + seconds * 1_000L
        if (seconds <= 0) {
            feedbackText.text = "请选择正确答案"
            return
        }
        val loop = object : Runnable {
            override fun run() {
                if (isFinishing || solved) return
                val left = thinkReadyAt - System.currentTimeMillis()
                if (left <= 0L) {
                    if (!changing) feedbackText.text = "请选择正确答案"
                    return
                }
                feedbackText.text = "请认真${if (voiceAppliesTo(current)) "听题" else "读题"}和思考，${(left + 999) / 1000} 秒后可以作答"
                ui.postDelayed(this, 500L)
            }
        }
        thinkLoop = loop
        loop.run()
    }

    /** Milliseconds of enforced rest still owed; 0 when none. Side effect: clears an expired deadline. */
    private fun restRemaining(): Long {
        val prefs = QuizPrefs(this)
        if (!prefs.restGuard && !prefs.restForced) return 0L // anti-guess rest off, no parent rest either
        val until = prefs.restUntil
        if (until <= 0L) return 0L
        val left = until - System.currentTimeMillis()
        if (left <= 0L) {
            prefs.restUntil = 0L
            prefs.restForced = false
            prefs.restAuto = false
            return 0L
        }
        return left
    }

    /** Full-screen rest: no question, no buttons, a countdown, and no way out except the parents' console. */
    private fun showRestScreen() {
        solved = false // a rest started during the correct-answer farewell still owns the screen
        changing = true
        explaining = false
        pendingRestMinutes = 0
        explainToken++
        stopReading()
        restLoop?.let { ui.removeCallbacks(it) }
        val prefs = QuizPrefs(this)
        restSessionForced = prefs.restForced
        // GrowQuiz: the schedule's rest reads differently from a parent's: the child was not told
        // to rest, the TV did it for their eyes. Same page, same way out.
        restSessionAuto = prefs.restForced && prefs.restAuto
        thinkLoop?.let { ui.removeCallbacks(it) }
        answerGrid.visibility = View.GONE
        restPanel?.visibility = View.VISIBLE
        adminQr.visibility = View.GONE // the rest panel already shows a bigger QR and the address
        progressText.text = "休息一下"
        if (prefs.voice && screenInteractive()) {
            Voice.speak(
                when {
                    restSessionAuto -> "看得有点久啦，让眼睛休息一下，时间到就可以继续"
                    restSessionForced -> "家长安排了休息，时间到就可以继续"
                    else -> "连续答错啦，休息一会再来答题"
                },
            )
        }
        val loop = object : Runnable {
            override fun run() {
                val left = restRemaining()
                if (left <= 0L) {
                    if (!isFinishing) {
                        if (restSessionForced) closeSession("rest_done") else showNextQuestion()
                    }
                    return
                }
                val totalSec = (left + 999) / 1000
                questionText.text = when {
                    restSessionAuto -> "看得有点久，休息 ${totalSec / 60} 分 ${totalSec % 60} 秒后继续"
                    restSessionForced -> "休息 ${totalSec / 60} 分 ${totalSec % 60} 秒后继续"
                    else -> "连续答错啦，休息 ${totalSec / 60} 分 ${totalSec % 60} 秒后再答题"
                }
                feedbackText.text = if (restSessionForced) "休息期间不能看电视，休息结束自动返回" else "休息期间不能作答，休息结束自动回到答题"
                feedbackText.setTextColor(Color.rgb(184, 199, 217))
                ui.postDelayed(this, 1_000L)
            }
        }
        restLoop = loop
        loop.run()
    }

    /** Reads the current question and its options aloud, then keeps repeating every 20 seconds. */
    private fun startReading() {
        // No stop() first: the engine would then have to restart its synthesis thread, which is what made
        // the second question wait after a wrong answer. The stem is sent with QUEUE_FLUSH and cuts the old
        // sentence by itself.
        ui.removeCallbacks(speakLoop)
        ttsRetries = 0
        lastSpeakStartedAt = 0L
        waitingForSpeechEnd = false
        repeatDeferredNoted = false
        if (!QuizPrefs(this).voice) return // the parents turned narration off in the web console
        if (!voiceAppliesTo(current)) return // the older questions are read from the screen, not the speaker
        speakLoop.run()
    }

    private fun stopReading() {
        ui.removeCallbacks(speakLoop)
        waitingForSpeechEnd = false
        lastSpeakStartedAt = 0L
        Voice.stop()
    }

    private fun speakQuestion() {
        val q = current ?: return
        if (!QuizLock.shouldNarrate(screenInteractive(), inForeground)) return
        if (!voiceAppliesTo(q)) return
        if (!Voice.isReady()) {
            if (Voice.isUnusable()) ttsMissing()
            return
        }
        // The stem goes out first, the options are queued behind it: the voice starts while the rest is
        // still being synthesised, so the question is heard at once. An option of one character, one
        // number or one letter is left out - spoken aloud it hands the answer over.
        val bilingual = Voice.isBilingual()
        Voice.speakParts(SpeechText.forStem(q.prompt, bilingual), SpeechText.forOptions(q.options, bilingual))
        prefetchNext(q)
    }

    /**
     * Draws the next question now and synthesises its voice while this one is still on screen.
     *
     * The model here needs seconds per sentence: without this the second question would be silent for
     * as long as the first one, every time. Drawing it early costs one question that may never be
     * shown (the quiz can end first), which the bank treats as asked — the price of a voice that
     * starts at once. Only the bundled voice needs it; a system engine speaks immediately.
     */
    private fun prefetchNext(current: Question) {
        if (pending != null) return
        val bank = bank ?: return
        if (!QuizPrefs(this).voice) return
        val prefs = QuizPrefs(this)
        val next = runCatching { bank.next(prefs.age, prefs.categories, current.id) }.getOrNull() ?: return
        pending = next
        if (!voiceAppliesTo(next)) return
        val bilingual = Voice.isBilingual()
        Voice.warmParts(SpeechText.forStem(next.prompt, bilingual), SpeechText.forOptions(next.options, bilingual))
    }

    /**
     * Narration is for the children who cannot read yet. From 11 up a question is read from the screen:
     * hearing it spoken makes the work easier than the age group is meant to be.
     */
    private fun voiceAppliesTo(question: Question?): Boolean = question != null && question.age <= VOICE_MAX_AGE

    private fun answer(index: Int) {
        val question = current ?: return
        if (changing || solved) return
        val now = System.currentTimeMillis()
        if (now < thinkReadyAt) {
            // The think window is still closed: no penalty, just a nudge to slow down.
            feedbackText.text = "再想一想，${(thinkReadyAt - now + 999) / 1000} 秒后可以作答"
            feedbackText.setTextColor(Color.rgb(255, 209, 102))
            return
        }
        changing = true
        stopReading() // the child answered; the next question (or the exit) restarts narration as needed
        thinkLoop?.let { ui.removeCallbacks(it) }
        answerButtons.forEach { it.isEnabled = false }
        val prefs = QuizPrefs(this)
        val snap = QuizRules.isSnapAnswer(now, thinkReadyAt)
        val correct = QuizRules.isCorrect(question, index)
        // Every graded answer goes into the growth ledger: score, totals, and the per-question wrong memory.
        val recorded = ledger?.record(question, correct, snap, nowMs = now)
        if (recorded != null) refreshLevel(recorded.score)
        if (correct) {
            bank?.registerCorrect(question.id) // mastered questions retire themselves after enough correct answers
            val stageUp = recorded != null && recorded.tierAfter > recorded.tierBefore
            if (stageUp) celebrateLevelUp(recorded)
            if (!prefs.verifyPending && QuizRules.needsVerification(prefs.snapWrongs, snap)) {
                // Two snap wrongs then a snap correct smells like a lucky guess: prove it with one more question.
                prefs.verifyPending = true
                answerButtons[index].backgroundTintList = ColorStateList.valueOf(Color.rgb(46, 158, 107))
                feedbackText.text = "答得真快！再来一道题验证一下"
                feedbackText.setTextColor(Color.rgb(255, 209, 102))
                ui.postDelayed({ if (!isFinishing) { changing = false; showNextQuestion() } }, 1_300L)
                return
            }
            solved = true
            answerButtons[index].backgroundTintList = ColorStateList.valueOf(Color.rgb(46, 158, 107))
            feedbackText.text = "回答正确！${question.explanation}"
            feedbackText.setTextColor(Color.rgb(160, 235, 190))
            // A stage-up celebration needs the screen: hold it a little longer than the usual farewell.
            ui.postDelayed({ finishAfterCorrect() }, if (stageUp) 3_200L else 1_300L)
        } else {
            if (prefs.verifyPending) {
                // Failed the verification: the snap correct answer was a guess after all. Count it as 3 in a row.
                prefs.verifyPending = false
                prefs.wrongStreak = QuizRules.REST_STREAK_START
                prefs.snapWrongs = 0
            } else {
                prefs.wrongStreak = prefs.wrongStreak + 1
                prefs.snapWrongs = if (snap) prefs.snapWrongs + 1 else 0
            }
            answerButtons[index].backgroundTintList = ColorStateList.valueOf(Color.rgb(217, 83, 79))
            if (question.answerIndex in answerButtons.indices) {
                answerButtons[question.answerIndex].backgroundTintList = ColorStateList.valueOf(Color.rgb(46, 158, 107))
            }
            val restMinutes = if (prefs.restGuard) QuizRules.restMinutes(prefs.wrongStreak) else 0
            pendingRestMinutes = restMinutes
            if (restMinutes > 0) {
                prefs.restUntil = now + restMinutes * 60_000L
            }
            feedbackText.text = QuizRules.wrongFeedback(question, prefs.wrongStreak, restMinutes)
            feedbackText.setTextColor(Color.rgb(255, 180, 170))
            explaining = true
            startWrongExplanation()
        }
    }

    /**
     * Speaks the wrong-answer explanation and refreshes to the next question (or enforced rest)
     * only after playback completes. Falls back to readable screen time when voice is disabled,
     * unavailable, or wedged.
     */
    private fun startWrongExplanation() {
        val question = current ?: run {
            advanceAfterWrong()
            return
        }
        val token = ++explainToken
        explainRetries = 0
        trySpeakExplanation(question, token)
    }

    private fun trySpeakExplanation(question: Question, token: Int) {
        if (isFinishing || isDestroyed || solved || !explaining || token != explainToken) return
        if (!QuizLock.shouldNarrate(screenInteractive(), inForeground)) return
        val prefs = QuizPrefs(this)
        if (!prefs.voice) {
            scheduleAdvanceAfterWrong(token, QuizRules.silentExplanationDelayMs(question.explanation))
            return
        }
        if (Voice.isUnusable()) {
            ttsMissing()
            scheduleAdvanceAfterWrong(token, QuizRules.silentExplanationDelayMs(question.explanation))
            return
        }
        if (!Voice.isReady()) {
            if (explainRetries++ < EXPLAIN_TTS_RETRY_LIMIT) {
                ui.postDelayed({ trySpeakExplanation(question, token) }, TTS_RETRY_MS)
            } else {
                scheduleAdvanceAfterWrong(token, QuizRules.silentExplanationDelayMs(question.explanation))
            }
            return
        }
        val speech = SpeechText.forExplanation(question, Voice.isBilingual())
        val startedAt = SystemClock.elapsedRealtime()
        ui.postDelayed({
            if (explaining && token == explainToken && !isFinishing && !isDestroyed && !solved) {
                dev.plume.DiagLog.event("tts_explain_timeout")
                advanceAfterWrong()
            }
        }, EXPLAIN_MAX_WAIT_MS)
        val started = Voice.speak(speech, flush = true) {
            ui.post {
                if (explaining && token == explainToken && !isFinishing && !isDestroyed && !solved) {
                    val elapsed = SystemClock.elapsedRealtime() - startedAt
                    scheduleAdvanceAfterWrong(token, QuizRules.delayAfterExplanationSpeech(elapsed, question.explanation))
                }
            }
        }
        if (started) {
            if (pendingRestMinutes == 0 && voiceAppliesTo(question)) prefetchNext(question)
        } else {
            scheduleAdvanceAfterWrong(token, QuizRules.silentExplanationDelayMs(question.explanation))
        }
    }

    private fun scheduleAdvanceAfterWrong(token: Int, delayMs: Long) {
        ui.postDelayed({
            if (explaining && token == explainToken && !isFinishing && !isDestroyed && !solved) {
                advanceAfterWrong()
            }
        }, delayMs)
    }

    private fun advanceAfterWrong() {
        if (!explaining) return
        explaining = false
        explainToken++
        val owedRest = pendingRestMinutes
        pendingRestMinutes = 0
        if (owedRest > 0) {
            val prefs = QuizPrefs(this)
            if (prefs.restUntil > 0L && !prefs.restForced) {
                prefs.restUntil = System.currentTimeMillis() + owedRest * 60_000L
            }
        }
        if (!isFinishing && !isDestroyed && !solved) {
            showNextQuestion()
        }
    }

    /** Ends a parent-cancelled quiz or a parent-timed rest and uncovers the original player. */
    private fun closeSession(event: String) {
        solved = true // a deliberate parent action is not an abandoned question
        explaining = false
        pendingRestMinutes = 0
        explainToken++
        justFinished = true // returning to the desktop must not raise the startup admin prompt
        stopReading()
        QuizMediaControl.releaseAndResume(this)
        dev.plume.DiagLog.event(event)
        QuizPrefs(this).apply {
            quizActive = false
            restUntil = 0L
            restForced = false
            restAuto = false
        }
        QuizGuardService.sync(this) // a manually started session may have enabled=false: stop its guard now
        if (lockActive) {
            stopLockTask()
            lockActive = false
        }
        finish()
    }

    private fun finishAfterCorrect() {
        // A parent rest may have arrived during the farewell delay; the newer command wins.
        if (restRemaining() > 0L) {
            showRestScreen()
            return
        }
        justFinished = true // MainActivity skips the admin prompt right after a quiz
        stopReading()
        QuizMediaControl.releaseAndResume(this) // hand the sound back and auto-resume the video once uncovered
        dev.plume.DiagLog.event("quiz_done") // the happy end; anything else is quiz_abandoned below
        QuizPrefs(this).apply {
            wrongStreak = 0 // a finished session proves real work: every anti-guess counter resets
            snapWrongs = 0
            verifyPending = false
            quizActive = false // the session ends here; nothing must come back after a power-on
        }
        QuizGuardService.sync(this)
        if (lockActive) {
            stopLockTask()
            lockActive = false
        }
        finish()
    }

    /** Puts the current rank, stage and points on the badge; the badge color follows the rank. */
    private fun refreshLevel(score: Int = ledger?.score() ?: 0) {
        val tier = QuizRules.tierIndex(score)
        val rank = tier / QuizRules.STAGES_PER_RANK
        (levelBadge.background as? GradientDrawable)?.setColor(QuizRules.RANK_COLORS[rank])
        levelBadge.text = "${QuizRules.RANK_ICONS[rank]} ${QuizRules.tierName(tier)}"
        levelScore.text = if (tier >= QuizRules.TIER_COUNT - 1) {
            "积分 $score · 已是最高等级"
        } else {
            val next = tier + 1
            "积分 $score · 距${QuizRules.tierName(next)}还差 ${QuizRules.tierFloor(next) - score} 分"
        }
    }

    /**
     * A stage-up earns a full-screen party: the rank icon bounces in, stars burst outward, the new
     * stage name shines in the rank color, and the voice engine congratulates the child.
     */
    private fun celebrateLevelUp(result: QuizLedger.Result) {
        val tier = result.tierAfter
        val rank = tier / QuizRules.STAGES_PER_RANK
        val color = QuizRules.RANK_COLORS[rank]
        val overlay = FrameLayout(this).apply { setBackgroundColor(0xCC0A1526.toInt()) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val icon = TextView(this).apply {
            text = QuizRules.RANK_ICONS[rank]
            textSize = 64f * uiScale
            gravity = Gravity.CENTER
        }
        val title = TextView(this).apply {
            text = "升级啦！"
            textSize = 40f * uiScale
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        val stage = TextView(this).apply {
            text = QuizRules.tierName(tier)
            textSize = 34f * uiScale
            setTextColor(color)
            gravity = Gravity.CENTER
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        box.addView(icon)
        box.addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        box.addView(stage)
        box.addView(
            text("积分 +${result.delta} · 继续加油！", 18f, Color.rgb(184, 199, 217)),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) },
        )
        overlay.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // The star burst: ten sparks fly outward from the center on fixed angles, so it looks the
        // same every time and stays jitter-free on slow TV hardware.
        for (i in 0 until 10) {
            val star = TextView(this).apply {
                text = "✦"
                textSize = (if (i % 2 == 0) 26f else 20f) * uiScale
                setTextColor(if (i % 2 == 0) color else Color.rgb(255, 209, 102))
            }
            overlay.addView(star, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            val angle = Math.toRadians((i * 36).toDouble())
            val distance = dp(150) - (i % 3) * dp(25)
            star.animate()
                .translationX((Math.cos(angle) * distance).toFloat())
                .translationY((Math.sin(angle) * distance).toFloat())
                .alpha(0f)
                .setDuration(1_400L)
                .setStartDelay(250L)
                .start()
        }
        icon.scaleX = 0.2f
        icon.scaleY = 0.2f
        icon.animate().scaleX(1f).scaleY(1f).setDuration(600L).start()
        rootLayout.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        ui.postDelayed({
            (overlay.parent as? ViewGroup)?.removeView(overlay)
        }, 2_600L)
        if (QuizPrefs(this).voice) Voice.speak("恭喜你，升级到${QuizRules.tierName(tier)}，继续加油！")
    }

    // GrowQuiz: one "back blocked" event per session. Its presence in a report proves the interception
    // works on that firmware; quiz_open without quiz_done and without this line is the escape signature.
    private var backNoted = false

    /** Back means "let me out". The answer is always the same sentence; the page stays. */
    private fun blockBack() {
        if (!explaining) {
            val prefs = QuizPrefs(this)
            feedbackText.text = when {
                restRemaining() <= 0L -> "答对一题后才能退出"
                prefs.restForced -> "休息结束后自动继续" // a parent's or the schedule's rest: it ends by itself
                else -> "休息结束后，答对一题才能退出"
            }
        }
        if (!backNoted) {
            backNoted = true
            dev.plume.DiagLog.event("quiz_back_blocked")
        }
    }

    // TV remotes still dispatch the back key; pre-13 Android comes through here (newer ones use the
    // callback registered in onCreate). Gesture-back migration would require AndroidX.
    @android.annotation.SuppressLint("GestureBackNavigation")
    override fun onBackPressed() {
        blockBack()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        leftByUser = true
        // Best-effort recovery for ordinary installations; Device Owner uses real lock-task enforcement.
        if (!solved && !lockActive) {
            ui.postDelayed({
                if (!solved && !isFinishing && !inForeground) {
                    comeBack()
                }
            }, 250L)
        }
    }

    private fun immersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                )
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            immersive()
            focusLossNoted = false
        } else if (!solved && !focusLossNoted) {
            // Recorded, not acted on: a system dialog and a pulled-down shade look the same here, and
            // taking the screen back from a dialog the system owns would only fight it. An actual
            // escape pauses this page, and that path does bring it back.
            focusLossNoted = true
            val now = SystemClock.elapsedRealtime()
            dev.plume.DiagLog.event(
                "quiz_focus_lost",
                "",
                mapOf(
                    "sinceOpenMs" to (if (openedAt > 0L) (now - openedAt).toString() else "-1"),
                    "sinceResumeMs" to (if (lastResumeAt > 0L) (now - lastResumeAt).toString() else "-1"),
                    "covered" to (coveredPkg ?: dev.plume.QuizReturn.peekLastPkg(this)),
                    "inFg" to inForeground.toString(),
                ),
            )
        }
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        if (isForeground) isForeground = false
        stopReading()
        QuizMediaControl.abandonOnly(this)
        // GrowQuiz: a page that dies with a question unanswered — a system kill, a power cut, an
        // update install — leaves quizActive set, so the page comes back; the report says which.
        // A crash has its own event, and a screen rotation is rare on a TV and counts as neither.
        if (!solved && !justFinished) {
            val now = SystemClock.elapsedRealtime()
            // Whether a rest was still owed: the page's own watchdog died with it, and a rest with no
            // page is the "the child got out of the rest" report (the reclaim outside the page is RestGuard).
            val restOwed = QuizPrefs(this).restUntil > System.currentTimeMillis()
            dev.plume.DiagLog.event(
                "quiz_abandoned",
                "",
                mapOf(
                    "finishing" to isFinishing.toString(),
                    "rest" to restOwed.toString(),
                    // Seconds since the question appeared: a page that dies two seconds in never got used,
                    // which reads differently from one the child left after a minute.
                    "age" to ((now - openedAt).coerceAtLeast(0L) / 1000).toString(),
                    // The parent pressed Home/Recents or opened another app: a deliberate way out.
                    "leave" to leftByUser.toString(),
                    // Seconds since it was last paused, or -1 when it never left the front: a page the
                    // system took while it was still on screen reads differently from one swiped out of
                    // Recents a minute after it went to the background.
                    "bg" to if (lastPauseAt == 0L) "-1"
                    else ((now - lastPauseAt).coerceAtLeast(0L) / 1000).toString(),
                ),
            )
        }
        // The engine itself stays up: it belongs to the app, and shutting it down here would make the next
        // quiz pay the model load again.
        super.onDestroy()
    }

    private fun text(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value
        textSize = size * uiScale
        setTextColor(color)
    }

    private fun answerBackground() = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), rounded(Color.rgb(255, 248, 231), Color.rgb(255, 209, 102), 4))
        addState(intArrayOf(), rounded(Color.WHITE, Color.rgb(184, 199, 217), 2))
    }

    private fun rounded(fill: Int, stroke: Int, width: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(18).toFloat()
        setStroke(dp(width), stroke)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density * uiScale).toInt()

    companion object {
        private const val READ_REPEAT_MS = 20_000L // after the first reading, repeat question + options every 20 s
        private const val TTS_RETRY_MS = 250L // the engine is still loading: ask again this soon
        private const val TTS_RETRY_LIMIT = 80 // 20 s of short retries (cold neural model load takes 7-13 s on low-end TVs)
        private const val EXPLAIN_TTS_RETRY_LIMIT = 12 // up to 3 s waiting for a cold offline engine before silent fallback
        private const val EXPLAIN_MAX_WAIT_MS = 25_000L // hard ceiling if a third-party TTS service never calls onDone
        /** Above this age a question is not read aloud: the child reads it from the screen. */
        private const val VOICE_MAX_AGE = 10
        private const val GUARD_POLL_MS = 1_000L // while a quiz or rest is up, check the foreground every second

        /** A comeback that lands within this window counts as ours; anything slower was the child coming back. */
        private const val SNAP_OK_MS = 4_000L
        private const val REUSE_LOG_GAP_MS = 1_000L
        private const val PAUSE_LOG_GAP_MS = 5_000L

        /** Set when a quiz is completed; MainActivity reads (and clears) it to skip the admin prompt then. */
        @Volatile var justFinished = false

        /** True while QuizActivity is resumed on screen; prevents routine alarms from bouncing singleTask. */
        @Volatile var isForeground = false

        /** Mirrors instance [solved] so [QuizMediaControl] never reclaims audio focus during the farewell delay. */
        @Volatile var sessionSolved = false

        /** Monotonic timestamp of our own internal startActivity(QuizActivity), to skip self-triggered onPause comeBack. */
        @Volatile private var expectedIntentAt = 0L

        fun markExpectedIntent() {
            expectedIntentAt = SystemClock.elapsedRealtime()
        }
    }
}
