#!/usr/bin/env bash
# Build the embedded llama.cpp CPU-only Android ARM64 JNI library.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to an Android NDK r28c installation}"
: "${BUILD_DIR:=$(mktemp -d)}"
: "${CMAKE:=cmake}"
: "${JOBS:=4}"
: "${KLEIDIAI:=0}"
case "$KLEIDIAI" in
  0) : ;;
  1) : "${OUTPUT:?Set OUTPUT to a separate file for the experimental build}" ;;
  *) echo "KLEIDIAI must be 0 or 1" >&2; exit 1 ;;
esac
: "${OUTPUT:=$here/../../jniLibs/arm64-v8a/libaurora_gguf.so}"
pin=4f96610ea3b7f35e27e16664dd5f3ece21cde843
archive=d34b6fbf1e4e1601d59bb132affa4850292ece5e878c70e5766a7cd2015eee8f
mkdir -p "$BUILD_DIR/llama" "$(dirname "$OUTPUT")"
BUILD_DIR="$(cd "$BUILD_DIR" && pwd)"
if [[ ! -f "$BUILD_DIR/llama.tar.gz" ]]; then
  curl -fL --retry 2 --max-time 180 "https://codeload.github.com/ggml-org/llama.cpp/tar.gz/$pin" -o "$BUILD_DIR/llama.tar.gz"
fi
echo "$archive  $BUILD_DIR/llama.tar.gz" | sha256sum -c
tar xzf "$BUILD_DIR/llama.tar.gz" --strip-components=1 -C "$BUILD_DIR/llama"
a="$BUILD_DIR/build-arm"
kleidi=OFF
extra_cmake=()
extra_flags=()
extra_archives=()
if [[ $KLEIDIAI == 1 ]]; then
  a="$BUILD_DIR/build-arm-kleidi"
  kleidi=ON
  source_tar="$BUILD_DIR/kleidiai-1.32.0.tar.gz"
  source_dir="$BUILD_DIR/kleidiai-src"
  if [[ ! -f $source_tar ]]; then
    curl -fL --retry 2 --max-time 180       "https://github.com/ARM-software/kleidiai/releases/download/v1.32.0/kleidiai-v1.32.0-src.tar.gz" -o "$source_tar"
  fi
  echo "a48d373e7c5d721a0aecbf5ddaf0bdf245bc8064e6b84086f13db0e102b553a6  $source_tar" | sha256sum -c
  mkdir -p "$source_dir"
  tar xzf "$source_tar" --strip-components=1 -C "$source_dir"
  extra_cmake+=("-DFETCHCONTENT_SOURCE_DIR_KLEIDIAI=$source_dir")
  extra_flags+=(-DAURORA_GGUF_WITH_KLEIDIAI=1)
  extra_archives+=("$a/_deps/kleidiai-build/libkleidiai.a")
fi
"$CMAKE" -S "$BUILD_DIR/llama" -B "$a" -G Ninja \
  -DCMAKE_BUILD_TYPE=Release -DCMAKE_POSITION_INDEPENDENT_CODE=ON \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static \
  -DBUILD_SHARED_LIBS=OFF -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_CPU_KLEIDIAI="$kleidi" \
  -DGGML_CPU_ALL_VARIANTS=OFF -DGGML_VULKAN=OFF -DGGML_OPENCL=OFF -DGGML_LLAMAFILE=OFF \
  -DGGML_BUILD_TESTS=OFF -DGGML_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_COMMON=OFF \
  -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_TOOLS=OFF -DLLAMA_BUILD_EXAMPLES=OFF \
  -DLLAMA_BUILD_SERVER=OFF -DLLAMA_BUILD_APP=OFF -DLLAMA_BUILD_UI=OFF -DLLAMA_OPENSSL=OFF \
  -DLLAMA_BUILD_COMMIT=4f96610 -DLLAMA_BUILD_NUMBER=13026 "${extra_cmake[@]}"
"$CMAKE" --build "$a" --target llama -j "$JOBS"
case "$(uname -s)" in
  Linux) host=linux-x86_64 ;;
  Darwin) host=darwin-x86_64 ;;
  *) echo "Unsupported build host" >&2; exit 1 ;;
esac
bin="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$host/bin"
"$bin/aarch64-linux-android26-clang++" -std=c++17 -O2 -fPIC -shared -fvisibility=hidden \
  -static-libstdc++ -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384 \
  -Wl,-soname,libaurora_gguf.so -Wl,--no-undefined \
  "${extra_flags[@]}" -I"$BUILD_DIR/llama/include" -I"$BUILD_DIR/llama/ggml/include" "$here/aurora_gguf.cpp" \
  -Wl,--start-group "$a/src/libllama.a" "$a/ggml/src/libggml.a" \
  "$a/ggml/src/libggml-cpu.a" "$a/ggml/src/libggml-base.a" "${extra_archives[@]}" -Wl,--end-group \
  -llog -ldl -lm -latomic -o "$OUTPUT"
"$bin/llvm-strip" --strip-unneeded "$OUTPUT"
"$bin/llvm-readelf" -h -l -d "$OUTPUT"
sha256sum "$OUTPUT"
