#!/usr/bin/env bash
# Build manual Rustiverse APK (tanpa Gradle):
# aapt2 -> javac -> d8 -> zipalign -> apksigner (debug key).
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"
TOOLS_DIR="${TOOLS_DIR:-$HOME/workspace/tools}"
export JAVA_HOME="${JAVA_HOME:-$TOOLS_DIR/jdk17}"
ANDROID_HOME="${ANDROID_HOME:-$TOOLS_DIR/android-sdk}"
BUILD_TOOLS="$ANDROID_HOME/build-tools/34.0.0"
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
BUILD_DIR="$PROJECT_DIR/build"
OUT_APK="$PROJECT_DIR/rustiverse.apk"

export PATH="$JAVA_HOME/bin:$PATH"

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/compiled-res" "$BUILD_DIR/gen" "$BUILD_DIR/classes" \
         "$BUILD_DIR/dex" "$BUILD_DIR/libs"

# --- Unduh library AndroidX dari Google Maven bila belum ada ---
# Binary libs tidak disimpan di repo (lihat .gitignore); build.sh mengambilnya
# dari repositori resmi Google Maven saat dibutuhkan.
GOOGLE_MAVEN="https://dl.google.com/dl/android/maven2"
mkdir -p "$PROJECT_DIR/libs"
download_lib() {
  # $1 = path di Google Maven, $2 = nama file tujuan di libs/
  if [ ! -f "$PROJECT_DIR/libs/$2" ]; then
    echo "Mengunduh $2 dari Google Maven..."
    if command -v curl >/dev/null 2>&1; then
      curl -fL --retry 3 -o "$PROJECT_DIR/libs/$2.tmp" "$GOOGLE_MAVEN/$1"
    else
      wget -O "$PROJECT_DIR/libs/$2.tmp" "$GOOGLE_MAVEN/$1"
    fi
    mv "$PROJECT_DIR/libs/$2.tmp" "$PROJECT_DIR/libs/$2"
  fi
}
download_lib "androidx/webkit/webkit/1.12.1/webkit-1.12.1.aar" "webkit-1.12.1.aar"
download_lib "androidx/annotation/annotation-experimental/1.4.1/annotation-experimental-1.4.1.aar" "annotation-experimental-1.4.1.aar"
download_lib "androidx/core/core/1.1.0/core-1.1.0.aar" "core-1.1.0.aar"
download_lib "androidx/annotation/annotation/1.8.1/annotation-1.8.1.jar" "annotation-1.8.1.jar"

# --- Ekstrak classes.jar dari AAR AndroidX ---
for aar in "$PROJECT_DIR"/libs/*.aar; do
  name="$(basename "$aar" .aar)"
  mkdir -p "$BUILD_DIR/libs/$name"
  unzip -q -o "$aar" classes.jar -d "$BUILD_DIR/libs/$name"
done
WEBKIT_JAR="$BUILD_DIR/libs/webkit-1.12.1/classes.jar"
ANN_EXP_JAR="$BUILD_DIR/libs/annotation-experimental-1.4.1/classes.jar"
CORE_JAR="$BUILD_DIR/libs/core-1.1.0/classes.jar"
ANNOTATION_JAR="$PROJECT_DIR/libs/annotation-1.8.1.jar"

# --- Resource + manifest ---
"$BUILD_TOOLS/aapt2" compile --dir "$PROJECT_DIR/app/src/main/res" \
  -o "$BUILD_DIR/compiled-res/res.zip"
"$BUILD_TOOLS/aapt2" link \
  -o "$BUILD_DIR/unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$PROJECT_DIR/app/src/main/AndroidManifest.xml" \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  --version-code 23 \
  --version-name 1.0.6 \
  --java "$BUILD_DIR/gen" \
  "$BUILD_DIR/compiled-res/res.zip"

# --- Kompilasi Java ---
find "$PROJECT_DIR/app/src/main/java" -name '*.java' > "$BUILD_DIR/sources.txt"
javac -source 11 -target 11 -encoding UTF-8 \
  -classpath "$ANDROID_JAR:$WEBKIT_JAR:$ANN_EXP_JAR:$CORE_JAR:$ANNOTATION_JAR" \
  -d "$BUILD_DIR/classes" \
  @"$BUILD_DIR/sources.txt"

# --- Dex ---
"$BUILD_TOOLS/d8" --min-api 26 --lib "$ANDROID_JAR" \
  --output "$BUILD_DIR/dex" \
  $(find "$BUILD_DIR/classes" -name '*.class') \
  "$WEBKIT_JAR" "$ANN_EXP_JAR" "$CORE_JAR"


# --- Core Rust (crates/rustiverse-core) lewat JNI, bila toolchain ada ---
# Bila cargo/NDK tidak tersedia, APK tetap dibangun dan aplikasi memakai
# fallback Java di RustCore. Library native tidak disimpan di repo.
CARGO_BIN="${CARGO_BIN:-$TOOLS_DIR/cargo/bin/cargo}"
NDK_HOME="${ANDROID_NDK_HOME:-$TOOLS_DIR/android-ndk-r27c}"
NDK_BIN="$NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
if [ -x "$CARGO_BIN" ] && [ -d "$NDK_BIN" ]; then
  # Di CI, rustup/cargo dari PATH runner: jangan paksa folder tools lokal
  # yang tidak ada di sana.
  if [ -z "${RUSTUP_HOME:-}" ] && [ -d "$TOOLS_DIR/rustup" ]; then
    export RUSTUP_HOME="$TOOLS_DIR/rustup"
  fi
  if [ -z "${CARGO_HOME:-}" ] && [ -d "$TOOLS_DIR/cargo" ]; then
    export CARGO_HOME="$TOOLS_DIR/cargo"
  fi
  build_rust_target() {
    # $1 = target Rust, $2 = folder ABI Android, $3 = prefix clang NDK
    echo "Build core Rust untuk $2..."
    (cd "$PROJECT_DIR/crates/rustiverse-core" && \
      env "CARGO_TARGET_$(echo "$1" | tr 'a-z-' 'A-Z_')_LINKER=$NDK_BIN/$3-clang" \
      "$CARGO_BIN" build --release --target "$1")
    mkdir -p "$BUILD_DIR/apk-lib/lib/$2"
    cp "$PROJECT_DIR/crates/rustiverse-core/target/$1/release/librustiverse_core.so" \
       "$BUILD_DIR/apk-lib/lib/$2/"
  }
  build_rust_target aarch64-linux-android arm64-v8a aarch64-linux-android26
  build_rust_target armv7-linux-androideabi armeabi-v7a armv7a-linux-androideabi26
  build_rust_target x86_64-linux-android x86_64 x86_64-linux-android26
else
  echo "PERINGATAN: cargo/NDK tidak ditemukan, APK dibangun tanpa core Rust (fallback Java)."
fi

# --- Masukkan dex + library native ke APK, zipalign, tanda tangani ---
cd "$BUILD_DIR/dex" && zip -q "$BUILD_DIR/unsigned.apk" classes.dex
if [ -d "$BUILD_DIR/apk-lib/lib" ]; then
  cd "$BUILD_DIR/apk-lib" && zip -q -r "$BUILD_DIR/unsigned.apk" lib
fi
"$BUILD_TOOLS/zipalign" -f 4 "$BUILD_DIR/unsigned.apk" "$BUILD_DIR/aligned.apk"

KEYSTORE="$PROJECT_DIR/debug.keystore"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Rustiverse,C=ID"
fi
"$BUILD_TOOLS/apksigner" sign \
  --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$OUT_APK" "$BUILD_DIR/aligned.apk"

echo "APK jadi: $OUT_APK"
ls -lh "$OUT_APK"
sha256sum "$OUT_APK"
"$BUILD_TOOLS/apksigner" verify --verbose "$OUT_APK"
"$BUILD_TOOLS/aapt2" dump badging "$OUT_APK" | head -20
