# A guide for AI agents

You're an AI coding agent (Claude Code, Codex, or similar) helping someone build, install or improve **QUASAR**, an Android notes app. This page tells you what you need. Talk to the person in plain, friendly words: most people using this are not developers.

## ⚠️ Read this first: what has and hasn't been checked

- ✅ **Checked:** everything in `app/src/main/java/dev/localnotes/core/` (note formats, budget and trip maths, Markdown, the sync engine, GitHub and Supabase sync, the AI providers). It compiles and its tests pass: run `./test.sh` (needs only Java 17, no Android tools).
- ❌ **Not checked yet:** all the Android parts (screens, database, widget, voice, settings) and the C bridge to whisper.cpp. They were written in a place that couldn't download Google's Android tools, so **they have never been compiled**. Expect some build errors on the first run, and fix them.

Likely spots for small fixes: Jetpack Compose API names or imports, Room annotations, the generated `R` class, and the CMake/JNI setup in `app/src/main/cpp/`.

## 🧰 What you need on the computer

Ask the person before you install anything.

| Tool | Version | Notes |
| --- | --- | --- |
| Java (JDK) | 17 | Android Studio ships one. |
| Android SDK | Platform 35, Build-Tools 35 | `ANDROID_HOME` set, or `sdk.dir` in `local.properties`. |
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
| `app/src/main/java/dev/localnotes/core/` | Plain Kotlin, no Android. Note model, note formats, sync engine and providers, AI providers. Tested by `core-check/`. |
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
- AI keys and sync tokens are encrypted with the Android Keystore and never leave the phone except to the service they belong to.

## 📏 Rules when changing the code

- Keep the app id `dev.localnotes` and minimum Android 14 (API 34).
- Never commit keys, tokens, `local.properties`, keystores or the whisper model.
- Keep the default AI model names in `core/ai/AiProviders.kt` as they are unless the person asks to change them.
- Run `./test.sh` after any change to `core/`, and add a test for new core logic.
- Keep everything the person sees (app text, README) in simple, non-technical words.
- No analytics, ads or tracking. The internet is used only for sync, AI and the one-time model download, and only when the person turns them on.

## 💡 Good next steps

1. Get the first build working on a real phone and fix what breaks.
2. Make a signed release build and publish it on GitHub Releases, so people can install without building.
3. Add screenshots to the README.
4. Add a local AI option (for example Ollama on the home network).
