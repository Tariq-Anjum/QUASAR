# Voice recording

Open the voice recorder from a new voice note or from the home-screen widget. Recording starts as soon as the microphone is available. **Stop and save** keeps the recording and closes the pop-up. QUASAR writes the text and makes a short title in the background. You can play the recording or write it down again from the note. If you edit the text, **Show original text** shows what the phone heard.

The **Voice notes** section of Settings lets you choose the speech model, set the spoken language, and enter names or unusual words under **My words**. The phone also takes hints from note titles, folders and tags. Auto-stop ends the recording after 15 quiet seconds once it has heard sound. It starts off.

QUASAR downloads the speech model once and does the speech work on the phone. It checks the downloaded file and opens it before making it active. An interrupted download can be tried again from the start. The older model stays available until the new one transcribes a recording. Voice capture sends neither text nor audio to an AI. An AI request you start yourself in the note menu can send the written note. Your own sync and backup choices still apply.

vivo describes its OriginOS Recorder writing up the transcript after recording and keeping it tied to the audio for review. QUASAR follows that capture-first flow, keeps the recording and text together, and makes the title from the first meaningful phrase. vivo's public page describes Recorder. The exact Notes pop-up and naming behavior remain unverified. [vivo OriginOS Recorder](https://www.vivo.com/en/originos)

## Which speech model to pick

**Better (190 MB)** is the recommended starting point. **Best (574 MB)** takes more time and space. **Basic (78 MB)** is the quickest and is downloaded on first capture if no model is already active. These are the multilingual tiny, small-q5_1, and large-v3-turbo-q5_0 files. [Official whisper.cpp model files](https://huggingface.co/ggerganov/whisper.cpp/tree/main)

In a desktop CPU test, Better took 5.64 seconds and Best took 18.37 seconds for the same 21-second Indian-English sample. Best had one fewer word error. The vivo V2309 has 16 GB of memory. These desktop runs give a relative cost and a rough memory reference. Actual speed, power use and memory on the vivo are unmeasured.

| Sample | Basic time / peak RAM / errors | Better time / peak RAM / errors | Best time / peak RAM / errors |
| --- | --- | --- | --- |
| Indian English, 21.05 s, 61 words | 0.86 s / 175 MiB / 5 | 5.64 s / 467 MiB / 4 | 18.37 s / 806 MiB / 3 |
| Scottish English, 29.00 s, 62 words | 1.15 s / 176 MiB / 1 | 6.84 s / 469 MiB / 3 | 19.00 s / 807 MiB / 2 |
| US English, 11.00 s, 22 words | 0.61 s / 174 MiB / 0 | 4.55 s / 467 MiB / 0 | 17.18 s / 805 MiB / 0 |

Each model ran once per sample with whisper.cpp v1.9.6, four CPU threads and English fixed on a Ryzen 7 7840U. Time includes loading the model. RAM is the command's peak resident memory rounded to MiB. Word errors count insertions, deletions and substitutions after ignoring punctuation and case. Spelling differences such as “favor” and “favour” count as substitutions. The Indian and Scottish samples each concatenate CMU ARCTIC recordings a0001, a0027, a0061, a0149, a0220 and a0318. The US sample is the JFK clip bundled with whisper.cpp. [CMU ARCTIC](http://festvox.org/cmu_arctic/), [Indian English license](http://festvox.org/cmu_arctic/cmu_arctic/cmu_us_ksp_arctic/COPYING), [Scottish English license](http://festvox.org/cmu_arctic/cmu_arctic/cmu_us_awb_arctic/COPYING), [whisper.cpp samples](https://github.com/ggml-org/whisper.cpp/tree/v1.9.6/samples)

A second Indian-English run with a short list of known names got 2, 0 and 10 errors respectively. Best omitted the first sentence in that run. Hint words can improve names, and results vary by model and recording. The samples did not include the owner's voice or the word QUASAR.
