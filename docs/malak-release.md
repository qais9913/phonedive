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
