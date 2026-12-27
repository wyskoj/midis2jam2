# FluidSynth on the desktop

The desktop app plays and records MIDI through a FluidSynth library it carries itself, with the GeneralUser GS
soundbank (`sharedAssets/general_user.sf2`) as its default sound. Gervill, the synthesizer built into Java, stays
available as a second built-in choice. This page is about the native library: what ships, how it is built, and how
the app loads it. Android has its own FluidSynth build; see [Android](#android).

## What ships

The libraries are committed under `app/src/desktopMain/resources/natives/fluidsynth/`, so they travel inside the jar.
The jar is all that the installers, the bare uber-jars and the renderer child process have in common.

| Folder | File | Built with |
|---|---|---|
| `windows-x64/` | `fluidsynth.dll` | MSYS2 UCRT64 (MinGW gcc), runtimes linked in |
| `linux-x64/` | `libfluidsynth.so` | gcc on `manylinux_2_28`, so it runs on glibc 2.28 and later |
| `macos-universal/` | `libfluidsynth.dylib` | Xcode clang; arm64 and x86_64 in one file, macOS 11 and later |

- **`BUILD-INFO.txt`** in each folder records the tag and commit, the compiler, the CMake options, the library's
  SHA-256 and what it links against.
- **`COPYING`** is FluidSynth's license (LGPL-2.1).
- **Other platforms**, such as arm64 Windows and arm64 Linux, have no library. There the app reports that FluidSynth
  can't start, and Gervill and MIDI devices still work.

## How it is built

`native/fluidsynth/build.sh <platform> <output directory>` is the only recipe. CI runs it, and so can a developer.

The build is deliberately small:
- **OS layer:** C++11 threads, so no glib.
- **No audio or MIDI drivers:** the app renders audio itself and plays it (see [Where the sound goes](#where-the-sound-goes)).
- **No libsndfile**, so no SF3 soundbanks.
- **No OpenMP, no network.**
- **Kept:** native DLS support and the signalsmith limiter, which the app turns on.

The script then checks the library:
- it must load nothing but the operating system's own libraries;
- on Linux, it must need glibc 2.28 at most;
- on macOS, it must contain both architectures;
- it must export every function the app binds, as listed in `native/fluidsynth/symbols.txt`.

When the binding (`FluidSynthApi`) gains a function, add it to `symbols.txt` too.

### Rebuilding

**With CI.** Run the **Build FluidSynth** workflow (`.github/workflows/build-fluidsynth.yml`), with a tag if you're
updating. It also runs by itself whenever `native/fluidsynth/` or the workflow changes. Download the
`fluidsynth-natives` artifact, replace `app/src/desktopMain/resources/natives/fluidsynth/<platform>/` with its folders
(keep `COPYING`), and commit.

**Locally, one platform at a time:**

```bash
# Windows, in an MSYS2 UCRT64 shell (pacman -S git mingw-w64-ucrt-x86_64-{gcc,cmake,ninja})
native/fluidsynth/build.sh windows-x64 app/src/desktopMain/resources/natives/fluidsynth

# Linux, from any machine with Docker
docker run --rm -v "$PWD:/repo" -w /repo -e WORK_DIR=/work quay.io/pypa/manylinux_2_28_x86_64 bash -c \
  '/opt/python/cp312-cp312/bin/pip install cmake ninja && PATH=/opt/python/cp312-cp312/bin:$PATH \
   native/fluidsynth/build.sh linux-x64 app/src/desktopMain/resources/natives/fluidsynth'

# macOS, with Xcode's command-line tools and CMake
native/fluidsynth/build.sh macos-universal app/src/desktopMain/resources/natives/fluidsynth
```

The source and build go in `./fluidsynth-build/` (git-ignored), or in `WORK_DIR`. `FLUIDSYNTH_TAG` picks the version;
the default is `v2.6.3`.

**When updating FluidSynth,** rebuild every platform from the same tag, and update the version in
`app/licenses/BUNDLED-NOTICES.txt`.

## How the app loads it

The binding is JNA, so no JVM flags are needed, and the main process on Windows and Linux runs without any.

1. **Override first.** The environment variable `MIDIS2JAM2_FLUIDSYNTH_LIBRARY`, or the system property
   `midis2jam2.fluidsynth.library`, can name a library to use instead. It takes an absolute path, or `system` for the
   operating system's own (for example a distribution's `libfluidsynth.so.3`). The renderer child process is given
   the same choice.
2. **Otherwise, the bundled library.** It is copied out of the jar into `~/.midis2jam2/cache/`, in a folder named
   after its content. A library that is in use is therefore never overwritten, and the app and its renderer child can
   copy it at the same time.
3. **Then the checks.** The app checks for FluidSynth 2 and binds every function at once, so a wrong library fails
   straight away with a clear message.

The library is only looked for when FluidSynth is about to play or record, never when the device list is shown.
GeneralUser GS is copied out of the jar the same way, because FluidSynth only loads soundbanks from files.

## Where the sound goes

- **Windows and macOS:** Java Sound.
- **Linux:** the sound server, through PulseAudio's client library (`libpulse-simple.so.0`, bound with JNA). PipeWire
  serves it too, through `pipewire-pulse`. The app is listed in the volume mixer, and plays to the output chosen there.
- **Linux without a sound server or that library:** Java Sound. The log says why.

On Linux, Java Sound only knows ALSA. Unless a package such as `pipewire-alsa` points ALSA at the sound server, ALSA
plays straight to a sound card of its own choosing, which may not be the one the user listens to. **Gervill still plays
this way**, because Java opens its output, so on Linux it may need that package.

## License

FluidSynth is LGPL-2.1-or-later, and the app meets that license in four ways:
- it ships the library unmodified, as a separate file;
- it ships the license text beside the library;
- it names the source tag in `BUILD-INFO.txt` and in the third-party notices;
- it lets the user put their own build in its place (the override above).

`app/licenses/BUNDLED-NOTICES.txt` holds these notices and GeneralUser GS's license. The `copyLicenseReport` task
appends it to the generated dependency report that the app shows.

## Android

Android doesn't use any of this:
- It uses a prebuilt FluidSynth 2.5.0 from FluidSynth's own releases, with glib, Oboe and their dependencies, in
  `app/src/androidMain/jniLibs/`.
- It calls the library through the JNI bridge in `app/src/androidMain/cpp/native-lib.cpp`.
- It plays all ports on one synth with 16 channels per port.

The desktop build recipe could produce Android libraries too, which would let Android drop glib and Oboe, but that
hasn't been done.
