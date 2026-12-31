# Sana 1.0.18: fixed offline wake phrase

The app no longer prompts the owner to enroll recordings. The existing explicit microphone, accessibility, assistant-role and persistent standby controls remain. Enable always-ready mode, wait for the model status to be ready, and say "يا سنا" followed by a short pause. The local model receives only short microphone segments and never uploads them or stores arbitrary transcripts. Lock screen detection cannot unlock the phone or run actions.

The Arabic recognizer uses the multilingual OpenAI Whisper tiny model (MIT) via sherpa-onnx 1.13.8 (Apache-2.0), with both encoder and decoder quantized. Exact model and AAR hashes are in android/scripts/fetch-sana-wake.sh. Before Gradle runs, execute:

    bash android/scripts/fetch-sana-wake.sh
    cd android
    ./gradlew testDebugUnitTest assembleRelease

Only ARM native libraries are distributed. The additional model increases APK size and CPU/RAM use. Android still applies microphone, foreground-service and lock restrictions. This is not a privileged hardware hotword DSP service and is not speaker authentication. Voice-activated apps must remain opt-in. A pause after the fixed wake phrase is required; words embedded in other speech are intentionally ignored to reduce false wakes. Test on the actual Galaxy A17 5G with screen on and locked, and with media playing at normal volume.

Optional enrollment data from older versions is not read by wake runtime, and user data is not deleted. The new version uses application ID app.sana.personal and versionCode 20; distribute only after verifying the same permanent signing certificate.
