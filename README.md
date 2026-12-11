# iCar 03 热点控制 / icar03-hotspot

针对奇瑞 iCar 03（车机型号 `S56_HQX`，Android 9 / API 28）车机热点的一个独立控制 APP 与配套逆向分析。

目标不只是"点一下关热点"，而是解决：

1. 车机**每次开机都会自动打开热点**，系统设置里没有任何用户可见开关；
2. 第三方 APP 无系统签名权限，无法直接调用 `WifiManager.stopSoftAp()`；
3. 用户希望永久开启 / 永久关闭热点，并记忆热点名称与密码；
4. 自动关闭热点时**不要弹出系统设置界面**、热点名称密码能固定。

> 本地开发版：**APP v1.6**，热点页已拆分为「本次关闭 / 本次开启」与「永久关闭 / 永久开启」；本次操作不改上电策略，下次上电自动恢复。
>
> 最新发布：**APP v1.4（三页侧栏：热点控制 / 语音唤醒 / Root 权限）**。下载：[Releases · v1.4](https://github.com/deku772/icar03-hotspot/releases/tag/v1.4)（`adb install -r iCar03-HotspotControl-v1.4.apk`，沿用同一签名可覆盖升级）。热点部分仍是 v1.0 的形态（应用图标 + 开/关按钮置顶 + 明文预设 + 完全静默关闭 + 打开系统热点设置按钮）。v1.0 与 MiAuto 首页的同名按钮成对配套，供 ROM 差异导致静默通道失效时手动兜底。系统设置的 7 个 DEX 已全部反汇编，确认「车机上根本不存在开机自启热点的用户开关」，并定位到开机广播拉起热点的调用链；但 **无 root / 无系统签名时无法从系统侧真正禁用**，工程上采用事件驱动兜底。详见 [`docs/02-boot-hotspot-re.md`](docs/02-boot-hotspot-re.md)。

---

## 结论摘要（先看这个）

| 问题 | 结论 |
| --- | --- |
| 热点是谁开的 | 不是 CarLink、不是 MiAuto。是系统应用 `com.chery.carsettings` 自己 |
| 什么时候开 | `BOOT_COMPLETE` 后约 2.25 秒（开机约 6~7 秒），`wlan1` SoftAP 被拉起 |
| 有用户开关吗 | **没有**。整个 CarSettings DEX 里中文"自启/热点"只有一句日志 `run: 开机自启` |
| 触发机制 | `BOOT_COMPLETE` → CarSettings 起后台服务 → 反射 `startTethering`；**没有可写的布尔配置项** |
| `stopSoftAp()` 能用吗 | 不能，需要 `NETWORK_STACK` 签名权限 |
| **能静默关吗** | **能**。`ConnectivityManager.stopTethering()` + 一次 `WRITE_SETTINGS` AppOp 授权（v0.7），完全不弹界面 |
| 能固定名称密码吗 | **能**，但只能走系统设置界面写一次（`setui`）；`setWifiApConfiguration()` 是签名权限，反射写不进 |
| 能真正禁用自启吗 | 需要 root / 系统签名 / 改系统分区。`pm disable` 被厂商 shell 策略拒绝，无 `su` |
| 内置预设 | 名称 `iCar 03` / 密码 `123456789`（明文保存、明文展示，首次运行自动写入） |
| 当前方案 | 监听热点状态广播，系统一开就**静默**关掉；开机首次失败自动退避重试；开/关选择跨重启记住 |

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
# 1. 安装 APP：会自动重绑无障碍 + 授予 WRITE_SETTINGS AppOp（静默开关的前提）
./scripts/icar03_app.sh install

# 2. 确认（可选）
./scripts/icar03_app.sh a11y      # 无障碍已连接
./scripts/icar03_app.sh probe     # 静默通道可用
./scripts/icar03_app.sh grant     # 重装/恢复出厂后单独补授权

# 3. 三种模式
./scripts/icar03_app.sh guard-off     # 永久关闭：系统一开热点就静默关掉
./scripts/icar03_app.sh guard-on      # 永久开启
./scripts/icar03_app.sh guard-none    # 恢复系统默认

# 4. 本次手动（暂停自动保持，下次上电恢复原策略）
./scripts/icar03_app.sh once-off
./scripts/icar03_app.sh once-on
./scripts/icar03_app.sh status

# 原始单次开关（不暂停守护；已有永久策略时通常应使用 once-off / once-on）
./scripts/icar03_app.sh off
./scripts/icar03_app.sh on
./scripts/icar03_app.sh silent-off    # 强制只走静默通道，失败也不弹界面
./scripts/icar03_app.sh read          # 从系统设置页读回名称/安全性/密码并预填
./scripts/icar03_app.sh setui "iCar 03" "123456789"   # 把内置预设写入车机（仅此一次显示设置页）

# 5. 看反馈
./scripts/icar03_app.sh result        # 最后一次操作的 [OK]/[FAIL]
./scripts/icar03_app.sh log 60
./scripts/icar03_app.sh grep AUTO     # 自动关闭记录
./scripts/icar03_app.sh sysstate      # 系统侧真实热点状态
```

也可以直接在 APP 界面操作：「本次操作」只影响当前这一次；「上电策略」跨重启保持，点任一永久选项会立即结束本次手动并恢复自动保持。左侧导航 + 状态信息行 + 分段控件，UI 参照 `deku772/Icar03` 的 `UiKit.java` 规范实现。

### 手动授权（如果 ADB 不方便用脚本）

```bash
# 静默开关热点所需（一次即可）
adb shell appops set com.icar03.hotspot WRITE_SETTINGS allow

# 无障碍兜底所需
adb shell settings put secure accessibility_enabled 1
adb shell settings put secure enabled_accessibility_services \
  "$(adb shell settings get secure enabled_accessibility_services | tr -d '\r\n'):com.icar03.hotspot/.A11yService"
```

> 脚本会自动备份原来的无障碍服务列表到 `a11y_backup.txt`，不会覆盖车机原有的歌词/按键服务。
> AppOps mode 持久化在 `/data/system/appops.xml`，重启车机应保留；**重装 APP / 恢复出厂后需重新 `grant`**。

## 开发期 ADB 命令接口

APP 暴露了显式组件 `.CmdReceiver`，方便自动化验证成功/失败：

```bash
adb shell am broadcast -n com.icar03.hotspot/.CmdReceiver \
  -a com.icar03.hotspot.CMD --es cmd off
```

支持：`off` `on` `status` `diag` `a11y` `dump` `read` `setui` `set` `guard-off` `guard-on` `guard-none` `carlink-on` `carlink-off` `clear` `probe` `silent-on` `silent-off`。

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
22:03:45 [AUTO] 关闭结果 = [FAIL] 未能关闭，详见通道日志
22:03:45 [AUTO] 开机阶段系统设置页可能未就绪 → 4s 后重试（失败退避，非轮询）
22:03:49 [AUTO] 第 2 次重试关闭热点
22:03:50 [AUTO] 关闭结果 = [OK] 已关闭
22:04:01 [BOOT] 开机自检：模式=off 热点=关 无障碍=已连接
```

### 真实冷启动验收（用户熄火再上电，22:18）

开机 `22:18:22.581 MARK constructed`，系统在 **22:18:28** 和 **22:18:50** 两次拉起热点，
APP 两次都在 2~3 秒内关闭，且**第一次就成功、未触发退避重试**：

```
22:18:27 [A11Y] [OK] 无障碍服务已连接 / 已注册 3 个热点状态广播
22:18:28 [AUTO] 检测到系统开机自启热点 → 立即关闭（事件驱动，无轮询）
22:18:31 [AUTO] 关闭结果 = [OK] 已关闭
22:18:50 [AUTO] 检测到系统开机自启热点 → 立即关闭（事件驱动，无轮询）
22:18:52 [AUTO] 关闭结果 = [OK] 已关闭
22:18:46 [BOOT] 收到 BOOT_COMPLETED，守护模式 = off
22:19:06 [BOOT] 开机自检：模式=off 热点=关 无障碍=已连接
22:18:46 [GUARD] 事件驱动已接管且状态符合目标 → 巡检服务自行退出，零轮询
```

22:19 之后持续观察到 22:21 无第三次拉起；`Tether state` 中无 `wlan1`、
`Upstream wanted: false`。**真实冷启动验证通过。**

## v0.7：完全静默 + 固定热点名称密码

### 静默开关热点（不再弹出设置界面）

之前必须打开 `WIFI_TETHER_SETTINGS` 让无障碍服务点击开关，所以屏幕上能看到设置页一闪。
反编译车机系统设置 APP 时发现它用的是另一条通道：反射 `ConnectivityManager.mService` 的
`startTethering(int, ResultReceiver, boolean, String)` / `stopTethering(int, String)`。

实测这条路**不需要签名权限**，卡在：

```
ConnectivityManager.enforceTetherChangePermission
  → Settings.checkAndNoteWriteSettingsOperation
  → Settings.isCallingPackageAllowedToPerformAppOpsProtectedOperation
```

也就是 `WRITE_SETTINGS` 的 **AppOps** 检查，`appops set` 一次即可放行：

```bash
adb shell appops set com.icar03.hotspot WRITE_SETTINGS allow
```

授权后 `turn()` 优先走这条静默通道，失败才降级到无障碍/界面点击。
（`icar03_app.sh install` 已自动执行该授权；`probe` 命令可随时探测。）

实测（静默开 → 静默关）：

```
22:32:23 [SILENT] 静默开调用 startTethering(...) → 调用成功
22:32:24 [SILENT] 状态验证：热点=开 → [OK] 静默生效
22:32:32 [SILENT] 静默关调用 stopTethering(int,String) → 调用成功
22:32:33 [SILENT] 状态验证：热点=关 → [OK] 静默生效
```

事件驱动自动关闭也已验证为静默（模拟系统自启，22:39）：

```
22:39:34 [AUTO] 检测到系统开机自启热点 → 立即关闭（事件驱动，无轮询）
22:39:35 [OFF] 通道A2 静默 stopTethering(int,String) → [OK] 已关闭，全程未打开任何界面
22:39:36 [AUTO] 关闭结果 = [OK] 已关闭
```

A11Y 的"请求通过系统开关"记录停在 22:18（v0.5 时代），22:39 没有新增 → 屏幕上什么都没出现。

### 固定热点名称与密码

- 系统层 `WifiManager.setWifiApConfiguration()` 仍被 `WifiServiceImpl` 的签名权限拒绝，
  `WRITE_SETTINGS` AppOp 帮不上，`/data/misc/wifi/` 也不可读 → **反射写不进去**。
- 可行通道：**通过系统设置界面写一次**（APP 的 `setui` / 界面里的「写入车机系统」按钮）。
  这是主动的配置动作，与自动关闭时弹界面是两回事。

```bash
./icar03_app.sh setui "你的热点名" "你的密码"   # 会显示一次设置页
```

实测（22:42）：

```
[SETUI] 点开「热点名称」= true
[SETUI] 名称 写入 = true（值：iCar03-AP）
[SETUI] 密码 写入 = true（8 位）
[SETUI] [OK] 名称与密码已通过系统界面写入
11-14 22:42:10 E hostapd : Using interface wlan1 ... ssid "iCar03-AP"
```

写入前 hostapd 用系统随机值 `ee9826955ef6`，写入后变成 `iCar03-AP`，**配置确实生效**。

> ✅ 已验证（用户重新上电实测）：**静默授权 `WRITE_SETTINGS` AppOp 与固定名称密码跨开机都会保持**。
> 此前每次开机 SSID 变化（`ee98269549b9` → `ee9826955ef6`），是因为从未有过用户自定义配置
> （AOSP 只在配置为空时生成随机默认值）；写入一次后即长期保留，无需每次开机重写。

## v0.9：应用图标（launcher icon）

之前界面里那个自绘图形只是装饰；这里补的是**桌面 / 应用列表里真正的应用图标**。

- `tools/gen_icon.py`（纯标准库，无第三方依赖）生成 192×192 PNG：蓝色圆角方块
  （Icar03 accent `#5C66BF`）+ 白色 WiFi 热点符号（三条同心弧 + 中心圆点），3×3 超采样抗锯齿；
- 资源放在 `app/res/drawable/ic_launcher.png`，Manifest 用 `android:icon="@drawable/ic_launcher"` 引用；
  `aapt2 compile --dir res` 会自动打进 APK；
- 重新生成：`python tools/gen_icon.py ../app/res/drawable/ic_launcher.png 192`。

> 界面布局未再改动：顶部图标、置顶的开/关按钮、明文预设都保持 v0.8 的样子。

## v0.8：精简界面

按用户要求把界面砍到最少，`MainActivity` 整体重写：

1. **顶部 WiFi 热点图标**：`HotspotIcon` 用 Canvas 自绘（三条弧线 + 中心圆点），不依赖任何 drawable 资源；
2. **「关闭热点」/「开启热点」两个按钮置顶**，抬手就能点到；
3. 状态卡：`当前状态` + `已记住：永久关闭（下次上电自动关）`；
4. 预设卡：`名称 iCar 03` / `密码 123456789`，**密码明文，无星号无圆点**，点行可修改；
5. 底部：恢复系统默认 + 版本。

内置预设由 `HotspotCtl.ensurePreset()` 首次运行写入 SharedPreferences（只写一次，不覆盖用户后来改的值）。
点按钮 = `setMode()` 记住选择 + 启动 `GuardService` + 异步 `HotspotCtl.turn()`；
**关闭走静默通道，屏幕上不会出现任何界面**。界面每 2 秒刷新一次文字，仅 UI，不是控制轮询。

> 按钮原本放在底部会被车机窗口挤出首屏，v0.8 提到顶部后不再需要滚动。

## v1.7：Root 加固——从源头禁用开机自启

- 热点页新增「Root 加固」区：用 root 执行 `pm disable-user` 禁用 `BootBroadcastReceiver`，
  系统开机后不再自动拉起 `SystemSettingsService`，热点从源头不会启动。
- 与现有事件驱动静默关闭形成双保险：即使 root 禁用失效（如系统更新重装），
  事件驱动仍会在热点开启后毫秒级关闭。
- 手动开关不受影响：「本次开启 / 本次关闭」和「永久开启 / 永久关闭」仍走静默通道，
  无需重启车机。
- 新增 ADB 命令 `root-boot-disable` / `root-boot-enable`。

## v1.6：本次手动与上电策略分离

- 热点页新增「本次关闭 / 本次开启」，原来的两个按钮明确标为「永久关闭 / 永久开启」。
- 本次操作写入独立的 `manual_once` 标记，不覆盖 `mode` 中的上电策略；状态广播、开机自检与守护服务都会暂停自动纠正。
- 标记跨 APP 进程回收保留，但在真实 `BOOT_COMPLETED` / `QUICKBOOT_POWERON` 时清除；覆盖安装与关机广播本身不会清除。
- 点任一永久选项或「恢复系统默认」会立即结束本次手动并恢复对应策略。
- 新增 ADB 命令 `once-off` / `once-on`，便于不点界面直接验收。

## v1.4：侧栏加入「语音」与「Root」

下载：[`iCar03-HotspotControl-v1.4.apk`](https://github.com/deku772/icar03-hotspot/releases/download/v1.4/iCar03-HotspotControl-v1.4.apk)（51 KB）。

root 拿到之后，两件日常操作可以并进这个 APP：停/开腾讯语音引擎、开/关 root 通道。
侧栏从单页变成三页，视觉规范不变（`#EBF3F3F3` 侧栏 / `#4DA4A6BD` 卡片 / `#5C66BF` 主色）。

```
热点控制   开/关热点（原 v1.3 逻辑不变）
语音唤醒   关闭语音 / 开启语音
Root 权限  关闭 root / 开启 root
```

### 语音：pm disable-user 才是唯一有效手段

两个包都是 `PERSISTENT`，`kill -9` 会被 AMS 立刻拉起，进程名永远在。

```bash
pm disable-user --user 0 com.tencent.supercar
pm disable-user --user 0 com.tencent.supercaragent
am force-stop  --user 0 com.tencent.supercar
am force-stop  --user 0 com.tencent.supercaragent
```

状态由 PackageManager 持久化（`enabled=3`），重启后仍然停用。
注意：**正在跑的进程杀不掉**，`am force-stop` 对 PERSISTENT 包无效（实测 PID 不变），
内存要等下次上电才彻底释放（453 MB → 68 MB，约省 385 MB）。APP 里的文案按这个事实写。

### Root：两档 + 始终封外网

root 入口是厂商 `mount_nfs.sh` 拉起的 `busybox telnetd`（`[::]:23`，无认证、直接 root）。
`/vendor` 与 `/system` 块层只读，删不掉这个服务，只能用防火墙决定谁能连。

| 档位 | INPUT 外部封堵 | OUTPUT owner 规则 | 谁能连 127.0.0.1:23 |
|---|---|---|---|
| 开启 root | `! -i lo dport 23` DROP (v4+v6) | 无 | 本机所有进程 + adb forward |
| 关闭 root | 同上 | `-m owner ! --uid-owner <本APP uid> -j REJECT` | 只有本 APP（uid 10066） |

两档都封死局域网/蜂窝侧 23 端口；差别只在回环内的准入。
本 APP 的 uid 由 `Process.myUid()` 取，安装后不变（同包同名同签名），所以豁免始终有效。

规则不写盘，`BootReceiver` 在 `BOOT_COMPLETED` 后探测通道（telnetd 由 `late_start` 拉起，
可能晚于广播）再重放，实测重启后第 1 次就连上并落好规则。

### 实现要点：App 侧不需要 su 二进制

`RootSh.java` 直接开 Socket 连 `127.0.0.1:23`，用两个随机标记包住命令输出：

```
export PATH=/system/bin:/vendor/bin:/oemdata/xbin
echo SUXB<rnd>
<cmd>
echo RC=$?
echo SUXE<rnd>
exit
```

telnetd 会把上行输入回显一遍，标记因此出现 4 次；取 `lastIndexOf` 正好落在输出区，
天然跳过回显。IAC（0xff）协商字节必须剥掉（`WILL/WONT/DO/DONT + option`、`SB...SE`），
否则标记串被撕碎。`RC=$?` 给出退出码，供上层判定成功与否。

命令超时默认 15 s —— `pm` 首次调用要拉起 `app_process`，实测能拖到 10 s 以上，8 s 会截断。

### 踩过的坑（实测）

- `iptables -L <chain> | grep -q REJECT` 判定状态不可靠，改成 `iptables -S <chain>` 取规则原文、
  在 Java 侧判 `-j REJECT`。
- `am broadcast -a com.icar03.hotspot.CMD`（隐式）在本 ROM 上不投递，必须显式指定组件：
  `am broadcast -n com.icar03.hotspot/.CmdReceiver -a com.icar03.hotspot.CMD --es cmd ...`
- 新装 APK 处于 `stopped=true`，先 `am start` 打开一次，否则清单里的 receiver 收不到广播。

### 自救通道（重要）

「关闭 root」后 `adb shell /oemdata/xbin/su` 会被 REJECT，这是设计如此。恢复方式：

```bash
# 1) 本 APP 自己（uid 豁免）
adb shell am broadcast -n com.icar03.hotspot/.CmdReceiver \
  -a com.icar03.hotspot.CMD --es cmd root-open
# 2) 打开 APP → Root 权限 → 开启 root
# 3) 重启车机（iptables 不持久，但存档会重放，所以这条只在 APP 已被卸载时才有意义）
```

### 开发期命令

```bash
adb shell am broadcast -n com.icar03.hotspot/.CmdReceiver \
  -a com.icar03.hotspot.CMD --es cmd <cmd>
# root-open | root-locked | root-status | root-raw
# voice-on | voice-off | voice-status
```

## 目录

```
app/         独立 APK 源码（无 Gradle / Android Studio 依赖）
scripts/     Git Bash 助手脚本（安装、授权、命令、日志、截图、CarLink 测试）
tools/       APK / DEX / AXML / ARSC 逆向小工具（纯 Python，无第三方依赖）
docs/        车机环境、系统层逆向、APP 设计、实测记录
```

## 构建 APP

见 [`app/README.md`](app/README.md)。构建链只用 JDK17 + `aapt2` + `dx` + `jarsigner`，不需要 Gradle。

## 相关文档

- [`docs/01-device-and-toolchain.md`](docs/01-device-and-toolchain.md) — 车机环境、权限实测、工具链
- [`docs/02-boot-hotspot-re.md`](docs/02-boot-hotspot-re.md) — **开机自启热点的完整逆向调用链**
- [`docs/03-app-design.md`](docs/03-app-design.md) — APP 架构、四条控制通道、UI 规范
- [`docs/04-findings-and-limits.md`](docs/04-findings-and-limits.md) — 实测证据、已解决与未解决问题

## 已知限制 / TODO

- 真正的系统级禁用自启仍需要 root / 系统签名 / 修改系统分区；当前用静默事件驱动兜底。
- 重装 APP / 恢复出厂后 `WRITE_SETTINGS` AppOp 会重置，需运行 `./icar03_app.sh grant` 重新授权（正常重启不会）。
- 开发期 `NODE` 控件树日志曾可能包含密码框明文，需进一步脱敏。
- 系统自己把 SSID/明文密码写进 logcat（`WeCarFramework setWifiApInfo`），后续可用 adb 直接读取凭据替代无障碍点密码弹窗。
- `WirelessProxy` 的底层触发条件（QNX/MCU 侧）尚未完全确认。

## 免责

修改车机系统设置、系统分区或使用无障碍服务存在风险。本项目仅用于本人车辆的研究与测试，操作前请自行备份，作者不对车机异常负责。
