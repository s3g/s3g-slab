# Developing s3g SLAB

For shared Thor controls, layout measurements and on-device comparison checks, see the [Thor GUI style guide](https://github.com/s3g/s3g-rout/blob/main/THOR_GUI_STYLE.md).

## Build Corpus for the AYN Thor

Use Bash, Zsh, JDK 17, Android SDK Platform 34, Build Tools 34.0.0, NDK
30.0.16248370, a host C++17 compiler and `zip`. The build renders the five factory synth sources using `CXX_FOR_BUILD` (default `c++`). Set `ANDROID_SDK_ROOT` if the SDK is outside its
default location. FluCoMa and Eigen headers are included in `corpus/third_party`.

Run `./scripts/build.sh` from the repository root. It builds the same Corpus APK
as `./scripts/build-thor.sh` and prints the path to the signed APK in `build/`.
The package ID is `com.s3g.nout.thor`. Set `NOUT_DEBUG_KEYSTORE` to the existing
Thor development key if it is outside `.debug/debug.keystore`. An in-place Android
update requires the installed package's signing identity.

Install the printed APK with `adb install --no-streaming -r path/to/nout.apk`.

## Release build

Run `./scripts/build.sh thor-release` to create `build/s3g-slab-0.15.0.apk`. Set `SLAB_RELEASE_KEYSTORE` to the existing Thor signing key and supply `SLAB_RELEASE_KEY_PASSWORD` through the environment. The historical alias is `androiddebugkey`. Use `SLAB_RELEASE_KEY_ALIAS` if the keystore uses another alias for the same key. Existing NOUT Corpus and SLAB Thor installations share a package and signing certificate. The release script checks that certificate and APK alignment before exporting the file.

Publish the signed APK with both USB helpers and a single `SHA256SUMS.txt` covering all three downloads. Keep the release filenames consistent so the manual links work on each release.

| Release asset | Source | Run on |
| --- | --- | --- |
| `SLAB-USB-MIDI.sh` | [USB MIDI script](docs/downloads/SLAB-USB-MIDI.sh) | Thor, using its built-in script picker |
| `Mount-SLAB.command` | [Finder mounting script](scripts/Mount%20SLAB.command) | Mac, with Android SDK Platform-Tools installed |

## Checks

Run `./corpus/scripts/test-material.sh` to exercise sample analysis and
corpus playback. On the Thor, check an import, engine audition and load, and a
Control Clip recording with touch and the controller.

Preview the [manual](docs/index.html) with `python3 -m http.server 8000 --directory docs`.
