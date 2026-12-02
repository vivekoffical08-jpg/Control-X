# Control X voice agent report

## How to try it

Grant microphone and overlay access, open the dashboard, and tap **Listen for Hey Control X**. Say **Hey Control X**, pause for the assistant overlay, then ask **What time is it?** After Control X speaks the answer, ask **What can you do?** or say **Stop listening**.

## What works in the source

| Capability | Behavior |
| --- | --- |
| Wake phrase | Uses Android on-device speech recognition while the dashboard is open. Each manually started window lasts up to 60 seconds and ends when the activity pauses, the phrase matches, or the user taps Stop. Requires Android 12 or newer and a compatible on-device recognizer. |
| Spoken conversation | A spoken answer opens a follow-up window of up to eight seconds. A typed question can receive a spoken answer and leaves the microphone closed afterward. |
| Offline replies | Time, date, day of the week, and a guide to supported commands are answered locally. Command transcription uses the phone's speech service. |
| Contextual questions | The updated Android app and server pass the previous AI question and answer within the open overlay. General AI answers need a configured, reachable backend. |
| Voice dismissal | Say “stop listening,” “goodbye,” or “dismiss assistant” during command listening to close the overlay. |
| Dashboard reliability | Form values and status messages survive Compose redraws. A handled assistant launch intent is consumed to prevent a repeat launch when the dashboard resumes. |

## Verification and limits

The Kotlin compiler compiled the wake-phrase listener, recognition adapter, and speech output class against the Android 35 SDK. The source passed the Git whitespace check. End-to-end recognition accuracy, audio playback, and assistant gesture activation still need a phone test. Wake-phrase activation while the screen is locked or while another app is open remains unimplemented.

The Android debug APK built successfully and all 28 Android unit tests passed. The server production code compiled. The server tests could not run because kotlin-test-junit 2.0.21 was unavailable in the offline dependency cache.
