#!/bin/bash
# Rebuilds the native engine for each phone processor (only needed after changing ../source). Needs: pip install ziglang
set -e; cd "$(dirname "$0")"; S=${1:-engine}; F="-O3 -s -ffp-contract=off"
for t in "arm64-v8a aarch64-linux-musl baseline" "armeabi-v7a arm-linux-musleabihf generic+v7a+neon+vfp3" "x86_64 x86_64-linux-musl baseline"; do set -- $t; O=$(mktemp -d); mkdir -p app/lib/$1
  (cd $S/mozjpeg; for f in $(cat files.txt) jpgout.c; do echo $f; done | xargs -P4 -I{} sh -c 'python3 -m ziglang cc -target '$2' -mcpu='$3' '"$F"' -w -I. -c {} -o '$O'/$(echo {} | tr / _).o')
  python3 -m ziglang c++ -target $2 -mcpu=$3 $F -std=c++17 -static -Wl,-z,max-page-size=16384 $S/engine.cpp $O/*.o -o app/lib/$1/librgbmix.so -pthread; rm -rf $O; done
