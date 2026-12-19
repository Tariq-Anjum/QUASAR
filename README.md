<div align="center">

<img src="docs/images/quasar-banner.svg" alt="QUASAR" width="760">

### One bright home for everything you want to remember. Notes, lists, plans and voice memos, kept on your phone.

![Free](https://img.shields.io/badge/price-free-FF3CAC?style=for-the-badge)
![No ads](https://img.shields.io/badge/ads-none-FF8A3C?style=for-the-badge)
![Works offline](https://img.shields.io/badge/works-offline-E6C200?style=for-the-badge)
![Android 14+](https://img.shields.io/badge/Android-14%2B-3CC8A8?style=for-the-badge)
![Apache 2.0](https://img.shields.io/badge/license-Apache%202.0-5B7CFF?style=for-the-badge)

[**🚀 Get it on your phone**](#-get-it-on-your-phone) · [**🤖 Let an AI do it**](#-let-an-ai-agent-do-it) · [**☁️ Keep a copy elsewhere**](#%EF%B8%8F-keep-a-copy-elsewhere)

</div>

> [!NOTE]
> **This is an early version.** It runs on a real phone with Android 17, but it's new. Keep a copy of anything important somewhere else too. If something doesn't work, please [open an issue](../../issues).

<div align="center">
<img src="docs/images/home.png" alt="Home: note cards of clear glass over a deep purple and blue background" width="240"> <img src="docs/images/new-note.png" alt="Choosing one of eight kinds of note" width="240"> <img src="docs/images/light.png" alt="The same home screen in the light look" width="240">
</div>

## 🌠 What is this?

QUASAR is a notes app for Android phones. Write a quick thought, tick off a shopping list, plan a trip, keep a diary, track your money, or just talk and let the phone write it down.

Your notes live **on your phone**. No QUASAR account, no ads and no tracking. You choose which services get your notes.

## 👋 Who is it for?

For anyone whose notes are spread across five apps, scraps of paper and the back of their hand. QUASAR puts them in one place and keeps them tidy.

## ✨ What can it do?

| | |
| --- | --- |
| 📝 **Plain notes** | Just write. Saves by itself while you type. |
| 🔤 **Formatted notes** | Headings, **bold**, *italic*, lists, tables and tick boxes (this is called Markdown). Switch between **Write** and **Read** with one tap. |
| ☑️ **Checklists** | Shopping, packing, anything. Tick items off, hide the done ones, see how far you've got. |
| ✅ **To-dos** | A checklist with a due date and time. Your phone reminds you (it can be a little late, to save battery); tap **Done** or **Remind me in an hour**. |
| 📔 **Diary** | Today's date at the top, pick your mood, write your day. |
| 💰 **Budget planner** | Add money in and money out. QUASAR adds it up, shows what's left and splits spending by category. Any currency. |
| ✈️ **Trip planner** | Add stops with a day, time, place and notes. QUASAR sorts them into a day-by-day plan. |
| 🎙️ **Voice notes** | Press record and talk. The phone writes down what you said, by itself, without the internet (it uses a small speech model called Whisper tiny). Works in many languages. |
| ⚡ **Quick note widget** | A button on your home screen. Tap, type, done. Quick notes are pinned and marked **urgent** so you don't forget them. The widget also starts a voice note or a list, and shows how many urgent notes you have. |
| 📁 **Folders** | Folders inside folders, as deep as you like. |
| 🏷️ **Tags** | Add `#work`, `#family`, anything. Tap a tag to see every note that has it. |
| 📌 **Pin** | Keep important notes at the top. |
| 🔍 **Search** | Finds words in titles, notes and tags as you type. |
| 🗑️ **Bin** | Deleted notes wait 30 days before they go, so you can bring them back. Every delete has **Undo**. |
| ☁️ **Keep a copy elsewhere** | Optional: a folder (such as Google Drive), GitHub, or your own database (Supabase). See [below](#%EF%B8%8F-keep-a-copy-elsewhere). |
| 🤖 **AI helper** | Ask a question or give a task for one note, a folder, or all your notes. Review changes before you apply them. Summaries and the other shortcuts are still in the note menu. Works with ChatGPT (OpenAI), Gemini (Google) or Claude (Anthropic). |
| 📤 **Share in and out** | Share text from any app into QUASAR, or share a note out to any app. |
| 🧊 **Glass look** | Clear glass panels over soft colours: Aurora, Bloom, Mist, Mono, or your home-screen wallpaper. Light, dark, or match the phone. Prefer it plain? Turn on **Solid look**. |
| 👆 **Quick ways in** | Hold the app icon for a new note, voice note or checklist, or add the **Quick note** button to the panel you pull down from the top. |
| 🔒 **Private** | No tracking. QUASAR checks GitHub for new versions. Sync, cloud files, AI and speech downloads run when you use those features. Sync keys and your backup key are locked with Android Keystore. |

## 🚀 Get it on your phone

If there's a [release](../../releases/latest), download **QUASAR.apk** on your phone and open it. Android may ask if your browser can install apps. Once QUASAR is installed, **Settings → Updates** lets you check for a new version. QUASAR checks GitHub on its own when the app opens, downloads the update when you tap Install, and lets Android ask for your approval. An update needs the same signing key as the copy already on your phone.

You can also build it on a computer or [let an AI agent do it](#-let-an-ai-agent-do-it).

**You need:** a computer (Linux, Mac or Windows), your Android phone (Android 14 or newer) and a USB cable.

1. **Install Android Studio** from [developer.android.com/studio](https://developer.android.com/studio). It's free and brings everything else you need.
2. **Download QUASAR.** On this page press the green **Code** button, then **Download ZIP**, and unzip it. Or, if you use git:
   ```bash
   git clone https://github.com/Tariq-Anjum/QUASAR.git
   ```
3. **Open it.** In Android Studio choose **Open** and pick the QUASAR folder. Wait until the bar at the bottom stops moving (the first time it downloads a lot).
4. **Get your phone ready.** On the phone go to **Settings → About phone** and tap **Build number** seven times. Then go to **Settings → System → Developer options** and turn on **USB debugging**.
5. **Plug the phone in** and tap **Allow** on the phone.
6. **Press the green ▶ Run button** in Android Studio. QUASAR opens on your phone.

> [!TIP]
> **Want voice notes to turn into text?** Before step 6, open the **Terminal** tab at the bottom of Android Studio and run `scripts/get-whisper.sh` once. Without it, voice notes still record, they just don't get written down.

<details>
<summary><b>Prefer the command line?</b></summary>

```bash
export ANDROID_HOME=$HOME/Android/Sdk      # where Android Studio put the Android tools
scripts/get-whisper.sh                      # optional: speech-to-text
./build.sh                                  # makes app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

</details>

## 🤖 Let an AI agent do it

Have Claude Code, Codex or another coding agent on your computer? Plug in your phone with USB debugging on (step 4 above), then paste this:

```text
Build and install the QUASAR notes app from https://github.com/Tariq-Anjum/QUASAR
on my Android phone. Follow the AGENTS.md file in that repository.
```

The agent reads [AGENTS.md](AGENTS.md), sets up what's missing, builds the app and puts it on your phone. It asks you before installing anything on your computer.

## ☁️ Keep a copy elsewhere

Your notes always stay on your phone. In **Settings → Sync** you can also keep a copy in one or more of these places. Each note becomes one small text file, so you can read your notes anywhere, even without QUASAR.

| Where | How to set it up |
| --- | --- |
| 📂 **Google Drive** | Install the Drive app and sign in there. In QUASAR tap **Pick a folder**, open the menu, choose Drive and pick or make a folder. Other cloud apps only work if they show up in that menu; OneDrive didn't on the phone we tried. |
| 🐙 **GitHub** | Make a **private** repository. Make an access token at **GitHub → Settings → Developer settings → Fine-grained tokens** that can read and write **Contents** of that one repository. Fill in your user name, the repository name and the token. |
| 🧠 **Supabase** | Make a **separate** Supabase project just for QUASAR, with one table (the steps are in [docs/SYNC.md](docs/SYNC.md)). Don't use a project that holds other data, because the key opens all of it. Fill in the project address and key. |
| 📱 **A folder on the phone** | Same as Drive: tap **Pick a folder** and choose any folder. Handy with apps like Syncthing. |

If you change the same note in two places before they sync, QUASAR keeps both: the newer one wins and the other is saved as a **(conflict copy)**, so nothing is lost. Voice recordings stay on the phone; their written text syncs.

## Read files from Drive, OneDrive or your phone

Open **Documents** in QUASAR. Pick a file from your phone or Google Drive through Android's file picker. If Drive offers a copy of a Google Doc, Sheet or Slide, QUASAR can read it. To browse or search OneDrive, set up Termux below and sign in to OneDrive in **Settings → Connections**. QUASAR can read files from OneDrive with read-only access.

QUASAR shows the text in Word (.docx), Excel (.xlsx), PowerPoint (.pptx), PDFs and text files. It leaves out most formatting and pictures. PDFs need Android 15 or newer and must contain text. Files over 40 MB and some very large Office documents are too big to open here.

## Keep a password-locked backup

In **Settings → Backup**, choose a folder on your phone or in Google Drive. QUASAR locks the notes, folders and voice recordings before saving the file. You need your original password to restore it. See [Backup and restore](docs/BACKUP.md).

## Use AI with your own plan

QUASAR uses the official Claude, Codex (ChatGPT) or Antigravity (Gemini) tools through Termux. Sign in with the account you use for that plan. Each provider's availability and plan limits apply.

Install Termux from its official project or F-Droid. Open Termux and run this line. Setup can need about 2 GB of space.

```bash
curl -fsSL https://raw.githubusercontent.com/Tariq-Anjum/QUASAR/main/scripts/termux-setup.sh | bash
```

In QUASAR, go to **Settings → Connections**, allow Termux and sign in to the services you need. Open **Ask AI** from your notes or a folder, or pick **Ask or tell the AI** from a note’s AI menu. QUASAR shows how many notes the request will send. For a task, tick the changes you want to apply. You can undo the changes from the same screen. The chosen service receives the text you send. Your sign-in stays with the tool in Termux.

## 🧭 Good to know

- **Android 14 or newer only.** That keeps the app simpler and safer.
- **Android backup:** your phone may also include notes in its normal Android backup. QUASAR's password-locked backup is a separate file that also includes your recordings.
- **Voice notes:** tap Record, then Stop and save. QUASAR saves the audio first and writes it down and names it on your phone. Voice notes never send audio or text to an AI on their own.
- **Speech files:** the first recording downloads Basic (78 MB) from Hugging Face unless you already picked a model. In **Settings → Voice notes**, choose Better (190 MB, recommended) or Best (574 MB), set the spoken language, and add words like names you use often. Once downloaded, speech works offline. See [voice recording and model results](docs/VOICE.md).
- **Removing the app** deletes the notes on the phone. Copies you synced elsewhere stay where they are.

<details>
<summary><b>🛠️ For developers</b></summary>

Kotlin, Jetpack Compose with Material 3, and Room (the phone's built-in database). No accounts, no analytics, no Google Play services.

| Where | What it does |
| --- | --- |
| `app/src/main/java/dev/localnotes/core/` | The parts that don't need Android: note formats, budget sums, trip plans, Markdown, the sync engine, GitHub and Supabase sync, AI prompts, backup encryption and document reading. |
| `app/src/main/java/dev/localnotes/data/` | The database, settings, encrypted keys, folder sync (any folder Android offers, such as Drive) and the sync runner. |
| `app/src/main/java/dev/localnotes/ui/` | The screens: home, the editors for each kind of note, settings. |
| `app/src/main/java/dev/localnotes/voice/` | Recording and the bridge to Whisper. |
| `app/src/main/java/dev/localnotes/widget/` | The home-screen widget and the quick-note pop-up. |
| `app/src/main/cpp/` | The small C bridge to [whisper.cpp](https://github.com/ggml-org/whisper.cpp), fetched by `scripts/get-whisper.sh`. |
| `core-check/` | Checks the `core` folder on any computer with Java, no Android tools needed. Run `./test.sh`. |
| `docs/SYNC.md` | How each synced note file looks, and the Supabase table. |

App id: `dev.localnotes`. Minimum Android 14 (API 34), target API 37.

</details>

## 💬 Questions

Something not working, or an idea? [Open an issue](../../issues).

## 📄 License

[Apache 2.0](LICENSE). Free to use, change and share. See [NOTICE](NOTICE) for the parts made by others.
