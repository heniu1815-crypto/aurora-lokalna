#!/usr/bin/env bash
# Requires Android NDK r28+ (ANDROID_NDK_HOME), CMake, Ninja, Git.
set -euo pipefail
p=$(cd "$(dirname "$0")/.." && pwd)
m=$(mktemp -d)
trap 'rm -rf "$m"' EXIT
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to the Android NDK}"
git clone --depth 1 --branch 3.6.1 https://github.com/alibaba/MNN.git "$m/MNN"
test "$(git -C "$m/MNN" rev-parse HEAD)" = d407447ed56c4121a11ccbd266dc184ca1ead0c2
cmake -S "$m/MNN" -B "$m/build" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release -DMNN_BUILD_SHARED_LIBS=OFF -DMNN_BUILD_CONVERTER=OFF \
  -DMNN_BUILD_TOOLS=OFF -DMNN_BUILD_DEMO=OFF -DMNN_BUILD_TEST=OFF -DMNN_BUILD_BENCHMARK=OFF \
  -DMNN_LOW_MEMORY=ON -DMNN_ARM82=ON -DMNN_USE_THREAD_POOL=ON -DMNN_SEP_BUILD=OFF \
  -DMNN_BUILD_OPENCV=OFF -DMNN_BUILD_LLM=OFF -DMNN_BUILD_DIFFUSION=OFF
cmake --build "$m/build" --target MNN -j "${BUILD_JOBS:-6}"
bin=$(find "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt" -mindepth 2 -maxdepth 2 -type d -name bin | head -n 1)
dst="$p/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$dst"
"$bin/aarch64-linux-android26-clang++" -std=c++17 -O3 -fPIC -shared -static-libstdc++ \
  -Wl,-z,max-page-size=16384 -Wl,--exclude-libs,ALL -Wl,--gc-sections -Wl,--no-undefined \
  -I"$m/MNN/include" "$p/app/src/main/cpp/aurora_mnn.cpp" "$m/build/libMNN.a" \
  -llog -landroid -ldl -lm -o "$dst/libaurora_mnn.so"
"$bin/llvm-strip" --strip-unneeded "$dst/libaurora_mnn.so"
