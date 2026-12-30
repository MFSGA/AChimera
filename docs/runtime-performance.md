# 运行时性能回归

## 调度与控制器

运行 `./gradlew :app:testDebugUnitTest --tests '*RuntimeTelemetryObserverTest'`。测试用协程虚拟时钟推进一天，模拟无订阅、代理面板、首页、首页与动态通知同时显示、后台亮屏通知，以及通知取消后的空闲期。计数对应立即返回的模拟控制器。真实请求会占用时间，因此设备上的调用次数可能更少。切换发生在两个采样点之间，避免对同一毫秒内不同协程的调度次序作假设。

运行 `RUSTC_BOOTSTRAP=1 cargo test --manifest-path uniffi/Cargo.toml -p chimera-ffi --locked controller_transport`。本地 Unix socket 分别模拟无响应头和响应体中断，检查请求按时结束、连接释放、错误信息不含路径。

## Android 设备采样

使用允许占用 VPN、没有留存数据的独立测试设备。测试会安装 Debug 应用、建立 VPN、创建并删除临时配置。先指定 `ANDROID_SERIAL` 并核对目标设备。以下命令适用于 API 36 x86_64 临时模拟器。

```sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell appops set rs.chimera.android.dev ACTIVATE_VPN allow
adb shell am instrument -w -r -e realCoreRestart true -e idleSamples 6 \
  -e class rs.chimera.android.ProxySelectionRestartInstrumentedTest \
  rs.chimera.android.dev.test/rs.chimera.android.ChimeraAndroidTestRunner
```

- `idleSamples` 默认 0。正数表示启动后预热 5 秒，随后每 10 秒采一次。输出进程 CPU 时间、窗口实际时长、PSS 和原生堆分配量。启动耗时从请求启动至后端报告 RUNNING，不包含应用冷启动。每轮结束还会重载、停止并重启，检查节点选择和资源复用。
- 将 `-e idleSamples 6` 换为 `-e benchmarkNodes 100`、`500` 或 `1000`，测试合成的本地 SOCKS5 节点列表。检查组成员数，记录六次完整组读取耗时。首轮单独观察，其余五次取中位数。这里测量控制器与后端转换，不测 UI 绘制、代理握手或公网吞吐。
- 对比前后保持同一模拟器、核心版本、屏幕和通知设置。模拟器 PSS 受共享页分摊和编译缓存影响，不能用一次短测判定泄漏。CPU 时间只反映应用进程消耗。实际耗电和唤醒应在同一实体设备上控制电量、屏幕、信号和业务流量，记录相同时间段的 Battery Historian 或 Perfetto 数据。
- 8 小时和 24 小时持续运行可分别设置 2880 和 8640 个窗口，另计预热和采样开销。对照首尾稳定区间的内存、CPU、服务状态与重启结果。虚拟时间回归只验证调度，不替代持续运行。

## 本次节点规模验证

基线为 AChimera `dd9c46f22` 对应的升级版核心代码，编译基线 APK 时尚未创建该提交。对照组和优化组均使用 Chimera_Client v0.32.2，在同一台 API 36 x86_64 模拟器上依次运行。每个规模仅启动一轮，先测基线再测优化组。下表为去掉首次读取后的五次中位数，单位为毫秒。

| 节点数 | 基线 | 优化组 |
| ---: | ---: | ---: |
| 100 | 41.04 | 39.79 |
| 500 | 20.12 | 24.51 |
| 1000 | 33.29 | 25.24 |

六轮均通过组成员数、运行时重载和重新启动后的节点选择检查。样本中有快有慢，不能推断大列表普遍加速。主要优化目标是避免没有使用者时反复请求整个代理组列表。

## 本次空闲采样与亮灭屏对照

采用同一台 API 36 x86_64 模拟器（2 核、2048 MiB、软件渲染），启动 Meta 首页，动态流量通知保持默认开启。测试配置仅包含 DIRECT 和 REJECT，没有手动发起业务流量。两版各采 18 个连续窗口，在第 6、12 个窗口结束后分别执行 `adb shell input keyevent KEYCODE_SLEEP` 和 `adb shell input keyevent KEYCODE_WAKEUP`，唤醒后执行 `adb shell wm dismiss-keyguard`。切屏前后均检查系统 VPN 状态。下表每段累积约 60 秒，CPU 为应用进程用时总和，PSS 与原生堆为各段 6 次采样中位数。

| 场景 | 基线 CPU ms | 优化组 CPU ms | 基线 PSS MiB | 优化组 PSS MiB | 基线原生堆 MiB | 优化组原生堆 MiB |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 亮屏 | 440 | 648 | 245.22 | 244.42 | 24.59 | 24.45 |
| 熄屏 | 458 | 186 | 239.34 | 243.70 | 24.05 | 23.98 |
| 唤醒 | 3875 | 937 | 240.76 | 244.46 | 24.51 | 24.42 |

两组均在熄屏及唤醒后观测到活动 VPN，完成重载、重启和节点恢复。结束时无活动 VPN。启动至 RUNNING 的单次用时分别为 589 和 1807 毫秒。宿主机同期负载变化很大，基线唤醒段和优化组启动段尤其明显。另一次独立亮屏短测中，基线与优化组 CPU 时间分别为 556 和 310 毫秒，变化方向与表中亮屏段相反。因此不能得出启动更快、内存减少或耗电下降的结论。

可重复的改善体现在请求数量。以即时响应和默认周期计算，动态通知与页面同时订阅时，原本每小时分别请求 3600 和 1200 次流量摘要。虚拟时钟测试验证共享后合计 3600 次，同一流量总量也能连续通知。后台无订阅的 12 个虚拟小时内，三项周期请求均未增加。未进行 8 或 24 小时的实体设备续航测试。
