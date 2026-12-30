#!/usr/bin/env bash
# Builds the two engines, each with its JNI bridge, as libraries (arm64 only).
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
engine="$root/third_party/tinyasr"
commit=c2e03f26442ab2e4b9e14c3919a85eede2f86d84
sdk="${ANDROID_HOME:-$HOME/Android/Sdk}"
bin="$sdk/ndk/28.2.13676358/toolchains/llvm/prebuilt/linux-x86_64/bin"
cc="$bin/aarch64-linux-android26-clang"

if [ ! -d "$engine" ]; then
  git clone -q --filter=blob:none --sparse https://github.com/dkaraush/tinyasr "$engine"
  git -C "$engine" sparse-checkout set src include
  git -C "$engine" checkout -q "$commit"
fi

CARGO_TARGET_DIR="$root/build/rust" CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$cc" \
  cargo build --quiet --release --features c-api --target aarch64-linux-android \
  --manifest-path "$engine/Cargo.toml"

out="$root/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$out"
"$cc" -shared -fPIC -O2 -Wall -Werror -I"$engine/include" "$root/native/jni.c" \
  "$root/build/rust/aarch64-linux-android/release/libtinyasr.a" -lm -ldl -llog \
  -Wl,-z,max-page-size=16384 -o "$out/libvoice.so"

# Kirinki: plain C++ without dependencies, only rebuilt for another commit.
kirinki="$root/third_party/kirinki"
kirinki_commit=cafd4191917b27dcaf65d9595231d7e828ff85bd
if [ ! -d "$kirinki" ]; then
  git clone -q --filter=blob:none --sparse https://github.com/Feanor-Labs/kirinki "$kirinki"
  git -C "$kirinki" sparse-checkout set cpp
fi
if [ "$(git -C "$kirinki" rev-parse HEAD)" != "$kirinki_commit" ]; then
  git -C "$kirinki" fetch -q origin "$kirinki_commit"
  git -C "$kirinki" checkout -q "$kirinki_commit"
fi

objects="$root/build/kirinki/$kirinki_commit"
if [ ! -f "$objects/done" ]; then
  mkdir -p "$objects"
  pids=()
  for source in "$kirinki"/cpp/src/*.cpp; do
    "$cc++" -c -std=c++20 -O3 -march=armv8-a -fPIC -fvisibility=hidden \
      -ffunction-sections -fdata-sections -I"$kirinki/cpp/include" \
      "$source" -o "$objects/$(basename "$source" .cpp).o" &
    pids+=($!)
  done
  for pid in "${pids[@]}"; do wait "$pid"; done
  touch "$objects/done"
fi
"$cc" -c -fPIC -O2 -Wall -Werror -I"$kirinki/cpp/include" "$root/native/kirinki.c" \
  -o "$objects/jni.o"
"$cc++" -shared -static-libstdc++ "$objects"/*.o -lm -llog -Wl,--gc-sections -Wl,-s \
  -Wl,-z,max-page-size=16384 -o "$out/libkirinki.so"
