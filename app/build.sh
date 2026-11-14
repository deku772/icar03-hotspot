#!/usr/bin/env bash
# iCar03 热点控制 APP 构建脚本 —— 仅使用 Git Bash，不依赖 Gradle / Android Studio
set -e

ROOT="C:/Users/23725/WorkBuddy/icar03"
BT="$ROOT/build-tool"
APP="$ROOT/hotspot-app"
JDK="$BT/jdk/jdk-17.0.21+9/bin"
AAPT2="$BT/aapt2dir/aapt2.exe"
ANDROID_JAR="$BT/android.jar"        # 供 aapt2 -I 使用（含 framework resources.arsc）
JAVAC_JAR="$BT/android28.jar"        # 供 javac 使用（API 28 完整类，含隐藏 API）
OUT="$APP/out"
APK="$APP/iCar03-HotspotControl-v0.5.apk"
KS="$APP/icar03.keystore"

rm -rf "$OUT"
mkdir -p "$OUT/classes"
cd "$APP/src"

echo "[1/6] javac 编译 Java 源码"
"$JDK/javac.exe" -encoding UTF-8 -nowarn -source 8 -target 8 \
  -cp "$JAVAC_JAR" -d "$OUT/classes" com/icar03/hotspot/*.java

echo "[2/6] 将 class 版本从 52 降到 50（dx 1.7 要求）"
python - <<'PY'
import glob, os
root = r"C:/Users/23725/WorkBuddy/icar03/hotspot-app/out/classes"
n = 0
for f in glob.glob(root + "/**/*.class", recursive=True):
    b = bytearray(open(f, 'rb').read())
    if b[6] * 256 + b[7] > 50:
        b[6] = 0
        b[7] = 50
        open(f, 'wb').write(b)
        n += 1
print("   patched class files:", n)
PY

echo "[3/6] dx 生成 classes.dex"
"$JDK/java.exe" -cp "$BT/dx.jar" com.android.dx.command.Main \
  --dex --output="$OUT/classes.dex" "$OUT/classes"
python -c "b=open(r'$OUT/classes.dex','rb').read(); print('   dex:', b[:8], len(b), 'bytes')"

echo "[4/6] aapt2 编译资源 + 生成二进制 AndroidManifest.xml"
"$AAPT2" compile --dir "$APP/res" -o "$OUT/res.zip"
"$AAPT2" link -o "$OUT/template.apk" -I "$ANDROID_JAR" \
  --manifest "$APP/AndroidManifest.xml" "$OUT/res.zip" \
  --min-sdk-version 22 --target-sdk-version 26

echo "[5/6] 组装未签名 APK"
python - <<'PY'
import zipfile, os
app = r"C:/Users/23725/WorkBuddy/icar03/hotspot-app"
out = app + "/out"
t = zipfile.ZipFile(out + "/template.apk")
z = zipfile.ZipFile(out + "/unsigned.apk", "w", zipfile.ZIP_DEFLATED)
names = []
for info in t.infolist():
    n = info.filename
    if n.startswith("META-INF/") or n == "classes.dex":
        continue
    data = t.read(n)
    zi = zipfile.ZipInfo(n)
    # resources.arsc 必须 stored（未压缩），否则部分系统读不到资源
    zi.compress_type = zipfile.ZIP_STORED if n.endswith(".arsc") else zipfile.ZIP_DEFLATED
    z.writestr(zi, data)
    names.append(n)
t.close()
z.write(out + "/classes.dex", "classes.dex")
z.close()
print("   template entries:", names)
print("   unsigned.apk:", os.path.getsize(out + "/unsigned.apk"), "bytes")
PY

echo "[6/6] 签名（v1，Android 9 可安装）"
if [ ! -f "$KS" ]; then
  "$JDK/keytool.exe" -genkeypair -alias icar03 -keyalg RSA -keysize 2048 \
    -validity 10000 -keystore "$KS" -storepass icar03123 -keypass icar03123 \
    -dname "CN=iCar03 Hotspot, OU=Dev, O=icar03, L=Zigong, S=Sichuan, C=CN" >/dev/null 2>&1
fi
"$JDK/jarsigner.exe" -keystore "$KS" -storepass icar03123 -keypass icar03123 \
  -signedjar "$APK" "$OUT/unsigned.apk" icar03 >/dev/null
"$JDK/jarsigner.exe" -verify "$APK" 2>&1 | head -3
ls -lh "$APK"
echo "BUILD_OK"
