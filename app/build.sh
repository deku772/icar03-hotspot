#!/usr/bin/env bash
# iCar03 热点控制 APP 构建脚本 —— 仅使用 Git Bash，不依赖 Gradle / Android Studio
set -e

# 工具链按本机实际情况解析；旧机器（C:/Users/23725/...）路径已失效。
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
APP="$ROOT/app"
JDK="${JDK_BIN:-/d/Java/jdk-17.0.2/bin}"
AAPT2="${AAPT2:-/d/Android/build-tools/35.0.0/aapt2.exe}"
D8_JAR="${D8_JAR:-/d/Android/build-tools/35.0.0/lib/d8.jar}"
ANDROID_JAR="${ANDROID_JAR:-/d/Android/platforms/android-34/android.jar}"
JAVAC_JAR="$ANDROID_JAR"             # 隐藏 API 全走反射，公开 stub 足够编译
OUT="$ROOT/build-out"
APK="${HOTSPOT_APK:-$ROOT/iCar03-HotspotControl-v1.3.apk}"
KS="$ROOT/icar03.keystore"

rm -rf "$OUT"
mkdir -p "$OUT/classes"
cd "$APP/src"

echo "[1/6] javac 编译 Java 源码"
"$JDK/javac.exe" -encoding UTF-8 -nowarn -source 8 -target 8 \
  -cp "$JAVAC_JAR" -d "$OUT/classes" com/icar03/hotspot/*.java

echo "[2/6] d8 生成 classes.dex（min-api 22；D8 只接受归档输入，先把 class 打成 jar）"
"$JDK/jar.exe" cf "$OUT/classes.jar" -C "$OUT/classes" .
mkdir -p "$OUT/dex"
"$JDK/java.exe" -cp "$D8_JAR" com.android.tools.r8.D8 \
  --release --min-api 22 --lib "$ANDROID_JAR" --output "$OUT/dex" "$OUT/classes.jar"
cp "$OUT/dex/classes.dex" "$OUT/classes.dex"
WIN_OUT="$(cygpath -w "$OUT")" python -c "import os;b=open(os.path.join(os.environ['WIN_OUT'],'classes.dex'),'rb').read();print('   dex:',b[:8],len(b),'bytes')"

echo "[4/6] aapt2 编译资源 + 生成二进制 AndroidManifest.xml"
"$AAPT2" compile --dir "$APP/res" -o "$OUT/res.zip"
"$AAPT2" link -o "$OUT/template.apk" -I "$ANDROID_JAR" \
  --manifest "$APP/AndroidManifest.xml" "$OUT/res.zip" \
  --min-sdk-version 22 --target-sdk-version 26

echo "[5/6] 组装未签名 APK"
WIN_OUT="$(cygpath -w "$OUT")" python - <<'PY'
import zipfile, os
out = os.environ["WIN_OUT"]
t = zipfile.ZipFile(os.path.join(out, "template.apk"))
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
