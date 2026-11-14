# iCar 03 热点控制 / icar03-hotspot

针对奇瑞 iCar 03（车机型号 `S56_HQX`，Android 9 / API 28）车机热点的一个独立控制 APP 与配套逆向分析。

目标不只是"点一下关热点"，而是解决：

1. 车机**每次开机都会自动打开热点**，系统设置里没有任何用户可见开关；
2. 第三方 APP 无系统签名权限，无法直接调用 `WifiManager.stopSoftAp()`；
3. 用户希望永久开启 / 永久关闭热点，并记忆热点名称与密码。

> 当前状态：**APP v0.5 已可稳定工作（事件驱动 + 开机失败退避重试，零轮询）**。系统设置的 7 个 DEX 已全部反汇编，确认「车机上根本不存在开机自启热点的用户开关」，并定位到开机广播拉起热点的调用链；但 **无 root / 无系统签名时无法从系统侧真正禁用**，工程上采用事件驱动兜底。详见 [`docs/02-boot-hotspot-re.md`](docs/02-boot-hotspot-re.md)。

---

## 结论摘要（先看这个）

| 问题 | 结论 |
| --- | --- |
| 热点是谁开的 | 不是 CarLink、不是 MiAuto。是系统应用 `com.chery.carsettings` 自己 |
| 什么时候开 | `BOOT_COMPLETE` 后约 2.25 秒（开机约 6~7 秒），`wlan1` SoftAP 被拉起 |
| 有用户开关吗 | **没有**。整个 CarSettings DEX 里中文"自启/热点"只有一句日志 `run: 开机自启` |
| 触发机制 | `BOOT_COMPLETE` → CarSettings 起后台服务 → 反射 `startTethering`；**没有可写的布尔配置项** |
| 第三方 APP 能直接关吗 | 不能。`startSoftAp/stopSoftAp` 需要 `NETWORK_STACK` 系统签名权限 |
| 可行的控制通道 | 无障碍服务点击系统热点设置页开关（已实测成功） |
| 能真正禁用自启吗 | 需要 root / 系统签名 / 改系统分区。`pm disable` 被厂商 shell 策略拒绝，无 `su` |
| 当前方案 | 监听热点状态广播，系统一开就立刻关；开机首次失败会自动退避重试 |

---

## 车机环境

```
型号          S56_HQX
Android       9 / SDK 28
分辨率        1920x1080, density 141
ADB over TCP  10.181.20.197:5555
service.adb.tcp.port = 5555
ro.adb.secure = 0
root          无（/system/bin/sh: su: not found）
```

系统应用：`/system/app/MB_CarSettings/MB_CarSettings.apk`（包名 `com.chery.carsettings`）。

## 快速开始

全程 **Git Bash**，不使用 PowerShell。

```bash
# 1. 安装 APP 并自动重新绑定无障碍服务
./scripts/icar03_app.sh install

# 2. 确认无障碍已连接
./scripts/icar03_app.sh a11y

# 3. 三种模式
./scripts/icar03_app.sh guard-off     # 永久关闭：系统一开热点就立刻关（事件驱动）
./scripts/icar03_app.sh guard-on      # 永久开启
./scripts/icar03_app.sh guard-none    # 恢复系统默认

# 4. 单次操作
./scripts/icar03_app.sh off
./scripts/icar03_app.sh on
./scripts/icar03_app.sh status
./scripts/icar03_app.sh read          # 从系统设置页读回热点名称/安全性/密码并预填
./scripts/icar03_app.sh setui "iCar03-AP" "12345678"   # 通过系统界面写名称和密码

# 5. 看反馈
./scripts/icar03_app.sh result        # 最后一次操作的 [OK]/[FAIL]
./scripts/icar03_app.sh log 60        # 日志
./scripts/icar03_app.sh grep AUTO     # 过滤自动关闭记录
./scripts/icar03_app.sh sysstate      # 系统侧真实热点状态
```

也可以直接在 APP 界面操作：左侧导航 + 状态信息行 + 分段控件，UI 参照 `deku772/Icar03` 的 `UiKit.java` 规范实现。

### 手动启用无障碍（如果 ADB 不方便）

```
设置 → 无障碍 → 找到「iCar03 热点控制」→ 打开
```

或 ADB 一键：

```bash
adb shell settings put secure accessibility_enabled 1
adb shell settings put secure enabled_accessibility_services \
  "$(adb shell settings get secure enabled_accessibility_services | tr -d '\r\n'):com.icar03.hotspot/.A11yService"
```

> 脚本会自动备份原来的无障碍服务列表到 `a11y_backup.txt`，不会覆盖车机原有的歌词/按键服务。

## 开发期 ADB 命令接口

APP 暴露了显式组件 `.CmdReceiver`，方便自动化验证成功/失败：

```bash
adb shell am broadcast -n com.icar03.hotspot/.CmdReceiver \
  -a com.icar03.hotspot.CMD --es cmd off
```

支持：`off` `on` `status` `diag` `a11y` `dump` `read` `setui` `set` `guard-off` `guard-on` `guard-none` `carlink-on` `carlink-off` `clear`。

每次命令都会把结果写到 `/sdcard/Android/data/com.icar03.hotspot/files/last_result.txt`，日志写到 `hotspot_log.txt`。

## 为什么不是每 3 秒轮询

早期版本用 `Handler.postDelayed(..., 3000)` 巡检，被明确否掉了。v0.4 起改为事件驱动：

- `A11yService` 注册热点状态广播：
  - `android.net.wifi.WIFI_AP_STATE_CHANGED`
  - `android.net.wifi.WIFI_AP_STATE_CHANGED_ACTION`
  - `android.net.conn.TETHER_STATE_CHANGED`
- 收到"热点已开"且当前模式为 `off` 时立即关闭；
- `GuardService` 只在状态**确实达标**且无障碍已连接时自行退出，无障碍不可用时保留 30 秒兜底巡检。

### v0.5 修的坑（真机冷启动实测出来的）

v0.4 在**真实冷启动**时失败过一次：开机瞬间系统设置页还没就绪，第一次点开关 `[FAIL]`；而旧的 6 秒节流把后续广播全挡掉，`GuardService` 又因无障碍已连接提前退出，结果彻底漏关，热点一直开着。

v0.5 加三层保险，**全部是事件/失败触发，不是定时轮询**：

1. **失败退避重试**：`autoCorrect()` 失败后按 4s / 8s / 15s / 30s / 60s 重试，每次重试前重新确认模式与热点状态，成功即停；
2. **开机一次性自检**：`BootReceiver` 延迟 20 秒做一次自检，覆盖广播漏收 / 无障碍连接晚的情况，只跑一次；
3. **守护服务达标才退出**：`GuardService` 发现状态仍不符目标时不退出，补触发纠正链。

真机验证日志（v0.5 安装后复现了开机失败，随后自动重试成功）：

```
22:03:41 [BOOT] 开机自检：模式=off 热点=开 无障碍=已连接
22:03:41 [AUTO] 检测到系统开机自启热点 → 立即关闭（事件驱动，无轮询）
22:03:45 [AUTO] 关闭结果 = [FAIL] 未能关闭，详见通道日志
22:03:45 [AUTO] 开机阶段系统设置页可能未就绪 → 4s 后重试（失败退避，非轮询）
22:03:49 [AUTO] 第 2 次重试关闭热点
22:03:50 [AUTO] 关闭结果 = [OK] 已关闭
22:04:01 [BOOT] 开机自检：模式=off 热点=关 无障碍=已连接
```

系统侧复核：`Tether state` 中 `wlan1` 消失，`Upstream wanted: false`。

## 目录

```
app/         独立 APK 源码（无 Gradle / Android Studio 依赖）
scripts/     Git Bash 助手脚本（安装、无障碍、命令、日志、截图、CarLink 测试）
tools/       APK / DEX / AXML / ARSC 逆向小工具（纯 Python，无第三方依赖）
docs/        车机环境、系统层逆向、APP 设计、实测记录
```

## 构建 APP

见 [`app/README.md`](app/README.md)。构建链只用 JDK17 + `aapt2` + `dx` + `jarsigner`，不需要 Gradle。

## 相关文档

- [`docs/01-device-and-toolchain.md`](docs/01-device-and-toolchain.md) — 车机环境、权限实测、工具链
- [`docs/02-boot-hotspot-re.md`](docs/02-boot-hotspot-re.md) — **开机自启热点的完整逆向调用链**
- [`docs/03-app-design.md`](docs/03-app-design.md) — APP 架构、三条控制通道、UI 规范
- [`docs/04-findings-and-limits.md`](docs/04-findings-and-limits.md) — 实测证据、已解决与未解决问题

## 已知限制 / TODO

- 真正的系统级禁用自启仍需要 root / 系统签名 / 修改系统分区；当前用事件驱动兜底。
- 开发期 `NODE` 控件树日志曾可能包含密码框明文，需进一步脱敏。
- 系统自己把 SSID/明文密码写进 logcat（`WeCarFramework setWifiApInfo`），后续可用 adb 直接读取凭据替代无障碍点密码弹窗。
- `WirelessProxy` 的底层触发条件（QNX/MCU 侧）尚未完全确认。

## 免责

修改车机系统设置、系统分区或使用无障碍服务存在风险。本项目仅用于本人车辆的研究与测试，操作前请自行备份，作者不对车机异常负责。
