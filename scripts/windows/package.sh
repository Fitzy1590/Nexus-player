#!/usr/bin/env bash
# Stage the portable folder, zip it and build the NSIS installer. Used by scripts/ci/windows.yml and runnable by hand on Linux (needs zip, nsis).
# Env: VER (x.y.z), EXE, MPV_DLL, WV_DLL (paths to the built/verified files), OUT (output dir, default out).
# Produces $OUT/Nexus-Player-Setup-$VER.exe, $OUT/nexus-player-windows-$VER-portable.zip, $OUT/SHA256SUMS.txt.
set -euo pipefail
: "${VER:?}" "${EXE:?}" "${MPV_DLL:?}" "${WV_DLL:?}"
root=$(cd "$(dirname "$0")/../.." && pwd)
out=$(mkdir -p "${OUT:-out}" && cd "${OUT:-out}" && pwd)
work=$(mktemp -d)
stage="$work/nexus-player-windows-$VER"
mkdir -p "$stage"
cp "$EXE" "$stage/nexus-player.exe"
cp "$MPV_DLL" "$stage/libmpv-2.dll"
cp "$WV_DLL" "$stage/WebView2Loader.dll"
cp "$root/LICENSE" "$root/THIRD_PARTY_LICENSES.md" "$root/WINDOWS.md" "$root/WINDOWS_TEST.md" "$root/scripts/windows/WEBVIEW2_LICENSE.txt" "$stage/"
sed "s/@VER@/$VER/g" "$root/scripts/windows/README.txt" > "$stage/README.txt"
(cd "$stage" && sha256sum nexus-player.exe libmpv-2.dll WebView2Loader.dll > SHA256SUMS.txt)
# SRC and OUTFILE are passed as absolute paths (the .nsi defaults resolve relative to the script folder).
makensis -V2 -DSRC="$stage" -DOUTFILE="$work/Nexus-Player-Setup-$VER.exe" "$root/scripts/windows-installer.nsi"
(cd "$work" && zip -qr "$out/nexus-player-windows-$VER-portable.zip" "nexus-player-windows-$VER")
mv "$work/Nexus-Player-Setup-$VER.exe" "$out/"
(cd "$out" && sha256sum "Nexus-Player-Setup-$VER.exe" "nexus-player-windows-$VER-portable.zip" > SHA256SUMS.txt)
rm -rf "$work"
