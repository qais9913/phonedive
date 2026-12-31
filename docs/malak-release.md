# Malak preview build

The active Android preview is built from the `malak-preview` branch.
The package stays `app.phonedive` with a strictly increasing versionCode.
Run the Build & Release Android APK workflow manually from that branch.

The workflow builds and tests an unsigned Android package. After downloading
the artifact, sign the APK offline with the same private release key on each
version. Verify the certificate fingerprint after signing. Never commit
the private key or password to Git; keep a secure offline backup.

To migrate from an earlier APK signed with a different test certificate,
Android may require a one-time uninstall/reinstall. Preserve API credentials
and settings privately before uninstalling. Subsequent APK updates can install
over the persistent-key version when the version code increases.

Wake-word standby is opt-in. Capture only the local trained phrase while locked;
no cloud audio, screen capture or actions should run while locked. Confirm on-device
with five screen lock/unlock cycles, a period of screen-off standby, a microphone
interruption, and explicit Stop. A user must manually unlock their own phone.
OEM background and permission restrictions may still apply.

## Always-ready assistant (1.0.11)
The Android user must select Malak as their default digital assistant and explicitly
enable Always-ready assistant in Settings. The selected system voice service
checks local keyword standby and returns to it after a transient service or
projection stop. It does not re-enable revoked Accessibility, start a cloud
conversation on boot, bypass the lock screen, or restart after explicit Stop.
A partial wake lock is limited to opted-in local recognition while locked and
the microphone foreground service is healthy; it is released at unlock/stop.
Check the Settings diagnostic status and last acoustic match score after any
failure. Test notification Stop and changing the default assistant as well as
lock/unlock and interruption. Samsung may still stop apps; battery restrictions
must be set by the owner. No physical-device validation is implied by unit tests.

## 1.0.12: voice & private notes
Wake enrollment now uses a preferred handset microphone when available, a level meter,
adaptive low-volume speech detection, and replaces an inconsistent sample without
discarding good samples. Existing trained words may be retrained. Continuous voice
wake requires local microphone input and Android's visible mic indicator; button-only
assistant mode stops recording at rest and invokes via standard Android assistant
gesture. Neither mode bypasses system privacy indicators or lock-screen controls.

Direct WhatsApp sending is separately opt-in and disables broad YOLO mode. If the
owner explicitly dictates an exact recipient and text (e.g. "ابعت لسارة: جاهز"), the
local gate must verify visible WhatsApp conversation header, exact message draft,
and Send control before skipping a second confirmation, at most once per request.
Named group replies additionally require a matching visible quoted sender. Ambiguous
or unmatched targets and protected contexts retain confirmation.

The private journal only stores explicit owner notes using Android Keystore AES-GCM
in private app storage; no automatic transcript or screenshot collection. Read
requests display notes locally and close the provider session before display.
Gemini Live and OpenAI Realtime offer a transcript-checked journal tool; typed/local
commands also work. Test on the physical phone before relying on a workflow.

### 1.0.12 microphone isolation
- The physical microphone is the only audio input; no Android playback capture is used. Voice isolation (on by default) enables device-supported echo and noise reduction and requests temporary audio ducking during active voice requests only, not during local wake standby. Media at high volume may still leak into the mic, and these filters are not a voice identity check. Disable isolation if the phone's audio hardware makes speech too quiet.
- Arabic and English are supported by automatic voice language mode, with an explicit language selector if the user prefers. The local wake phrase is enrolled separately. Training and standby share the same capture path and show a meter plus microphone route/silenced diagnostics.
- The camera is opened through Android's camera intent on request; no background camera capture is added. Screen visibility continues to require the appropriate user consent and an unlocked phone.
- Private journal and wake preferences are excluded from cloud and device-transfer backups as well as legacy backups. Install future signed updates over the existing package; uninstalling deletes local notes/settings.

## Sana 1.0.13 (preview)
- Renamed the private assistant to Sana (سَنا), monochrome brand, original face mark and matching pointer. The old bundled hotword is not selectable; enroll your own phrase (e.g. يا سنا) using three recordings.
- Media guard is enabled by default. It requests transient exclusive audio focus while capturing; if Android still reports audible music, real mic frames are replaced with silence. It does not capture playback audio or change system volume. Physical sound isolation and audio-focus behavior are device-dependent; test on a real A17 with Instagram, YouTube, headset and speaker. If playback cannot be paused, use push-to-talk after pausing it. Full 100% speaker isolation cannot be promised.
- Local app limits: select third-party launchable apps in settings or give an explicit exact-label block/unblock command. Requires the already authorized accessibility service. Local restriction page has an immediate removal option, no device administrator, no system-app lockout and no hidden overlays. No lock-screen control.
- Preserves private encrypted journal, memory, opt-in direct named WhatsApp messages, prior provider integrations and the same package/signing identity. Existing enrolled old brand phrase must be trained again; arbitrary custom phrases are retained. Claude requires its separately running bridge.
- CI validation is not evidence of real hardware microphone, focus or accessibility behavior. Before relying on the app, test quiet audio and video playback, lock/unlock five times, one app block/unblock, exact named messaging, and check diagnostic route; no bank or other sensitive app automation.


## Sana 1.0.14 — phase 1: reliability
- Retains app ID and signing key. Voice language defaults to auto (Jordanian Arabic, English, French, German, Spanish, Turkish) with device recognizer language-pack support varying by phone.
- Local enrollment supports independently trained **يا سنا**, **هاي سنا**, and **Hey Sana**. Three examples per call; a prior compatible Sana profile is retained. No automatic speaker authentication.
- Microphone processing uses physical MIC with supported echo/noise processing by default; no media-audio focus request from the recorder. Optional media guard is off by default and only pauses input if explicitly enabled. Speaker leakage is still possible; device test required.
- Live failure closes the stale client, re-arms keyword, temporarily avoids retrying a broken/limited engine, and never automatically replays an action. An explicitly configured backup can handle a subsequent request. A working Android language pack is needed for offline speech.
- Local typed device answers/actions are resolved before opening a Live connection; requested unrecognized online actions report offline state rather than sending to cloud. New Reels scroll shorthand is exact, not speculative.
- Next phases (not implemented in this release): richer local routines and scheduling, wallet / opt-in transaction parsing, history UI and mascot, additional control integrations.

## Sana 1.0.15 consolidated development candidate
- Local encrypted hub with wallet (exact Jordanian fils), owner-selected bank notification source/title, duplicate suppression and optional per-entry note. No real bank access or transfer; unrecognized/ambiguous/OTP alerts omitted.
- Local searchable saved notes, links and opt-in history, calendar/reminders, deterministic app-launch routines; scheduled focus windows and timed blocks. Reminders are inexact and depend on Android permission/settings.
- Encrypted user-passphrase backup/merge, including old journal notes. No API credentials or raw bank notifications. Do not discard prior signed APK or existing data.
- User-picked text document reader and extractive summary; Android 35+ text PDFs and bounded text/Office extraction. Camera thumbnail OCR is explicit single-image send to configured Gemini model, not continuous or guaranteed, no silent camera.
- Monochrome/white/gold private hub, native animated face, teacher/persona, provider-dependent voice selection, battery saver and permission links; no audio duck requested, no promise of perfect source separation.
- Private-app controls stop sessions on owner-designated or identifiable banking apps; screen capture blocked on known private windows. Manual bank access remains available. Handset testing is required, particularly frame transitions and notification import. Direct WhatsApp guarded path retained; other social apps remain general screen controls with appropriate confirmation, pending device-specific exact-recipient verification. No passwords or OTP extraction for model.
- General model translation and supported app navigation retained. Automatic background mic, screen projection and language packs still depend on Android. No guarantee of 24-hour always-listening or all file formats.
