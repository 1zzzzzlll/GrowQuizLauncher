# Changelog

Plume shows the section for its own version in **Plume settings → Updates** after an update.
After an update, a card on the home screen shows the first 6 entries. Put the 6 most interesting changes first. Put small fixes last, as plain lines.
The build stops if `versionName` has no section here.

Write every entry in ASD-STE100 Simplified Technical English:

- Write one idea in each sentence. Use 20 words or fewer in each sentence.
- Use the active voice and the present tense.
- Write instructions as commands: "Select **Updates**", not "**Updates** can be selected".
- Use one word for one thing. Use the names that Plume shows on the screen.
- Start each entry with "- ". Plume shows each entry as one item. It removes `**` marks.

Put changes that are not released under `## Unreleased`. Rename that heading to the version number when you release.

## 1.24.0

- **修复云端朗读读完题干后停住或被截断的问题。** 选项段现已补齐离线回退；重读定时器会等待当前朗读结束后再重新倒计时 20 秒，不再强行切断长题；云端 MP3 改为写入完整时长头并按文本长度兜底等待，避免部分电视提前停播。
- **修复离线语音包加载期间回退无声的问题。** 云端语音切换离线时，若内置语音包正在冷启动加载，会排队等待加载完成后自动播报，不再直接跳过。
- **修复部分电视在云视听小电视等软件上反复回弹、无法正常答题的问题。** 内部拉起与回弹统一标记并按稳定驻留 2 秒后才重置退避计数，全屏通知兜底延迟 400 毫秒避免 Android 9 双重投递；桌面长按整理空列表时的空指针闪退一并修复。
- **环境检测升级后台保活与品牌设置指引。** 新增「电池与后台保活」检测（含后台受限、频繁强杀识别），按创维/小米/华为/TCL/海信/康佳显示对应系统设置路径与 ADB 开启步骤；手机管理后台支持一键复制全部修复命令，并修正精确闹钟的 ADB 授权命令。
- **环境检测新增一键提交与导出诊断日志。** 电视端与手机管理后台均显示 8 位设备码，可附带问题标签一键上传最近诊断日志，或离线导出 JSON 文件发给客服，同时提供 logcat/crash 的 ADB 提取命令。
- **诊断报告补齐关键排障字段。** 新增电池免优化、后台受限、待机分桶、同开机重启次数、Android 11+ 上次退出原因、守卫运行状态、语音兜底状态与上层被遮挡应用等字段，并记录 `tts_fallback`、`tts_silent`、`quiz_reclaim_storm`、`quiz_pause_escape`、`quiz_popup_fallback`、`guard_destroyed_unexpected` 事件。

## 1.23.3

- **自动更新改为直接读取 GitHub Releases。** 以前新版本要等同步服务器拉回更新目录，最多晚 3 小时；现在应用直接向 GitHub 查询最新版本并下载安装包。网络无法访问 GitHub 时，自动依次改用内置的国内加速站下载；安装前仍由系统校验签名，加速站无法替换成别的安装包。

## 1.23.2

- **应用更新或重启后，管理台不再退出登录。** 以前登录状态只存在内存里，应用一更新、进程一重启就要在手机上重新输密码；现在登录状态保存到本机，24 小时内更新或重启后照常使用。
- **批量导入题库页面在登录失效后自动恢复。** 打开导入页时如果尚未登录，页面会停在「需要先登录」；现在在控制台登录后，导入页自动进入导入界面，无需手动刷新。上传时遇到登录失效，也会直接回到登录提示。

## 1.23.1

- **修复强制休息容易被跳过的问题。** 休息期间如果休息页被关掉（例如重启电视，或连续按主屏幕键后页面被系统清理），之前休息不会重新出现，之后几小时都不再弹。现在守护服务、观看统计和看门狗任务都会检查：休息还没结束而休息页不在屏幕上，就自动重新打开休息页。
- **修复视频盖在休息页上的问题。** 上一次休息或答题刚结束、新的休息又开始时，回到桌面不会再把视频拉到休息页上方。
- **按主屏幕键回到桌面时，休息未结束会直接回到休息页。** 未开启「主屏幕键」服务的电视上，休息期间按主屏幕键不再停在桌面。
- **诊断报告不再漏掉开机头几十秒的记录。** 部分电视开机时时钟还没校准，这段时间的记录因为时间偏旧被过滤掉；现在接着上一次报告的结尾继续上报。
- 诊断报告里「精确闹钟未授权」每个进程启动只记一次，不再每次排闹钟都重复记录。

## 1.23.0

- **管理后台新增定时休息。** 总览页「定时休息」可设置每观看 5–180 分钟、休息 1–60 分钟。连续看满时长后，电视自动进入全屏休息并暂停视频，休息结束自动返回原视频。
- **定时休息中途离开会重新计时。** 离开超过 10 分钟后，连续观看时长从零开始。家长可随时在管理台提前解除休息。
- **修复看电视时长一直是 0 的问题。** 旧统计依赖「主屏幕键」无障碍服务和一张固定的播放器名单。现在每 30 秒读取一次系统播放状态，有视频或音乐在播放就计时，不需要无障碍服务。
- **看电视时长按应用分别统计。** 开启「主屏幕键」服务后，观看时间记到对应的软件名下。本应用的静音动态壁纸与答题语音不计入。
- **暂停超过 5 分钟不计为观看。** 播放器停在结束画面不再累积时长。设备报告新增定时休息的触发记录。

## 1.22.3

- **修复点击受权限保护的系统应用时闪退。** 应用列表过滤需要系统签名权限的入口，并给应用启动与兜底路径补齐异常捕获，小米等电视点击原桌面入口不再闪退。
- **华为智慧屏现已支持厂商系统设置兜底跳转。** 标准设置页无法打开时自动跳转 `com.huawei.homevision.settings`，答题权限页同样复用厂商设置兜底。
- **优化云端与离线语音响应速度。** 服务端收紧单次超时预算并增加瞬时无音频退避重试，客户端适当放宽读超时并缩短唤醒 DNS 冷却；离线兜底改为按单句流式合成并分题干/选项队列播报，明显缩短低配电视首声等待。
- **答完题返回原视频不再被输入法或设置弹窗顶掉。** 过滤输入法、TV 系统设置、厂商广告弹窗与无启动入口窗口，确保稳定回到正在观看的视频应用。
- **改善 Android 14+ 精确闹钟权限与待机/弱网体验。** 补齐侧载精确闹钟权限声明并修正环境检测 ADB 命令；熄屏待机期间的常规闹钟仅顺延排期不再提前拉起答题页；开机唤醒偶发 DNS 未就绪自动短暂重试。
- **修复崩溃完整堆栈上报前被清空及在线题库重复排期问题。** 点掉电视崩溃弹窗不再擦除待上传堆栈，存在未上传崩溃时及时补报；在线题库到期窗口内不再叠加重复同步任务。

## 1.22.2

- **修复云端神经语音偶发超时与误回退离线语音。** 服务端合成剥离全局代理并直连微软国内边缘节点，消除代理空音频与长耗时超时；客户端在前台请求遇到空闲连接断开时自动新建连接重试一次，后台预取改为单线程顺序拉取且不再误触发全局冷却，本地已缓存语音在断网冷却期照常高清播放。

## 1.22.1

- **答题弹出时可靠暂停视频，答完自动恢复播放。** 改用独占媒体音频焦点并在整个答题会话期间保持不中断，对忽略暂停键的播放器自动补发播放状态校验；答题结束后先归还音频焦点并等待视频页面回到前台，再按实际播放状态自动续播。
- **软件禁用列表覆盖除系统关键组件外的全部应用与系统游戏。** 补齐应用包查询权限，将预装系统游戏、内嵌小游戏入口、内置影视及无常规桌面图标的娱乐应用一并纳入管控列表，并保留系统设置、桌面、输入法、语音引擎与底层服务保护。

## 1.22.0

- **管理后台新增禁用软件运行功能。** 控制台「软件」分页列出本机现有部署的非系统软件供家长按需禁用；监听到已禁用软件运行时立即自动关闭该软件，弹出提醒窗口并播报语音提醒，点「确定」关闭弹窗返回桌面。
- **答错时先语音播报题目解析再切换下一题。** 回答错误后高亮正确选项、显示解析文字，并由语音引擎读完问题解析后再刷新下一题（触发连续答错休息时同样先听完解析再进入休息）。
- **修复离线兜底语音流式合成闪退与后台重启后语音未就绪问题。** 补齐内置流式语音 JNI 回调方法签名与混淆保留规则，并在进程启动时初始化语音上下文，避免云端回退离线语音时崩溃或后台服务拉起后无法播报。

## 1.21.0

- **读题升级为 24 kHz 云端神经语音，断网自动回退本机语音。** 默认使用服务端缓存的高清亲切女声，发音自然流畅、不再机械；题干先出声、选项后台并行拉取，本机同时保留 40 MB 语音缓存，断网时自动切回离线语音包或系统引擎。
- **语音响度拉齐到正常看片音量。** 云端与离线语音均增加整句响度归一化与峰值软限幅，切出视频答题时声音饱满清晰、不再偏小。
- **修复多类题目读音不准与机械停顿。** 带声调拼音题（如「读作 zhǎng」）现在准确念出读音；「2 个/2 只」自动读作「两」；题目里的补充说明括号转为自然停顿；填空连续下划线只读一次「横线」；选项 A–D 按标准字母读音播报。
- **离线兜底语音改为边算边播并补齐多音字规则。** 本机离线合成按分句流式出声，答完立即中断合成；语音包补入多音字消歧规则，同时支持 Matcha 宽带模型包。
- **新增按学期进度演进的在线教材题库。** 仓库独立 `question-bank/` 目录自动抓取国家中小学智慧教育平台 1–9 年级（7–15 岁）上下册教材目录，按当前教学周逐步解锁对应单元知识点题目。
- **软件运行期间后台随机同步在线题库。** 应用按随机抖动延迟与 3–8 小时随机间隔在后台拉取在线题库分片，校验 SHA-256 后热加载，无需发版即可持续更新题目；管理后台支持查看学期进度与一键同步。
- **同一道题答对 3 次自动禁用。** 已掌握题目的自动退休阈值由 5 次调整为 3 次；升级后本机已答对满 3 次的题目同步自动归档禁用。

## 1.20.4

- **看门狗现在会补弹错过的题目。** 部分电视（海信、康佳）亮屏时会吞掉系统闹钟，此前看门狗只延后下次时间。现在发现本机开机后已过期的闹钟且屏幕点亮，直接补弹并留出 60 秒宽限窗口避免与正常闹钟冲突。
- **内置语音加载期间不再误报失败或重复下载。** 管理后台在语音包解压后等待模型加载完成再试听，并阻止加载中重复触发 28 MB 下载。
- **答题页已在前台时不再自激双开。** 常规闹钟不再把前台答题页反复拉起，也不再产生虚假的「切走弹回」记录；熄屏期间不再误报失去前台。
- **康佳电视支持无障碍服务假死自愈。** 授权后若主屏幕键服务未绑定，桌面自动重写无障碍设置唤醒服务，与 TCL 保持一致。
- **系统语音偶发失效现在自动恢复。** 开机早期缺语言或语音服务断开后，自动按冷却间隔重试重建；已启用内置语音时冷启不再误报缺少系统引擎，等待模型加载的窗口延长到 20 秒。
- **无标准设置页的电视按品牌兜底跳转。** 小米、TCL、创维、康佳在标准系统设置打不开时，自动尝试打开厂商自带设置应用。
- 内置语音耗时与「答完回原视频」改用单调时钟并校验开机计数，不再受开机校时跳变影响。
- 检测到缺少悬浮窗权限导致静默漏弹时，电视开机提醒与管理后台环境检测会直接标出告警。
- 看门狗注册偶发失败时 5 秒后重试一次；诊断上报失败不再写入重复的空记录。

## 1.20.3

- **语速调到 1.12。** 1.0 仍偏慢，0.9 更慢；这次按实际听感定。
- **一道题只合成一次。** 题干和选项合成一段话，不再分两段各等一次，出声时间大约减半。
- **下一题提前合成。** 当前题还在屏幕上时就算好下一题的语音，第二题起几乎不用等。
- **试听等到真的出声才报成功。** 以前请求一返回就说「已播放」，家长对着没声音的电视无从判断。
- 内置语音状态里的体积改成实际的 28 MB。

## 1.20.2

- **管理后台不再卡死。** 以前一个卡住的请求会让整个后台停止响应，只能重启应用。现在每个请求单独处理，超时自动断开，其他页面照常打开。
- 后台同时最多处理 6 个连接，手机多开几个标签页不会再占满电视内存。

## 1.20.1

- **答完题视频不再黑屏。** 答题页现在用半透明窗口盖在视频上，系统不再把下层播放器停下来，播放器的画面与硬件解码器都保留着；答完后继续播放，不用退出重进。
- 答题页底色、二维码、选项与返回逻辑不变，仍然是全屏、不能用返回键跳过。

## 1.20.0

- **电视没有语音引擎也能朗读题目。** 应用自带中文神经语音，模型放在我们的服务器上，第一次用到时下载（约 31 MB）并装进应用自己，不安装任何软件，也不用改系统设置。
- **家长在手机上一键加载。** 在管理后台「设置 → 语音朗读」里点一下，电视自己下载、解压并启用，手机上看进度，可以关掉页面。
- **没有系统设置页、不能安装应用的电视也能用。** 语音在本机合成，不需要「安装未知来源应用」，也不需要把某个引擎设成默认。
- **声音换成标准普通话。** TCL 上原来的引擎音色发闷，现在用 AISHELL-3 普通话音色；同一条句子只合成一次，之后直接复用。
- **下载可以续传。** 网络中断后从断点继续，不必从头再下。
- 内置语音加载失败时，自动退回电视自带的引擎，不静默。
- 环境检测的语音一行改成直接跳转加载，不再要求用电脑 adb 装 APP。

## 1.19.2

- **答题结束后不再整个应用闪退。** 部分 TCL 电视在后台请求前台服务时，系统不处理该请求，20 秒后以超时结束整个应用；答题页正在前台时也被一起结束。现在页面可见时用普通启动，不设超时。
- **TCL 电视在页面不可见时不再请求前台服务。** 由下一次可见页面（答题页或桌面）启动守护；闹钟与定时任务仍会唤醒进程。其他品牌保持原样。
- **答对后稳定回到原来的视频。** 答题页打开时记下当时的播放应用。答题结束若没有回到播放器（长时间停留后系统回收了后台播放器），桌面自动带回原任务，不从头播放。
- **答题页右下角新增管理后台二维码。** 家长用手机扫码即可打开管理后台。二维码不获取遥控器焦点，也不覆盖选项按钮。休息页已有更大的二维码，此时隐藏。

## 1.19.1

- **答题记录不再误报「弹不出来」。** 答题页已在内存时，闹钟只把它带回前台，不重建页面；以前这种情况记成弹题被拦截。现在带回前台也记一次打开记录，并标记 `reuse`。一台平板一夜记了 150 条假拦截。
- **一次闹钟不再处理两遍。** 部分固件把一条闹钟广播发两次；TCL 实测同一秒两条记录，第二条的到期时间已在 10 分钟后。现在 3 秒内的重复投递直接忽略，不再重复排期与弹题。
- **没有默认语音引擎的设备现在能朗读。** 机顶盒装了 sherpa 引擎，但系统没有设默认引擎，启动返回 -1。现在用已装引擎的包名重试一次，仍失败才记缺少引擎。
- 弹题被拦截的记录新增 `active` 字段，可区分「页面在后台回不来」与「启动被系统丢弃」。

## 1.19.0

- **管理首页新增答题开关。** 关闭后立即结束当前答题或休息，并停止后续排期与守护；打开后恢复定时答题。
- **管理首页新增立即休息。** 家长可选 5 分钟到 120 分钟，也可通过接口设置 1–240 分钟。电视立即全屏休息，时间到返回原播放页面。
- **平板熄屏后不再朗读题目。** 答题页熄屏或退到后台时停止语音，亮屏回到答题页后继续朗读。

## 1.18.4

- **答题期间按主屏幕键不再闪回桌面。** 答题或强制休息未完成时，主屏幕键直接留在答题页，不再让桌面与答题页反复抢前台。
- **答对后返回原来的视频。** 桌面不再插入答题页和播放器之间，关闭答题页后露出原播放器。
- **答题开始时暂停当前播放。** 不再依赖部分电视误报的播放状态；同时发送明确的暂停键，答完后恢复播放。
- **修复答题守护导致的整应用闪退。** 部分 TCL 上首次进入前台失败后不再重试，系统超时结束应用。现在每次启动都会重试，成功后才保持常驻。

## 1.18.3

- **报告现在列出本机的设置应用。** 已有三台电视打不开任何系统设置页（华为智慧屏、极米投影、TCL ak30a5，均已有兜底提示）。报告新增 `settingsApps` 字段：列出应答设置页面的应用，以及名字带 settings 的已安装应用。收集到厂商设置应用的真实包名后，这些机型才能做对应跳转。

## 1.18.2

- **有的电视现在能识别成电视了。** 部分电视固件不声明电视硬件，也不声明 leanback，报告里这类机型一直记为 unknown（TCL ak30a5，Android 9）。现在同时读系统的电视界面模式，这类电视记为 tv。报告新增 `uiModeTv` 字段，可以单独确认。
- **答题页被关掉时记录原因。** 未答完就关闭的答题页以前只记一条事件。现在同时记三件事：页面存在多少秒、是否由人按 Home 或最近任务离开、离开前台多久后被关。这样能分清有人主动退出，还是系统把页面杀掉。

## 1.18.1

- **退出宝贝成长桌面后按主屏幕键不再闪退。** 退出后下次按 Home，应用先打开再让位给原桌面。这个「让位」的空实例之前照常执行销毁清理，访问了从未初始化的视频壁纸组件，导致闪退。现在空实例直接跳过清理（一加 Android 17 实测复现并修复）。

## 1.18.0

- **读音题不再泄题，并按年龄换题型。** 旧的「这个字的正确读音是」会被语音朗读直接念出答案。7 岁起改为「下面哪个字读作 X」，选项是四个不同音的汉字；5-6 岁还没学拼音，改为「听音认字」（听读音找汉字），并不再出声母、韵母、整体认读、部首这些没学过的内容。
- **新手机上返回键退不出答题页了。** targetSdk 36 后旧的返回拦截被系统绕过，按返回会直接关掉答题页（首见于一加 Android 17）。改用系统新的返回回调接管，全版本一致。拦截生效会记一条诊断事件，报告里看得到。
- **手机和平板上长按应用可添加到桌面。** 此前触摸长按最多生效一次：长按标志只由遥控器的确认键复位，触摸没有这个路径，之后每次长按都被忽略。现在手指按下时也复位该标志，与遥控器一致。
- **PIN 页在手机和平板上显示数字键盘。** PIN 输入框原来只认遥控器按键，触摸设备上无法输入。触摸模式下输入框下方出现 0–9 与「删除」键，输满 4 位自动确认。
- **系统深色模式变化不再重建桌面。** 应用不读系统深色模式（自动主题按日出日落走），但此前系统深色或省电模式一翻转，Android 就销毁并重建整个桌面，看起来像桌面重新进入了一次。现在此类变化不再触发重建。
- **桌面重建有记录。** 上报新增「桌面创建」事件与重建原因（回到桌面 / 定时检查 / 壁纸变化），用于确认还有哪些场景让桌面重新进入。
- **更新与上报的服务器配置不再写在源码里。** 构建时从本机的 `secrets.properties` 读取，该文件不入库，仓库里只留空模板。新克隆照常能编译、能安装，只是不检查更新、不上报。
- **上报口令整体更换，旧口令作废。** 此前仓库里出现过旧口令，现已轮换；服务器端改从本地文件读口令，没配置就拒绝启动。升级到本版后自动改用新口令。

## 1.17.0

- **电视桌面右上角新增「环境检测」。** 点开逐项列出八项检查：五项授权、主屏幕键服务、切走弹回、语音引擎。通过的打绿色勾，未通过的打红色叉并附解决办法。有系统设置页的项，点一下直接跳过去。
- **管理控制台右上角也有「环境检测」。** 弹窗里每条 adb 命令都有「复制」按钮，复制后可交给电脑或手机上的 AI 助手执行。总览页原来散落的四行自检合并成一行汇总，点它打开同一个弹窗。
- **解决办法按设备形态区分。** 电视常没有对应的设置页，所以电视上以 adb 命令为主；手机和平板给常规设置路径，只有设置里办不到的才给命令。

## 1.16.1

- **退出宝贝成长桌面移到设置首页。** 1.16.0 把它放在「主屏幕键 & 遥控器」里面，主页面看不到。现在它和「PIN 锁定」并列在设置第一页，打开设置就能看到。管理控制台的开关位置不变。

## 1.16.0

- **重启后仍会按时弹题。** 部分电视（首见于华为智慧屏）开机后不通知应用「已开机」，而重启会清掉已排的答题时间，此后一直不弹。现在应用注册一个由系统开机时自动恢复的定时任务，每 15 分钟核对一次：答题时间丢了就补回来。此前记录里有一台智慧屏重启后 21 小时一次都没弹。
- **补排时间有记录。** 上报新增「答题时间已补排」事件，附带延迟分钟数与本次开机时长，便于确认哪台设备需要人工处理。
- **可以退出宝贝成长桌面。** 打开「设置 → 主屏幕键 & 遥控器 → 退出宝贝成长桌面」，确认后电视回到自带的桌面。设置了 PIN 或管理密码时，要先输入密码。
- **管理台也能退出。** 手机控制端的「设置 → 桌面接管」有一个开关。打开它，电视立即回到自带桌面；关掉它，宝贝成长桌面重新接管主屏幕。
- **退出只交还主屏幕。** 到点弹题仍按「定时开关」执行。不需要时在控制台关掉定时答题。
- **退出后主屏幕键不再被拦。** 在把本应用设为默认主屏幕的设备上，主屏幕键也交给原桌面，不会跳回宝贝成长桌面。

## 1.15.0

- **到点弹题更可靠。** 应用现在常驻一个前台服务，系统不再在答题时间之前冻结或结束应用。通知栏显示「答题守护中」；在答题设置里关闭定时开关，守护同时停止。
- **弹题改用闹钟通知。** 闹钟到点时，除了直接打开答题页，还发一条全屏提醒通知。系统拦下后台打开时，这条通知仍会把答题页送到屏幕上。
- **答题保障自检。** 答题设置页新增五项授权：悬浮窗、闹钟和提醒、电池不受限制、通知、全屏提醒。逐项点击即可打开对应系统页面允许，不需要电脑。五项全部允许后，到点弹题与「答对才能退出」才可靠。
- **管理台列出还缺哪几项。** 用手机打开管理台就能看到「答题保障」缺什么，不必先走到设备前。
- **答对前更难离开答题页。** 取回答题页的间隔改为逐次延长，不再每秒强拉一次。分屏被禁止；固件仍然分屏时立即取回。
- **上报新增两种事件。** 「答题页失去焦点」与「分屏」记入上报，用于判断手机上的通知栏是否被用来切走。

## 1.14.8

- **上报能分辨电视、手机与平板。** 同一个安装包也装在手机和平板上使用。此前的上报分不出设备形态，手机上的问题与电视上的问题看起来一样。现在设备信息记录形态（电视 / 手机 / 平板 / 未知），并附是否支持遥控器、是否有触摸屏。
- **形态不明的设备不按手机处理。** 部分国产电视固件既不声明电视特性，也没有触摸屏。这类设备记为「未知」，不会被当成手机，手机专属的改动因此不会影响电视。

## 1.14.7

- **上报的桌面候选里不再混入系统开机占位画面。** 部分手机的「系统设置」里带一个开机时显示的空白桌面（首见于红米、一加、三星）。它被当成桌面写进了上报，真正使用的桌面反而看不出来。现在候选列表只列真正的桌面，被排除的条目单独记录。
- **开机占位画面不再被本桌面接管。** 上一版会把这个占位画面当作电视桌面接管。未把本桌面设为默认的手机每次开机都会先看到本桌面。现在只接管真正的桌面。
- **品牌识别新增极米。** 极米投影不再记作「其他」，上报里直接写 `xgimi`，便于积累该品牌的适配记录。

## 1.14.6

- **管理台不再随后台关闭消失。** 部分电视（首见于华为智慧屏）一切换到别的应用就关闭本桌面。管理台改为随进程运行：无障碍服务、答题闹钟、更新检查任一拉起进程，管理台都会自动恢复。

## 1.14.5

- **系统设置打不开不再闪退。** 部分电视固件没有系统设置页面（首见于华为智慧屏）。点顶栏「系统设置」时改为提示「本机没有可打开的系统设置页面」，并记录一次上报事件。

## 1.14.4

- **答题没弹出来有记录。** 闹钟响过而答题页两分钟内没出现，记为「弹出被拦（静默）」。事件附品牌、悬浮窗权限与系统版本。此前只有系统抛异常才记录，静默拦截看不见。首批上报里一台手机响了 20 次闹钟只弹出 1 次，就是这种情况。

## 1.14.3

- **开机弹窗列出未完成初始化。** 连接 Wi-Fi 的开机提示中列出本机缺少的权限与服务。管理页面「运行状态」里有对应修复命令，可复制或交给手机 AI 助手代执行。
- **弹窗必须读完才能关闭。** 内容超出屏幕时，「知道了」按钮保持置灰。滚动到底后按钮才可选中。内容不满一屏时直接可点。
- **管理台自检附操作说明。** 红字自检说明命令可长按复制，也可交给 AI 助手代为执行。

## 1.14.2

- **闹钟延迟有数字。** 上报的闹钟事件记录原定时间与实际延迟毫秒数。降级闹钟晚多久，一眼可见。
- **答题页异常退出有记录。** 正常答完记「完成」，中途消失记「中断」。系统强杀与断电不再无迹可寻。
- **朗读失败有记录。** 引擎就绪但念不出声的情况（含合成阶段错误）记为「朗读失败」。
- **管理台失联有记录。** 管理台无法监听时上报「管理台故障」，设备信息里显示其端口。
- **上报附答题排期。** 设备信息记录答题开关、下次触发时间、间隔与时区，服务器可比对「该何时响」与「实际何时响」。
- **上报失败分原因。** 连不上与读写失败分开记录。

## 1.14.1

- **未授「闹钟和提醒」权限有提示。** Android 12 及以上未授权时，桌面提示一次，管理台总览显示红字。授权后答题时间不再被系统推迟。
- **管理台新增两项自检。** 「答题时间」显示闹钟权限；「主屏幕键服务」区分未开启与未生效，并给出开启路径。
- **自检给出客户可用的初始化命令。** 权限未授或服务未开启时，显示对应的 adb 命令（含 TCL/雷鸟的绑定注意事项），用电脑连电视照做即可完成初始化。
- **语音故障分成两类上报。** 电视没装语音引擎时上报「缺少引擎」。装了引擎但启动不了时上报「启动失败」。此前两种情况都记作启动失败。首批 22 台设备里有 19 台是没装引擎。
- **Android 11 及以上能查到已装引擎。** 清单加了语音引擎查询声明。系统不再隐藏引擎，上报里的引擎列表不再总是空的。
- **上报增加桌面候选列表。** 系统没设默认桌面时，上报会列出所有能当桌面的应用包名，便于适配视频电视的私有桌面。
- **精确闹钟被拒时记下系统版本。** 该事件附带 Android 版本与降级方式，便于区分系统默认拒绝与厂商故障。
- **闹钟触发时也上报报告。** 不常打开桌面的电视也能按期上传诊断数据。

## 1.14.0

- **异常自动记录并每日上报。** 崩溃、开机不启动、答题不弹出、答题被压到后台、无障碍服务假死、语音缺失、更新失败都会记在本机，每天匿名上报一次，用于适配更多电视品牌。
- **品牌专属修复只在本品牌运行。** 只在 TCL 上验证过的修复代码（无障碍服务假死重绑）只在 TCL 设备上执行，其他品牌只上报问题、不受改动影响。
- **上报不含隐私。** 设备以随机编号标识，不采集硬件标识；不上报答题内容、成绩与观看数据。

## 1.13.2

- **断电重启后自动回到宝贝成长桌面。** 电视开机先显示厂商桌面时，无障碍服务绑定后会主动接管，不再等一次窗口变化。
- **答题中途断电，开机接着答。** 答题页打开时记下状态，开机后自动回到答题页。
- **强制休息不怕断电。** 休息倒计时存在本机，开机后自动回到休息页，剩余时间照算。
- **开机后答题闹钟不再丢。** 部分电视不投递开机广播，闹钟改由无障碍服务在绑定后补上。

## 1.13.1

- **只有 10 岁及以下朗读题目。** 11 岁起不再朗读，孩子自己看屏幕答题。管理台的语音开关照旧可用。
- **进答题页立刻开口。** 语音引擎在桌面启动时就加载好，不再每题等模型加载。题干先读，选项随后。
- **答错换题不再等。** 换题时不再先停止引擎，第二题不会出现一段冷却时间才开口。
- **符号基本都能读。** `(x - 3)(x - 4)` 读作「括号艾克斯减三括号艾克斯减四括号」。`6/8` 读作「八分之六」。`18:27` 读作「十八比二十七」。`k/x` 读作「开除以艾克斯」。`□` 读作「方块」。`3×10^5 米/秒` 读作「三乘十的五次方米每秒」。
- **短选项不朗读。** 只有一个字、一个数字、一个字母或一串英文的选项不读出来。「3年」「3.5米」这类数字加一个单位的选项也不读。这类选项一读就等于给出答案。题干照常朗读。
- **答题时视频暂停。** 答题页接管声音焦点，正在播放的视频暂停。答对后视频继续播放。
- **切走后能找回答题页。** 新增「显示在其他应用上层」权限。Android 10 及以上不再拦截答题页回到前台。
- **开机提醒只弹一次。** 点「我知道了」后，本次开机不再弹出后台管理提醒。下次开机再弹。
- **题干数字按中文读法朗读。** `24 - 13` 读作「二十四减十三」。`4.6` 读作「四点六」。数字原样送进引擎时会被跳过。
- **长选项带字母朗读。** 要朗读的选项，其字母读作「选项诶」。中文模型不会读单独的拉丁字母。英语单词里的字母保持不变。
- **朗读语速放慢。** 语速调到 0.85 倍，四个选项不再连成一句。
- **切走的那一秒就回来。** 答题页失去前台时立刻把自己拉回，不再等每秒一次的检查。
- **「切走弹回」可以在手机控制台开关。** 默认开启。关掉后，答题期间切到别的应用不会被拉回。
- **控制台能证明它有没有在工作。** 总览页显示四种状态：正常工作、已关闭、缺权限、还没拦截过。正常工作时显示已拦住的次数和最近一次时间。
- **装完不再丢主屏幕键。** 覆盖安装后系统不肯重新绑定无障碍服务，应用会自己把它重新启用一次。
- **安装脚本自动授权。** 用 `tools/growquiz-install.sh` 部署时自动授予该权限，无需在电视上手动设置。

## 1.13.0

- **题库年龄扩展到 5–15 岁。** 新增 15 岁题库 3000 题，全库达 33000 题。
- **15 岁题对齐初三水平。** 数学新增一元二次方程、二次函数、三角函数、圆等题型。语文与常识新增中考层素材。
- **答题页适配小屏幕。** 全部控件按屏幕比例缩放，小屏设备无需滚动即可看到完整页面。
- **其他页面同步适配小屏。** 首页内容超屏时可滚动。管理密码弹窗、长按菜单限高可滚动。设置面板宽度不超过屏幕 92%。

## 1.12.0

- **控制台改用底部分页。** 分为总览、设置、题库、报告四个分页。手机端不用长滚动找按钮。
- **总览页聚合常用操作。** 显示运行状态和今日概览。「立即开始答题」一屏可达。强制休息警告卡仅在休息中出现。
- **统计报告并入「报告」分页。** 内容与独立统计页一致。独立页 `/stats` 保留可用。
- **设置页改为分组列表。** 答题参数、抽题分类、功能开关分组显示。修改密码和语音测试收进「工具与账号」。
- **题库编辑改为底部弹层。** 「一键禁用/开启全部题目」默认折叠，防止误触。

## 1.11.0

- **新增批量导入题库。** 控制台新增独立导入页。上传 AI 生成的题库文件即可批量加题。
- **导入页附 AI 出题教程。** 教程说明文件格式、字段要求和生成步骤。附可复制的提示词模板。
- **导入前逐题校验。** 任一题格式错误则整批拒绝。页面列出每道错题的位置和原因。重复题自动跳过。
- **支持追加或替换。** 追加模式保留已有自定义题。替换模式清空后重建。
- **移除手动录题入口。** 控制台的单题录入表单已删除。编辑和删除功能保留。

## 1.10.1

- 修复题库源数据的重复条目。重新生成全部 30000 题。题目内容更丰富。

## 1.10.0

- **新增宝贝成长等级。** 答题积分分为 7 个等级，共 28 个阶位。从塑料到钻石，积分满 4 万达到钻石 4 阶。
- **等级积分规则明确。** 答对一题加 10 分。答错一题扣 5 分。同一题重复答错多扣 8 分。答对该题后，该题错题记录清零。
- **答题页顶部显示等级徽章。** 徽章按等级变色。同时显示积分和距离下一阶的分数。
- **升级有庆祝动画。** 升阶时全屏显示新等级。星光迸发，语音播报祝贺。答对返回前多停留一会。
- **新增学习统计报告页。** 控制台新增独立统计页。支持整体、年度、半年、季度、月度、周度查看。
- **统计页显示知识点掌握分布。** 按分类显示答题量、答对答错数和正确率。
- **统计页显示学习活跃度。** 图表显示每日或每周答题数量与正确率变化。错题单独标红。
- **统计页显示高频错题。** 列出错得最多的 5 道题和次数。
- **记录看电视时长。** 开启「主屏幕键」服务后，统计常见电视播放器和视频应用的观看时间。统计页按时段显示观看分钟数。
- **离线题库扩充到 30000 题。** 每个年龄 3000 题。孩子更难遇到重复题。
- **新增语文题型。** 新增拼音、近义词、反义词、成语、古诗文、部首、量词、归类等题型。
- **新增常识题型。** 新增节气、生肖、省会、朝代、首都等题目。
- **数学题增加新题型。** 应用题有不同的人物和物品组合。大年龄新增平方、公式等题型。
- **题库按年龄分片加载。** 答题只读取当前年龄的题库。出题更快，占用内存更少。
- **已有答题记录不受影响。** 原有 8000 题的编号不变。答对次数与禁用状态继续有效。

## 1.8.2

- **小米电视重启不再还原桌面。** MIUI 每次开机都把默认桌面还给自带桌面。现在自带桌面一出现，本应用就自动回到前台。
- **答对后回到正在看的内容。** 答题页改为独立任务。看电视时弹出答题，答对后直接回到刚才的应用。之前会先回桌面，应用重新加载。
- **识别更多国产电视桌面。** 开启「主屏幕键」服务后，TCL、海信、创维、乐视、腾讯极光盒子等的自带桌面出现时，同样自动切回本应用。
- **小米电视设置向导更直接。** 检测到小米电视时跳过「设为默认桌面」，直接引导开启「主屏幕键」服务。
- **「知道了」按钮遥控器可达。** 首次设置后，管理提醒的按钮之前只能用鼠标点。现在遥控器可直接选中。
- **TCL 应用内升级更顺。** 安装包按 TCL 的校验要求声明应用类型。应用内更新可通过安装校验。

## 1.8.1

- **安装包兼容老电视。** 签名改用 v1 加 v2 加 v3 方案。老电视的安装器也能识别安装包。

## 1.8.0

- **答题前必须思考。** 出题后数秒内选项无效。屏幕显示剩余秒数。默认 5 秒，控制台可调 0–60 秒。
- **连续答错强制休息。** 连错 3 题休息 10 分钟。之后每多错 1 题，多休息 10 分钟。
- **蒙题会被验证。** 快速连错后又快速答对，系统追加一道验证题。验证失败按连错 3 题处理。
- **答题期间每秒检查前台。** 若答题或休息被切到后台，自动弹回。防止用其他应用跳过。
- **密码框闪退修复。** 管理密码改为系统圆点显示。输入密码时不再崩溃。
- **弹窗适配小屏。** 更新记录等弹窗内容过高时可滚动。按钮保持在屏幕内。
- **分类抽题更准确。** 所选分类在当前年龄无题时，不再悄悄改用全部分类。控制台按年龄显示分类题量；无题的分类不可勾选。
- **休息页显示管理地址。** 强制休息页面显示控制台地址和二维码。家长扫码即可解除休息。
- **管理后台可解除休息。** 控制台显示休息状态，可一键解除。也可关闭强制休息功能。
- **开机答题触发更可靠。** 开机后弹出管理端提醒。按「确定」立即答一题。
- **手机扫码输入密码。** 密码框新增二维码；手机扫码后在手机上输入密码，电视自动解锁，小孩看不到。
- **管理端地址可扫码直达。** 启动提醒弹窗新增二维码，手机扫码直接打开管理控制台。

## 1.7.1

- **密码输入改为星号。** 设置页输入管理密码时显示 *，键盘预览也不再泄露内容。
- **键盘“完成”直接确认。** 输完密码按输入法的完成键即可确认。

## 1.7.0

- **管理后台可关闭语音朗读。** 控制台新增「语音朗读题目」开关；关闭后答题只显示文字。
- **QQ 群二维码修复。** 二维码改由应用直接绘制，内容与群卡片一致，扫描更稳。
- **密码框按钮更清楚。** 确认按钮在深色背景下清晰可见，取消按钮改为中文。
- **新增遥控器专用键说明。** 说明拦截 Netflix 等一键直达键的方法。

## 1.6.1

- **启动提示自适应屏幕。** 提示框按屏幕分辨率调整大小，内容过长时可滚动，小屏电视也能看全。
- **管理密码框重做。** 密码输入框改为与应用一致的外观；遥控器可直接操作，输错时提示更清楚。
- **关于页新增 QQ 群。** 加入用户交流 QQ 群的按钮与群二维码；电视上让手机扫码即可加群。
- **GitHub 链接更明确。** 关于页的项目链接改为 GitHub 仓库，并配 GitHub 图标。

## 1.6.0

- **正式签名。** 应用改用正式密钥签名。此后所有新版本都可直接覆盖安装。
- **换版须知。** 从旧版本换到本版本时，必须先卸载旧版本。卸载会清除学习进度和设置。
- **GitHub 正式发布。** 新版本发布到 GitHub Releases，更新服务器定时同步。

## 1.5.0

- **题库扩展到 14 岁。** 年龄段从 5–10 岁扩展到 5–14 岁。新增 11–12 岁和 13–14 岁两个学段。
- **题量提升到 8000。** 每个年龄 800 题，是原来的两倍多。
- **新增四个学科。** 新增英语、历史、地理和初中理科题。语文题也大幅扩充。
- **数学难度升级。** 高年龄段加入方程、负数、几何、概率等题型。

## 1.4.1

- **方形图标。** 桌面图标改为铺满的方形。四角用徽章的蓝色填满，不再露出黑边。

## 1.4.0

- **应用改名。** 应用显示名改为“宝贝成长桌面”。设置标题、无障碍服务名和控制台页头一并修改。
- **全新图标。** 桌面图标、Android TV 横幅和控制台页头换成新的圆形徽章。
- **可直接升级。** 包名不变，旧版本可直接覆盖安装，布局和设置保留。

## 1.3.0

- **题库分类与多选。** 题库按年龄和分类两个维度整理，答题可按分类多选抽题，不选即为全部。
- **家长自定义出题。** 管理控制台新增自定义出题，题目需选择年龄和分类，与内置题一起随机出现。
- **题库维护。** 管理控制台可按年龄、分类、状态筛选题目，勾选后批量禁用或启用，也可一键开启或禁用全部题目。
- **答对自动退休。** 同一道题答对满 5 次后自动禁用，避免已掌握的题目反复出现。
- **设置密码保护。** 设置管理密码后，电视上的 Wi-Fi、系统设置和桌面设置入口也需输入密码。
- **修改管理密码。** 控制端支持修改管理密码，修改前需先验证原密码。
- **关于页面。** 设置菜单新增“关于”：查看当前版本与内部版本号、扫描二维码打开项目主页，并支持手动检查更新。
- **自动更新增强。** 更新来源服务器上的最新发版每 3 小时自动从项目仓库同步。

## 1.2.0

- **自动更新。** 每天自动检查一次新版本，发现后自动下载并安装；更新来源改为自有服务器，不再指向上游 Plume。

## 1.0.0

- **Grow Quiz launcher.** Add a Chinese children quiz to the open-source Plume TV home screen.
- **Offline bank.** Include 300 questions for each age from 5 through 10.
- **Device-owner mode.** Lock the full-screen quiz until the child selects a correct answer.
- **Parent settings.** Choose a child age, a quiz interval and the next default home screen.

## 1.7.1

- **Photo of the day fix.** Plume no longer closes when you select **Photo of the day** before the photo downloads.

## 1.7

- **A new Plume settings.** Clear sections with new icons. Select **Plume settings → Style → Theme → Wallpaper**, and Plume takes its colours from your wallpaper.
- **Clear glass.** See more of your wallpaper through tiles and menus. Select **Plume settings → Style → Glass → Clear**. The edges catch the light when you select a tile.
- **Aerial Views.** Apple, NASA and Amazon scenes play as your wallpaper or your screensaver. Select **Plume settings → Wallpaper → Live wallpapers**. You can also upload your own MP4.
- **Bigger apps.** Select **Plume settings → Apps row → Size**, then **Large** or **Largest**. Banners and icon tiles both grow.
- **New clock.** Date and weather show on one line, with a weather icon. Select **Plume settings → Clock & weather → Clock style** or **Clock size**.
- **New 4K wallpapers.** Select **Plume settings → Wallpaper → Built-in → More photos** to download ten 4K photos. New photos appear without an app update.
- **Aerial Views screensaver.** Select **Plume settings → Screensaver → Screensaver → Aerial Views**. It uses the scenes that you downloaded for the wallpaper, so each scene downloads only once.
- **Shows wallpaper.** The pictures of the shows in your apps become your wallpaper. Select **Plume settings → Wallpaper → Shows from** to choose the apps. Plume fetches nothing until you select it.
- **Edit the top bar.** Hold **OK** on an icon at the top of the home screen. Select **Move**, **Hide** or **Add icon**. **Plume settings** stays on the bar.
- **Power menu icon.** Hold **OK** on a top-bar icon and select **Add icon**, then **Power menu**. The icon opens the Android power menu.
- **More apps.** Plume shows installed apps that do not have a TV launcher entry. Some apps need touch or a mouse.
- **Italian.** Plume is now available in Italian.
- **The selected tile rises.** The selected tile or card moves up out of its row, so you can find it from across the room.
- **Wallpapers show as they are.** Plume no longer adds dark fades over a picture or a video. The text and the glass change to suit the picture.
- **Home returns to your app.** Press Home in an app that you opened from a tile or a card. That tile or card is selected.
- **Open from tile.** An app opens out of the tile that you press, and the row settles when you come back. Select **Plume settings → Style → Open from tile** to turn it off.
- **Remote keys.** Plume can tell apart two buttons that send the same key. To separate them, remove the old key and learn the button again.
- The top icons, the text and the progress bars change colour to match the wallpaper.
- The Glass setting changes tiles, cards and the settings panel without a restart.
- A tile is selected when Home first opens.
- A video wallpaper shows its own first frame while it starts.
- With **Large** or **Largest** apps, the apps row no longer covers the Continue watching title.
- Glass rows no longer show a grey edge after the last tile.
- Continue watching shows the show you watched last first in apps such as Nuvio.
- On Fire TV, Plume comes back when you press Home on the Plume home screen or in the Plume settings.
- On Google TV, a notice or a sign-in screen no longer brings Plume to the front.
- On some CVTE TVs, the Home button returns to Plume from HDMI or Live TV.
- On Xiaomi TVs, **Plume settings → Updates → Install** opens the TV's installer. Before, Plume closed.
- On debloated Google TVs, the **Finish setup** card does not come back after a restart. Folder wallpapers load after a restart.
- Plume no longer closes when the theme changes while a picture loads, or when the screensaver ends.
- Old wallpapers no longer ship in the app. An old selection shows a plain colour until you select another wallpaper.
- Plume is now available in Brazilian Portuguese.
- Continue watching no longer shows a season or an episode that is not a number.

## 1.6

### Design
- **Glass.** A frosted-glass blur behind the tiles and menus. Plume blurs the wallpaper behind the tiles, menus, cards and the settings panel. Glass is on after the update. To turn it off, select **Plume settings → Appearance → Glass**.
- **A new Plume settings.** Each section has an icon and a live preview. Under its name, each section shows its settings. While you change a setting, the part of the home screen it changes stays bright.
- **Banner icons.** Each app shows its own picture, as on Apple TV. An app with no banner gets its own colour behind a white mark. Select **Plume settings → Apps row → Icon style**.
- **Hide the Shows row.** Show only your apps and wallpaper, and press Down for your shows. Press Up to hide the row again. Select **Plume settings → Shows row → Show row**.
- **Auto follows the sun.** With **Theme** set to **Auto**, Plume changes to dark at sunset and to light at sunrise.
- **Text that fits the wallpaper.** The clock, the weather and the Continue watching text change to white or dark to match your photo.
- **Set how strong the fades are.** Select **Plume settings → Appearance → Top fade** or **Bottom fade**. Choose from 0% to 100%.
- **Colour icons on the Shows row.** Each card can show the app's logo in its own colour. Select **Plume settings → Shows row → Icons**.
- **Monochrome banner.** A fourth icon style. The pictures are grey until you select one.

### New
- **Sources.** A new icon in the top bar lists your TV inputs. A device such as a PS5 shows with its logo.
- **Remote keys.** Choose what a button on your remote does when you press it or hold it. Select **Plume settings → Remote & Home button → Remote keys**.
- **Uninstall an app.** Hold **OK** on an app in the row and select **Uninstall**.

### Easier to use
- **Setup fits your TV.** The Home button setup starts with the step that works on your TV.
- **Settings in home screen order.** The sections follow the home screen from top to bottom. Your settings do not change.
- A long app name scrolls slowly while the app is selected. It no longer runs past its tile.
- Plume shows in the app list on Xiaomi TVs.

### Fixes
- **Less memory.** Plume no longer runs twice after an update. It also keeps each picture only once.
- On a Fire TV, an HDMI tile switches to its input. Before, it opened Live TV.

## 1.5

### New
- **Pick your bottom row.** Show any channel from your apps, such as a Stremio library. Select **Plume settings → Bottom row → Channels**. The row takes the channel's name, or a name you set in **Row name**.
- **Bing wallpaper.** Use the Bing picture of the day as your wallpaper. Select **Plume settings → Appearance → Light mode wallpaper** or **Dark mode wallpaper**, then select **Bing picture of the day**.
- **New languages.** Plume is now available in English, French, Turkish and Arabic. It uses the language of your TV.
- **PIN for Wi-Fi and Android settings.** If you set a PIN, Plume asks for it before it opens Wi-Fi or Android settings from the top bar.

### Design
- **See-through tiles.** The wallpaper shows through the tiles. Menus and dialogs stay solid.
- **Smooth gradients.** The dark tiles and the wallpaper fade no longer show bands.
- **Smoother scrolling.** The app row moves more smoothly.

### Easier to use
- **Continue Watching order.** What you are watching comes before the next-episode suggestions. Plume also reads the time correctly from apps that give it in seconds.
- **App names.** When you move quickly along the app row, Plume shows an app's name only when you reach that app.

### Fixes
- Plume opens on Android 8.0 and 8.1. Before, it closed immediately after it opened.
- If your wallpaper is too big for the memory of your TV, Plume shows the default wallpaper. Before, Plume closed.
- In **All apps**, the tile in the first or last column is no longer cut off when you select it.

## 1.4

### Smaller
- **12% smaller.** Plume is now 365 KB, down from 413 KB.

### New
- **Consoles on your home screen.** Your PS5, Xbox or Nintendo Switch gets a tile with its logo. Select it to switch to that input.
- **More Continue Watching.** The limit of 3 shows for each app is gone. Each app keeps 3 places at the front.
- **Every HDMI input as a tile.** Other HDMI devices get a tile while they are on. All of them are in **All apps**.
- **What's new card.** After an update, a card shows the highlights. Select **See all changes** to read everything.

### Design
- **New dark mode.** True black, with lit edges on the selected item.
- **Plume settings, organised.** Settings are in sections. Each section shows its current settings.
- **App row position.** Put a short app row on the left, in the centre or on the right. Select **Plume settings → App row → App row position**.

### Easier to use
- **Faster settings.** Push Left or Right to change a value. Settings opens where you left it. At the top of a list, push Up to go to the bottom.
- **Weather location.** Set it by hand in **Plume settings → Weather → Weather location**.
- **Home button setup.** A guided setup makes the Home button open Plume. Select **Plume settings → Home button → Set up Home button**. **Home button** is now an on/off switch.
- **Update dot.** A red dot on the Plume settings icon tells you about an update. **Plume settings → Updates** shows what is new.

### Fixes
- After the TV starts, the first app is selected, not the network icon.
- The hold OK menu is only as wide as its items.

## 1.3

- You can use a folder of photos as your wallpaper. The folder can be on the TV or on a USB drive. Select **Plume settings → Folder photo changes** to set how often the photo changes.
- **Photo fade** removes the dark area at the bottom of your photos.
- You can use your photos as the screensaver. Select **Plume settings → Screensaver → Your photos**.
- **Lock layout** keeps the home screen safe from changes. Set a 4-digit PIN in **Plume settings → Lock layout**. Apps still open without the PIN.
- Hold OK on an app to show **Move**, **Remove from row** and **App info**.
- Hold OK on a Continue Watching card to show **Remove** and **Open app**.
- Continue Watching shows a maximum of three shows from each app.
- **Launcher settings** is now **Plume settings**. Back goes up one page.
- **Remove a photo…** deletes wallpapers that you uploaded.
- The Home button switch opens the correct settings screen on more TVs.

## 1.2.1

- Fix: with **Icon style → Colour**, some app icons stayed grey until Plume started again.

## 1.2

- Plume updates itself. It looks for a new version one time each day. Select **Plume settings → Updates** to install it.
- You can hide apps from the home row. Select **Plume settings → Apps in row**. Hidden apps stay in All apps.
- **App names** shows app names below the tiles: on focus, always or never.
- **Icon style → Colour** shows each logo in the colour of its brand.
- You can add wallpapers from your phone. Select **Add from phone…** in a wallpaper list, then scan the QR code.
- Fix: green areas no longer show in the sky of wallpapers.

## 1.1

- The APK is now 0.4 MB. It was 5.1 MB.
- The Gallery screensaver paintings are now a 4.7 MB download. Select **Plume settings → Screensaver → Gallery** to get them.
- Plume deletes the paintings when you select a different screensaver.
- Fix: Plume did not always find its Home button service.

## 1.0

- First release.
