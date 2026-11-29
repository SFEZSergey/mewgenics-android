#!/usr/bin/env bash
set -euo pipefail

ROOT="${ROOT:-$(cd "$(dirname "$0")/.." && pwd)}"
WORKDIR="${WORKDIR:-/tmp/mewgenics_build}"
SDK_ROOT="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/opt/android/sdk}}"
PLATFORM_JAR="${PLATFORM_JAR:-$SDK_ROOT/platforms/android-35/android.jar}"
BUILD_TOOLS_DIR="${BUILD_TOOLS_DIR:-$(ls -1d "$SDK_ROOT"/build-tools/* 2>/dev/null | sort -V | tail -n1 || true)}"
if [ -n "$BUILD_TOOLS_DIR" ] && [ -d "$BUILD_TOOLS_DIR" ]; then
  export PATH="$BUILD_TOOLS_DIR:$PATH"
fi
R8_JAR="${R8_JAR:-}"
if [ -z "$R8_JAR" ]; then
  if [ -f "/opt/android/r8.jar" ]; then
    R8_JAR="/opt/android/r8.jar"
  elif [ -n "$BUILD_TOOLS_DIR" ] && [ -f "$BUILD_TOOLS_DIR/lib/d8.jar" ]; then
    R8_JAR="$BUILD_TOOLS_DIR/lib/d8.jar"
  fi
fi
SRC_APK="${BASE_APK:-$ROOT/Mewgenics.apk}"
OUTPUT_APK="${OUTPUT_APK:-$SRC_APK}"
export ROOT SRC_APK OUTPUT_APK WORKDIR
KEYSTORE="$ROOT/android/debug.keystore"

echo "=== 1. Очистка и подготовка $WORKDIR ==="
rm -rf "$WORKDIR"
mkdir -p "$WORKDIR/gen" "$WORKDIR/classes" "$(dirname "$OUTPUT_APK")"

echo "=== 2. Генерация ресурсов (aapt) ==="
aapt package -f -m -J "$WORKDIR/gen" -S "$ROOT/android/res" -M "$ROOT/android/AndroidManifest.xml" -I "$PLATFORM_JAR" -F "$WORKDIR/resources.ap_"

echo "=== 3. Компиляция Java (javac) ==="
find "$ROOT/android/src" "$ROOT/AnyPS5/3rdparty/SDL2/android-project/app/src/main/java" "$WORKDIR/gen" -name "*.java" > "$WORKDIR/sources.list"
javac -encoding UTF-8 -Xlint:-options -source 8 -target 8 -classpath "$PLATFORM_JAR" -d "$WORKDIR/classes" @"$WORKDIR/sources.list"

echo "=== 4. Сборка DEX (d8) ==="
(cd "$WORKDIR/classes" && jar -cf "$WORKDIR/app.jar" .)
if [ -n "$R8_JAR" ] && [ -f "$R8_JAR" ]; then
  java -cp "$R8_JAR" com.android.tools.r8.D8 --lib "$PLATFORM_JAR" --min-api 26 --output "$WORKDIR" "$WORKDIR/app.jar"
else
  d8 --lib "$PLATFORM_JAR" --min-api 26 --output "$WORKDIR" "$WORKDIR/app.jar"
fi
ls -lh "$WORKDIR/classes.dex"

echo "=== 5. Замена classes.dex, libaps5sdlgpu.so и shims в APK ==="
python3 - << 'PYEOF'
import zipfile
import os
from pathlib import Path

root = Path(os.environ["ROOT"])
src = Path(os.environ["SRC_APK"])
unsigned = Path(os.environ.get("WORKDIR", "/tmp/mewgenics_build")) / "unsigned.apk"
dex = (Path(os.environ.get("WORKDIR", "/tmp/mewgenics_build")) / "classes.dex").read_bytes()
sdlgpu_path = root / "android" / "sdlgpu" / "libaps5sdlgpu.so"
sdlgpu = sdlgpu_path.read_bytes() if sdlgpu_path.exists() else None
libmain_path = root / "android" / "native" / "libmain.so"
libmain = libmain_path.read_bytes() if libmain_path.exists() else None
shims_dir = root / "android" / "shims"

replacements = {}
with zipfile.ZipFile(Path(os.environ.get("WORKDIR", "/tmp/mewgenics_build")) / "resources.ap_", "r") as resources:
    replacements["AndroidManifest.xml"] = resources.read("AndroidManifest.xml")
if sdlgpu is not None:
    replacements["lib/arm64-v8a/libaps5sdlgpu.so"] = sdlgpu
if libmain is not None:
    replacements["lib/arm64-v8a/libmain.so"] = libmain
for so_file in shims_dir.glob("*.so"):
    replacements[f"lib/arm64-v8a/{so_file.name}"] = so_file.read_bytes()

with zipfile.ZipFile(src, "r") as zin, zipfile.ZipFile(unsigned, "w", compression=zipfile.ZIP_DEFLATED) as zout:
    for item in zin.infolist():
        if item.filename.startswith("META-INF/"):
            continue
        if item.filename == "classes.dex":
            zout.writestr(item, dex)
        elif item.filename in replacements:
            zout.writestr(item, replacements.pop(item.filename))
            print(f"[+] Replaced {item.filename}")
        else:
            zout.writestr(item, zin.read(item.filename))

    for target_name, data in replacements.items():
        zout.writestr(target_name, data)
        print(f"[+] Added new {target_name}")

print("[+] Replaced classes.dex")
PYEOF

echo "=== 6. Выравнивание (zipalign) ==="
zipalign -f -p 4 "$WORKDIR/unsigned.apk" "$WORKDIR/aligned.apk"

echo "=== 7. Подпись APK (apksigner) ==="
apksigner sign --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --ks-key-alias androiddebugkey --out "$OUTPUT_APK" "$WORKDIR/aligned.apk"

apksigner verify "$OUTPUT_APK"
echo "=== УСПЕШНО СОБРАН И ПОДПИСАН: $OUTPUT_APK ==="
