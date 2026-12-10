# CLAUDE.md: Bluetooth Microphone

`REQUIREMENTS.md` is the authoritative specification. Do not expand the MVP scope: no push-to-talk, VAD, Oboe/C++, DSP effects, or networking.

## Build
```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home   # any JDK 17+
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```
- The SDK path is in `local.properties` (git-ignored), and compileSdk is `android-37.2`.
- Versions are pinned in `gradle/libs.versions.toml`, with no dynamic versions.
- AGP 9 has built-in Kotlin. Do **not** apply `org.jetbrains.kotlin.android`.
- The Gradle build cache is deliberately off. It once served a stale resource-merge output after a resource folder was renamed.
- Fix lint findings instead of suppressing them or adding a baseline.

## Layout and ownership
- `audio/`: `AudioEngine` interface plus `AndroidAudioEngine`, which owns the native AudioRecord/AudioTrack and the worker thread. It also holds `PcmProcessor` (pure, allocation-free), `AudioFocusController`, and diagnostics.
- `routing/`: `AudioRouteMonitor` and the pure `RouteVerifier`.
- `session/`: `SessionController`, the single source of truth for the state machine and cleanup order.
- `service/`: `MicrophoneService`, the microphone FGS that owns session lifetime. Sessions start **only** through it.
- `ui/`: the ViewModel and Compose screen. The ViewModel never owns capture.
- Manual DI lives in `BluetoothMicrophoneApp.AppContainer`. Platform APIs stay behind small interfaces so JVM tests can use fakes (`app/src/test/.../session/Fakes.kt`).

## Safety invariants (do not break)
1. Never capture before an explicit Start tap from the visible Activity with RECORD_AUDIO granted. Never auto-start or auto-resume, including after focus regain, errors, boot, or process death (`START_NOT_STICKY`).
2. Voice output starts muted (silence is written). Enable it only after **both** actual routes verify: output is the selected Bluetooth media device and input is the built-in mic. A bounded timeout ends in an error.
3. Fail closed. Any route mismatch, speaker removal, focus loss (including CAN_DUCK), worker error, or service destruction leads to mute, stop, and release. Never silently fall back to the phone speaker.
4. Focus is `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` with USAGE_MEDIA/CONTENT_TYPE_SPEECH and no delayed gain. Request it regardless of the `isMusicActive` hint. Abandon the exact granted request on every exit. Never touch global volume or send media keys.
5. All controller transitions run on one event queue. Callbacks carry a generation, and stale ones are ignored. Stop is idempotent.
6. Engine stop joins the worker before releasing native objects. If the join times out, the worker releases on exit, so release never happens concurrently.
7. No audio leaves memory. No file or network writes. Logs hold no samples, device names, or addresses.
8. Never claim ducking happened, and never invent latency or compatibility results. Mark hardware tests NOT RUN until a person has run them.

## Tests
- JVM: `PcmProcessorTest`, `RouteVerifierTest`, `SessionControllerTest` (fakes plus virtual time), `MicrophoneUiStateTest`, `MicrophoneViewModelTest`.
- Instrumented (`androidTest`): Compose screen tests and manifest policy checks. They need a device.
