# Hushtype

A voice keyboard for Android. You speak, it types. **All speech recognition runs on your phone** – no
audio, text or analytics ever leave the device. Built on [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx)
with NVIDIA Parakeet, Moonshine, Whisper and streaming Zipformer models.

---

## 1. Put it on GitHub and build it

1. Create a new **empty** repository on GitHub.
2. Unzip `Hushtype.zip`. Upload the contents of the `Hushtype` folder to the repository
   (**Add file > Upload files**).
   * GitHub's web page accepts **at most 100 files per upload** and this project has about 140.
     Upload in two commits, for example first the `app` folder, then everything else.
   * The `.github` folder is hidden on macOS/Linux (macOS: press `Cmd+Shift+.` in Finder). If it did not
     upload, open the **Actions** tab > **set up a workflow yourself**, paste the contents of
     `ci-workflow-copy/build.yml`, and commit it. (The file name `build.yml` is fine.)
3. Open the **Actions** tab. The workflow **Build Hushtype** runs by itself after the upload. You can also start
   it with **Run workflow**.
4. When it is green, open the run and scroll to **Artifacts** at the bottom:

| Artifact | What it is |
|---|---|
| `Hushtype-full-apks` | The app, with in-app model download. **This is the one you want.** |
| `Hushtype-offline-apks` | The same app without the INTERNET permission. Models are imported from a file. |
| `Hushtype-bundles` | `.aab` files, only needed for Google Play. |
| `unit-test-report` | Test results. |

For the **Galaxy S10e** install `Hushtype-<version>-full-arm64-v8a.apk` (or the `universal` one, which is bigger).
Download the artifact zip on the phone, unzip it, tap the APK, allow "install unknown apps" when asked.

Both flavors have the **same application id**, so they replace each other if installed one after the other.
Signing key and application id stay the same between builds, so a new build **updates in place and keeps your
downloaded models**.

### First start

The app walks you through five steps: welcome, microphone permission, choose and download a model, enable the
keyboard, switch to it and test. After that you get three tabs: **Home**, **Models**, **Settings**.

---

## 2. Models

Chosen for a 6 GB phone. The default is **Parakeet TDT-CTC 110M**: fast, accurate English with punctuation.

| Model | Languages | Download | Mode | Notes for the S10e |
|---|---|---|---|---|
| Moonshine Tiny | English | 30 MB | phrase | Smallest, fastest |
| Moonshine Base | English | 111 MB | phrase | Good balance |
| **Parakeet 110M (default)** | English | 104 MB | phrase | Best everyday choice |
| Parakeet 0.6B v2 | English | 482 MB | phrase | Most accurate English; shows a *tight memory* warning |
| Parakeet 0.6B v3 | 25 European languages | 487 MB | phrase | Same warning |
| Whisper Tiny / Base / Small | ~99 languages | 116 / 208 / 639 MB | phrase | Small may show a *tight memory* warning |
| Streaming Zipformer 20M | English | 128 MB | live | Text appears while you speak |
| Streaming Zipformer | English | 310 MB | live | Live text, larger model |
| Nemotron Speech Streaming 0.6B | English | 464 MB | live | Needs more RAM than a 6 GB phone; the app refuses to install it |

*phrase* models are cut into phrases by a voice-activity detector (Silero VAD) and transcribed after each pause,
so you can dictate for minutes. *live* models stream text as you speak. Whether live text is shown while you speak
or only after each phrase is a **setting**.

The memory policy is automatic: only one model is in memory, it is unloaded after 5 idle minutes (changeable) or
when Android asks for memory, and a model that crashes while loading is not loaded again until you retry.

Importing a model without internet: download the model's `.tar.bz2` from the
[sherpa-onnx asr-models release](https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models) and use
**Models > Import file** (works in both flavors).

## 3. Using the keyboard

* Tap the big microphone to start, tap again to stop. It stops by itself after a silence (setting, default 10 s).
* Punctuation comes from the model, plus Android's own capitalization rules for the text field, plus spoken
  commands: *comma, period, full stop, colon, semicolon, question mark, exclamation mark, new line, new paragraph*,
  and **"scratch that" / "delete that" / "undo that"** which removes the last phrase.
  Commands can be switched off in Settings. Password fields get no live text and no forced capitals.
* Keys: letters, number row, two symbol pages, shift (double tap = caps lock), globe (long-press the space bar to
  pick another keyboard), undo-phrase key, enter that matches the field (Go / Search / Send / Next / Done).
* Haptic feedback is **off by default** (Settings > Keyboard > Vibrate on key press). Theme: System / Light / Dark / Dynamic colors.

---

## 4. Signing

Without any setup every build is signed with the shared **test key** in `signing/`. That is practical for
personal use because all builds then update each other. **The test key is public – never use it for Google Play
or give APKs signed with it to other people.**

To sign with your own key:

```bash
keytool -genkeypair -v -keystore hushtype-release.jks -alias hushtype \
        -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 hushtype-release.jks      # macOS: base64 -i hushtype-release.jks
```

Then add four repository secrets (**Settings > Secrets and variables > Actions**):
`HUSHTYPE_KEYSTORE_BASE64` (the base64 text), `HUSHTYPE_KEYSTORE_PASSWORD`, `HUSHTYPE_KEY_ALIAS`,
`HUSHTYPE_KEY_PASSWORD`. Keep the `.jks` file and its passwords safe: losing them means you can never update the
app again. **Changing the signing key later means uninstalling first, which deletes the downloaded models.**

Publishing a **GitHub Release**: create and push a tag such as `v1.0`; the workflow attaches all APKs and AABs.

`R8` shrinking is off by default (smaller risk, bigger APK). Try `-Phushtype.minify=true` only after testing a
minified build on the phone.

## 5. Tests

* **Unit tests** (JUnit, run on every build): text post-processing (capitalization, punctuation, spoken commands),
  keyboard text insertion/undo, dictation state machine, model catalog, archive extraction (bz2/tar, path
  traversal, truncated and cancelled installs), resumable HTTP download (Range, redirects, retry rules).
* **Instrumentation tests** (`app/src/androidTest`): model install on a real file system, preferences, keyboard
  layout, manifest checks (keyboard is registered, INTERNET only in the `full` flavor). They are **compiled on
  every build** and **run on an emulator** when you start the workflow by hand with *run_emulator_tests* ticked.

Locally: `./gradlew testFullDebugUnitTest` and `./gradlew connectedFullDebugAndroidTest`
(Android Studio, JDK 17, and `app/libs/sherpa-onnx-2.0.2.aar` – see `app/libs/README.txt`).

## 6. Project map

```
app/src/main/java/app/hushtype/keyboard/
  asr/         speech engines (offline + VAD, streaming), engine host thread, idle unload
  audio/       microphone recorder
  dictation/   dictation controller + state machine
  ime/         input method service, keyboard views, text committer (composing text, undo)
  model/       catalog, store, installer (tar.bz2), HTTP downloader, WorkManager worker + manager
  settings/    preferences          text/   post-processor (pure Kotlin)
  ui/          app screens (onboarding, home, models, settings), key and mic views, colors
  util/        haptics, crash log, formatting
app/src/full/  manifest that adds INTERNET (the `full` flavor)
design/        launcher icon concepts and the chosen icon (see design/README.md)
signing/       shared TEST keystore
```

Changing the package name: edit `hushtype.applicationId` in `gradle.properties`. It cannot be changed after you
publish. `app.hushtype.keyboard` is a **placeholder** – pick your own before any public release.

## 7. Honest status – read this

This version was written without access to Android's build servers, so:

* **Verified here:** all pure logic (83 unit tests pass), and every Kotlin file type-checks against the Android
  SDK, the sherpa-onnx API and approximations of the AndroidX/Material classes; all resource references resolve.
* **Not verified:** a real Gradle/AGP build (versions: AGP 8.13.0, Kotlin 2.2.20, Gradle 8.14.3 – if the first
  Actions run fails, send me the red error lines), layout inflation, and **nothing has run on a phone yet**.
  Expect small first-run issues; the Actions log tells exactly where.
* Launcher icon: your choice, B2-1 with exponentially falling bars – see `design/README.md`.
* Model licenses: Parakeet is CC-BY-4.0 (attribution is shown in Settings > About > Open-source licenses). The license text for
  Nemotron and the larger Zipformer should be checked on their model pages before any commercial use.
* The in-app download goes only to `github.com/k2-fsa/sherpa-onnx/releases` and is verified with SHA-256.

## 8. Licenses

Hushtype's own code: choose a license before publishing (none is declared yet).
Third party: sherpa-onnx (Apache-2.0), ONNX Runtime (MIT), Silero VAD (MIT), Apache Commons Compress
(Apache-2.0), AndroidX / Material Components / Kotlin (Apache-2.0), and the speech models listed above.
