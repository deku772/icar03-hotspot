# 03 APP 架构与设计

包名 `com.icar03.hotspot`，当前版本 `0.5-boot-retry`（`versionCode=5`）。

## 组件

| 组件 | 职责 |
| --- | --- |
| `MainActivity` | Icar03 规范 UI、状态信息行、模式分段控件、名称/密码输入与预填 |
| `HotspotCtl` | 状态判断、反射调用、结果写入、日志、缓存热点信息 |
| `A11yService` | 无障碍通道：点系统开关、读热点信息、写名称密码、监听 CarLink、监听热点状态广播 |
| `GuardService` | 30 秒兜底巡检；无障碍已连接时**自行退出** |
| `BootReceiver` | 开机 / 应用替换后拉起守护 |
| `CmdReceiver` | 开发期 ADB 命令接口 |

## 三条控制通道

```
通道 A  WifiManager 隐藏 API（反射）
        startSoftAp / stopSoftAp / setWifiApEnabled
        → 实测被 NETWORK_STACK 签名权限拒绝
        → HotspotCtl.reflectionBlocked 置位后不再重复尝试

通道 B  AccessibilityService（主通道）
        打开 com.android.settings.WIFI_TETHER_SETTINGS
        → 找 com.android.settings:id/switch_widget
        → ACTION_CLICK
        → 回读状态验证
        → 实测成功关/开热点

通道 C  仅打开系统设置页
        无障碍未启用时降级：让用户手动点开关
```

`HotspotCtl.turn(Context, boolean enable, boolean quiet)`：

1. 目标状态已满足 → 直接返回 `[OK]`；
2. 通道 A 可用则先试，被拒后永久标记不可用；
3. 走 `A11yService.requestToggle()`；
4. 最多等待 8 秒（quiet 模式 4 秒）回读最终状态；
5. 输出明确的 `[OK]` / `[FAIL]` 并写 `last_result.txt`。

## 从系统界面读取热点信息

反射读 `getWifiApConfiguration()` 被拒，改为用无障碍读取系统热点设置页控件树：

- 热点名称
- 安全性（WPA2 PSK）
- 密码掩码
- 开关状态

点开"热点密码"弹窗后从 `EditText` 读真实密码，保存到 `SharedPreferences`，用于输入框预填。

缓存键：

```
KEY_INFO_SSID
KEY_INFO_SEC
KEY_INFO_PASS_MASK
KEY_INFO_STATE
KEY_INFO_TIME
```

> ⚠️ 开发期 `NODE` 控件树日志可能带出密码框内容，正式发布前需脱敏。

## 事件驱动（取代 3 秒轮询）

v0.3 的 `Handler.postDelayed(this, 3000)` 被明确否决后，v0.4 改为：

```java
// A11yService.registerApStateReceiver()
IntentFilter f = new IntentFilter();
f.addAction("android.net.wifi.WIFI_AP_STATE_CHANGED");
f.addAction("android.net.wifi.WIFI_AP_STATE_CHANGED_ACTION");
f.addAction("android.net.conn.TETHER_STATE_CHANGED");
registerReceiver(apReceiver, f);
```

收到热点已开且模式为 `off` 时：

```java
HotspotCtl.log(c, "AUTO", "检测到系统开机自启热点 → 立即关闭（事件驱动，无轮询）");
boolean ok = HotspotCtl.turn(c, false, true);
```

### v0.5：冷启动失败的三层保险

v0.4 在真实冷启动暴露过一次漏关：开机瞬间系统设置页尚未就绪，首次点击 `[FAIL]`；旧的固定 6 秒节流把后续广播全部挡掉，且 `GuardService` 一见 `A11yService.active()` 就 `stopSelf()`，于是彻底没有兜底。

v0.5 改为（全部由事件 / 失败触发，**不是定时轮询**）：

1. **失败退避重试** `A11yService.autoCorrect(c, attempt)`：同一时刻只跑一条纠正链（`autoCorrectBusy`），失败后按 `4s / 8s / 15s / 30s / 60s` 重试；每次重试前重新确认 `mode == off` 且热点仍开着，成功即停。
2. **开机一次性自检** `A11yService.scheduleBootCheck(c, 20000)`：`BootReceiver` 收到开机 / 应用替换广播后延迟 20 秒检查一次，覆盖广播漏收、无障碍连接晚的情况，只跑一次。
3. **守护服务达标才退出**：`GuardService.check()` 只有在 `A11yService.active()` **且当前状态已符合目标**时才 `stopSelf()`；状态仍不符时不退出，调用 `scheduleBootCheck(c, 0)` 补触发纠正链。无障碍未连接时仍保留原来的 30 秒兜底巡检。

真机验证（v0.5 安装后复现开机失败并自动恢复）：

```
22:03:41 [BOOT] 开机自检：模式=off 热点=开 无障碍=已连接
22:03:45 [AUTO] 关闭结果 = [FAIL] 未能关闭，详见通道日志
22:03:45 [AUTO] 开机阶段系统设置页可能未就绪 → 4s 后重试（失败退避，非轮询）
22:03:49 [AUTO] 第 2 次重试关闭热点
22:03:50 [AUTO] 关闭结果 = [OK] 已关闭
22:04:01 [BOOT] 开机自检：模式=off 热点=关 无障碍=已连接
```

> 注意：`adb shell am broadcast -a android.intent.action.BOOT_COMPLETED` 会被系统拒绝
> （`Permission Denial: not allowed to send broadcast ... from uid=2000`），
> 所以开机自检路径靠 `MY_PACKAGE_REPLACED` 或真实开机广播验证。

> 广播 action 踩过坑：只监听 `WIFI_AP_STATE_CHANGED_ACTION` 收不到，车机实际发的是
> `android.net.wifi.WIFI_AP_STATE_CHANGED`（`wifi_state=12/13`）和
> `android.net.conn.TETHER_STATE_CHANGED`。三者都监听才稳。

## 模式

| 模式 | 行为 |
| --- | --- |
| `off` | 系统一开热点就立刻关（永久关闭） |
| `on` | 热点被关掉就立刻重开（永久开启） |
| `none` | 恢复系统默认 |

### v1.6：本次手动覆盖（仅当前一次上电）

独立的 `KEY_MANUAL_ONCE = "manual_once"` 与上述 `KEY_MODE` 分开保存：

- 点「本次关闭 / 本次开启」先置位并停止 `GuardService`，再串行执行 `turn()`；不会改写原上电策略。
- 标记置位期间，热点状态广播、失败退避重试、开机自检和守护巡检均不自动改回热点状态。
- 标记跨 APP 进程回收保留；真实重新上电由 `BootReceiver` 清除并恢复 `KEY_MODE`。`MY_PACKAGE_REPLACED` 覆盖安装不清除。
- 再次点选任一永久策略或恢复系统默认时，`setMode()` 同事务清除手动标记并立即恢复守护。
- ADB 对应命令为 `once-off` / `once-on`；旧的 `off` / `on` 仍只执行原始开关，不暂停守护。

另有独立开关 `KEY_CARLINK = "auto_off_on_carlink"`：检测到 `com.syncore.carlink` 窗口启动时自动关热点。

## v0.8：精简界面

用户要求精简展示，`MainActivity` 整体重写，只保留：

1. 顶部 **WiFi 热点图标**（`HotspotIcon`，Canvas 自绘三条弧线 + 中心圆点，不依赖 drawable 资源）；
2. **「关闭热点」/「开启热点」按钮置顶**（原来放底部会被车机窗口挤出首屏）；
3. 状态卡：`当前状态` + `已记住：永久关闭（下次上电自动关）`；
4. 预设卡：`名称 iCar 03` / `密码 123456789`，**密码明文**，点行可修改；
5. 底部：恢复系统默认 + 版本。

- 内置预设：`HotspotCtl.ensurePreset()` 首次运行写入 `SharedPreferences`，`KEY_PRESET_DONE` 保证不覆盖用户后来改的值。
- 密码明文：状态区不再展示系统的 `KEY_INFO_PASS_MASK`，只展示预设值；`AlertDialog` 用 `TYPE_TEXT_VARIATION_VISIBLE_PASSWORD`。
- 点按钮 = `setMode()` 记住选择 + 启动 `GuardService` + 异步 `HotspotCtl.turn()`；关闭走静默通道，完全不弹界面。
- 界面每 2 秒刷新一次文字，**仅 UI 刷新，不是控制轮询**。

## UI 规范（参照 `deku772/Icar03` 的 `UiKit.java`）

| 项 | 值 |
| --- | --- |
| 左侧导航宽度 | 345dp |
| 内容区 padding | 48dp / 41dp |
| `icar_action_row_h` | 143dp |
| `icar_info_row_h` | 126dp |
| `icar_corner_card` | 20dp |
| `icar_body1 / body2 / caption2` | 31.75sp / 27.25sp / 22.75sp |
| day accent | `#FF5C66BF` |
| neutral card | `#4DA4A6BD` |
| left bg | `#EBF3F3F3` |
| right gradient | `#F6FCFBFC` → `#F9FDFDFD` → `#FFFFFFFF` |

组件模式：`actionCard` / `infoRow` / `segmented` / `switchCard` / `groupTitle` / `groupDesc` / `IcarSwitch`。

截图验证时修过的问题：

- `EditText` 启动抢焦点导致界面滚到中段 → 增加 `focusAnchor` + `SOFT_INPUT_STATE_ALWAYS_HIDDEN`；
- hint 消失后输入框无标签 → 增加 `inputLabel()`；
- 去掉干扰用的"诊断完成" Toast；
- 未提供无障碍时不能只显示"未连接"，必须给出可操作路径：
  "① 启用无障碍（一键打开系统设置）" + "② 显示 ADB 一键启用命令"。

## 开发期命令接口

```bash
adb shell am broadcast -n com.icar03.hotspot/.CmdReceiver \
  -a com.icar03.hotspot.CMD --es cmd off
```

| cmd | 作用 |
| --- | --- |
| `off` / `on` | 原始单次关 / 开热点，不暂停守护 |
| `once-off` / `once-on` | 仅本次关 / 开，暂停自动保持，下次上电恢复原策略 |
| `status` / `diag` | 状态 / 完整诊断 |
| `a11y` | 无障碍连接状态 |
| `read` | 从系统页读回热点信息并预填 |
| `setui` / `set` | 通过系统界面 / 反射写名称密码 |
| `dump` | 导出当前界面控件树到日志 |
| `guard-off` / `guard-on` / `guard-none` | 设置模式 |
| `carlink-on` / `carlink-off` | CarLink 启动自动关热点 |
| `clear` | 清日志 |

> 隐式广播收不到，必须用 `-n <pkg>/.CmdReceiver` 显式指定组件。

结果文件：

```
/sdcard/Android/data/com.icar03.hotspot/files/last_result.txt
/sdcard/Android/data/com.icar03.hotspot/files/hotspot_log.txt
```
