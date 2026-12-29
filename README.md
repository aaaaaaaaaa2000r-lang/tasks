# Tasks

A tiny dark-themed task list for iPhone. Everything is stored only on your device (browser localStorage); nothing is sent anywhere.

- Add tasks, flag the urgent ones (red, pinned on top)
- Tap the circle to mark a task done; it moves to the Archive (with Undo)
- Archive is grouped by day and searchable; restore or delete forever
- Break a task into sub-tasks, with progress shown on the card
- Tap a task's text to edit it
- ••• menu: export or import a JSON backup

## Install on iPhone
Open the site in Safari → Share → **Add to Home Screen**. It then opens full-screen and works offline.

## Android app
`android/` wraps the same page in a small app with no internet permission. Build with `android/build.sh`.
