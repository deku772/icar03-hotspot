# 01 车机环境与工具链

## 设备

| 项 | 值 |
| --- | --- |
| 车型 / 车机型号 | iCar 03 / `S56_HQX`（厂商内部标识 `S56_HQX_03T`） |
| Android | 9 / API 28 |
| 屏幕 | 1920x1080，density 141 |
| ADB over TCP | `10.181.20.197:5555` |
| `service.adb.tcp.port` | 5555 |
| `persist.adb.tcp.port` | 0 |
| `ro.adb.secure` | 0 |
| root | **无**，`/system/bin/sh: su: not found` |
| 系统设置 APK | `/system/app/MB_CarSettings/MB_CarSettings.apk`（`com.chery.carsettings`） |

## 命令行约定

- **只使用 Git Bash，不使用 PowerShell**（用户明确要求）。
- 涉及 `/system/...`、`/sdcard/...` 等 adb 内部路径时必须：

  ```bash
  export MSYS_NO_PATHCONV=1
  ```

  否则 MSYS 会把路径改写成 Windows 形式导致失败。

- adb 单独 `connect` 后连接可能被回收，建议把 `connect` 与实际命令放在同一条 shell 里：

  ```bash
  ADB=".../adb.exe"; export MSYS_NO_PATHCONV=1
  "$ADB" connect 10.181.20.197:5555 >/dev/null
  "$ADB" -s 10.181.20.197:5555 shell "settings list global | grep wifi"
  ```

- 车机上的 `sh` 对复杂引号/管道敏感；助手脚本用 `sh() { adb shell "$*"; }` 把整条命令当字符串送入。

## 权限实测（为什么不能"直接关热点"）

| 尝试 | 结果 |
| --- | --- |
| `WifiManager.setWifiApEnabled()` | Android 9 上**方法不存在**（反射签名数 0） |
| `WifiManager.stopSoftAp()` / `startSoftAp(WifiConfiguration)` | 方法存在，但 `WifiService: Neither user 10002 nor current process has android.permission.NETWORK_STACK` |
| `getWifiApConfiguration()` / `setWifiApConfiguration()` | `SecurityException: App not allowed to read or update stored WiFi Ap config (uid = 10002)` |
| `cmd wifi stop-softap` | Android 9 无此子命令；shell uid 2000 也被拒 |
| `cmd wifi status` | 不支持 |
| Shizuku 13.5.6 Provider | `Permission Denial: opening provider ... requires android.permission.INTERACT_ACROSS_USERS_FULL`，未采用 |
| `settings put global soft_ap_timeout_enabled 1` | **可用**，但只是"空闲自动关"，不能阻止开机自启 |
| `pm disable` / `pm disable-user` 系统接收器 | `Security exception: Shell cannot change component state ...` |
| `cmd package set-component-enabled-setting` | `Unknown command` |
| `su` | 不存在 |

结论：普通第三方 APP 拿不到 `NETWORK_STACK` / `TETHER_PRIVILEGED` / 系统签名，只能走**用户界面自动化**。

## 可行通道

1. 打开 AOSP 热点设置页：

   ```bash
   am start -a com.android.settings.WIFI_TETHER_SETTINGS
   ```

2. 点击 `com.android.settings:id/switch_widget`：
   - 早期脚本用 `uiautomator dump` 定位坐标 + `input tap`；但 `uiautomator dump` 常报 `ERROR: could not get idle state`。
   - 最终方案：`AccessibilityService` 用 `findAccessibilityNodeInfosByViewId()` + `ACTION_CLICK`，实测稳定。

## 工具链（全部 Git Bash，无 Gradle / Android Studio）

| 工具 | 用途 |
| --- | --- |
| JDK 17（清华 Adoptium） | `javac` / `java` / `jarsigner` / `keytool` |
| `android.jar` | 供 `aapt2 -I`（含 framework `resources.arsc`） |
| `android28.jar`（Robolectric `android-all` 9） | 供 `javac`，含隐藏 API 与常量 |
| `aapt2.exe` | `compile` / `link` 资源与二进制 Manifest |
| `dx.jar` | `.class` → `classes.dex` |
| `jarsigner` | v1 签名（Android 9 可安装） |
| Android SDK Platform-Tools | `adb` |
| `oatdump`（车机自带） | 从 `.odex` 导出系统 DEX |
| baksmali 2.5.2 + dexlib2 + 依赖 | 反汇编 CDEX → smali |

## 反编译的坑：导出的是 CDEX，不是 DEX

```bash
adb shell oatdump --oat-file=/system/app/MB_CarSettings/oat/arm64/MB_CarSettings.odex \
  --instruction-set=arm64 --export-dex-to=/sdcard/dexout --no-disassemble
```

导出文件 magic 是 `cdex001\0`（Compact DEX），header 136 字节，且 `file_size` 字段只表示索引段，真正的数据段在 `data_off` 之后。因此：

- 标准 DEX 解析器读出来全是乱码；
- `dexdump -d` 报 `ERROR: Failed structural verification`；
- 按标准 DEX 偏移写的解析脚本会找不到任何类名。

正确做法：**不要直接喂导出的 CDEX 给 baksmali**，而是把 `.odex` 和同名 `.vdex` 放在同一目录，从 oat 入口进入：

```bash
java -cp "$CP" org.jf.baksmali.Main list dex MB_CarSettings.odex
java -cp "$CP" org.jf.baksmali.Main disassemble \
  -o smali5 "MB_CarSettings.odex/classes5.dex"
```

dexlib2 会通过 `FilenameVdexProvider` 找到旁边的 vdex 并用 `CDexBackedDexFile` 正确解析。
