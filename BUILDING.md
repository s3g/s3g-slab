# Build s3g SLAB for AYN Thor

Install JDK 17, Android SDK Platform 34, Build Tools 34.0.0, NDK 30.0.16248370 and a host C++17 compiler. The scripts also use Bash, Zsh, curl, zip, unzip and shasum. Set `ANDROID_SDK_ROOT` if the SDK is outside `~/Library/Android/sdk`. The first build downloads pinned Shizuku dependencies. The FluCoMa and Eigen headers are included in `corpus/third_party/`.

For a personal build, use your own Android development key. To create one on a fresh checkout, run the following commands once from the repository root.

```sh
mkdir -p .debug
keytool -genkeypair -keystore .debug/debug.keystore -alias androiddebugkey \
  -storepass android -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=Android Debug"
```

Set `NOUT_DEBUG_KEYSTORE` to reuse an existing development keystore. Keep the key for future updates to your own builds. Back up your project before switching between APKs signed with different keys.

```sh
./scripts/build.sh
./corpus/scripts/test-material.sh
```

The build prints the APK path in `build/`. Connect Thor with USB debugging enabled and run `adb install -r <apk-path>` using that path. The Android package is `com.s3g.nout.thor`.

## Release assets

The maintainer builds the public APK with `./scripts/build.sh thor-release`, using the existing Thor signing identity through `SLAB_RELEASE_KEYSTORE` and `SLAB_RELEASE_KEY_PASSWORD`. Set `SLAB_RELEASE_KEY_ALIAS` if the keystore uses an alias other than `androiddebugkey`. The script verifies the release certificate and APK alignment.

Distribute the signed APK with [SLAB-USB-MIDI.sh](docs/downloads/SLAB-USB-MIDI.sh) for Thor and [Mount-SLAB.command](scripts/Mount%20SLAB.command) for macOS. Include all three downloads in `SHA256SUMS.txt`.
