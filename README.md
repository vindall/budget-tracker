# Budget

Personal, fully offline budget tracker for one Android 16 phone.

- `core`: money rules, filters and parsers in plain Kotlin. Test with `./gradlew :core:test`.
- `app`: Android screens, database and notification listener. Build with `./gradlew :app:assembleDebug`.

Every build fails if the merged manifest requests the `INTERNET` permission.
Never commit exported samples or backups; `.gitignore` covers the default sample file name.

Debug and release builds are signed with this computer's debug key (`~/.android/debug.keystore`).
Installing from another computer needs the same key file. Otherwise Android requires uninstalling
the app first, which deletes its data.

Android tests run on the computer with Robolectric: `./gradlew :app:testDebugUnitTest`.
Add `-Pscreenshots=/some/folder` to save pictures of the main screens.

Status: Phase 3. Usable by hand; reading transactions from notifications comes in Phase 4.
