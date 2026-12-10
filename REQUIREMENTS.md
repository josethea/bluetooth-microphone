# Bluetooth Microphone — Android MVP Specification

## 1. Goal and scope
Build a native Android application that turns the phone's built-in microphone into a live wireless PA microphone. The user pairs a Bluetooth speaker through Android settings, opens the app, and starts speaking. The app streams live PCM audio to the Bluetooth media output and requests temporary audio ducking so music playing on the same phone can remain audible at a lower level. When the user stops, release audio focus and all capture/playback resources.

Working name: Bluetooth Microphone. Package: `com.example.bluetoothmicrophone` (replace before publication). English UI initially. Offline, no accounts, backend, analytics, recordings, or Internet permission. Android only. MVP activation is explicit Start/Stop (toggle); optional hold-to-talk and automatic voice detection are later enhancements. Ducking lasts for the entire active microphone session, including silence.

## 2. Platform constraints (non-negotiable)
- Android owns Bluetooth media routing and mixing. Use standard media output, normally A2DP; do not implement Bluetooth sockets, custom codecs, SCO, or force communication mode. Prefer the built-in microphone and verify actual routes once streams run. A preferred device is a request, not a guarantee.
- `AudioManager.isMusicActive` indicates system-wide music activity, not whether a particular speaker is playing, nor reliably whether another app is playing once our own track starts. Sample before starting our track; label the value as a hint, not proof. Do not use it to gate focus requests or repeatedly request/abandon focus while speaking.
- Request `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` with media/speech attributes. Android and the competing player determine whether it ducks, pauses, or reacts differently. No guaranteed attenuation percentage, per-app volume control, or automatic resume of every third-party player. Do not change global media volume or send media key events to other apps. Release focus on every exit path.
- Music from a second phone, FM, USB, or other speaker-local source is outside scope. No generic Bluetooth mechanism can detect or mix these sources independently. Simultaneous playback is a device/player-dependent outcome.
- Bluetooth delay and acoustic feedback are real hardware constraints. Do not promise zero latency. A2DP may introduce hundreds of milliseconds of delay. Software tuning cannot remove speaker buffering.
- Only publicly documented Android APIs; no root, hidden APIs, AccessibilityService, MediaProjection, notification listener, or audio capture of other apps.

## 3. Technology stack
- Kotlin, Android Studio, Gradle Kotlin DSL, version catalog, Gradle Wrapper.
- Jetpack Compose + Material 3, single Activity, ViewModel, StateFlow, lifecycle-aware collection.
- Kotlin coroutines for orchestration; dedicated blocking audio worker with audio thread priority for PCM streaming. No audio I/O on the main thread.
- Android AudioRecord, AudioTrack, AudioManager, AudioFocusRequest, AudioDeviceCallback, AudioRouting listeners.
- Foreground service with microphone type, explicit ongoing notification and Stop action. Start only while Activity is visible and permission granted. Continue an explicitly started session when screen locks or user backgrounds the app; never start from boot or automatically restart capture after process death.
- Preferences DataStore for gain and optional user settings. Manual dependency injection; no Hilt or additional framework needed for MVP.
- JDK 17 baseline (or newer if required by selected stable Android Gradle Plugin); minSdk 26; compileSdk and targetSdk use a compatible stable installed/current Android SDK, target at least 35. Verify official requirements and pin mutually compatible stable Kotlin, AGP, Gradle, Compose and library versions; no dynamic versions or previews. Record exact versions in README.
- JUnit, kotlinx-coroutines-test, fakes for platform abstractions; Compose UI/instrumented tests as practical.

## 4. Functional requirements
| ID | Requirement |
| --- | --- |
| FR-01 | Detect available Bluetooth media output devices using AudioManager; show connected candidate and actual routed output separately. Allow choosing among available supported candidates or opening system Bluetooth settings. MVP guarantees no specific LE Audio device compatibility; treat supported BLE speaker outputs as best effort, with API guards. |
| FR-02 | Request RECORD_AUDIO at runtime with rationale and settings recovery for permanent denial. Never capture before explicit user action and permission. |
| FR-03 | Start/Stop button; prevent duplicate start, overlapping sessions and unsafe automatic restart. Disable start if no supported Bluetooth media candidate exists. |
| FR-04 | Capture the built-in microphone and stream live PCM to the chosen Bluetooth speaker without writing audio to disk. Verify input/output routes and stop on unexpected or unverifiable routing (bounded startup grace period). Never silently continue through the phone speaker. |
| FR-05 | Show best-effort music activity sampled before session starts; request duckable transient focus regardless of the hint, before audible output. If denied, stop and explain. |
| FR-06 | On permanent or transient focus loss (including CAN_DUCK), stop capture/playback, release resources and focus; require explicit restart. Never resume microphone automatically. |
| FR-07 | User-adjustable voice gain, default 1.0x, bounded 0–1.5x, with clipping protection. Show live RMS level (not calibrated dB SPL). This is not a music-volume control. |
| FR-08 | Show session state, selected/actual route, microphone permission, pre-session music hint, focus status and actionable errors. Never claim that external music was actually attenuated without evidence. |
| FR-09 | Maintain an active session using foreground service and notification with Stop action; stop from UI or notification; release resources on route disconnect, permission/capture failure, worker error, service destruction or explicit Stop. |
| FR-10 | Provide diagnostics: audio format, buffer sizes, selected/actual device type, underrun count where supported, read/write errors, focus transitions. No raw audio or sensitive device identifiers in logs. |

## 5. UI and state
Single main screen: title, Bluetooth output selector/status, microphone permission status, music activity hint (timestamped pre-session or unavailable), large Start/Stop button, RMS meter, voice gain slider, brief Bluetooth latency/feedback warning, expandable diagnostics. Settings/permission actions use Android system intents; accessible labels, sufficient contrast, dark/light theme. Show focus requested/granted, never an invented ducking percentage.

State machine: `Idle -> Starting -> Streaming -> Stopping -> Idle`; `Starting/Streaming -> Stopping -> Error` for failures. `Error -> Starting` only via explicit retry after prerequisites are met. Serialize commands, make stop idempotent, associate callbacks with session generation, ignore stale callbacks. Service is source of truth; Activity/ViewModel observe service-owned state (e.g. bound local service + StateFlow). Rotation must not restart capture. Use immutable UI state and unidirectional data flow. If service is not running, show idle; do not persist active state.

## 6. Audio engine design
1. Validate permission and available output; select a built-in mic if present. Start foreground service promptly from visible UI and publish notification before requesting focus/capturing.
2. Register route/device/focus listeners. Sample music activity before own playback. Request focus using a retained AudioFocusRequest and listener; disable delayed focus gain for MVP. Handle denied focus and races.
3. Initialize AudioRecord with `MediaRecorder.AudioSource.MIC`, PCM 16-bit mono, 48 kHz preferred with 44.1 kHz fallback if unsupported. Initialize AudioTrack in `MODE_STREAM` using the same PCM rate, mono, `USAGE_MEDIA` and `CONTENT_TYPE_SPEECH`. Check min buffer sizes and initialization states; use frame-aligned sizes, start conservatively (e.g. 2x minimum), tune with real devices. Try preferred devices on both streams; check return values and actual routed device after start.
4. Preallocate a short PCM buffer (e.g. 10–20 ms chunks), start capture and track, initially write silence until both actual routes are confirmed. Use a bounded startup timeout; do not output voice on an unverified route. Verify route changes continuously via routing callbacks/device callbacks and appropriate checks. Request stop if selected speaker disappears or route changes unexpectedly. Note OS routing changes are asynchronous; document that an instantaneous zero-leak guarantee cannot be made. Mute/stop promptly.
5. Worker reads PCM, computes RMS, applies gain with saturation or simple limiter, writes only actual frames read. Handle partial writes, zero progress (bounded retry/no busy spin), negative return codes, dead object, and exceptions. Publish meter/diagnostics at a throttled rate (about 10 Hz), not per sample. Avoid allocations in hot path, unbounded queues, file writes and network calls. No forced echo cancellation; optional effects only after hardware testing, not MVP.
6. Stop: mark session stopping, disable audible output immediately, interrupt/unblock blocking I/O using safe stop/pause operations, join worker before releasing native objects, flush/discard pending playback when appropriate, unregister callbacks, release AudioRecord/AudioTrack, abandon the exact granted focus request, remove foreground notification, stop service. Handle partial initialization and exceptions in finally paths; bounded shutdown with documented recovery, no concurrent release while worker is using resources.

## 7. Permissions and lifecycle
Manifest: `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE` (API 34+ requirement), `POST_NOTIFICATIONS` (runtime API 33+, explain denial; not a prerequisite to starting an FGS), service `android:foregroundServiceType="microphone"`, `android:exported="false"`. Declare/request `BLUETOOTH_CONNECT` on API 31+ only if selected Bluetooth APIs require it; legacy Bluetooth permissions only if required with appropriate maxSdkVersion. Prefer AudioManager routing and system pairing; do not request scanning/location unnecessarily. Add other permissions only with documented API justification. Use immutable PendingIntent flags as appropriate. Handle permission revocation and recording errors; Android microphone privacy toggle may silence input, so do not equate silence with confirmed permission failure. Use START_NOT_STICKY. Account for Android 14 while-in-use service restrictions and Android 15+ focus eligibility.

## 8. Repository structure
```text
bluetooth-microphone/
├── README.md
├── REQUIREMENTS.md
├── CLAUDE.md
├── .gitignore
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
├── gradlew / gradlew.bat
├── gradle/wrapper/ (properties and wrapper jar)
├── gradle/libs.versions.toml
├── docs/
│   ├── ARCHITECTURE.md
│   ├── DEVICE_TEST_MATRIX.md
│   └── IMPLEMENTATION_REPORT.md
└── app/
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── res/ (strings, notification icon, themes)
        │   └── java/com/example/bluetoothmicrophone/
        │       ├── MainActivity.kt
        │       ├── BluetoothMicrophoneApp.kt
        │       ├── audio/
        │       │   ├── AudioEngine.kt
        │       │   ├── AndroidAudioEngine.kt
        │       │   ├── AudioFocusController.kt
        │       │   ├── PcmProcessor.kt
        │       │   └── AudioDiagnostics.kt
        │       ├── routing/
        │       │   ├── AudioRouteMonitor.kt
        │       │   └── AndroidAudioRouteMonitor.kt
        │       ├── session/
        │       │   ├── SessionController.kt
        │       │   ├── SessionState.kt
        │       │   └── SessionError.kt
        │       ├── service/
        │       │   ├── MicrophoneService.kt
        │       │   └── NotificationFactory.kt
        │       ├── data/SettingsRepository.kt
        │       └── ui/
        │           ├── MicrophoneViewModel.kt
        │           ├── MicrophoneScreen.kt
        │           ├── components/
        │           └── theme/
        ├── test/ (JVM unit tests)
        └── androidTest/ (instrumented/UI tests)
```
Package responsibilities are mandatory; filenames may be adjusted where justified. A single Gradle app module is sufficient. Platform APIs stay behind small interfaces; session controller owns transitions and cleanup orchestration; audio engine owns native streams; service owns session lifetime; ViewModel does not own capture. Avoid needless abstractions.

## 9. Acceptance and verification
| ID | Verification / expected result |
| --- | --- |
| AC-01 | Clean debug build, unit tests and lint pass with a compatible installed SDK/JDK; document commands/results. |
| AC-02 | On real paired Android phone and speaker, voice is audible through Bluetooth and input is built-in microphone; no saved audio. |
| AC-03 | With same-phone music playing, request transient duckable focus; verify actual outcome by listening, and record duck/pause/no change for each tested player. Restore normal focus behavior after Stop; do not claim universal ducking. |
| AC-04 | No Bluetooth output or denied mic permission: no capture and clear recovery UI. On mid-session disconnect or unexpected route, terminate promptly and never intentionally play through local speaker. |
| AC-05 | Repeated Start/Stop (20 cycles), rapid commands, focus loss, background, lock, rotation and notification Stop: no duplicate workers, leaks, crash or unintended resume. |
| AC-06 | Measure end-to-end acoustic delay externally on real hardware (record source event and speaker output using a second recorder); report median and range over at least 10 trials. Initial product goal <=300 ms median on reference devices, aspirational not guaranteed; if exceeded, flag as feasibility issue. |
| AC-07 | 15-minute continuous streaming test on reference hardware: log errors/underruns, assess audible glitches, feedback, and thermal/battery behavior; document results rather than invent measurements. |
| AC-08 | Test PCM gain/saturation, RMS, state transitions, denied/lost focus, partial initialization failure, stop idempotency, stale callbacks and route loss using fakes. |
| AC-09 | Airplane mode with Bluetooth manually enabled: core functionality works offline. No Internet permission, network requests, raw PCM persistence or sensitive logging. |

Device matrix: at least two Android phones (include API 34+ and API 35+ if available), two different A2DP speakers, local player and at least one third-party player such as Spotify. Include API 26 emulator for basic compatibility if available; emulators cannot validate Bluetooth acoustic latency/ducking hardware. Test speaker near/far at safe volume; stop immediately if feedback occurs. Mark unavailable physical tests NOT RUN. Do not claim hardware acceptance until tested.

## 10. Delivery phases
1. Toolchain bootstrap and compiling Compose shell; establish routing/capture feasibility on hardware.
2. PCM engine, route verification, state controller, focus ducking and safe cleanup.
3. Foreground service, permissions, notification and lifecycle handling.
4. UI, diagnostics, preferences, automated tests, documentation and debug APK if build environment permits.
5. Hardware validation gate before production release. Future scope: push-to-talk, VAD with hysteresis, optional DSP/Oboe only after profiling, iOS, integrated music player for exact mixing. Do not implement future scope in MVP.

## 11. Official references
- https://developer.android.com/media/optimize/audio-focus
- https://developer.android.com/reference/android/media/AudioRecord
- https://developer.android.com/reference/android/media/AudioTrack
- https://developer.android.com/reference/android/media/AudioRouting
- https://developer.android.com/reference/android/media/AudioManager
- https://developer.android.com/develop/background-work/services/fgs/service-types
- https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start
- https://developer.android.com/develop/connectivity/bluetooth/bt-permissions
