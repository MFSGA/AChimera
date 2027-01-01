# AChimera Engineering Lessons

本文是人类维护者和 AI Agent 共同维护的**已验证工程经验库**。它补充 `AGENTS.md` 和 `docs/ai-development-governance.md`，不是尚未实现的功能清单，也不是自动改写质量门禁的依据。

## 收录规则

- 仅收录有明确记录的真实失败（CI、测试、Issue、PR、事故或本地可复现日志）；推测和待做工作记录在 Issue。
- 每次事故需写出可验证的现象、根因证据、修复方式、预防措施、复验命令/设备；“跑过构建”不能等同运行在设备成功。
- 不记录密钥、签名文件、完整用户配置、真实节点凭据、个人信息；敏感错误日志必须先脱敏。
- 新的 Agent 应在修复相关模块前阅读对应条目。独立 Reviewer 检查本次变更是否再次触发已有问题。
- 当问题再次出现，优先加回归测试/CI；三次独立事故后提议把教训升级到强制规范，须由维护者审查。高危数据丢失或凭据泄露可以首次就要求强制规则。
- 规范变更遵循 L3 人工审批；Agent 不得删除不利证据、伪造验证记录或修改 CI 以抹平失败。

## 已确认记录索引

| 编号 | 日期 | 范围 | 描述 | 证据 | 状态 |
| --- | --- | --- | --- | --- | --- |
| LESSON-20261017-001 | 2026-10-17 | Android instrumentation tests | CI 测试断言与测试上下文不匹配 | [失败 run 38995671505](https://github.com/MFSGA/AChimera/actions/runs/38995671505)、[修复验证 run 38996990027](https://github.com/MFSGA/AChimera/actions/runs/38996990027) | Verified |
| LESSON-20261022-001 | 2026-10-22 | Android instrumentation tests | 本机 instrumentation 后 debug 应用与配置不可用 | `connectedDebugAndroidTest` 后 `adb shell pm path rs.chimera.android.dev` 无输出；随后通过 `installDebug` 和应用内重新导入恢复 | Mitigated |
| LESSON-20261022-002 | 2026-10-22 | CI Android instrumentation | Headless AVD 测试期间窗口失焦 | [失败 run 39697174637](https://github.com/MFSGA/AChimera/actions/runs/39697174637)、[修复验证 run 39700416292](https://github.com/MFSGA/AChimera/actions/runs/39700416292) | Verified |
| LESSON-20261022-003 | 2026-10-22 | CI Android SDK setup | Emulator SDK 下载遇到 Premature EOF，后续检查未运行 | [失败 run 39699535693](https://github.com/MFSGA/AChimera/actions/runs/39699535693)、[修复验证 run 39700416292](https://github.com/MFSGA/AChimera/actions/runs/39700416292) | Verified |
| LESSON-20261028-001 | 2026-10-28 | MetaCubeX proxy filter | 过滤回退页未更新已记忆的代理组 | API 36 模拟器本地复现；`ProxyDisplayPolicyTest` 回归用例与 CMFA 页面行为比对 | Verified |
| LESSON-20261028-002 | 2026-10-28–2026-10-29 | Local Android emulator visual QA | 代理组分页验证期间宿主 QEMU 多次 SIGSEGV（Emulator 36.5.11、36.6.11） | 本机 `coredumpctl` 记录 PIDs 582176、588059、594806、620358、748266、757448；操作与崩溃的时间关系见下文，不能据此确认因果 | Mitigated |
| LESSON-20261231-001 | 2026-12-31 | Android 本地构建 | 并发 Gradle 任务争用 Kotlin 增量缓存 | 两个构建均报告同一缓存目录重复注册 | Verified |
| LESSON-20270101-001 | 2027-01-01 | 订阅下载 | 下载错误和重定向请求头带出订阅地址 | 本地 HTTP 测试使用虚构凭据复现并验证修复 | Verified |
| LESSON-20270101-002 | 2027-01-01 | 订阅自动更新 | 连续失败后等待时间超过订阅设置的间隔 | JVM 复现及 Android 16 模拟器定时任务实测 | Verified |
| LESSON-20270102-001 | 2027-01-02 | Android 弹窗测试 | 点击取消误触 Gboard 设置，应用失去前台 | [失败 run 53123485010](https://github.com/MFSGA/AChimera/actions/runs/53123485010) | Mitigated |
| LESSON-20270102-002 | 2027-01-02 | 核心升级 | 应用关闭局域网访问后显式监听器仍可保留放行设置 | `explicit_listeners_respect_both_android_and_profile_lan_restrictions` | Verified |

## 条目模板

```markdown
### LESSON-YYYYMMDD-001: 问题标题

- 发生/确认时间（含时区）：
- 模块：Compose / Meta UI / backend / profile / VPN / Rust-FFI / CI / Release / 其他
- 严重度：Critical / High / Medium / Low
- 状态：Open / Mitigated / Verified
- Issue、PR、commit、CI 运行或复现证据：
- 环境：Android 版本、ABI、设备/模拟器、clash-lib release+SHA（如适用）
- 预期行为：
- 实际失败与可复现步骤：
- 根本原因及证据（仍存疑点需注明）：
- 修复改动及其归属：
- 预防措施：回归测试、审查项、静态检查或流程约束
- 复验命令、场景和真实结果：
- 关联独立事件（用于累计出现次数）：
- 是否提议升级治理规范及审批链接：
```

## 已确认经验

### LESSON-20261017-001: Android instrumentation 断言与测试上下文不匹配

- 发生/确认时间（含时区）：2026-10-17，Asia/Shanghai
- 模块：Android instrumentation tests
- 严重度：Medium
- 状态：Verified
- Issue、PR、commit、CI 运行或复现证据：[失败 CI run 38995671505](https://github.com/MFSGA/AChimera/actions/runs/38995671505)，修复提交 `2b9293f2`，完整通过的 [CI run 38996990027](https://github.com/MFSGA/AChimera/actions/runs/38996990027)
- 环境：GitHub Actions `ubuntu-24.04`，Android API 36 x86_64 模拟器
- 预期行为：导航测试验证设置页内容；Material XML 布局在应用主题下 inflate；无来源指纹的旧自动更新状态由存储层保持 fail-closed。
- 实际失败与可复现步骤：CI run 38995671505 中，设置页测试用通用 `settings_title` 匹配到多个节点；Material 布局测试用未应用 Material 主题的 context inflate；存储层测试则错误地期待它为缺少来源指纹的旧状态自动绑定来源。
- 根本原因及证据：失败测试日志确认前两项分别是非唯一 Compose 文本匹配和缺少主题属性；第三项断言与存储层职责不符，存储层无法验证当前 profile 来源。来源核验及兼容绑定应由 `ProfileCatalogReader` 在比较当前快照后完成，存储层必须拒绝推断来源。
- 修复改动及其归属：测试改为断言唯一的 `settings_general` 内容、使用 `Theme_Chimera_MetaCubeX` 包装布局 context，并验证 store 层不会绑定缺指纹的旧状态；未改动应用运行逻辑。
- 预防措施：UI 导航测试选择唯一页面内容；inflate Material 布局的测试显式使用应用主题；旧数据绑定只在具备来源快照校验的 catalog 层测试，存储层维持 fail-closed。
- 复验命令、场景和真实结果：本地 `./gradlew :app:ktlintCheck :app:compileDebugAndroidTestKotlin :app:testDebugUnitTest --tests 'rs.chimera.android.backend.ProfileAutoUpdateStateWritePolicyTest'` 和 `git diff --check` 通过；CI run 38996990027 中 Rust、UniFFI、Android quality、Debug APK、KVM 加速、模拟器启动及完整 instrumentation tests 全部通过。未在本地设备运行 instrumentation tests。
- 关联独立事件（用于累计出现次数）：无
- 是否提议升级治理规范及审批链接：否

### LESSON-20261022-001: 本机 instrumentation 后 debug 应用与配置不可用

- 发生/确认时间（含时区）：2026-10-22，Asia/Shanghai
- 模块：Android instrumentation tests / 本机模拟器配置数据
- 严重度：Medium（仅本机 debug 配置受影响，已重新导入恢复；未影响仓库文件或远端数据）
- 状态：Mitigated
- Issue、PR、commit、CI 运行或复现证据：运行 `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=rs.chimera.android.AppUiNavigationInstrumentedTest#proxyPagerPagesFillTheViewport` 后，`adb shell pm path rs.chimera.android.dev` 没有返回已安装 APK 路径；之后 `./gradlew :app:installDebug` 重新安装应用。
- 环境：本机 Android API 36 x86_64 模拟器 `emulator-5554`，debug application id `rs.chimera.android.dev`。
- 预期行为：instrumentation 验证不应被假定为保留该模拟器中 debug 应用的安装和私有数据；若测试期间应用被卸载，必须先确认测试设备是可丢弃环境或有可恢复备份。
- 实际失败与可复现步骤：模拟器 debug 应用原先保存了用于 UI 验证的 profile。执行上述 instrumentation 命令后，debug 包不再可由 Package Manager 定位，应用私有数据随之不可用；profile 需要在重新安装后通过应用 UI 重新导入。完整配置、订阅 URL 和节点凭据不在此记录。
- 根本原因及证据（仍存疑点需注明）：直接证据表明 instrumentation 运行结束后目标 debug package 已卸载，且随后 `installDebug` 可重新安装。未隔离 Gradle/Android Test 哪个内部清理步骤触发卸载，因此不推断更具体的实现原因；已确认的流程缺口是把有本地配置的模拟器误当作运行 instrumentation 后仍保留 app 数据的环境。
- 修复改动及其归属：重新安装 debug APK，并在应用内恢复本机 profile；重新导入时关闭自动更新。没有停止参考应用 VPN，也没有启动 Chimera VPN。
- 预防措施：今后优先用独立、可丢弃的 AVD 跑 instrumentation；若只能使用保存了本机配置的模拟器，执行前先准备并验证可恢复备份，或明确接受重置；测试后检查 package 与数据状态，再继续截图/手动验收。不得把用户配置写入仓库；CMFA 对比截图继续保存在仓库外。
- 复验命令、场景和真实结果：`./gradlew :app:testDebugUnitTest --tests 'rs.chimera.android.ui.metacubex.activity.ProxyRequestLoopTest' --tests 'rs.chimera.android.ui.metacubex.activity.ProxySelectionActionTest' --tests 'rs.chimera.android.ui.metacubex.activity.ProxyModeSwitchActionTest' --tests 'rs.chimera.android.ui.metacubex.design.ProxySelectionAnimationTrackerTest' --tests 'rs.chimera.android.ui.metacubex.design.ProxySelectionColorTransitionTest' --tests 'rs.chimera.android.ui.metacubex.design.ProxyDisplayPolicyTest'` 通过；重新安装/导入后确认主页显示 `CMFA_UI_Parity Activated`、服务为 `Stopped`，`vpn_management` 仍仅显示参考应用持有 VPN。没有为避免再次清除本机配置而重跑 instrumentation；截图视觉对比使用之前保存在仓库外的同设备参考/实现截图。
- 关联独立事件（用于累计出现次数）：无
- 是否提议升级治理规范及审批链接：否

### LESSON-20261022-002: Headless CI AVD 在 instrumentation 期间窗口失焦

- 发生/确认时间（含时区）：2026-10-22，Asia/Shanghai
- 模块：CI / Android instrumentation tests
- 严重度：Medium
- 状态：Verified
- Issue、PR、commit、CI 运行或复现证据：[失败 CI run 39697174637](https://github.com/MFSGA/AChimera/actions/runs/39697174637)，完整通过的[修复验证 CI run 39700416292](https://github.com/MFSGA/AChimera/actions/runs/39700416292)
- 环境：GitHub Actions `ubuntu-24.04`，Android API 36 x86_64 headless AVD
- 预期行为：模拟器运行 instrumentation tests 时，应用窗口保持唤醒并获得输入焦点。
- 实际失败与可复现步骤：run 39697174637 的 Android 构建和前置检查通过；instrumentation 中四项测试报告 `RootViewWithoutFocusException`（`has-window-focus=false`），代理页横向滑动测试仍停留在第 0 页。
- 根本原因及证据（仍存疑点需注明）：CI 的 AVD 启动步骤此前未设置保持唤醒或显式唤醒屏幕；失焦与滑动失败与显示器进入非交互状态相符。但失败日志没有记录当时的电源/屏幕状态，不能断言设备确实已休眠。
- 修复改动及其归属：在 CI AVD 完成启动后、运行 instrumentation 前执行 `svc power stayon true` 和 `input keyevent KEYCODE_WAKEUP`；未更改应用行为、测试断言、检查项或权限。
- 预防措施：headless UI 测试显式保持设备唤醒并唤醒屏幕；若复验仍失败，应从设备电源与前台窗口状态继续诊断，而不是移除失效测试。
- 复验命令、场景和真实结果：`ANDROID_SERIAL=emulator-5558 ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=rs.chimera.android.AppUiNavigationInstrumentedTest` 在 API 36 x86_64 `CMFA_ProxyParityAPI36` 临时 AVD 上通过，26/26 项通过；`svc power stayon true` 后确认 `stay_on_while_plugged_in=15` 且 `mWakefulness=Awake`。GitHub CI run 39700416292 中 API 36 x86_64 模拟器上的全部 88 项 instrumentation tests 及其余 CI 检查通过。
- 关联独立事件（用于累计出现次数）：无
- 是否提议升级治理规范及审批链接：否

### LESSON-20261022-003: CI Android SDK 下载中断且无重试

- 发生/确认时间（含时区）：2026-10-22，Asia/Shanghai
- 模块：CI / Android SDK
- 严重度：Low（CI 预备步骤失败，未运行代码检查；没有应用数据影响）
- 状态：Verified
- Issue、PR、commit、CI 运行或复现证据：[失败 CI run 39699535693](https://github.com/MFSGA/AChimera/actions/runs/39699535693)，完整通过的[修复验证 CI run 39700416292](https://github.com/MFSGA/AChimera/actions/runs/39700416292)
- 环境：GitHub Actions `ubuntu-24.04`，Android SDK command-line tools
- 预期行为：Android SDK 包暂时安装失败时可有限重试；持续失败时仍让 CI 明确失败。
- 实际失败与可复现步骤：在 `Configure Android SDK` 中安装 SDK 包时，Android Emulator 包下载至约 21% 后报告 `Premature EOF` 并以退出码 1 结束；Rust/Android 质量检查和测试步骤均未运行。
- 根本原因及证据（仍存疑点需注明）：下载流意外提前结束是日志中直接确认的现象。缺少失败后重试是工作流可恢复性缺口；底层网络为何中断尚不能由该日志确认。
- 修复改动及其归属：在 CI SDK 安装脚本中为整组固定 SDK 包安装增加最多 3 次尝试，失败间隔为 15 秒、30 秒；最终仍失败则返回错误，不跳过后续步骤。
- 预防措施：对 SDK 包安装失败有限重试并保留失败门禁；完整 GitHub CI 验证重试步骤及其后的全部质量检查和 instrumentation tests。
- 复验命令、场景和真实结果：`python3 .github/check_action_pins.py`、`git diff --check`、抽取后的 Bash `bash -n` 语法检查及重试成功/最终失败的本地故障注入均通过。GitHub CI run 39700416292 中 SDK 配置在首次尝试成功，Rust 格式、Clippy、测试、UniFFI 绑定、Android quality、Debug APK、KVM、API 36 x86_64 模拟器和全部 88 项 instrumentation tests 均通过；实际重试路径由本地故障注入覆盖。
- 关联独立事件（用于累计出现次数）：无
- 是否提议升级治理规范及审批链接：否

### LESSON-20261028-001: 代理过滤后回退组没有同步到记忆状态

- 发生/确认时间（含时区）：2026-10-28，Asia/Shanghai
- 模块：Meta UI / 代理页导航状态
- 严重度：Medium（仅影响代理页组导航偏好；没有修改代理节点选择或配置）
- 状态：Verified
- Issue、PR、commit、CI 运行或复现证据：在本机 `emulator-5558` 上复现；过滤隐藏当前“延迟最低”组后，界面切换到首个可见组，但 `shared_prefs/metacubex_ui.xml` 中 `proxy_last_group` 仍为旧组；取消过滤后页面跳回旧组。参考应用 CMFA 在相同操作下保留首个可见组。
- 环境：Android API 36 x86_64 模拟器，1080×1920、420 dpi；参考基线 `ref/ClashMetaForAndroid@3cc102aab3f251ef460a3b6e2835b6c1eb581e73`。对比截图保存在仓库外，未包含订阅 URL 或节点凭据。
- 预期行为：过滤隐藏当前组时切换到首个可见组并记住它；取消过滤后继续停留在该组。
- 实际失败与可复现步骤：在代理页选中“延迟最低”标签，打开溢出菜单启用“Not Selectable”，页面显示首个可见标签；随后取消过滤，页面又回到“延迟最低”。
- 根本原因及证据：`ProxyDesign.updateSelectableFilter` 从缓存的 `currentGroupIndex` 取当前组名；页数据变更后该索引可能落后于 `ViewPager2.currentItem`。本地界面已显示回退组时，偏好文件仍记录被隐藏组，证明该状态源不一致。
- 修复改动及其归属：过滤切换改用 `ViewPager2.currentItem` 对应的显示组，再按可见组决定要记忆的组名；未修改过滤规则、代理 backend 或核心配置。
- 预防措施：增加按实际 pager 页索引解析组名的策略测试，覆盖过滤隐藏当前页、切到首个可见页及取消过滤后的完整序列。
- 复验命令、场景和真实结果：`./gradlew :app:testDebugUnitTest --tests 'rs.chimera.android.ui.metacubex.design.ProxyDisplayPolicyTest'`、`./gradlew :app:ktlintCheck`、`./gradlew :app:installDebug` 均通过；在 5558 上实测过滤开启后显示并保存“上网入口”，关闭过滤后仍停留“上网入口”。未运行 instrumentation tests。
- 关联独立事件（用于累计出现次数）：无
- 是否提议升级治理规范及审批链接：否

### LESSON-20261028-002: 本机模拟器代理分页时宿主 QEMU 崩溃

- 发生/确认时间（含时区）：2026-10-28 23:13、23:16、23:22，以及 2026-10-29 01:35、02:16:49、02:37:58，Asia/Shanghai；01:35 事件在 `coredumpctl list` 中记为 01:35:21、`coredumpctl info` 元数据记为 01:35:19；02:16、02:37 两次事件分别由 PID `748266`、`757448` 的 `coredumpctl info` 记录
- 模块：本机 Android 模拟器 / Meta UI 视觉验证
- 严重度：Medium（阻断模拟器分页验证；最近一次恢复启动显示较旧的应用/配置状态，之后通过重新安装并导入测试配置恢复了代理页验证环境；未影响仓库或远端数据）
- 状态：Mitigated
- Issue、PR、commit、CI 运行或复现证据：本机 `coredumpctl` 记录 QEMU PIDs `582176`、`588059`、`594806` 均以 `SIGSEGV` 退出；时间分别为 2026-10-28 23:13:01、23:16:04、23:22:42 CST，与三次父组分页操作尝试在时间上对应。2026-10-29，PID `620358` 再次以 `SIGSEGV` 退出；`coredumpctl list` 记为 01:35:21 CST，而 `coredumpctl info` 元数据记为 01:35:19 CST。当时在代理页执行了两次横向分页手势后 ADB 脱机。02:16:49，PID `748266` 也以 `SIGSEGV` 退出；其命令行指向 AVD `chimera-ui-rollback-36`，当时在 CMFA 代理页点选第二个组标签后 ADB `emulator-5560` 脱机，模拟器会话以退出码 139 结束。02:37:58，PID `757448` 以 `SIGSEGV` 退出；其命令行指向 AVD `chimera-ui-alignment-36.6`，当时在 CMFA 代理页先横向滚动组标签、再点选父组标签，随后对 `emulator-5562` 的 ADB 命令返回 `error: closed`。这些都是时间顺序证据，不能证明操作导致 QEMU 崩溃。同一 AVD 另有 2026-10-28 23:08:21 的 PID `564872` 崩溃，但没有可核实证据将其与代理操作联系，因此不纳入已记录的操作邻近事件。
- 环境：Android Emulator 36.5.11 与 36.6.11，Android API 36 x86_64；截图会话使用 1080×1920 显示覆盖，最新会话另设 440 dpi。36.5.11 会话曾采用软件渲染；PID `757448` 的 QEMU 命令行未记录 GPU 模式，不能据此确认 36.6.11 会话的渲染方式。较新的事件使用独立 AVD `chimera-ui-rollback-36`（`emulator-5560`，36.5.11）和 `chimera-ui-alignment-36.6`（`emulator-5562`，36.6.11）；此前崩溃进程命令行还记录 AVD `CMFA_Settings_5558`，恢复时使用过 `chimera-api36`。现有证据不能确认此前各事件运行于同一 AVD。避免记录实际配置的名称、订阅链接、配置正文或节点凭据。
- 预期行为：点击父组标签后代理页切换到对应页面并可通过 ADB 截图；模拟器和 ADB transport 保持在线。
- 实际失败与可复现步骤：在代理页向父组标签发送 `adb -s emulator-5558 shell input tap 430 273`；三次中输入命令均返回成功，随后 ADB 设备不可用，并在相近时间出现对应 QEMU `SIGSEGV` coredump，导致截图命令无法完成。三个尝试分别使用 `-gpu off`、`-gpu swiftshader`、`-no-window -gpu software -feature -Vulkan` 启动。新事件中，在 `emulator-5560` 上对 CMFA 代理页第二个组标签执行一次 `adb shell input tap 470 323` 后，下一条设备命令报告 offline；会话退出码为 139，PID `748266` 的 QEMU coredump 时间记为 02:16:49 CST。最新事件中，在 `emulator-5562` 的 CMFA 代理页执行一次 `adb shell input swipe 980 325 360 325 400` 后设备仍在线，随后执行 `adb shell input tap 980 325` 返回 `error: closed`；`coredumpctl info 757448` 记录该进程于 02:37:58 CST 以 `SIGSEGV` 退出。点击与退出在时间上邻近，无法证明因果。
- 根本原因及证据（仍存疑点需注明）：确认崩溃进程是宿主 `qemu-system-x86_64`；coredump 的符号化栈信息不足（只有未解析的首帧）。现有证据只建立输入操作、ADB 脱机与 QEMU 崩溃的时间顺序，不能证明点击导致崩溃，也无法判断是模拟器渲染、输入处理或其他底层缺陷；不能归因于应用代码。
- 修复改动及其归属：模拟器底层崩溃尚无修复。2026-10-29 在恢复时可用的 `chimera-api36` AVD 上使用了 `-no-snapshot-load`；启动后检查 `pm path rs.chimera.android.dev` 无输出。随后以普通 `./gradlew :app:installDebug` 安装（未清除应用数据）并启动应用；应用配置列表显示较旧的状态，保留了恢复后仍可见的既有测试配置，但此前的 Chimera 测试配置未出现。之后将已授权的测试订阅重新导入为独立配置并激活，恢复了代理页验证环境和 VPN。现有证据无法证明启动参数是状态回退的唯一原因，也不能据此断言其他应用数据已丢失。
- 预防措施：本机 Android Emulator 36.5.11 与 36.6.11 上的代理页组标签/分页操作都出现过相邻的宿主 SIGSEGV 事件；在获得更稳定的宿主模拟器环境前，先用源码和 JVM 单测核验，暂停重复、高频触发该交互的操作。更换模拟器版本或新建独立 AVD 均不能视为已绕过问题。QEMU 异常退出后，优先尝试默认快照恢复；若要使用 `-no-snapshot-load`，先确认用户数据可恢复并检查当前快照，不假定冷启动会保留最新应用状态。重装或重新导入前先核对应用包与配置清单，保留已有配置、不覆盖；对比截图继续保存在仓库外。
- 复验命令、场景和真实结果：此前重复的 `adb -s emulator-5558 shell input tap 430 273` 后可在 `coredumpctl list` 中观察到宿主 `SIGSEGV`；本次两次横向分页尝试后 ADB 脱机并出现 PID `620358`。在独立 AVD `chimera-ui-rollback-36` 点击 CMFA 代理组标签后，ADB 脱机，`coredumpctl info 748266` 确认 QEMU `SIGSEGV`、AVD 名和不可符号化栈帧。之后在独立 AVD `chimera-ui-alignment-36.6` 的 CMFA 代理页滚动标签并点选组标签，ADB 返回 `error: closed`，`coredumpctl info 757448` 确认 QEMU `SIGSEGV`、Emulator 36.6.11、AVD 名及不可符号化栈帧；未重启或清除这两个 AVD 数据。此前恢复时 `./scripts/start-emulator.sh CMFA_Settings_5558` 因本机没有该 AVD 名而安全退出；随后在 `emulator-5558` 启动当时可用的 `chimera-api36`，等待 `sys.boot_completed=1`，`installDebug` 成功。重新导入并激活测试配置后主页显示服务运行，`dumpsys vpn_management` 为 `Active vpn type: 1`。代理节点切换即时/稳定截图仍保存在仓库外；源码对照和 JVM 单测不能证明宿主崩溃已修复。
- 关联独立事件（用于累计出现次数）：无
- 是否提议升级治理规范及审批链接：否

### LESSON-20261231-001: 同一工作区并发 Gradle 构建争用 Kotlin 增量缓存

- 发生时间为 2026-12-31 02:52（Asia/Shanghai），影响本地 Android Debug 构建。严重度 Low，状态 Verified。
- 在 JDK 25、Gradle 9.4.1 环境中，一个进程仍在构建 Debug APK 和测试 APK 时，另一个进程从同一工作目录启动过滤后的 `:app:testDebugUnitTest`。两个进程都执行了 `:app:compileDebugKotlin`，日志均报告 `Storage ... is already registered`、`Could not close incremental caches`，随后回退到独立编译。冲突路径位于 `app/build/kotlin/compileDebugKotlin/cacheable`。
- 两次编译共享增量缓存。本次停止重叠的测试命令，等待前一构建退出，随后串行执行验证。没有清除用户缓存或修改项目编译参数。复验使用默认增量设置运行 `./gradlew --offline --max-workers=3 :app:assembleDebug :app:assembleDebugAndroidTest ktlintCheck testDebugUnitTest lintDebug --continue`，构建成功，713 项 JVM 测试通过。
- 后续将同一模块的构建和测试任务交给一次 Gradle 调用调度，或等待前一构建退出。没有关联事故，不提议改变治理规范。

### LESSON-20270101-001: 订阅下载错误和重定向请求头带出地址

- 2027-01-01，Asia/Shanghai。模块为 Rust FFI 下载器。严重度 High，状态 Verified。
- 在 Linux 宿主机运行 `util_tests::failed_download_does_not_expose_subscription_credentials`，让回环服务器把带虚构密钥的请求重定向到包含另一密钥的路径，再返回无效响应。期望错误文本和后续请求头都不携带订阅地址。
- 修复前分别复现了错误文本含目标路径和查询参数、第二次请求带有 `Referer`。原因是直接格式化带 URL 的 reqwest 错误，且客户端默认在重定向时附上上一个地址。未使用真实订阅，没有用户凭据实际外泄的证据。
- 在 `uniffi/chimera-ffi/src/util.rs` 中清除请求错误关联的网址并关闭自动 `Referer`。保留超时、HTTP 状态及跳转上限提示。依赖来源头的站点可能拒绝请求。
- `util_tests.rs` 同时检查错误消息、回环请求头和失败时不落盘。运行 `RUSTC_BOOTSTRAP=1 cargo test --offline --manifest-path uniffi/Cargo.toml -p chimera-ffi --locked`，74 项通过，包括正常跳转和跳转上限用例。
- 未发现关联独立事件，未提议变更治理规范。

### LESSON-20270101-002: 订阅重试等待时间超过更新间隔

- 2027-01-01，Asia/Shanghai。订阅自动更新，严重度 Medium，状态 Verified。
- 在 `ProfileAutoUpdatePolicyTest.repeatedFailuresNeverDeferOneProfileBeyondItsOwnInterval` 给 15、45、1440 分钟三个订阅各预置 3 次失败，再让下一次自动更新失败。原先三条记录的最早重试时间都是 120 分钟后，短间隔订阅即使按时唤醒也会被跳过。
- `ProfileAutoUpdateRunner` 没有把每条订阅的间隔传给失败策略，退避只受固定 5 小时上限约束。参考 MetaCubeX 的 `a4d06cee`，新失败记录使用订阅间隔和 5 小时中的较小上限。保留原有来源校验和已保存的等待状态，计数和时间戳达到上限时防止回绕。
- 修复前两个新增测试失败。修复后运行 `./gradlew :app:testDebugUnitTest --tests '*ProfileAutoUpdatePolicyTest' --tests '*ProfileUpdateIntervalPolicyTest'`，36 项通过。
- 在独立 API 36 x86_64 模拟器中，三个本地订阅各收到一次 HTTP 503。系统任务写入的第 4 次失败重试间隔分别为 15、45、120 分钟。使用 adb 的 run-as 逐个回读三份 YAML，与测试初始化字节逐一比较，内容相同。通过 `cmd jobscheduler run -f` 提前触发同一任务时，三个订阅都被跳过，服务端未新增请求。未测量系统在自然到期后的实际唤醒时间。
- 未发现关联独立事件，未提议变更治理规范。

### LESSON-20270102-001: 配置输入弹窗测试误触 Gboard 设置

- 2027-01-02，Asia/Shanghai。Android instrumentation，严重度 Medium，状态 Mitigated。
- [CI 测试报告](https://github.com/MFSGA/AChimera/actions/runs/53123485010/artifacts/18395961074)中，`ProfileInputDialogsInstrumentedTest` 输入空白名称后点击取消，第二次打开弹窗时抛出 `NoActivityResumedException`。
- 该用例的 logcat 记录了 10:22:05.557 点击 `android:id/button2`，71 毫秒后 Gboard 收到工具栏设置点击。随后 `MetaMainActivity` 暂停，Gboard 的 `SettingsActivity` 进入前台。与 LESSON-20261022-002 不同，保持屏幕唤醒无法避免输入法接收点击。
- 名称、URL、更新间隔三个测试在点击取消前收起软键盘，再等待原输入框脱离窗口。重新打开弹窗会主动关闭旧弹窗，必须在此之前验证取消生效。保留原有输入校验和取消后数据不变的断言。
- 本地 API 36 x86_64 Pixel 2 模拟器使用 Google Play 镜像和 Gboard。运行 `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.capturePropertiesFailureScreenshot=true`，XML 报告 137 项通过、6 项按默认配置跳过。日志中键盘先隐藏，随后点击取消。开启 `show_ime_with_hard_keyboard` 后用 `am instrument` 连续执行该测试类三轮，12 次均通过。尚待 GitHub 托管环境复验。

### LESSON-20270102-002: 显式监听器未遵守应用的局域网限制

- 2027-01-02，Asia/Shanghai。升级至 Chimera_Client v0.34.0 时在本地发现，严重度 High，状态 Verified。
- 在 `listeners` 声明两个 `tunnel`，分别指定 `allow-lan: true` 和 `false`。将 Android 端的“允许局域网连接”关闭。修复前，`load_runtime_config` 输出的第一个监听器仍允许局域网连接。没有已发布版本发生未授权访问的证据。
- [新核心按监听器初始化访问权限](https://github.com/MFSGA/Chimera_Client/blob/e24be08af2ad532d63af73c61af06e2e2e4d0d3d/clash-lib/src/app/inbound/manager.rs#L30-L45)。`apply_listener_defaults` 原本只覆盖顶层开关，现改为在应用关闭局域网访问时同时收紧显式监听器，应用开启时保留单项限制。原配置文件不变。
- Linux 下执行 `RUSTC_BOOTSTRAP=1 cargo test --manifest-path uniffi/Cargo.toml -p chimera-ffi --locked explicit_listeners_respect`。修复前用例失败，修复后两种应用开关与两种监听器设置的四个组合均符合预期。
- 在 API 36 x86_64 临时模拟器中启动真实核心，为两个 TCP 隧道分别设置允许和禁止局域网访问，均监听 `127.0.0.1`。客户端绑定源地址后用 `getsockname` 验证。以 `127.0.0.1` 为源时两端均能转发。以 `127.0.0.2` 为源时，应用开关关闭后两端均拒绝转发，开启后仅允许共享的监听器能转发。该验证只覆盖模拟器回环地址，未使用其他局域网设备。
