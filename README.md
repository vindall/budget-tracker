# Budget

Personal, fully offline budget tracker for one Android 16 phone.

- `core`: money rules, filters and parsers in plain Kotlin. Test with `./gradlew :core:test`.
- `app`: Android screens, database and notification listener. Build with `./gradlew :app:assembleDebug`.

Every build fails if the merged manifest requests the `INTERNET` permission.
Never commit exported samples or backups; `.gitignore` covers the default sample file name.

Debug and release builds are signed with this computer's debug key (`~/.android/debug.keystore`).
Installing from another computer needs the same key file. Otherwise Android requires uninstalling
the app first, which deletes its data.

Status: Phase 2. The recorder works; the money engine is built and tested but has no screens yet.
