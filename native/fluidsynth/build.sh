#!/usr/bin/env bash
#
# Copyright (C) 2026 Jacob Wysko
#
# This program is free software: you can redistribute it and/or modify
# it under the terms of the GNU General Public License as published by
# the Free Software Foundation, either version 3 of the License, or
# (at your option) any later version.
#
# This program is distributed in the hope that it will be useful,
# but WITHOUT ANY WARRANTY; without even the implied warranty of
# MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
# GNU General Public License for more details.
#
# You should have received a copy of the GNU General Public License
# along with this program. If not, see https://www.gnu.org/licenses/.
#
# Builds the libfluidsynth that midis2jam2 bundles on the desktop, then checks it. CI runs this (see
# .github/workflows/build-fluidsynth.yml), and so can a developer, so a library built either way is built the same
# way. See docs/FLUIDSYNTH.md.
#
#   native/fluidsynth/build.sh <platform> <output directory>
#
# <platform> is one of:
#   windows-x64      in an MSYS2 UCRT64 shell (gcc, cmake, ninja, git)
#   linux-x64        in the quay.io/pypa/manylinux_2_28_x86_64 container, so it runs on glibc 2.28 and later
#   macos-universal  on macOS with Xcode's tools; one library for arm64 and x86_64
#
# The library is written to <output directory>/<platform>/ under a stable name, with a BUILD-INFO.txt describing how
# it was made. The script fails if the library needs anything but the operating system's own libraries, or if it
# doesn't export every function the app binds (symbols.txt).
#
# Environment: FLUIDSYNTH_TAG (default v2.6.3), WORK_DIR (where the source and build go; default ./fluidsynth-build).
#
# Written for bash 3.2, which is what macOS has.

set -euo pipefail
# With pipefail, piping into a reader that stops early (grep -q, head) fails once the writer gets SIGPIPE, so this
# script never does: it matches against captured output instead.

if [ $# -ne 2 ]; then
    echo "Usage: $0 <windows-x64|linux-x64|macos-universal> <output directory>" >&2
    exit 2
fi

platform="$1"
out_root="$2"
tag="${FLUIDSYNTH_TAG:-v2.6.3}"
here="$(cd "$(dirname "$0")" && pwd)"
work="${WORK_DIR:-$PWD/fluidsynth-build}"
out="$out_root/$platform"

case "$platform" in
    windows-x64) library=fluidsynth.dll ;;
    linux-x64) library=libfluidsynth.so ;;
    macos-universal) library=libfluidsynth.dylib ;;
    *)
        echo "Unknown platform: $platform" >&2
        exit 2
        ;;
esac

fail() {
    echo "FAILED: $*" >&2
    exit 1
}

# --- Source ------------------------------------------------------------------------------------------------------
# GCEM (required) and signalsmith (the limiter) are submodules; the test data submodule is large and isn't needed.
mkdir -p "$work"
if [ ! -d "$work/src/.git" ]; then
    git clone --quiet --depth 1 --branch "$tag" https://github.com/FluidSynth/fluidsynth.git "$work/src"
    git -C "$work/src" submodule update --quiet --init --depth 1 gcem signalsmith-audio-basics
fi
commit="$(git -C "$work/src" rev-parse HEAD)"

# --- Configure and build -----------------------------------------------------------------------------------------
# Everything optional is off: no audio or MIDI drivers (the app plays through Java Sound), no glib (the C++11 OS
# layer), no libsndfile (so no SF3), no OpenMP, no network. Native DLS and the signalsmith limiter stay on.
flags=(
    -DCMAKE_BUILD_TYPE=Release
    -DBUILD_SHARED_LIBS=ON
    -Dosal=cpp11
    -Denable-native-dls=ON
    -Denable-signalsmith=ON
    -Denable-libsndfile=OFF
    -Denable-openmp=OFF
    -Denable-threads=ON
    -Denable-readline=OFF
    -Denable-network=OFF
    -Denable-ipv6=OFF
    -Denable-dbus=OFF
    -Denable-systemd=OFF
    -Denable-ladspa=OFF
    -Denable-midishare=OFF
    -Denable-jack=OFF
    -Denable-oss=OFF
    -Denable-alsa=OFF
    -Denable-pulseaudio=OFF
    -Denable-pipewire=OFF
    -Denable-sdl3=OFF
    -Denable-portaudio=OFF
    -Denable-dsound=OFF
    -Denable-wasapi=OFF
    -Denable-waveout=OFF
    -Denable-winmidi=OFF
    -Denable-coreaudio=OFF
    -Denable-coremidi=OFF
    -Denable-framework=OFF
    -Denable-opensles=OFF
    -Denable-oboe=OFF
    -Denable-aufile=OFF
)
case "$platform" in
    # The C++ and thread runtimes go inside the library, so it needs nothing MinGW-specific at run time.
    windows-x64) flags+=(-DCMAKE_SHARED_LINKER_FLAGS="-static -static-libgcc -static-libstdc++") ;;
    # libstdc++ goes inside the library, so it doesn't depend on the distribution's C++ runtime version.
    linux-x64) flags+=(-DCMAKE_SHARED_LINKER_FLAGS="-static-libstdc++ -static-libgcc") ;;
    macos-universal) flags+=(-DCMAKE_OSX_ARCHITECTURES="arm64;x86_64" -DCMAKE_OSX_DEPLOYMENT_TARGET=11.0) ;;
esac

generator=()
if command -v ninja > /dev/null 2>&1; then generator=(-G Ninja); fi

build="$work/build-$platform"
rm -rf "$build"
# (The empty-array guard is for bash 3.2, which treats "${generator[@]}" as unbound under set -u.)
cmake -S "$work/src" -B "$build" ${generator[@]+"${generator[@]}"} "${flags[@]}"
cmake --build "$build" --target libfluidsynth

# --- Collect ------------------------------------------------------------------------------------------------------
# The build names the library by its version (libfluidsynth-3.dll, libfluidsynth.so.3.x.y, libfluidsynth.3.x.y.dylib);
# it ships under one stable name instead.
case "$platform" in
    windows-x64) pattern="$build/src/libfluidsynth*.dll" ;;
    linux-x64) pattern="$build/src/libfluidsynth.so.*" ;;
    macos-universal) pattern="$build/src/libfluidsynth.*.dylib" ;;
esac
built=""
for candidate in $pattern; do
    # The versioned file itself, not the links to it.
    if [ -f "$candidate" ] && [ ! -L "$candidate" ]; then built="$candidate"; fi
done
[ -n "$built" ] || fail "the build produced no library in $build/src"

mkdir -p "$out"
cp "$built" "$out/$library"
case "$platform" in
    windows-x64 | linux-x64) strip --strip-unneeded "$out/$library" ;;
    macos-universal)
        strip -x "$out/$library"
        # Stripping invalidates the linker's signature; arm64 code must be signed to load.
        codesign --force --sign - "$out/$library"
        ;;
esac

# --- Check --------------------------------------------------------------------------------------------------------
# What the library loads besides itself, one name per line.
dependencies() {
    case "$platform" in
        windows-x64) objdump -p "$out/$library" | sed -n 's/^[[:space:]]*DLL Name: //p' ;;
        linux-x64) readelf -d "$out/$library" | sed -n 's/.*(NEEDED).*\[\(.*\)\]/\1/p' ;;
        macos-universal) otool -L "$out/$library" | awk 'NR > 1 && $1 !~ /libfluidsynth/ {print $1}' | sort -u ;;
    esac
}

# Whether a dependency is part of the operating system.
allowed() {
    case "$platform" in
        windows-x64)
            case "$(echo "$1" | tr '[:upper:]' '[:lower:]')" in
                kernel32.dll | api-ms-win-crt-*.dll) return 0 ;;
            esac
            ;;
        linux-x64)
            case "$1" in
                libc.so.6 | libm.so.6 | libpthread.so.0 | libdl.so.2 | librt.so.1 | ld-linux-x86-64.so.2) return 0 ;;
            esac
            ;;
        macos-universal)
            case "$1" in
                /usr/lib/libSystem.B.dylib | /usr/lib/libc++.1.dylib) return 0 ;;
            esac
            ;;
    esac
    return 1
}

# The functions the library exports, one name per line.
exports() {
    case "$platform" in
        windows-x64) objdump -p "$out/$library" | sed -n '/\[Ordinal\/Name Pointer\] Table/,/^$/p' | awk 'NF > 1 {print $NF}' ;;
        linux-x64) nm -D --defined-only "$out/$library" | awk '{print $3}' ;;
        macos-universal) nm -gU "$out/$library" | awk 'NF == 3 {print $3}' | sed 's/^_//' | sort -u ;;
    esac
}

deps="$(dependencies)"
for dependency in $deps; do
    allowed "$dependency" || fail "the library needs $dependency, which isn't part of the operating system"
done

symbols="$(exports)"
for symbol in $(grep -v '^#' "$here/symbols.txt"); do
    grep -qx "$symbol" <<< "$symbols" || fail "the library doesn't export $symbol"
done

case "$platform" in
    linux-x64)
        dynamic_symbols="$(objdump -T "$out/$library")"
        glibc="$(grep -o 'GLIBC_[0-9.]*' <<< "$dynamic_symbols" | sed 's/GLIBC_//' | sort -uV | sed -n '$p')"
        [ "$(printf '%s\n%s\n' "$glibc" 2.28 | sort -V | sed -n '$p')" = "2.28" ] ||
            fail "the library needs glibc $glibc; it must run on 2.28"
        case "$dynamic_symbols" in *GLIBCXX_*) fail "the library depends on libstdc++" ;; esac
        ;;
    macos-universal)
        archs="$(lipo -archs "$out/$library")"
        case "$archs" in *arm64*) ;; *) fail "no arm64 in the library ($archs)" ;; esac
        case "$archs" in *x86_64*) ;; *) fail "no x86_64 in the library ($archs)" ;; esac
        ;;
esac

# --- Describe -----------------------------------------------------------------------------------------------------
if command -v sha256sum > /dev/null 2>&1; then
    sha="$(sha256sum "$out/$library" | awk '{print $1}')"
else
    sha="$(shasum -a 256 "$out/$library" | awk '{print $1}')"
fi
compiler_path="$(sed -n 's/^CMAKE_CXX_COMPILER:[A-Z]*=//p' "$build/CMakeCache.txt")"
compiler="$("$compiler_path" --version 2> /dev/null | sed -n 1p || true)"
{
    echo "FluidSynth $tag ($commit), built by native/fluidsynth/build.sh for $platform."
    echo "Source: https://github.com/FluidSynth/fluidsynth/tree/$tag (LGPL-2.1-or-later; see ../COPYING)"
    echo
    echo "Built:     $(date -u '+%Y-%m-%d %H:%M UTC')"
    echo "Compiler:  $compiler"
    echo "CMake:     $(cmake --version | sed -n 1p)"
    echo "Library:   $library, $(wc -c < "$out/$library" | tr -d ' ') bytes, SHA-256 $sha"
    case "$platform" in
        linux-x64) echo "glibc:     needs $glibc or later" ;;
        macos-universal) echo "Arches:    $archs, macOS 11.0 or later" ;;
    esac
    echo
    echo "Needs:"
    for dependency in $deps; do echo "  $dependency"; done
    echo
    echo "CMake options:"
    for flag in "${flags[@]}"; do echo "  $flag"; done
} > "$out/BUILD-INFO.txt"

cat "$out/BUILD-INFO.txt"
