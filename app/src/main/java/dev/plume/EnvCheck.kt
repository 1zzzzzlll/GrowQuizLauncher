package dev.plume

/**
 * The environment checks behind the "环境检测" button, on the TV's top bar and in the parents'
 * console. One list serves both: the TV shows it as a pop-up whose failed rows open the matching
 * system page, the console shows it with adb commands a computer can run instead.
 *
 * Kept off Android so the rules can be tested: the caller reads the device and passes plain values.
 * A check the platform cannot grant (exact alarms before Android 12, the notification permission
 * before 13, full-screen intents before 14) is left out, so the list never shows an item that
 * cannot be fixed — the same rule [dev.plume.quiz.QuizLock.missing] follows.
 *
 * The fix text follows the device [form] (see [DeviceForm]). A TV often ships no settings page at
 * all (a Huawei vision screen had none), so there the adb command is the fix and the settings path
 * the fallback. A phone or tablet has every page, so it gets the ordinary settings path, and only
 * what no page can grant keeps its command.
 */
object EnvCheck {

    /** The applicationId, pinned here so the adb text the console shows is covered by tests. */
    const val PKG = "dev.plume.growquiz"

    enum class Key { OVERLAY, EXACT_ALARM, BATTERY, NOTIFICATION, FULL_SCREEN, HOME_SERVICE, SNAP_BACK, TTS }

    enum class State { PASS, WARN, FAIL }

    /**
     * One row of the list. [detail] is the short status word next to the name; [fix] tells the
     * parent what to do and is empty when the check passes; [adb] holds the commands a computer
     * can run instead, empty when this device's form is better served by its settings pages.
     */
    data class Item(
        val key: Key,
        val name: String,
        val state: State,
        val detail: String,
        val fix: String,
        val adb: List<String> = emptyList(),
    )

    val ADB_OVERLAY = listOf("adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow")
    val ADB_EXACT_ALARM = listOf("adb shell appops set $PKG SCHEDULE_EXACT_ALARM allow")
    val ADB_BATTERY = listOf("adb shell dumpsys deviceidle whitelist +$PKG")
    val ADB_BG_ALIVE = listOf(
        "adb shell dumpsys deviceidle whitelist +$PKG",
        "adb shell appops set $PKG RUN_IN_BACKGROUND allow",
        "adb shell appops set $PKG RUN_ANY_IN_BACKGROUND allow",
    )
    const val ADB_STANDBY_ACTIVE = "adb shell am set-standby-bucket $PKG active"
    val ADB_NOTIFICATION = listOf("adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS")
    val ADB_FULL_SCREEN = listOf("adb shell appops set $PKG USE_FULL_SCREEN_INTENT allow")
    val ADB_HOME_SERVICE = listOf(
        "adb shell settings put secure enabled_accessibility_services $PKG/dev.plume.HomeOverride",
        "adb shell settings put secure accessibility_enabled 1",
    )
    val ADB_LOGCAT = listOf(
        "adb logcat -d -t 500 > growquiz-logcat.txt",
        "adb shell dumpsys dropbox --print data_app_crash > growquiz-crash.txt",
    )

    /** Brand-specific system-settings instructions for keeping the process alive in background. */
    fun vendorBgGuide(vendor: String, tv: Boolean): String = when (vendor) {
        Vendor.SKYWORTH -> if (tv) {
            "创维/酷开：在「应用管理/酷开系统优化/后台清理白名单」里允许「宝贝成长桌面」自启动并关闭后台清理；如无入口，请执行下方 adb 保活命令并开启主屏幕键服务。"
        } else {
            "创维：在「设置 → 应用 → 宝贝成长桌面 → 电池」选无限制并允许自启动。"
        }
        Vendor.XIAOMI -> if (tv) {
            "小米/红米电视：在「安全中心/应用管理」里给本应用开启自启动、关闭省电清理，并建议开启主屏幕键服务。"
        } else {
            "小米/红米：在「设置 → 应用设置 → 应用管理 → 宝贝成长桌面」开启自启动，并在「省电策略」里选「无限制」。"
        }
        Vendor.HUAWEI -> if (tv) {
            "华为智慧屏：在「应用管理 → 权限/启动管理」里改为手动管理，打开允许自启动、关联启动与后台活动。"
        } else {
            "华为/荣耀：在「设置 → 应用和服务 → 应用启动管理」关闭本应用的自动管理，打开允许自启动、关联启动、后台活动。"
        }
        Vendor.TCL, Vendor.FFALCON -> if (tv) {
            "TCL/雷鸟：在「卫士/内存清理」里把本应用加入白名单并允许自启动；同时务必开启「悬浮窗权限」和「主屏幕键服务」。"
        } else {
            "TCL：在「设置 → 应用 → 宝贝成长桌面 → 电池」选不限制并允许后台运行。"
        }
        Vendor.HISENSE -> if (tv) {
            "海信/VIDAA：在「聚好用/应用管理/清理加速白名单」里锁定本应用并允许自启动。"
        } else {
            "海信：在「设置 → 应用 → 宝贝成长桌面 → 电池」选不限制。"
        }
        Vendor.KONKA -> if (tv) {
            "康佳：在「应用管理/系统管家 → 自启动与后台保护」里放行本应用。"
        } else {
            "康佳：在「设置 → 应用 → 宝贝成长桌面 → 电池」选不限制。"
        }
        else -> if (tv) {
            "若系统会杀后台：请在电视自带的「应用管理/管家/省电/内存清理白名单」里允许本应用自启动和后台运行。"
        } else {
            "请在「设置 → 应用 → 宝贝成长桌面 → 电池/耗电保护」里设为不限制并允许自启动、后台活动。"
        }
    }

    /** Short brand-specific steps to enable ADB debugging on a TV. */
    fun vendorAdbGuide(vendor: String): String = when (vendor) {
        Vendor.SKYWORTH -> "创维/酷开开启 ADB：设置 → 本机信息，遥控器按「上上下下左右左右」进工厂菜单（部分机型密码 123456）→ 高级设置 → 开启 ADB。"
        Vendor.XIAOMI -> "小米/红米开启 ADB：设置 → 账号与安全 → 打开「ADB 调试」（新系统在「我的设备」连点版本号 7 次后进开发者选项）。"
        Vendor.HUAWEI -> "华为智慧屏开启 ADB：设置 → 关于本机，连点版本号 7 次 → 系统和更新 → 开发者选项 → 打开 USB 调试和 ADB 调试并重启。"
        Vendor.TCL, Vendor.FFALCON -> "TCL/雷鸟开启 ADB：设置 → 系统 → 本机信息，遥控器按「上、下、左、右」弹出 ADB 开关。"
        Vendor.HISENSE -> "海信/VIDAA 开启 ADB：设置 → 关于本机连点版本号 7 次，或「我的应用 → VIDAA 助手 → 设置 → 电视调试授权」。"
        Vendor.KONKA -> "康佳开启 ADB：按菜单键输入 2008 进工厂菜单开启 ADB，或连点版本号 7 次进开发者选项。"
        else -> "通用开启 ADB：设置 → 关于本机 → 连点版本号 7 次 → 开发者选项 → 打开 USB/ADB/网络调试。"
    }

    /**
     * The checks in the order both screens show them.
     *
     * [form] is a [DeviceForm] value; "unknown" reads as TV, because firmware that declares nothing
     * is a TV that hid it, and a TV's fix must not depend on a settings page that may not exist.
     * [tts] is Voice.describe() ("embedded" / "available" / "initializing" / "no-engine" /
     * "no-language"); [pack] is the built-in voice download ("", "ready", "failed", "unpacking",
     * "downloading:42"); [ttsWanted] is the read-aloud switch — with it off the voice is nobody's
     * problem and the row stays out. [snapOkCount] is the launcher's count of real take-backs, the
     * evidence that snap-back works rather than merely being switched on.
     */
    fun items(
        sdk: Int,
        form: String,
        overlay: Boolean,
        exactAlarm: Boolean,
        batteryFree: Boolean,
        notifications: Boolean,
        fullScreen: Boolean,
        a11yEnabled: Boolean,
        a11yBound: Boolean,
        snapBack: Boolean,
        snapOkCount: Int,
        tts: String,
        ttsWanted: Boolean,
        pack: String = "",
        popupBlocked: Boolean = false,
        vendor: String = Vendor.OTHER,
        bgRestricted: Boolean = false,
        frequentBgKills: Boolean = false,
        offlineVoiceReady: Boolean = true,
        age: Int = 7,
    ): List<Item> {
        val tv = form != DeviceForm.PHONE && form != DeviceForm.TABLET
        // TV: the adb commands are the fix, so every row carries them; phone: the settings page is.
        fun grant(key: Key, name: String, ok: Boolean, okDetail: String, badDetail: String, reason: String, path: String, adb: List<String>) =
            Item(
                key, name,
                if (ok) State.PASS else State.FAIL,
                if (ok) okDetail else badDetail,
                if (ok) "" else reason + " " + if (tv) {
                    "用电脑连电视执行下方命令即可（也可试试点本行打开电视的设置页，部分电视没有该页面）。"
                } else {
                    "在「$path」里允许本应用；点本行可直接打开。"
                },
                if (ok || !tv) emptyList() else adb,
            )
        val out = ArrayList<Item>(8)
        out += grant(
            Key.OVERLAY, "悬浮窗权限", overlay, "已允许", "未允许",
            if (popupBlocked) "已检测到定时弹题被系统拦截！使用云视听小电视等视频软件时，没有它到点弹不出答题页，切走后也回不来。"
            else "没有它，使用云视听小电视等视频软件时到点可能弹不出答题页，切走后也回不来。",
            "设置 → 应用 → 特殊应用权限 → 显示在其他应用上层", ADB_OVERLAY,
        )
        if (sdk >= 31) out += grant(
            Key.EXACT_ALARM, "闹钟和提醒", exactAlarm, "已允许", "未允许",
            "没有它，答题时间可能被系统推迟几分钟。",
            "设置 → 应用 → 特殊权限 → 闹钟和提醒", ADB_EXACT_ALARM,
        )
        val bgOk = batteryFree && !bgRestricted && !frequentBgKills
        val bgDetail = when {
            bgOk -> "正常保活"
            frequentBgKills -> "频繁被后台强杀"
            bgRestricted -> "后台受限制"
            else -> "受限制"
        }
        val bgReason = when {
            frequentBgKills -> "已检测到应用在后台反复被系统强杀！系统杀掉进程后，只有桌面在前台才能进管理后台和答题。"
            bgRestricted -> "系统限制了本应用后台运行！后台被限制后，只有桌面在前台才能进管理后台和答题。"
            else -> "系统会在后台冻结或清理本应用，导致进不了管理后台、到点不弹题。"
        }
        val bgAdb = if (bgOk || !tv) emptyList() else buildList {
            addAll(ADB_BG_ALIVE)
            if (sdk >= 28) add(ADB_STANDBY_ACTIVE)
        }
        out += Item(
            Key.BATTERY, "电池与后台保活",
            if (bgOk) State.PASS else State.FAIL,
            bgDetail,
            if (bgOk) "" else "$bgReason ${vendorBgGuide(vendor, tv)}" + if (tv) {
                " 也可连接电脑执行下方保活命令。"
            } else {
                " 点本行可直接打开电池设置。"
            },
            bgAdb,
        )
        if (sdk >= 33) out += grant(
            Key.NOTIFICATION, "通知权限", notifications, "已允许", "未允许",
            "弹题的全屏提醒靠通知兜底。",
            "设置 → 应用 → 宝贝成长桌面 → 通知", ADB_NOTIFICATION,
        )
        if (sdk >= 34) out += grant(
            Key.FULL_SCREEN, "全屏提醒", fullScreen, "已允许", "未允许",
            "到点直接弹出答题页靠它。",
            "设置 → 应用 → 宝贝成长桌面 → 全屏提醒", ADB_FULL_SCREEN,
        )
        out += when {
            a11yEnabled && a11yBound -> Item(Key.HOME_SERVICE, "主屏幕键服务", State.PASS, "正常工作", "")
            a11yEnabled -> Item(
                Key.HOME_SERVICE, "主屏幕键服务", State.WARN, "已开启但未生效",
                "服务已开启但系统没有绑定。在设备上打开一次「宝贝成长桌面」即可恢复；若反复出现请联系开发者。",
            )
            else -> {
                val fix = "不开启时，遥控器的一键影视键、厂商桌面抢屏都无法拦截。" + if (tv) {
                    "用电脑连电视执行下方两条命令即可（也可试试点本行打开电视的无障碍设置）。TCL/雷鸟设备代开后如未生效，在电视上打开一次本应用即可绑定。"
                } else {
                    "在「设置 → 无障碍」里开启「宝贝成长桌面（主屏幕键）」服务；点本行可直接打开。"
                }
                Item(Key.HOME_SERVICE, "主屏幕键服务", State.FAIL, "未开启", fix, if (tv) ADB_HOME_SERVICE else emptyList())
            }
        }
        out += when {
            !snapBack -> Item(
                Key.SNAP_BACK, "切走弹回", State.FAIL, "已关闭",
                "在管理控制台（手机浏览器打开电视地址）「设置 → 功能开关」里打开「切走后自动弹回」。",
            )
            !overlay -> Item(
                Key.SNAP_BACK, "切走弹回", State.FAIL, "缺少悬浮窗权限",
                "先补上面的「悬浮窗权限」，弹回才能生效。",
            )
            snapOkCount == 0 -> Item(
                Key.SNAP_BACK, "切走弹回", State.WARN, "已开启，还没拦截过",
                "下次答题时切到别的应用试一次，弹回成功后这里会记下次数。",
            )
            else -> Item(Key.SNAP_BACK, "切走弹回", State.PASS, "正常工作，已拦截 $snapOkCount 次", "")
        }
        // No settings page installs an engine on any form, so this row keeps its command everywhere.
        // The pack is different: it is downloaded and enabled from inside the app, which is the only
        // route that works on a TV with no settings page and no install permission (see docs/VOICE.md).
        if (ttsWanted) out += when (tts) {
            "cloud" -> if (!offlineVoiceReady) {
                Item(
                    Key.TTS, "语音朗读引擎", State.WARN,
                    "云端语音（缺离线兜底）" + if (age > 10) "（${age}岁不自动朗读）" else "",
                    "当前仅靠网络朗读，网络波动时可能读不完或无声。点本行下载约 28 MB 内置离线语音，断网自动衔接。",
                )
            } else {
                Item(
                    Key.TTS, "语音朗读引擎", State.PASS,
                    "云端语音" + if (age > 10) "（${age}岁不自动朗读）" else "",
                    "",
                )
            }
            "available" -> Item(
                Key.TTS, "语音朗读引擎", State.PASS,
                "电视自带引擎" + if (age > 10) "（${age}岁不自动朗读）" else "",
                "",
            )
            "embedded" -> Item(
                Key.TTS, "语音朗读引擎", State.PASS,
                "内置语音" + if (age > 10) "（${age}岁不自动朗读）" else "",
                "",
            )
            "initializing" -> Item(
                Key.TTS, "语音朗读引擎", State.WARN, "加载中",
                "语音正在加载，稍等片刻再进来看一眼。",
            )
            else -> when {
                pack == "ready" -> Item(
                    Key.TTS, "语音朗读引擎", State.WARN, "内置语音未启用",
                    "内置语音已下载但没有启用。点本行启用，读题立刻用它。",
                )
                pack.startsWith("downloading:") -> Item(
                    Key.TTS, "语音朗读引擎", State.WARN, "正在下载 ${pack.removePrefix("downloading:")}%",
                    "内置语音正在下载，下完自动启用，不用留在这个页面。",
                )
                pack == "unpacking" -> Item(
                    Key.TTS, "语音朗读引擎", State.WARN, "正在安装",
                    "内置语音正在解压，马上就好。",
                )
                pack == "failed" -> Item(
                    Key.TTS, "语音朗读引擎", State.FAIL, "下载失败",
                    "上次下载没有完成。点本行重新下载内置语音（约 28 MB）；网络不好时会接着上次的进度继续。",
                )
                else -> Item(
                    Key.TTS, "语音朗读引擎", State.FAIL, if (tts == "no-language") "缺中文语音" else "未安装",
                    "读题需要中文语音。点本行下载内置语音（约 28 MB），不用安装任何软件，下完自动启用；" +
                        "也可以继续用电脑 adb 装一个语音引擎 APP。",
                )
            }
        }
        return out
    }

    /** How many rows are not PASS: the headline number both screens show. */
    fun openCount(items: List<Item>): Int = items.count { it.state != State.PASS }
}
