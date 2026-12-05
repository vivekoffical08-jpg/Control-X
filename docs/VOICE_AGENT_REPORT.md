# Control X voice agent report

## How to try it

Grant microphone access, open the dashboard, and tap **Listen for Hey Control X**. Say **Hey Control X**, pause for the voice screen, then ask **What time is it?** After Control X speaks the answer, ask **What can you do?** or say **Stop listening**.

## What works in the source

| Capability | Behavior |
| --- | --- |
| Wake phrase | Uses Android on-device speech recognition while the dashboard is open. Each manually started window lasts up to 60 seconds and ends when the activity pauses, the phrase matches, or the user taps Stop. Requires Android 12 or newer and a compatible on-device recognizer. |
| Spoken conversation | A spoken answer opens a follow-up window of up to eight seconds. A typed question can receive a spoken answer and leaves the microphone closed afterward. |
| Offline replies | Time, date, day of the week, and a guide to supported commands are answered locally. Command transcription uses the phone's speech service. |
| Contextual questions | The updated Android app and server pass the previous AI question and answer within the open voice session. General AI answers need a configured, reachable backend. |
| Voice dismissal | Say “stop listening,” “goodbye,” or “dismiss assistant” during command listening to close the overlay. |
| Dashboard reliability | Form values and status messages survive Compose redraws. A handled assistant launch intent is consumed to prevent a repeat launch when the dashboard resumes. |

## Voice screen, power button and payments

Open **Voice → Ask Control X** to speak. The full-screen voice activity needs microphone permission. You can leave Android’s **Display over other apps** permission and Control X Accessibility off. Choose Tide, Iris or Ember under **Personalize** and turn automatic follow-up listening on or off.

Under **Power button**, tap **Set up** to select Control X as the default digital assistant. In the phone’s settings, assign the power-button hold to the assistant if that gesture is available. The manufacturer determines which gestures and durations are offered. The Quick Settings tile and pinned shortcut also open the voice screen.

Before opening a payment app, tap **Stop floating tools** if you previously enabled the bubble or screen automation. This stops the overlay service, clears the bubble preference and requests that Control X disable its own accessibility service. If a payment app flags an overlay, the dashboard also links to Android’s display-over-other-apps settings. Payment apps enforce their own checks.

## Verification and limits

The Kotlin compiler compiled the wake-phrase listener, recognition adapter, and speech output class against the Android 35 SDK. The source passed the Git whitespace check. End-to-end recognition accuracy, audio playback, and assistant gesture activation still need a phone test. Wake-phrase activation while the screen is locked or while another app is open remains unimplemented.

The Android debug APK built successfully and all 28 Android unit tests passed. The server production code compiled. The server tests could not run because kotlin-test-junit 2.0.21 was unavailable in the offline dependency cache.


## Hands-free app switching

With **Listen for a follow-up** enabled and Android picture-in-picture available, open the voice assistant on an unlocked phone and say “Go to YouTube,” “Now WhatsApp,” then “Open TED.” Use the names of installed apps. Control X keeps its voice activity visible in a small system window and gives you up to 12 seconds to begin the next request after each launch. A new command must be recognized within that window. Say “stop listening” to finish, or close the small window. With picture-in-picture unavailable, a matched app still opens. The phone controls the power-button gesture and its duration.

The regression tests cover command parsing. Verifying the number of correct launches out of 100 spoken commands requires trials on the target phone.
