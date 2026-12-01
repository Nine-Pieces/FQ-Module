#!/usr/bin/env bash
# 无 Gradle 构建：aapt2 -> javac -> d8 -> 打包 -> zipalign -> apksigner
set -e

PROJ="$(cd "$(dirname "$0")" && pwd)"
TOOLS="$PROJ/../build/tools"
JAVA="$TOOLS/jdk-17.0.2/bin"
BT="$TOOLS/build-tools"
AJ="$(cygpath -w "$TOOLS/android-35/android.jar")"
XP="$(cygpath -w "$TOOLS/api-102.jar")"
# 产物版本号：改版本时只需改这一行（清单里的 versionName 要同步）。
# 临时验证可用环境变量覆盖：VER=1.7.0-dev APK=out/FanqieLite-dev.apk bash build.sh
VER="${VER:-1.7.1}"
APK="${APK:-out/FanqieLite-$VER.apk}"

export JAVA_HOME="$(cygpath -w "$TOOLS/jdk-17.0.2")"
export PATH="$JAVA:$PATH"

cd "$PROJ"
rm -rf build
mkdir -p build/classes build/dex out

echo "[1/6] aapt2 compile"
"$BT/aapt2.exe" compile --dir res -o build/res.zip

echo "[2/6] aapt2 link"
"$BT/aapt2.exe" link \
  -o build/base.apk \
  -I "$AJ" \
  --manifest AndroidManifest.xml \
  -R build/res.zip \
  --auto-add-overlay \
  --min-sdk-version 24 \
  --target-sdk-version 34

echo "[3/6] javac"
find src -name '*.java' > build/sources.txt
# 不能让 grep/true 吞掉 javac 的退出码：编译失败必须当场停下，
# 否则下一步 d8 拿到的可能是上一次残留的 class（或干脆报一堆看不懂的错）。
set +e
"$JAVA/javac.exe" -source 8 -target 8 -nowarn -encoding UTF-8 \
  -classpath "$AJ;$XP" \
  -d build/classes \
  @build/sources.txt > build/javac.log 2>&1
rc=$?
set -e
grep -v "^警告" build/javac.log || true
if [ "$rc" -ne 0 ]; then
  echo "javac 编译失败（退出码 $rc），详情见 build/javac.log" >&2
  exit "$rc"
fi
ls build/classes/com/tomato/lite/MainHook.class > /dev/null

echo "[4/6] d8"
( cd build/classes && find . -name '*.class' > ../classes.txt )
( cd build/classes && "$BT/d8.bat" --lib "$AJ" --min-api 24 --output ../dex $(cat ../classes.txt) )

echo "[5/6] package"
python - <<'PY'
import zipfile, shutil
src = "build/base.apk"
dst = "build/unsigned.apk"
shutil.copyfile(src, dst)
with zipfile.ZipFile(dst, "a", zipfile.ZIP_DEFLATED) as z:
    z.write("build/dex/classes.dex", "classes.dex")
    # libxposed 模块的元数据：入口类、作用域、API 版本。
    # 老的 assets/xposed_init 只给旧 API 用，这里不再打包。
    for name in ("module.prop", "java_init.list", "scope.list"):
        z.write("xposed/META-INF/xposed/" + name, "META-INF/xposed/" + name)
print("entries:", len(zipfile.ZipFile(dst).namelist()))
PY

echo "[6/6] zipalign + sign"
"$BT/zipalign.exe" -f -p 4 build/unsigned.apk build/aligned.apk
if [ ! -f fq.ks ]; then
  "$JAVA/keytool.exe" -genkeypair -v -keystore fq.ks -alias fq \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass fq123456 -keypass fq123456 \
    -dname "CN=FqLite, OU=Mod, O=Local, L=CN, S=CN, C=CN" > /dev/null 2>&1
fi
"$BT/apksigner.bat" sign --ks fq.ks --ks-pass pass:fq123456 --key-pass pass:fq123456 \
  --out "$APK" build/aligned.apk
"$BT/apksigner.bat" verify --print-certs "$APK" | head -3
ls -lh "$APK"
echo "OK"
