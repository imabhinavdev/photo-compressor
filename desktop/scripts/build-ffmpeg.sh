#!/usr/bin/env bash
#
# Builds the small ffmpeg and ffprobe that ship inside the app, into desktop/resources/<system>/.
# No GPL or nonfree parts are enabled, so the result is LGPL. Video is encoded by the system itself
# (VideoToolbox on a Mac, Media Foundation on Windows), so nothing else is needed at run time.
# On Windows, run it in an MSYS2 UCRT64 shell with gcc, make, nasm, pkgconf and zlib.

set -euo pipefail

VERSION=9.1
SHA256=1a4d394ae63d190a526cd052eb4415c156b5c5e2df37efab41a7de0b8fde2433

HERE="$(cd "$(dirname "$0")/.." && pwd)"
EXE=""
case "$(uname -s)-$(uname -m)" in
  Darwin-arm64) SYSTEM=macos-arm64 ;;
  Darwin-x86_64) SYSTEM=macos-x64 ;;
  MINGW*-x86_64 | MSYS*-x86_64) SYSTEM=windows-x64; EXE=.exe ;;
  *) echo "Unsupported system" >&2; exit 1 ;;
esac
if [[ -z "$EXE" ]]; then
  JOBS=$(($(sysctl -n hw.ncpu) - 1))
  ENCODERS=h264_videotoolbox,hevc_videotoolbox
  OPTIONS=(--enable-videotoolbox --enable-audiotoolbox
    --extra-cflags=-mmacosx-version-min=12.0 --extra-ldflags=-mmacosx-version-min=12.0)
else
  JOBS=$(nproc)
  ENCODERS=h264_mf,hevc_mf
  OPTIONS=(--enable-mediafoundation --enable-d3d11va --enable-dxva2 --enable-w32threads
    --extra-ldflags=-static --pkg-config-flags=--static)
fi
OUT="$HERE/resources/$SYSTEM"
WORK="$HERE/build/ffmpeg"

mkdir -p "$WORK" "$OUT"
cd "$WORK"
[[ -f src.tar.xz ]] || { curl -fL --retry 3 -o src.part "https://ffmpeg.org/releases/ffmpeg-$VERSION.tar.xz"; mv src.part src.tar.xz; }
echo "$SHA256  src.tar.xz" | shasum -a 256 -c -
rm -rf src && mkdir src && tar -xJf src.tar.xz -C src --strip-components 1
cd src

./configure \
  --disable-autodetect --disable-doc --disable-debug --disable-ffplay --disable-network --disable-avdevice \
  --enable-small --enable-zlib \
  --disable-encoders --enable-encoder=$ENCODERS,aac,mjpeg,png \
  --disable-muxers --enable-muxer=mp4,mov,image2,image2pipe,null \
  "${OPTIONS[@]}"
make -j"$JOBS" "ffmpeg$EXE" "ffprobe$EXE"
strip "ffmpeg$EXE" "ffprobe$EXE"
cp "ffmpeg$EXE" "ffprobe$EXE" "$OUT/"
if [[ -z "$EXE" ]]; then
  codesign --force --sign - "$OUT/ffmpeg" "$OUT/ffprobe"
  if otool -L "$OUT/ffmpeg" | grep -vE '/usr/lib|/System/Library|ffmpeg:'; then echo "Unexpected library above" >&2; exit 1; fi
fi
ls -lh "$OUT"
