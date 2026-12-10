# Architecture

## Components

| Package | Class | Responsibility |
| --- | --- | --- |
| root | `BluetoothMicrophoneApp` / `AppContainer` | Manual DI. Process-scoped singletons: route monitor, settings, `SessionController` (on a serial `Dispatchers.Default.limitedParallelism(1)` scope), and the service launcher. |
| root | `MainActivity` | Single Activity: Compose host, runtime permissions, system-settings intents, and the visibility signal for the ViewModel. |
| `ui` | `MicrophoneViewModel`, `buildUiState` | Combines the session snapshot, live stats, Bluetooth candidates, and UI-local inputs into an immutable `MicrophoneUiState`. Sends Start only if the Activity is visible and permission is granted. |
| `ui` | `MicrophoneScreen`, `components/` | Material 3 screen covering output selector and actual route, permissions, Start/Stop, RMS meter, gain slider, music hint, focus status, warning, and diagnostics. |
| `service` | `MicrophoneService` | Started foreground service of type `microphone`. Posts the notification before the session requests focus or opens the mic, then stops itself when the session ends. Uses `START_NOT_STICKY`. |
| `service` | `NotificationFactory` | Low-importance channel and an ongoing notification with a Stop action. PendingIntents are `FLAG_IMMUTABLE`. |
| `session` | `SessionController` | The state machine. Serialises all commands and callbacks through one event channel and orchestrates cleanup. |
| `audio` | `AndroidAudioEngine` | AudioRecord(MIC) → `PcmProcessor` → AudioTrack(MODE_STREAM) on a `THREAD_PRIORITY_URGENT_AUDIO` worker. |
| `audio` | `AndroidAudioFocusController` | Keeps the granted `AudioFocusRequest` and abandons that same request. |
| `routing` | `AndroidAudioRouteMonitor`, `RouteVerifier` | `AudioDeviceCallback`-backed list of Bluetooth media outputs, plus a pure route decision. |
| `data` | `SettingsRepository` | DataStore storage for voice gain and the last speaker's display name, which is used only for preselection. |

## State machine

```
Idle ──Start──▶ Starting ──routes verified──▶ Streaming
  ▲                │                              │
  │                └──────── failure/stop ────────┤
  │                                               ▼
  └──── stop ◀── Error ◀── failure ── Stopping ◀──┘ (explicit stop → Idle)
```

- **Start is accepted only from Idle or Error.** In Error that is the explicit retry. While Starting, Streaming or Stopping, Start is ignored.
- **Every session has a generation number.** Teardown increments it, so callbacks from the previous session are ignored: focus listener, engine listener, route poll, and timeout.
- **Stop is idempotent.** Stop in Error clears the state to Idle.
- **The controller never starts a session by itself.**

### Start sequence (inside the controller's queue)
1. Check RECORD_AUDIO, then resolve the selected Bluetooth output. If either fails, go to Error without taking any resources.
2. Sample `isMusicActive` as a hint and timestamp it, before our track exists.
3. Request `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` regardless of the hint, with `setWillPauseWhenDucked(true)` so that CAN_DUCK is delivered to us. A denial goes to Error.
4. `engine.start()` on the IO dispatcher:
   - Try 48 kHz, then fall back to 44.1 kHz. Buffers are 2× the minimum size, frame-aligned, with 10 ms chunks.
   - Set preferred devices on both streams.
   - Start the record, then the track. Voice is **muted**, so silence is written.
5. Verify routes:
   - Check whenever a routing callback fires, and also poll every 50 ms (250 ms while streaming).
   - When output is the selected Bluetooth media device **and** input is the built-in mic, `engine.setVoiceEnabled(true)` re-checks the route under the engine lock, and the state becomes Streaming.
   - If routes are not verified within 2 s, the session ends with `RouteUnverified`.

### Teardown (every exit path)
1. Increment the generation.
2. Set the state to Stopping.
3. Cancel the verification jobs.
4. Mute.
5. `engine.stop()`:
   - Set `running=false`.
   - Call `record.stop()` and `track.pause()+flush()` to unblock I/O.
   - Join the worker for up to 1 s.
   - Remove the routing listeners.
   - Release the native objects. If the worker is still alive, it releases them on exit instead.
6. `focus.abandon()` on the exact granted request.
7. Set the state to Idle or Error and emit `sessionEnded`.
8. The service removes its notification and calls `stopSelf()` unless a start is queued.

## Fail-closed routing
- **The engine's routing callback mutes before it reports.** It sets `voiceEnabled=false` under a lock, then notifies the controller, which tears down with `RouteUnexpected`.
- **Speaker removal is reported twice.** `AudioDeviceCallback` updates the candidate list, and if the selected device is missing the session ends with `RouteLost`. The routing callback also sees the change.
- **Android reroutes asynchronously.** A small amount of audio could reach a new route before the callback runs. This cannot be guaranteed away with public APIs, so the app mutes as soon as it is notified.

## Threading
| Thread | Work |
| --- | --- |
| Main | Compose, service lifecycle, focus/routing/device callbacks (they only post events) |
| Session (serial Default) | State machine, focus request/abandon, route checks |
| IO | Blocking `engine.start()` / `engine.stop()` |
| `mic-audio-worker` | Blocking read → gain/RMS → write. The buffer is preallocated, and stats are published about every 100 ms. |

## Why the controller is process-scoped
`MicrophoneService` owns the session's lifetime: sessions are started only through it, and it stops them in `onDestroy`. The controller lives in `AppContainer` so that a teardown requested from `onDestroy` still completes after the service's own scope is gone. The UI observes the controller's `StateFlow`, and when no service is running the controller is Idle. Active state is never persisted.

## Platform notes
- **Android 14+:** the FGS is started with `startService` from the visible Activity, then promoted with `startForeground(TYPE_MICROPHONE)`. This meets the while-in-use rule. `startForeground` failures are reported as `ServiceStartBlocked`.
- **Android 15+:** focus requests are granted only to foreground apps or apps with a foreground service. The FGS is running before focus is requested.
- **API 26 compatibility:** `AudioFocusRequest`, `AudioRouting` and `getUnderrunCount` are all available at minSdk 26. BLE device types are guarded with `SDK_INT >= 31`.
