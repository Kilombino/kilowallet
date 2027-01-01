# Reproducible build — Kilowallet

Rebuild the published APK yourself and confirm it matches, byte for byte.

## 1. What is and is not compiled here

The BTC wallet is **pure JVM/Kotlin + Android Gradle Plugin**. secp256k1 arithmetic,
RIPEMD-160, Base58Check, Bech32 and BIP-32 derivation are all Kotlin in
`app/src/main/java/com/kilombino/pyblockwatch/crypto/` (the package keeps the app's first
name, PyBLØCK Watch), compiled from this repo; the
spending wallet's signatures are RFC 6979 and pinned to the published secp256k1 vectors
in `SigningTest`.

Since 0.10.0 the APK carries **one native library of ours**: the **Ark engine**,
`lib/arm64-v8a/libkilombino_ark.so` — the Paperclip/bark wallet (Rust, MIT) that runs
Ark inside the app. It is not a prebuilt blob: it is rebuilt from a pinned commit of
[Kilombino/paperclip-wallet-app](https://github.com/Kilombino/paperclip-wallet-app),
reproducibly, and the release build refuses any library whose SHA-256 differs from the
pin in `ark-engine/ENGINE` (§8). It holds the Ark wallet's keys; the BTC spending
wallet's keys never reach it except as the shared words, when the user chooses one set
of words for both. It ships for arm64-v8a only; on other ABIs the wallet runs without Ark.

The other native code in the APK is prebuilt helpers with **no cryptographic role**,
pulled transitively and pinned by hash like every other dependency:
`libandroidx.graphics.path.so` (a Compose path parser), and
`libimage_processing_util_jni.so` and `libsurface_util_jni.so` from CameraX.

It also carries **Tor**: since 1.1.7 it is **Arti**, the Tor Project's Tor in Rust
(MIT/Apache-2.0), as the program `lib/arm64-v8a/libarti.so` (named like a library so Android
extracts it next to the app's native code, from where the app runs it). Like the Ark engine
it is rebuilt from a pinned tag, reproducibly, and the release build refuses any program
whose SHA-256 differs from the pin in `tor-engine/ENGINE` (§9). It only runs when a
connection needs Tor (Lightning, a `.onion` node), as a local SOCKS proxy; it holds no keys.
Until 1.1.6 the APK carried Guardian Project's prebuilt `tor-android` (C Tor) instead.

Since 0.28.0 it also carries **Lightning**: `lib/arm64-v8a/libgojni.so`, an LND node built with
gomobile from a pinned commit of [Kilombino/lnd](https://github.com/Kilombino/lnd) (Lightning
Fork for Bitcoin BLAKE2b, MIT), shipped inside `app/libs/Lndmobile.aar`. It is rebuilt
reproducibly too, and the release build refuses any library whose SHA-256 differs from the pin
in `lnd-engine/ENGINE` (§11). It holds the Lightning wallet's keys.

All four engines ship for arm64-v8a only; the other ABIs get the Kotlin wallet and the helpers
above, without Ark, Tor or Lightning.

## 2. Toolchain pins

| Component | Version |
|---|---|
| JDK (build) | Temurin/OpenJDK **17.0.20+8** |
| Android Gradle Plugin | **9.4.1** (Kotlin built in) |
| Gradle (wrapper) | **9.8.1** |
| Kotlin (android + compose) | **2.3.10** |
| compileSdk / targetSdk | **37.1** / **35** · build-tools **36.0.0** |
| Jetpack Compose | BOM **2024.12.01** |
| R8 / minify | **on** since 0.18.0 (deterministic: two clean builds still match byte for byte); only the Ark JNI class is kept by name |
| Packaged ABIs | all for the Kotlin app; the Ark, Tor and Lightning engines are arm64-v8a only |
| Ark engine | rustc **1.98.0**, cargo-ndk **4.1.2**, NDK **27.1.12297006**, API **26** |
| Lightning engine | Go **1.27.3**, gomobile/gobind **v0.0.0-20261011034528-197770444867**, the same NDK (§11) |

Also needed on the build machine, and easy to miss:

- `protoc` on the `PATH` (Debian/Ubuntu: `protobuf-compiler`): the Ark engine's build compiles `.proto` files and fails without it.
- an Android SDK **platform** installed (for example `platforms;android-36`), besides the NDK and build-tools: `gomobile bind` refuses to run without one.

## 3. Dependency pinning

`gradle/verification-metadata.xml` records the SHA-256 of **613 resolved artifacts**.
Gradle verifies every one on each build; a mismatch fails the build rather than
producing a quietly different APK. Inspect or regenerate with:

```
./gradlew --write-verification-metadata sha256 assembleRelease
```

## 4. Build

First rebuild the engines and put each where the build looks for it:

- the Ark engine (§8) at `app/src/main/jniLibs/arm64-v8a/libkilombino_ark.so`;
- the Tor engine (§9) at `app/src/main/jniLibs/arm64-v8a/libarti.so`;
- the Lightning engine (§11) at `app/libs/Lndmobile.aar`;
- (since 1.7.0) the Roblosats client zip in `roblo-client/` (§10).

Then:

```
./gradlew clean assembleRelease
# → app/build/outputs/apk/release/app-release-unsigned.apk
```

A keystore is only needed to *sign*. The unsigned APK is what you compare.

## 5. Verified result

Version **1.8.12** (versionCode 291), built from the tag `v1.8.12`:

```
app-release-unsigned.apk
SHA-256  6215d98f925e035a65e65ac37a48da34a7dc1cb31927827fd9c1268fd88c6fd8
```

Each release's notes give its own SHA-256, and the tag holds the engine pins it was built with.
For older releases see this file at their tag (up to 0.20.0 it listed every version's hash).

The method was verified three ways (at 0.20.0), all producing an identical hash:

- two independent clean builds from two separate fresh clones;
- a clone sitting on a **different commit**;
- a **source tarball with no `.git` directory at all**.

That last case is the one that matters and the reason for the `vcsInfo` line in
`app/build.gradle.kts`. By default AGP writes `META-INF/version-control-info.textproto`
into the APK containing the current git commit SHA, which makes the output depend on
git state rather than on source. Anyone verifying from a tarball, a shallow clone or
an exported archive would then get a different hash and reasonably report "does not
reproduce" — for a wallet, a false alarm of that kind is expensive. With the stamp
disabled, the APK is a function of the source alone.

## 6. Comparing against a signed release

The signing block differs by signer by design, so compare the **unsigned** APK:

```
apksigcopier extract published.apk sig.zip
diffoscope your-unsigned.apk published-unsigned.apk
```

Or copy the published signature onto your own build and check the whole file:

```
apksigcopier copy published.apk your-unsigned.apk rebuilt.apk
cmp rebuilt.apk published.apk
```

Do **not** report "does not reproduce" because of the signature — only the signing
block should differ.

## 7. Signing

Releases are signed with APK Signature Scheme **v2 + v3**. v3 carries a rotation
lineage, so the key can be rotated later without users reinstalling and losing their
data. Verify with:

```
apksigner verify -v --print-certs the.apk
```

Published **v0.1.0** signer certificate SHA-256 digest — what AppVerifier shows, and
what every future version must keep:

```
b8d7ad679fbfbe39f5640bce01d675347f52b27b7ae6f3731d2ad982c92ef135
```

The signed v1.8.12 APK you download has SHA-256
`9254f30e6333da7c23978c3b2519580b2b12db65f0c1473d428e5378b5f48569`; the reproducible
unsigned build (§5) is `6215d98…`, and `apksigcopier` (§6) confirms the signed APK is
exactly that build plus this signature. It is signed with `--alignment-preserved`, so the
signed file is the unsigned build plus only a signature block — no re-zipping — which is
what lets a verifier's `apksigcopier copy` reproduce it byte for byte. The certificate is
unchanged from 0.1.0 — the v3 lineage means the key is the same across versions.
Distributed via
[GitHub Releases](https://github.com/Kilombino/kilowallet/releases/tag/v1.8.12),
Zapstore and [fdroid.kilombino.com](https://fdroid.kilombino.com).

## 8. The Ark engine

`ark-engine/ENGINE` pins the library: fork, commit, toolchain and SHA-256. Rebuild it:

```
git clone https://github.com/Kilombino/paperclip-wallet-app && cd paperclip-wallet-app
git checkout 349d199          # commit= in ark-engine/ENGINE (branch kilombino-esplora)
ANDROID_NDK_HOME=/path/to/ndk/27.1.12297006 ./kilombino-ark/build-android.sh
# → 3d4a3435d683250191c8dd0704497545a29d988bd0d8c38dace9cba47e59197a
```

The script remaps the source and toolchain paths, so the result does not depend on where
anything lives: two clean clones in different directories produced that identical hash. Earlier releases
shipped other commits; each tag's `ark-engine/ENGINE` names the one it was built with.
`./gradlew assembleRelease` runs `verifyArkEngine` first and fails if the library in
`jniLibs` differs from the pin, or if any other ABI directory is present.

## 9. The Tor engine (Arti)

`tor-engine/ENGINE` pins the tag, commit, features, toolchain and SHA-256. To rebuild:

```
git clone --branch arti-v2.9.0 https://gitlab.torproject.org/tpo/core/arti
ARTI=$PWD/arti tor-engine/build.sh arm64-v8a
cp arti/target/aarch64-linux-android/release-small/arti app/src/main/jniLibs/arm64-v8a/libarti.so
```

`build.sh` uses cargo-ndk with the NDK in the table above, Android API 26, the `release-small`
profile with all symbols stripped, and path remapping, so the program has no build paths in it and the same bytes come out
on any machine with the same toolchain; its SHA-256 must equal `sha256=` in `ENGINE`. Features:
a SOCKS proxy with `.onion` client support, rustls (no OpenSSL) and SQLite built in; no onion
service hosting, bridges or pluggable transports. (1.1.7-beta2 to 1.6.7 shipped Arti 2.7.0,
`593badad3adc2825153546757fd92e120916bd02c5c012cd6c1bcf319ba09d05` (tag arti-v2.7.0); 1.1.7-beta1 shipped
`b4b50742a24ff3dc540e6fbad4c269c68f515982314629551a0b9834f584d846`, the same build with only debug
info stripped.)


## 10. The Roblosats client

The 🤖 ROBLO tab shows the Roblosats client (AGPL-3.0) in a WebView. Since 1.7.0 it is in every
build, the release one included, so `assembleRelease` needs the client zip next to `CLIENT`.
`roblo-client/CLIENT` pins the client's repository, commit and
SHA-256, and `verifyRobloClient` checks the zip before it is unpacked into `assets/roblo/`. To rebuild
it (the zip is not committed):

```
git clone --branch <branch from CLIENT> https://github.com/Kilombino/roblosats
cd roblosats && git checkout <commit from CLIENT>
(cd frontend && npm ci)
scripts/kilowallet-client.sh <tag from CLIENT> /path/to/kilowallet/roblo-client
```

The script builds from a copy of the commit in a fixed folder (`/tmp/roblo-client-build`: webpack
names the WebAssembly files after the modules' paths) and writes the zip with sorted entries, a fixed
date and fixed permissions, so the same commit and lock file give the same SHA-256. The zip carries
the client's `LICENSE` and a `SOURCE` file with its commit.

## 11. The Lightning engine (LND)

`lnd-engine/ENGINE` pins the fork, tag, commit, toolchain and the SHA-256 of the arm64
`libgojni.so` inside `Lndmobile.aar`. To rebuild:

```
git clone https://github.com/Kilombino/lnd /mnt/datos2/lnd-mobile-246   # the path in ENGINE (dir=)
cd /mnt/datos2/lnd-mobile-246 && git checkout <commit from lnd-branch= in ENGINE>
/path/to/kilowallet/lnd-engine/build.sh
cp mobile/build/android/Lndmobile.aar /path/to/kilowallet/app/libs/
unzip -p mobile/build/android/Lndmobile.aar jni/arm64-v8a/libgojni.so | sha256sum   # = sha256-arm64 in ENGINE
```

`build.sh` expects the SDK at `$HOME/Android/Sdk` and Go 1.27.3 on the `PATH`. Build in the
directory `ENGINE` names: the checkout path stays in the engine's build info.
`./gradlew assembleRelease` runs `verifyLndEngine` first and fails if the library in the AAR
differs from the pin.

Since the release after 1.7.6, `build.sh` links with `-buildid=`, so the hash no longer depends on
where Go and the NDK are installed. 1.7.6 itself shipped `94706da1…dea6`, built without it: to
reproduce that one, build from the `v1.7.6` tag, whose `build.sh` and `ENGINE` match it, with Go
and the SDK under the same `$HOME` layout.
