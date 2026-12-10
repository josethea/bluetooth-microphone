# Device test matrix and procedures

**Status: every audio/Bluetooth test below is NOT RUN.** Automated instrumented tests (UI and manifest) passed on an HBP-LX9 (Android 12 / API 31) on 2026-12-10. Those tests do not stream audio. Record results only after a person runs each test on real hardware. Emulators cannot validate Bluetooth routing, acoustic latency, or ducking.

## Matrix

| # | Phone (model / Android API) | Speaker (model / codec) | Player | AC | Result | Notes |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | Phone A (API 34+) | Speaker 1 (A2DP) | none | AC-02, AC-04, AC-05 | NOT RUN | |
| 2 | Phone A | Speaker 2 (A2DP) | none | AC-02, AC-06 | NOT RUN | |
| 3 | Phone B (API 35+) | Speaker 1 | none | AC-02, AC-06, AC-07 | NOT RUN | |
| 4 | Phone A | Speaker 1 | local/stock player | AC-03 | NOT RUN | duck / pause / no change: |
| 5 | Phone A | Speaker 1 | Spotify (or another third-party player) | AC-03 | NOT RUN | duck / pause / no change: |
| 6 | Phone B | Speaker 2 | local/stock player | AC-03 | NOT RUN | duck / pause / no change: |
| 7 | Phone B | Speaker 2 | Spotify | AC-03 | NOT RUN | duck / pause / no change: |
| 8 | API 26 emulator | n/a | n/a | basic launch/UI | NOT RUN | no Bluetooth |
| 9 | Phone A, airplane mode + BT on | Speaker 1 | none | AC-09 | NOT RUN | |

## Safety
Start every test with the speaker at low volume, and keep the phone at least 2 m from the speaker or facing away from it. Stop immediately if feedback starts. Repeat each test near and far, at a safe volume.

## Procedures

### AC-02: basic streaming
1. Pair and connect the speaker. Install the debug APK.
2. Start. Check that the status reads *Live*, the actual output shows the speaker and *Bluetooth A2DP*, the actual input shows *Built-in microphone*, and the route check shows *Verified*.
3. Speak and confirm the voice comes from the speaker.
4. Check that no audio files were created: `adb shell run-as com.example.bluetoothmicrophone find . -type f` should list only DataStore/cache files and nothing larger than a few KB.

### AC-03: ducking with same-phone music
1. Play music in the player under test.
2. Start the microphone. Note the music hint and the focus state (*Granted*).
3. Listen, then record whether the music **ducked**, **paused**, or **did not change**. Do not estimate the attenuation in dB.
4. Stop. Record whether the music returned to its previous level or resumed. Some players do not resume after pausing, and that should be recorded as such.

### AC-04: failure handling
- **Bluetooth off or no speaker:** Start is disabled and the message is shown.
- **Microphone denied twice (permanent denial):** the app shows the *Open app settings* action. Nothing is captured, and the system privacy indicator stays off.
- **Speaker turned off mid-session:** the session stops promptly with a "disconnected" error. Listen to the phone speaker and confirm that no voice plays from it.
- **Mid-session output switch** (choose the phone speaker in the system media output switcher): the session stops with "route changed".

### AC-05: lifecycle robustness
- Run 20 Start/Stop cycles, then 10 rapid taps.
- During streaming: rotate the device, press Home, lock the screen for 1 minute, unlock, then stop from the notification.
- Trigger focus loss with a notification sound, an incoming call, or a voice assistant. The session should stop and not resume.
- Watch `adb logcat -s Session AudioEngine MicrophoneService` throughout. Expect no duplicate "session starting" without an "ended" in between, no crash, and no `engine already started`.
- Check for leaked audio sessions with `adb shell dumpsys media.audio_flinger | grep -i com.example.bluetoothmicrophone` after Stop.

### AC-06: end-to-end latency (external measurement)
1. Place a second recorder (a laptop with a mic at 48 kHz) so it hears both the source event and the speaker.
2. Make a sharp transient, such as a clap or two pencils struck together, about 5 cm from the phone's mic.
3. In an audio editor, measure the time between the direct transient and its reproduction from the speaker. The speaker's acoustic path adds about 3 ms per metre, so note the distances.
4. Repeat at least **10 times** per phone/speaker pair. Report the median and the range.
5. The goal is a median of 300 ms or less, which is aspirational. Flag any pair above that as a feasibility issue.

| Pair | Trials | Median (ms) | Min–max (ms) | Result |
| --- | --- | --- | --- | --- |
| Phone A + Speaker 1 | — | — | — | NOT RUN |
| Phone B + Speaker 2 | — | — | — | NOT RUN |

### AC-07: 15-minute soak test
Stream continuously for 15 minutes while speaking periodically. Every 5 minutes, record:
- underruns and I/O errors (expand Diagnostics)
- audible glitches
- feedback
- the phone's temperature by touch or from `adb shell dumpsys battery`
- battery percentage

| Pair | Underruns @15 min | I/O errors | Glitches | Thermal/battery | Result |
| --- | --- | --- | --- | --- | --- |
| Phone A + Speaker 1 | — | — | — | — | NOT RUN |

### AC-09: offline
Turn on airplane mode, then turn Bluetooth back on. Repeat AC-02. Confirm the APK has no INTERNET permission: run `aapt2 dump permissions app-debug.apk`; this was verified at build time (see IMPLEMENTATION_REPORT).
