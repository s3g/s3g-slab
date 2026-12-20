#!/bin/sh
set -eu
src="$(dirname "$0")/../native/synth"
out="$1"
mkdir -p "$out"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
"${CXX_FOR_BUILD:-c++}" -std=c++17 -O2 "$src/build-atlas.cpp" -o "$tmp/generator"
"$tmp/generator" "$out"
