# Chat Translator

Android app (Android 10+) that translates Discord messages on the phone, over the normal Discord app. Uses Google ML Kit on the phone, with a keyless online backup (Google Translate, then MyMemory) that can be turned off. No API key and no fee.

## Build it

- **Android Studio:** open this folder, then Build > Build APK(s). The file lands in `app/build/outputs/apk/debug/`.
- **GitHub:** push this folder to a repo. The included workflow builds it and puts `chat-translator.apk` under Releases.

Uninstall the old version first if Android refuses an update: debug builds from different machines have different signatures.
