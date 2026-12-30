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
