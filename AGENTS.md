# A guide for AI agents

You're an AI coding agent (Claude Code, Codex, or similar) helping someone build, install or improve **QUASAR**, an Android notes app. This page tells you what you need. Talk to the person in plain, friendly words: most people using this are not developers.

## ✅ What has been checked

- `./test.sh` checks `app/src/main/java/dev/localnotes/core/` (note formats, budget and trip maths, Markdown, the sync engine).
- `./build.sh` builds the app. It needs Android platform 37 and the NDK version named in `app/build.gradle.kts`.

## 🧰 What you need on the computer

Ask the person before you install anything.

| Tool | Version | Notes |
| --- | --- | --- |
| Java (JDK) | 17 | Android Studio ships one. |
| Android SDK | Platform 37, Build-Tools 36 | `ANDROID_HOME` set, or `sdk.dir` in `local.properties`. |
| Android NDK + CMake 3.22.1 | any recent NDK | Only for voice-to-text. Install from Android Studio's SDK Manager. |
| `adb` | any | To install on the phone. Comes with the SDK platform-tools. |

Gradle comes with the project (`./gradlew`), no separate install.

## 🚀 Build and install

```bash
./test.sh                       # 1. check the core logic (fast, no Android tools)
scripts/get-whisper.sh          # 2. optional: fetch whisper.cpp v1.9.6 for voice-to-text
./build.sh                      # 3. builds app/build/outputs/apk/debug/app-debug.apk
adb devices                     # 4. the phone should be listed (USB debugging on)
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Without step 2 the app still builds. Voice notes record but don't turn into text, and the app says so.

If the build fails, read the error, fix the code, and build again until it works. Then open the app on the phone and try: make each kind of note, search, pin, move to a folder, delete and undo, add the widget to the home screen.

## 🗺️ Where things are

| Folder | What's in it |
| --- | --- |
| `app/src/main/java/dev/localnotes/core/` | Plain Kotlin, no Android. Note model, note formats, sync engine and providers, AI prompts, backup file format and document reading. Tested by `core-check/`. |
| `app/src/main/java/dev/localnotes/data/` | Room database, repository, settings, encrypted key store (Android Keystore), folder sync through the Storage Access Framework, sync runner. |
| `app/src/main/java/dev/localnotes/ui/` | Compose screens: `home/`, `editor/` (one editor per note type in `TypedEditors.kt`), `settings/`, `theme/`, `components/`. |
| `app/src/main/java/dev/localnotes/voice/` | Recorder (16 kHz mono WAV) and Whisper bridge. The ggml-tiny model (~75 MB) downloads on first use. |
| `app/src/main/java/dev/localnotes/widget/` | Home-screen widget (RemoteViews) and the quick-note pop-up. |
| `app/src/main/cpp/` | `whisper_jni.c` and `CMakeLists.txt`. Built only if `whisper.cpp/` has been fetched. |
| `core-check/` | A tiny JVM project that compiles `core/` and runs `CoreTest.kt`. |
| `docs/SYNC.md` | Sync file format and the Supabase table. |

## 🧭 How it works, in short

- One `notes` table. Each note has a `type` (text, markdown, checklist, todo, diary, budget, itinerary, voice), a `body`, and for structured types a JSON `data` field. Checklists are stored as Markdown task lines.
- Deletes are soft (the note goes to the bin for 30 days) so sync can pass deletions on.
- Sync turns each note into one Markdown file with a front-matter header. Newest change wins; if both sides changed, the other copy is kept as a "(conflict copy)" note. Audio files never sync; their text does.
- Sync keys and the backup key are encrypted with Android Keystore. AI and OneDrive sign-ins are managed by the tools in Termux.

## 📏 Rules when changing the code

- Keep the app id `dev.localnotes` and minimum Android 14 (API 34).
- Never commit keys, tokens, `local.properties`, keystores or the whisper model.
- Run `./test.sh` after any change to `core/`, and add a test for new core logic.
- Keep everything the person sees (app text, README) in simple, non-technical words.
- No analytics, ads or tracking. The app checks GitHub for updates. Sync, cloud documents, AI and the speech model download run when the person uses them.

## 💡 Good next steps

1. Get the first build working on a real phone and fix what breaks.
2. The owner can use `scripts/release.sh` to preview a release and add `--yes` when ready to publish.
3. Add screenshots to the README.
4. Add a local AI option (for example Ollama on the home network).
