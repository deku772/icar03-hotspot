# 独立 APK 源码

不依赖 Gradle / Android Studio，纯 Git Bash 构建。源码为 Java，资源为原生 `res/`，Manifest 手写。

## 目录

```
AndroidManifest.xml
build.sh
src/com/icar03/hotspot/
    MainActivity.java       UI（Icar03 规范）
    HotspotCtl.java         状态/反射/日志/缓存
    A11yService.java        无障碍通道 + 事件驱动广播
    GuardService.java       30s 兜底巡检（无障碍连上即退出）
    BootReceiver.java       开机拉起
    CmdReceiver.java        ADB 命令接口
res/values/strings.xml
res/xml/a11y_config.xml
```

## 依赖

| 文件 | 说明 |
| --- | --- |
| JDK 17 | `javac` / `java` / `jarsigner` / `keytool` |
| `android.jar` | 供 `aapt2 -I`，必须包含 framework `resources.arsc` |
| `aapt2.exe` / `d8.jar` | Android SDK build-tools（新版用 D8 取代旧 `dx.jar`） |
| `android.jar` | SDK platform（同时供 aapt2 `-I` 与 javac；隐藏 API 全走反射，公开 stub 足够） |
| Python 3 | 用于 APK 重新组装 |

> v1.0 起构建链已现代化：不再需要 roboletric `android28.jar`，也不再对 class 做 major 版本降级。
> D8 只接受归档输入，脚本先把 `.class` 打成 jar 再转 dex，并用 `--lib android.jar` 完成 desugar。

## 构建

`build.sh` 顶部路径已改为「环境变量优先 + 本机默认值」，通常无需编辑：

```bash
# 默认值（可按本机覆盖）
JDK_BIN=/d/Java/jdk-17.0.2/bin
AAPT2=/d/Android/build-tools/35.0.0/aapt2.exe
D8_JAR=/d/Android/build-tools/35.0.0/lib/d8.jar
ANDROID_JAR=/d/Android/platforms/android-34/android.jar
HOTSPOT_APK=../iCar03-HotspotControl-v1.0.apk
```

然后：

```bash
cd app
./build.sh
```

输出 `BUILD_OK` 与签名后的 APK。

## 构建流程

1. `javac -source 8 -target 8` 编译；
2. Python 把 `.class` major version 从 52 改成 50（`dx 1.7` 要求）；
3. `dx --dex` 生成 `classes.dex`；
4. `aapt2 compile --dir res` → `aapt2 link`（生成二进制 AndroidManifest 与 resources.arsc）；
5. Python 重新组装 APK，剔除模板里的 `classes.dex` 与 `META-INF/`，注入自己的 dex；
   `resources.arsc` 必须 `ZIP_STORED`，否则部分车机读不到资源；
6. `jarsigner` v1 签名（首次自动生成 keystore）。

## 已知构建坑

- `android:theme="@android:style/Theme.Material.NoActionBar"` 在旧 framework attrs 下找不到 → 从 Manifest 移除，改在 `onCreate()` 里 `requestWindowFeature(FEATURE_NO_TITLE)` + `getActionBar().hide()`。
- `a11y_config.xml` 的 `flagReportViewIds|flagRetrieveInteractiveWindows` 旧 aapt2 不认 → 只保留 `flagIncludeNotImportantViews`，其余 flag 在代码里用常量补。
- Java 颜色常量必须写成 8 位 ARGB（`0xFF5C66BF`），写成 10 位会编译失败。
- `WifiConfiguration.KeyMgmt.WPA2_PSK` 在 stub jar 里没有 → 用 `conf.allowedKeyManagement.set(4)`。

## 安装

```bash
adb connect 10.181.20.197:5555
adb install -r iCar03-HotspotControl-v1.0.apk
```

或直接 `../scripts/icar03_app.sh install`，它会同时重新绑定无障碍服务并备份原有服务列表。
