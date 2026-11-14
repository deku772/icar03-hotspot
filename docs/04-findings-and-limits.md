# 04 实测记录、已完成与未完成

## 关键实测证据

### 开机自启（2026-11-14 21:39 冷启动）

```
21:39:31.579  MARK constructed
21:39:35.770  ActivityManager: Sending BOOT_COMPLETE user #0
21:39:37.240  ... com.chery.carsettingmodule.CarSettingModuleInitHelper$1.run:30 → startService
21:39:37.997  android.hardware.wifi@1.0-service: Adding interface handle for wlan1
21:39:38.023  WifiService: handleWifiApStateChange currentState=12 previousState=11 ifaceName=wlan1
21:39:38.064  com.icar03.hotspot.A11yService$4 ← WIFI_AP_STATE_CHANGED   (APP 已收到广播)
21:39:38.093  APP 打开 WIFI_TETHER_SETTINGS（比 ENABLING 晚 70ms，不是 APP 开的）
21:39:38.641  adding TetheringInterfaceStateMachine for: wlan1
21:39:38.643  [wlan1] InitialState got CMD_TETHER_REQUESTED
21:39:38.669  wlan1 TETHERED 192.168.42.43/24
21:39:38.693  SET master tether settings: ON
21:39:55.094  pid 2270 com.mengbo.usercenter: onSubjectChange method = onOpenWifiAp
21:39:55.201  pid 5196 com.tencent.weixiniot: WeCarFramework setWifiApInfo {"status":"1", ...}
```

即 `BOOT_COMPLETE` 后约 **2.25 秒**系统就把 SoftAP 拉到 ENABLING。

### 事件驱动自动关闭

```
[APSTATE] 收到 android.net.wifi.WIFI_AP_STATE_CHANGED wifi_state=13 实际热点=开 模式=off
[AUTO] 检测到系统开机自启热点 → 立即关闭（事件驱动，无轮询）
[AUTO] 自动关闭结果 = [OK] 已关闭
```

最终 `dumpsys connectivity`：

```
Tether state:
  Upstream wanted: false
  Current upstream interface(s): null
```

### v0.4 冷启动漏关（真实故障）

21:39 车机冷启动时，v0.4 的事件驱动**失败**：

```
21:39:38 [APSTATE] 收到 android.net.wifi.WIFI_AP_STATE_CHANGED wifi_state=12 实际热点=开 模式=off
21:39:38 [APSTATE] 收到 android.net.wifi.WIFI_AP_STATE_CHANGED wifi_state=13 实际热点=开 模式=off
21:39:42 [AUTO] 自动关闭结果 = [FAIL] 未能关闭，详见通道日志
```

之后没有 `wifi_state=10/11` 的关闭记录；系统侧 `wlan1 - TetheredState`、`Upstream wanted: true`，热点一直开着。
原因：开机瞬间系统设置页未就绪导致首次点击失败，旧的固定 6 秒节流挡掉了后续广播，失败又无重试，
且 `GuardService` 因无障碍已连接提前退出。

### v0.5 修复后真机验证（失败 → 退避重试 → 成功）

```
22:03:41 [BOOT] 开机自检：模式=off 热点=开 无障碍=已连接
22:03:41 [AUTO] 检测到系统开机自启热点 → 立即关闭（事件驱动，无轮询）
22:03:45 [AUTO] 关闭结果 = [FAIL] 未能关闭，详见通道日志
22:03:45 [AUTO] 开机阶段系统设置页可能未就绪 → 4s 后重试（失败退避，非轮询）
22:03:49 [AUTO] 第 2 次重试关闭热点
22:03:50 [AUTO] 关闭结果 = [OK] 已关闭
22:04:01 [BOOT] 开机自检：模式=off 热点=关 无障碍=已连接
```

系统侧复核：

```
  Tether state:
    Upstream wanted: false
    Current upstream interface(s): null
```

`wlan1` 已从 Tether state 消失。另注：用 `am broadcast -a BOOT_COMPLETED` 模拟开机被系统拒绝
（`uid=2000` 无权限），本次自检由安装时的 `MY_PACKAGE_REPLACED` 触发，行为与真实开机一致。

### 模式设置

```
guard-off = OK | 守护模式 = off（事件驱动：热点状态广播即时纠正，零轮询）
```

### 反射通道被拒

```
WifiService: Neither user 10002 nor current process has android.permission.NETWORK_STACK
SecurityException: App not allowed to read or update stored WiFi Ap config (uid = 10002)
setWifiApEnabled 可用签名数 = 0
stopSoftAp 签名数 = 1 / startSoftAp 签名数 = 1
```

### 系统层禁用被拒

```
Security exception: Shell cannot change component state for
  com.chery.carsettings/com.chery.systemsettingmodule.Receiver.BootBroadcastReceiver to 2
Security exception: Shell cannot change component state ... to 3
/system/bin/sh: su: not found
Unknown command: set-component-enabled-setting
```

## 已完成

- [x] 安装并验证 Git Bash / GitHub CLI / GitHub Desktop / platform-tools / JDK17
- [x] 全程 Git Bash，不使用 PowerShell
- [x] 分析 MiAuto：所谓"关热点"只是跳系统设置页；全屏失败是普通 Activity 被车机窗口策略限制
- [x] 分析 Carlink 全屏版：找到隐藏设置面板（首页标题三连击，间隔 < 550ms）、`bootAutoStart`、`supportApConnect` 等
- [x] 实车确认热点由系统 `wlan1` 在开机约 6~7 秒拉起，与 Carlink / MiAuto 无关
- [x] 打通"系统热点设置页 + UI 自动化点击开关"
- [x] 从零搭建无 Gradle 的 APK 构建链
- [x] 明确反射通道被签名权限拒绝的原因
- [x] 无障碍通道成功关/开热点，提供 `[OK]` / `[FAIL]` 反馈
- [x] 从系统界面读回热点名称 / 安全性 / 密码并记忆预填
- [x] UI 按 `deku772/Icar03` 规范重写，截图验证
- [x] "永久关闭"从 3 秒轮询改为事件驱动，实测成功
- [x] 系统设置 APK 反编译：CDEX 识别、baksmali 反汇编 7 个 DEX
- [x] 定位 `BootBroadcastReceiver` / `SystemSettingsService` / `WifiHotspotManager` / `TetheringManager` 调用链
- [x] 确认系统里**没有**"开机自启热点"的用户开关
- [x] 创建公开仓库 `deku772/icar03-hotspot`
- [x] 修复 v0.4 冷启动漏关：失败退避重试 + 开机一次性自检 + 守护服务达标才退出（v0.5），真机复现失败后自动恢复
- [x] 事件驱动重复触发的节流（`autoCorrectBusy` 保证同一时刻只有一条纠正链）
- [x] v0.7 完全静默开关热点：`ConnectivityManager.stopTethering/startTethering` + 一次 `WRITE_SETTINGS` AppOp 授权；事件驱动自动关闭也变为零界面
- [x] v0.8 精简界面：热点图标、开/关按钮置顶、密码明文、内置预设 `iCar 03` / `123456789`、选择跨重启记住
- [x] 固定名称密码实测生效：`setui` 写入后 hostapd 的 SSID 从随机值 `ee9826955ef6` 变为 `iCar 03` / `iCar03-AP`
- [x] **用户重新上电实测**：`WRITE_SETTINGS` AppOp 授权与固定名称密码**跨开机均保持**，无需每次重写
- [x] v0.9 应用图标：`tools/gen_icon.py` 生成 PNG，`android:icon="@drawable/ic_launcher"` 引用，aapt2 打进 APK

## 未完成 / TODO

- [ ] **真正从系统侧禁用开机自启**：无 root / 无系统签名 / `pm disable` 被拒，尚未实现。当前用事件驱动兜底。
- [ ] 100% 锁定开机瞬间调用 `startSoftAp` 的进程（已有 `CarSettingModuleInitHelper$1.run:30 startService` 强证据，但缺 framework 级调用栈）
- [ ] 排查 `com.mengbo.usercenter` / `com.tencent.weixiniot`（WeCar 投屏框架）是否也有"AP 常开"配置；`onOpenWifiAp` 与 `setWifiApInfo` 日志值得继续追
- [ ] 评估 `cmd package suspend` / `hide`：能冻结包但会废掉整车设置，风险过高，未执行
- [ ] APP `NODE` 控件树日志脱敏（避免明文密码）
- [ ] 利用 `WeCarFramework setWifiApInfo` 日志直接读取 SSID/密码（比无障碍点弹窗更稳）
- [ ] 若未来拿到 root / 系统签名：禁用 `BootBroadcastReceiver` 或 patch `SystemSettingsService`，并把 APP 降级为纯状态管理工具

## 风险提示

- 改 `S56_HQX_03T` 车型属性会同时影响存储查询、显示、地图、语音等大量分支，不建议。
- 冻结 / 隐藏 `com.chery.carsettings` 会让车机设置不可用。
- 修改系统分区需解锁 bootloader 与刷机，可能失去保修。
- 无障碍服务能读取界面文本，请自行评估隐私影响。
