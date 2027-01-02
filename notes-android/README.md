# Notes (Android)

A small, fully offline notes app. Plain Java, no libraries, no permissions (not even internet), no backups.

- Notes grouped by date, newest first; one search bar for titles and text, and a search inside each note
- Every line gets its own direction, so mixed Hebrew and English stay readable (`Bidi.java`; Android 10+, older versions go by the first letter)
- Light and dark theme follow the system
- Notes can be locked with a 4-digit code that belongs to the app, not to the phone

## How locking works
Locked notes are encrypted on disk (AES-256-GCM), title included. The key is random and is itself encrypted with
the code (PBKDF2) and with a key that can't be exported from the phone's keystore, so copied files are useless elsewhere.
After 5 wrong codes there is a wait of 30 seconds, doubling up to an hour. Leaving a note or the app locks it again.
Deleting a locked note needs the code too.

A 4-digit code has only 10,000 options: this stops people who pick up the phone or copy its files, not an expert with root access
to the phone itself. A forgotten code can't be recovered.

## Build
Needs JDK 17+ and the Android SDK (platform 35).

    gradle testDebugUnitTest assembleRelease

Release signing reads `keystore.properties` (`storeFile`, `password`, `alias`). Both it and the `.jks` are kept out of git.
Updates must be signed with the same key, or Android refuses to install them over the existing app.
