# Bluetooth Microphone (Android MVP)

Turns the phone's built-in microphone into a live microphone for a Bluetooth speaker.

1. Pair a speaker in Android Bluetooth settings.
2. Open the app and tap **Start microphone**.
3. Your voice streams as live PCM to the Bluetooth media output (normally A2DP).

While the session runs, the app holds transient, duckable audio focus. Another player on the same phone *may* lower its volume, but Android and that player decide what actually happens.

The app is offline. It has no accounts, analytics, recordings, or Internet permission. The specification is in [REQUIREMENTS.md](REQUIREMENTS.md).

> **Hardware status:** the app builds and its automated JVM tests pass. Instrumented UI and manifest tests pass on one real phone, but live Bluetooth streaming has **not** been tested yet. Bluetooth routing, latency, and ducking behaviour are unverified (see [docs/DEVICE_TEST_MATRIX.md](docs/DEVICE_TEST_MATRIX.md)).

## Pinned toolchain and versions

| Component | Version |
| --- | --- |
| JDK used for builds | OpenJDK 21.0.13 (Homebrew `openjdk@21`); bytecode target Java 17 |
| Gradle (wrapper, SHA-256 pinned) | 9.6.1 |
| Android Gradle Plugin | 9.5.3 (built-in Kotlin) |
| Kotlin / Compose compiler plugin | 2.5.0 |
| compileSdk | 37, minor API level 2 (`android-37.2`) |
| targetSdk / minSdk | 37 / 26 |
| Build-tools | 36.0.0 (AGP 9.5 default) |
| Compose BOM | 2026.12.00 (UI 1.13.1, Material3 1.5.0) |
| core-ktx / activity-compose / lifecycle | 1.19.1 / 1.13.0 / 2.11.1 |
| DataStore Preferences | 1.3.0 |
| kotlinx-coroutines | 1.11.0 |
| JUnit / androidx.test ext-junit / runner | 4.13.2 / 1.3.0 / 1.7.0 |

All versions are in `gradle/libs.versions.toml`, and none are dynamic. They were chosen on 2026-12-10 from Google Maven, Maven Central, and the AGP compatibility table, which lists Gradle 9.6.0 as the minimum and API 37 as the maximum for AGP 9.5.

## Prerequisites (macOS commands used for this repository)

```bash
# JDK 17+ (21 used here); keg-only, not linked system-wide
brew install openjdk@21
export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home

# Android SDK command-line tools -> ~/Library/Android/sdk/cmdline-tools/latest
#   (download commandlinetools-mac_arm64-*_latest.zip from https://developer.android.com/studio#command-tools)
export ANDROID_HOME=$HOME/Library/Android/sdk
yes | $ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager --licenses
$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager "platform-tools" "platforms;android-37.2" "build-tools;36.0.0"

# Tell Gradle where the SDK is (file is git-ignored)
echo "sdk.dir=$ANDROID_HOME" > local.properties
```

Android Studio with SDK Platform 37.2 installed works too.

## Build, test, lint

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
./gradlew :app:assembleDebugAndroidTest              # compile instrumented tests
./gradlew :app:connectedDebugAndroidTest             # needs a connected device/emulator
```

`connectedDebugAndroidTest` uninstalls the app when it finishes. Run `./gradlew :app:installDebug` **afterwards** if you want the app to stay on the phone.

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Continuous integration

`.github/workflows/android-ci.yml` runs on every push to `main` and on every pull request:
- validates the Gradle wrapper
- sets up JDK 21 and Android platform 37.2
- runs `assembleDebug`, `testDebugUnitTest`, `lintDebug` and `assembleDebugAndroidTest`
- uploads the test/lint reports and the debug APK as artifacts

Instrumented and hardware tests are not run in CI.

`local.properties` (your local SDK path) and all build outputs are git-ignored. A fresh clone needs only the prerequisites above.

## Install and run

```bash
$ANDROID_HOME/platform-tools/adb install -r app/build/outputs/apk/debug/app-debug.apk
```

1. Pair and connect a Bluetooth speaker in system settings. The **Open Bluetooth settings** button goes there.
2. Open **Bluetooth Microphone** and choose the speaker under *Connected speakers*.
3. Tap **Start microphone** and allow microphone access when asked. Granting permission does not start the microphone. Tap Start again.
4. The status shows *Starting* while output is muted until both routes are confirmed, then *Live*.
5. Stop from the app or from the notification's **Stop** action.

Start at a low speaker volume and keep the phone away from the speaker to avoid feedback.

## Permissions

| Permission | Why |
| --- | --- |
| `RECORD_AUDIO` | Live capture of the built-in mic. It is requested at runtime, and permanent denial links to app settings. |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE` | Microphone foreground service, so the session keeps running when the screen locks. The second permission is required on API 34+. |
| `POST_NOTIFICATIONS` | API 33+. Shows the ongoing notification with Stop. Optional: if it is denied, the app explains this and still works. |

The app declares no Bluetooth, location, or Internet permission. Output devices come from `AudioManager.getDevices()`, which does not need `BLUETOOTH_CONNECT`, and pairing happens in system settings. The APK also contains `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, a signature-level permission that `androidx.core` adds automatically.

## Architecture (summary)

```
MainActivity (Compose UI) ── MicrophoneViewModel ── observes ──▶ SessionController.snapshot (StateFlow)
        │ Start (visible + permission)                                   ▲
        ▼                                                                │ events (serialised)
MicrophoneService (FGS, microphone) ── start/stop ──▶ SessionController ─┼─ AudioFocusController
                                                                         ├─ AudioRouteMonitor
                                                                         └─ AudioEngine (AudioRecord → PcmProcessor → AudioTrack)
```

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for details.

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| Start disabled, "No Bluetooth media speaker" | The speaker must be **connected** for media audio, not just paired. Some speakers connect only for calls (SCO), and those are not supported. |
| "Audio route could not be confirmed" | Android did not route the stream to the chosen speaker within 2 s. Reconnect the speaker, or select it as the media output in the system output switcher. |
| "Did not grant audio focus" | A phone call or another app holds exclusive focus. Try again later. |
| Stops when a notification sound or other app plays | Expected. Any focus loss, including "can duck", ends the session, and you need to restart it explicitly. |
| Music did not get quieter | The other app decides whether to duck, pause, or ignore. The app does not claim attenuation. |
| Howling or feedback | Lower the speaker volume, increase the distance, or reduce gain. |
| Silence with a live level meter | Check the Android microphone privacy toggle and the speaker volume. |

## Limitations

- Bluetooth A2DP adds latency, often hundreds of milliseconds. Speaker buffering cannot be tuned away, and the app does not promise any latency.
- Ducking is not guaranteed. The app cannot control music from another phone, FM, USB, or the speaker itself.
- Route changes are asynchronous in Android. The app mutes on the routing callback and checks every 250 ms, so a few milliseconds of audio could reach a new route before it stops. It never deliberately keeps playing through the phone speaker.
- BLE Audio outputs (API 31+) are offered on a best-effort basis. LE Audio compatibility is not guaranteed.
- English UI only. The package `com.example.bluetoothmicrophone` must be changed before publication.

## Test status (2026-12-10)

| Check | Result |
| --- | --- |
| `assembleDebug` | PASS |
| `testDebugUnitTest` | PASS: 57 tests, 0 failures |
| `lintDebug` | PASS: 0 errors, 1 warning (newer Gradle available; kept 9.6.1 deliberately) |
| `assembleDebugAndroidTest` | PASS (compiles) |
| `installDebug` + `connectedDebugAndroidTest` | PASS: 6 instrumented tests (UI and manifest only) on HBP-LX9, Android 12 / API 31 |
| Hardware acceptance (AC-02…AC-07, AC-09) | NOT RUN |

Full details are in [docs/IMPLEMENTATION_REPORT.md](docs/IMPLEMENTATION_REPORT.md).
