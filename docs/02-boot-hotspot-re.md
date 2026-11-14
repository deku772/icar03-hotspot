# 02 开机自启热点的系统层逆向

## 现象与排除

重启车机后热点必然自动开启。实测时间线（`dumpsys connectivity`）：

```
21:39:31.579  MARK constructed                       (SystemServer 起)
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
```

即 `BOOT_COMPLETE` 后约 **2.25 秒**（开机约 6~7 秒）系统就把 `wlan1` SoftAP 拉到 ENABLING。
`CarSettingModuleInitHelper$1.run:30` 的 `startService` 与 800ms 后的 AP ENABLING 时间吻合，是 CarSettings 侧最有力的直接证据。

排除项：

- **不是 CarLink**：CarLink 进程当时没运行；ICCOA 热点前缀应为 `DIRECT-ICCOA-*`。
- **不是 MiAuto**：MiAuto 的"关闭热点"实际只是 `startActivity(WIFI_TETHER_SETTINGS)` 跳设置页。
- **不是本 APP**：APP 打开设置页发生在 `21:39:38.093`，比 `21:39:38.023` 的 ENABLING 还晚 70ms。
- 实际 SSID 是系统随机值（如 `ee98269549b9`），密码 `a8a04ee1`。

## 结论一：确实没有用户可见开关

把 `MB_CarSettings` 的 7 个 DEX 全部反汇编后，扫描全部字符串：

- 中文"自启 / 热点 / AP开关 / 热区 / 共享网络"命中的**只有一条**：

  ```
  run: 开机自启
  ```

- `Settings.Global/System/Secure` 中与 AP 相关的键只有 `wifi_ap_channel=0`、`wifi_ap_maxscb=1`、`wifi_saved_state=0`，**没有"开机自启热点"开关键**。

也就是说：这不是"藏在设置里的开关没找到"，而是**厂商根本没有做这个开关**。用户最初的判断是对的。

## 结论二：CarSettings 里的候选开机链路

### 1. `BootBroadcastReceiver`

`classes5.dex` → `com/chery/systemsettingmodule/Receiver/BootBroadcastReceiver.smali`：

```smali
.method public onReceive(Landroid/content/Context;Landroid/content/Intent;)V
    const-string v0, "android.intent.action.BOOT_COMPLETED"
    # invoke-virtual-quick {v0, p2}, vtable@1   ; Intent.equals
    if-eqz p2, :cond_23

    invoke-static {}, Lcom/chery/basemodule/baseui/BaseTabFragment;->isS56HQX_03T()Z
    move-result p2
    if-eqz p2, :cond_23

    new-instance p2, Landroid/content/Intent;
    const-class v0, Lcom/chery/systemsettingmodule/service/SystemSettingsService;
    invoke-direct {p2, p1, v0}, Landroid/content/Intent;-><init>(...)
    # invoke-virtual-quick {p1, p2}, vtable@173  ; startService

    const-string p1, "Vicky"
    const-string p2, "run: \u5f00\u673a\u81ea\u542f"
    invoke-static {p1, p2}, Landroid/util/Log;->e(...)I
:cond_23
    return-void
.end method
```

`dumpsys package` 里对应的两个接收器：

```
com.chery.carsettings/com.chery.carsettingmodule.receiver.BootReceiver
com.chery.carsettings/com.chery.systemsettingmodule.Receiver.BootBroadcastReceiver
```

### 2. 机型判断

`classes4.dex` → `BaseTabFragment.isS56HQX_03T()`：

```smali
invoke-static {}, Lcom/mengbo/mbconfig/PropManager;->getInstance()...
# invoke-virtual-quick {v0}, vtable@21     ; 取车型配置字符串
const-string v1, "S56_HQX_03T"
# invoke-virtual-quick {v1, v0}, vtable@23  ; equals
return v0
```

`SystemSettingModuleInitHelper$1.run()` 里也有同一判断，为 true 时同样 `startService(SystemSettingsService)`。

> 改这个属性理论上能让整机不走 03T 分支，但它同时控制存储查询、显示、地图、语音等大量逻辑，副作用不可控，**不建议**。

### 3. `SystemSettingsService.onCreate()`

```smali
invoke-direct {p0}, ...->createNotificationChannel()V
invoke-direct {p0}, ...->registerUSBReceiver()V
invoke-static {}, Lcom/chery/systemsettingmodule/manager/WifiHotspotManager;->getInstance()...
# invoke-virtual-quick {v2}, vtable@13       ; WifiHotspotManager.init()
```

### 4. `WifiHotspotManager`

```smali
.method public init()V
    invoke-static {}, Landroid/security/KeyStore;->getApplicationContext()...
    const-string v1, "wifi"
    # getSystemService -> WifiManager
    invoke-direct {p0}, ...->registerOperatorWifiAp()V
.end method

.method private registerOperatorWifiAp()V
    invoke-static {}, Lcom/njda/adapter/common/wireless/WirelessProxy;->getInstance()...
    new-instance v2, Lcom/chery/systemsettingmodule/manager/WifiHotspotManager$1;
    # WirelessProxy.init(context, listener)
.end method
```

`WifiHotspotManager.startWifiAp(boolean)` 通过反射拿 `ConnectivityManager.mService` 再调隐藏的
`startTethering(int, ResultReceiver, boolean, String)` / `stopTethering(int, String)`。

### 5. 回调 `WifiHotspotManager$1`

```smali
.method public openAp()V
    invoke-static {}, Landroid/security/KeyStore;->getApplicationContext()...
    const/4 v1, 0x0
    invoke-static {v0, v1}, Lcom/chery/systemsettingmodule/manager/TetheringManager;->startTethering(Landroid/content/Context;I)V
    return-void
.end method
```

`TetheringManager.startTethering()` 里带日志 `----------startTethering-----------`。

### 6. 厂商无线代理

`classes6.dex` → `com.njda.adapter.common.wireless.WirelessProxy`：

- `bindToService()` 用 `Intent(package="com.njda.adapter", action="common.wireless.service")` **bindService**（不是 ServiceManager 服务）。
- `IWirelessManager` AIDL 事务号：

  | code | 方法 |
  | --- | --- |
  | 1 | `registerListener` |
  | 2 | `unRegisterListener` |
  | 3 | `notifyStaDisassociateFromPhone` |
  | 4 | `notifyApStateChange(boolean)` |
  | 5 | `notifyUserChangeAp(boolean)` |

- `notifyUserChangeAp(boolean)` 看起来像"告诉底层用户已手动关闭 AP"的持久化入口，但：
  - **`com.njda.adapter` 在这台车上根本没安装**（`pm list packages | grep njda` 为空）；
  - `service list` 里没有对应 binder 服务；
  - 全部 7 个 DEX 里 **`notifyUserChangeAp` 没有任何调用者**，只有接口定义与代理实现。

  所以这是一条预留的死代码，`service call` 也用不上（它根本不是系统服务）。

## 结论三：还有一条投屏框架链路

开机后的 logcat 显示：

```
21:39:55.094  2270  E  : onSubjectChange method = onOpenWifiAp data =
21:39:55.201  5196  E TaesLog : [WeCarFramework.Main.CastAtomicAbilityApi]setWifiApInfo:
    {"status":"1","ssid":"ee98269549b9","password":"a8a04ee1","qrCode":"...","deviceName":"我的车"}
```

- pid 2270 = `com.mengbo.usercenter`（厂商用户中心）
- pid 5196 = WeCar / 亿连投屏框架

说明车机把 AP 信息通过投屏框架广播出去，用于手机扫码互联。这条链也可能是开机拉起热点的真正驱动方（例如"手机互联"服务默认需要 AP 常开）。

> 附带发现：系统自己把 **SSID 与明文密码写进 logcat**。APP 后续可以考虑从 `setWifiApInfo` 日志直接读取热点凭据，比无障碍点开密码弹窗更稳。

## 尝试过的系统层禁用（全部失败）

```bash
pm disable com.chery.carsettings/com.chery.systemsettingmodule.Receiver.BootBroadcastReceiver
# Security exception: Shell cannot change component state ... to 2
pm disable-user --user 0 <component>
# Security exception: Shell cannot change component state ... to 3
cmd package set-component-enabled-setting ...
# Unknown command
su -c id
# /system/bin/sh: su: not found
```

`cmd package help` 在这台车上确实提供 `suspend` / `hide` / `default-state`，但对象是**整个包**，冻结 `com.chery.carsettings` 会让整车设置不可用，风险过高，未执行。

## 可选的干预点（按风险排序）

| 干预点 | 是否需要 root/签名 | 风险 | 状态 |
| --- | --- | --- | --- |
| 事件驱动：热点一开就立刻关，失败自动退避重试 | 否 | 无 | ✅ 已实现（APP v0.5） |
| `soft_ap_timeout_enabled=1` | 否 | 低 | ✅ 已实现，但只管空闲超时 |
| 改 `S56_HQX_03T` 车型属性 | 视属性可写性 | 高（影响显示/地图/语音） | ❌ 不建议 |
| 禁用 `BootBroadcastReceiver` | 需要系统权限 | 中 | ❌ shell 被拒 |
| 替换/修改系统 APK 或 priv-app 签名 | 需要 | 极高 | ❌ 未做 |
| 定位并关闭 WeCar/投屏框架的 AP 常开配置 | 待查 | 待评估 | 🔍 进行中 |

## 待验证

要 100% 锁定"开机瞬间是谁调用 `startSoftAp`"，需要在重启后立刻抓完整 logcat（含 `WifiService` / `ActivityManager` 的 startService 记录），或在 framework 层加钩子。当前证据足以确定：**没有可写的用户开关，第三方 APP 无法从系统侧禁用自启**，因此工程上采用事件驱动兜底是唯一无侵入方案。
