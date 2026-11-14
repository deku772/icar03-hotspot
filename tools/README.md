# 逆向小工具

全部是纯 Python 3、无第三方依赖的脚本，用于在没有 apktool / jadx 的环境里分析 APK 与 DEX。

| 脚本 | 用途 |
| --- | --- |
| `axml_dump.py` | 解析二进制 `AndroidManifest.xml`（AXML），输出可读 XML / 组件清单 |
| `arsc_map.py` | 解析 `resources.arsc`，把资源 ID 映射到字符串（用于把 `0x7f080280` 还原成控件名） |
| `dex_scan.py` | 扫描 DEX 字节码里的 `const-string` 引用、方法调用与常量；支持 `hex:` / `call:` / `class:` / 普通字符串四种查询 |
| `disasm.py` | 极简 DEX 方法反汇编（常量 + 引用），用于定位 Carlink 隐藏面板三连击绑定控件 |
| `dex_find.py` | 按类名在**标准 DEX** 中定位类并反汇编其方法（含指令宽度表、switch/array payload 处理） |
| `gen_icon.py` | 纯标准库生成 launcher 应用图标 PNG（蓝色圆角 + 白色 WiFi 热点符号，3×3 超采样抗锯齿），输出到 `app/res/drawable/ic_launcher.png` |

## 用法示例

```bash
# 找引用了某个资源 ID 的方法
python dex_scan.py classes2.dex hex:0x7f080280

# 找调用了某个方法的所有位置
python dex_scan.py classes2.dex call:setWifiApEnabled

# 打印某类里所有方法引用的字符串
python dex_scan.py classes2.dex class:UCarGuideFragment

# 标准 DEX：列出 / 反汇编指定类
python dex_find.py classes.dex --list BootReceiver
python dex_find.py classes.dex BootReceiver
```

## ⚠️ CDEX 不适用

`oatdump --export-dex-to` 从 Android 9 车机导出的是 **CDEX**（magic `cdex001\0`），不是标准 DEX。
`dex_find.py` / `dex_scan.py` 按标准 DEX 偏移解析会读出乱码或找不到类。

正确姿势见 [`../docs/01-device-and-toolchain.md`](../docs/01-device-and-toolchain.md)：

```bash
CLASSPATH="baksmali-2.5.2.jar;dexlib2-2.5.2.jar;util-2.5.2.jar;guava-27.1-android.jar;jcommander-1.64.jar;antlr-runtime-3.5.2.jar"

# .odex 与 .vdex 必须同名同目录
java -cp "$CLASSPATH" org.jf.baksmali.Main list dex MB_CarSettings.odex
java -cp "$CLASSPATH" org.jf.baksmali.Main disassemble -o smali5 "MB_CarSettings.odex/classes5.dex"
```

导出后的 CDEX 仍可用原始字节扫描捞字符串（含中文）：

```python
import re
pat = re.compile(rb'(?:[\x20-\x7e]|[\xc2-\xf4][\x80-\xbf]+){4,}')
for m in pat.finditer(open('x.dex','rb').read()):
    print(m.group().decode('utf-8', 'ignore'))
```

DEX 的 string_ids 按字典序排列，但 CDEX 的字符串区是独立数据段，`strings` 命令会丢掉中文，所以要用上面这种 UTF-8 感知的扫描。

## 用这些工具找到的东西

- Carlink 全屏版隐藏设置面板：首页标题三连击、间隔 < 550ms、`CLICK_COUNT_OF_SHOW_EMULATOR_DIALOG = 3`；面板里有 `bootAutoStart` / `supportApConnect` / 全屏显示 / 投屏 DPI / WIFI 信道等。
- 系统设置 DEX 里的 `run: 开机自启`、`WifiHotspotManager`、`startWifiAp`、`BootBroadcastReceiver.java`、`WIFI_TETHER_SETTINGS`。
- 整个 CarSettings 的中文"自启/热点"字样只有 `run: 开机自启` 一句 → 证明没有用户可见开关。
