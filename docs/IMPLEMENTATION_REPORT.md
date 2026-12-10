# Implementation report (2026-12-10)

## Environment and setup actually performed
The workspace started empty apart from `REQUIREMENTS.md` and `CLAUDE_PROMPT.md`. It is not a git repository.

The host is macOS on arm64. At the start it had no JDK (only IntelliJ's bundled JBR 25), no Android SDK, and no Gradle. The user approved installing a toolchain for this user only:

| Step | Command / source | Result |
| --- | --- | --- |
| JDK | `brew install openjdk@21` (keg-only) | OpenJDK 21.0.13 |
| SDK tools | `commandlinetools-mac_arm64-17093898_latest.zip` from dl.google.com, SHA-1 checked against `repository2-3.xml` | OK |
| SDK packages | `sdkmanager --licenses` (accepted), `platform-tools`, `platforms;android-37.0`, `platforms;android-37.2`, `build-tools;36.0.0` | Installed in `~/Library/Android/sdk` |
| Gradle wrapper | `gradle-9.6.1-bin.zip` from services.gradle.org, SHA-256 checked against the published `.sha256`, then `gradle wrapper --gradle-version 9.6.1 --gradle-distribution-sha256-sum …` | Real wrapper jar and scripts generated; `distributionSha256Sum` pinned |

## Version selection
The plan was to take the newest stable releases and keep them compatible with each other:
- **AGP and Gradle:** AGP 9.5.3 is the latest stable AGP on Google Maven. The official table lists Gradle 9.6.0 as the minimum, JDK 17 as the minimum, and API 37 as the maximum. Gradle 9.6.1 is the patch release of that line.
- **Kotlin:** built-in Kotlin (AGP 9) bundles KGP 2.2.10. Declaring the Compose compiler plugin at 2.5.0 aligns KGP to 2.5.0, which `buildEnvironment` confirms.
- **compileSdk:** the build first failed because Compose UI 1.13.1 needs compileSdk 37.1 or later. It was set to `release(37) { minorApiLevel = 2 }` (`android-37.2`, stable).
- **targetSdk:** 37, which meets the "≥ 35" requirement.

## Verification commands and results
The final run after `./gradlew clean`, using JDK 21:

```
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest
BUILD SUCCESSFUL in 18s — 82 actionable tasks: 82 executed
```

| Check | Result | Evidence |
| --- | --- | --- |
| assembleDebug | PASS | `app/build/outputs/apk/debug/app-debug.apk` (14.2 MB) |
| testDebugUnitTest | PASS | 57 tests, 0 failures, 0 skipped: PcmProcessorTest 11, RouteVerifierTest 7, SessionControllerTest 27, MicrophoneUiStateTest 9, MicrophoneViewModelTest 3 |
| lintDebug | PASS | "0 errors, 1 warning". The warning is `AndroidGradlePluginVersion`: Gradle 9.9.4 exists, and 9.6.1 was kept as the line matching AGP 9.5's stated minimum. No baseline and no suppressions. |
| assembleDebugAndroidTest | PASS | `app-debug-androidTest.apk` compiled |
| installDebug | PASS | Installed on a physical HBP-LX9 (Android 12, API 31) over USB |
| connectedDebugAndroidTest | PASS | 6 tests, 0 failures on HBP-LX9 (API 31): ManifestPolicyTest 2 (no INTERNET/BLUETOOTH_SCAN/location; service not exported, FGS type microphone), MicrophoneScreenTest 4 (Start disabled without output, Start/Stop actions, error card) |
| APK permissions (`aapt2 dump permissions`) | PASS | RECORD_AUDIO, FOREGROUND_SERVICE, FOREGROUND_SERVICE_MICROPHONE, POST_NOTIFICATIONS, plus the androidx.core signature permission. No INTERNET. |
| Service declaration (`aapt2 dump xmltree`) | PASS | `exported=false`, `foregroundServiceType=0x80` (microphone) |

## Issues fixed during the build
1. The compileSdk 37.0 → 37.2 requirement from Compose 1.13 (see above).
2. Kotlin 2.5 flagged unused `runCatching` return values. Cleanup calls now use an explicit `quietly {}` helper that logs failures.
3. A deprecated `Slider(value, …)` was migrated to `Slider(SliderState, onValueChange, …)`.
4. Lint `NonObservableLocale` (an error) was fixed by using `LocalLocale.current.platformLocale` for number and time formatting.
5. Lint `PluralsCandidate` and `ObsoleteSdkInt` warnings were fixed by rewording strings and moving the adaptive icon to `mipmap-anydpi`.
6. After the resource folder rename, the Gradle build cache restored a stale `mergeDebugResources` output (`mipmap/ic_launcher not found`). It succeeded with `--no-build-cache`. `org.gradle.caching` is now left off. This is a build-speed trade-off only.
7. The deprecated compose test rule was migrated to `androidx.compose.ui.test.junit4.v2.createComposeRule`.
8. Hardening:
   - The engine's voice-enable route check and the mute in the routing callback now run under one lock, so a route change cannot slip between the check and the enable.
   - Focus uses `setWillPauseWhenDucked(true)`, so the system delivers CAN_DUCK instead of ducking our stream on its own. The spec requires stopping on CAN_DUCK.

## Acceptance criteria mapping

| AC | Status | Evidence / notes |
| --- | --- | --- |
| AC-01 Clean build, unit tests, lint | **PASS** | Commands and results above |
| AC-02 Audible voice via Bluetooth, built-in mic, no saved audio | **NOT RUN** (hardware) | Code path is implemented. No file or network I/O exists in the code, so "no saved audio" holds by construction. Audibility needs a device. |
| AC-03 Ducking outcome per player | **NOT RUN** (hardware) | The focus request and release are unit-tested with fakes. The real outcome must be recorded by listening. |
| AC-04 No output / denied permission / disconnect | **PARTIAL**: logic PASS in JVM tests, device NOT RUN | `noBluetoothOutputFailsBeforeAnyResource`, `missingPermissionFailsBeforeAnyResource`, `speakerDisconnectStopsSession`, `routeChangeToPhoneSpeakerStopsImmediately`, `unverifiedRouteTimesOutWithoutEverEnablingVoice`. Instrumented UI test for the disabled Start: PASS on HBP-LX9 (API 31). Real speaker disconnect: NOT RUN. |
| AC-05 20 cycles, rapid commands, focus loss, background/lock/rotation, notification Stop | **PARTIAL**: controller logic PASS, device NOT RUN | `twentyStartStopCyclesLeaveNothingRunning`, `rapidCommandsAreSerialised`, `duplicateStartIsIgnored`, `canDuckFocusLossStopsAndNeverResumes`, `stopIsIdempotent`. Rotation, lock, and notification Stop need a device. |
| AC-06 Latency, median and range over ≥10 trials | **NOT RUN** | Procedure in DEVICE_TEST_MATRIX.md. No measurements were invented. |
| AC-07 15-minute soak | **NOT RUN** | Procedure in DEVICE_TEST_MATRIX.md |
| AC-08 Unit tests for PCM, RMS, transitions, focus, partial init, idempotency, stale callbacks, route loss | **PASS** | All the named areas are covered in the 57 JVM tests (see the test class list in CLAUDE.md). |
| AC-09 Offline: no Internet permission, no network, no PCM persistence, no sensitive logs | **PARTIAL**: static PASS, device NOT RUN | `aapt2` shows no INTERNET permission. There is no networking code. Logs contain only state, format, and counter text (device kinds, never names or addresses). The airplane-mode run itself is NOT RUN. |

## Deviations from REQUIREMENTS.md (with justification)
- **Controller location.** `SessionController` is a process-scoped singleton in `AppContainer`, not a field of the service. The service still owns the session's lifetime: it is the only path that starts a session, and it stops the session in `onDestroy`. The UI observes the controller's `StateFlow` directly instead of binding to the service. This ensures cleanup requested from `onDestroy` completes after the service's scope is cancelled. If the service is not running, the controller is Idle, and active state is never persisted.
- **Extra file `ui/MicrophoneUiState.kt`.** It holds the pure UI-state mapper, kept separate so it can be unit-tested. The spec allows filename adjustments.
- **Strict output match.** The actual output must have the selected device's id. A different Bluetooth speaker fails closed. On devices that report a different id for the routed device this may cause false "route could not be confirmed" errors, and it needs hardware validation.
- **Underrun count.** Uses `AudioTrack.getUnderrunCount()` (API 24+, so always available at minSdk 26).
- **Start after permission grant.** Granting the permission does not start capture; the user taps Start again. This is a conservative reading of "explicit user action".

## Remaining risks
- **Untested on hardware.** A2DP routing, `setPreferredDevice` behaviour, and routed-device reporting vary between OEMs.
- **Route-verification timeout.** The 2 s grace period, 50/250 ms polling, and 2× minimum buffers are initial values that need tuning on real devices.
- **A2DP latency** may exceed the 300 ms goal on some speakers.
- **Focus behaviour.** Because the app stops on any focus loss, short notification sounds that take transient focus will end sessions. This is per the specification (FR-06), but it may surprise users.
- **Service destroyed with a queued start.** If the service is destroyed while a start command is still queued, the start can run briefly before the queued `ServiceDestroyed` stop. Both events are serialised, so cleanup still completes.
- **Worker hang.** If the worker does not exit within 1 s of stop, native release is deferred to the worker thread, which avoids a concurrent release. A truly hung native read would leak until process exit.

## Device run (2026-12-10, after the initial report)
`./gradlew :app:installDebug :app:connectedDebugAndroidTest` on a physical HBP-LX9 (Android 12 / API 31) passed: install OK and 6 of 6 instrumented tests. These tests check UI rendering and the manifest only. They do **not** stream audio, so Bluetooth routing, ducking, latency and soak criteria are still NOT RUN. This phone is below API 34, so the matrix still needs an API 34+ and an API 35+ phone.
