<p align="center">
  <img src="docs/assets/logo.svg" alt="Panelglass" width="112">
</p>

<h1 align="center">Panelglass</h1>

<p align="center">
  <strong>An Android comic translator: it reads the page, erases the original lettering and draws the translation into
  the same bubbles, in the reader or across a whole folder of chapters.</strong>
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache%202.0-blue.svg" alt="Apache 2.0"></a>
  <img src="https://img.shields.io/badge/Platform-Android%2012%2B-green.svg" alt="Android 12 or later">
  <img src="https://img.shields.io/badge/Kotlin-2.2.10-purple.svg" alt="Kotlin 2.2.10">
  <a href="https://github.com/MarwanTaha-0/Panelglass/actions/workflows/debug-apk.yml?query=branch%3Amihon-batch"><img src="https://github.com/MarwanTaha-0/Panelglass/actions/workflows/debug-apk.yml/badge.svg?branch=mihon-batch" alt="Build and tests on mihon-batch"></a>
</p>

---

Panelglass translates comics where they are drawn. In its built-in browser it captures the page, finds the speech
bubbles, captions and sound effects, erases the original lettering and typesets the translation back into the same
bubble, so the artwork and the page layout stay as they were. The Studio does the same work on chapters you already
own, and this branch adds a **Mihon folder** workflow: point it at your Mihon folder, pick a series and its chapters,
and it translates them in order and writes the result back as images, CBZ or ZIP.

Translation runs either on the phone (Google ML Kit, or a small language model on LiteRT-LM) or through a provider you
configure yourself (Gemini, or any OpenAI-compatible server). There is no Panelglass account and no Panelglass backend.

> [!NOTE]
> This repository is a fork of [smnexstudio/Panelglass](https://github.com/smnexstudio/Panelglass) (Apache-2.0).
> The `mihon-batch` branch carries the Mihon folder workflow and the fixes it needed. `main` follows upstream.

## How this fork differs from upstream

Upstream translates the page in front of you. This fork keeps that, and adds the work that comes after reading: taking
a library you already have and translating it in bulk, with the lettering to match.

- **A Mihon folder workflow.** Point the app at your Mihon folder, pick a series and the chapters you want, answer one
  pre-flight sheet, and it translates them in order and writes them back as images, CBZ or ZIP. Point the save folder
  at Mihon's own `local` folder and the translated chapters show up in Mihon, because that is the layout its local
  source reads. Upstream has the Studio, one chapter at a time; this adds the queue, the resume, the run that survives
  the screen going off, and the write-back into a library you already keep.
- **Fonts on demand.** Two Arabic families ship inside the app; the other 32 come from a pinned catalogue when you pick
  one, each checked against its size and SHA-256, and each with a preview subset so a family that is not on the phone
  still draws its own sample line in the picker.
- **A saved page keeps its own size.** A Studio save or export composes a long page a band at a time and writes it at
  full resolution instead of at the size it was read at.
- **Token usage** (Settings › Token usage): what the cloud engines reported spending, from a table on the phone, never
  sent anywhere.
- **Custom AI keys** can be listed and ordered, and a key that a provider refuses hands the page to the next one
  instead of failing it.

## Screenshots

The captures are not in the repository yet: `docs/Screenshots/` holds the theme and library shots today, and the seven
this section names are still to be taken. It comes back as a picture grid when they are in.

<!--
To add them: save each capture at the path in the right column, beside this file, then replace this comment with the
usual side-by-side <img> markup.

| What to capture | File to add |
|---|---|
| A reader page with the bubbles redrawn in the target language | `docs/Screenshots/reader-translated.png` |
| Mihon folder: the series in the picked folder, with chapter and page counts | `docs/Screenshots/mihon-folder.png` |
| A series open, chapters in reading order, the translated ones tagged | `docs/Screenshots/mihon-chapters.png` |
| The batch sheet: chapter range, font, sound effects, context, quality | `docs/Screenshots/batch-sheet.png` |
| Running: what is running and what is waiting, each with a cancel | `docs/Screenshots/running.png` |
| The cover picker: pictures from the folder and covers from AniList | `docs/Screenshots/cover-picker.png` |
| Studio import: pages staged before they are added, with what was left out | `docs/Screenshots/studio-import.png` |
-->

## Features

### Translate the page you are reading

- Translate raw manga, manhwa, manhua and webtoon pages inside the built-in browser, without downloading images.
- Detect speech bubbles, captions and sound effects on the comic itself, then erase the lettering and redraw the
  translation in place.
- Keep the translated patches anchored to the artwork while you scroll and zoom, and detect page changes in both
  scrolling and paged readers.
- Re-translate the current screen at any time.
- **Translate whole page** (reader menu): the app scrolls a vertical reader from top to bottom by itself and
  translates every screen, with 30% overlap so no bubble is cut in two, then returns you to where you were. A scan can
  be cancelled, and touching the page stops it where you are.
- **Translate page** translates the site's own text (titles, chapter lists, comments) on the device.
- Prepare-ahead: the next pages are drawn and prepared in a hidden window while you read.
- Per-site settings: languages, auto-translate and ad blocking per site.

### Ad and pop-up blocking

- Public filter lists fetched at runtime: AdGuard's DNS filter and HaGeZi's pop-up list, with StevenBlack's hosts file
  as the fallback, plus element-hiding rules so empty ad boxes do not stay behind.
- Native pop-up blocking, and protection against tap-hijacking overlays and redirects to non-web schemes.
- A page that tries to take you to another domain by itself asks first: allow once, or always for that site.

### Private window

- One private window at a time, opened from the Sites search field and drawn in its own dark scheme.
- Step out of it and come back to the same page; close it and everything goes: cookies, web storage, the HTTP cache,
  saved form data and the translated pages of that window.
- A kill leaves nothing to restore, and a close interrupted halfway finishes at the next launch.

### Mihon folder (this branch)

Read a Mihon library, translate its chapters, write them back.

- **Pick the folder once.** The app remembers it and keeps a read-only grant, so nothing in your Mihon folder is ever
  changed. Both layouts are read the same way: `<folder>/local/<series>/` and `<folder>/downloads/<source>/<series>/`.
- **Series and chapters from disk.** Each series shows its cover and its `ComicInfo.xml` details (author, artist,
  genres, status, summary, language). Each chapter shows its number, title, page count and storage: a folder of images,
  CBZ, ZIP, CB7 or 7z. A RAR is listed and refused, because the importer cannot read it. A series is told from a source
  folder by what its chapters hold; an empty chapter folder is no evidence either way, so three chapters you cleared
  out do not make the series disappear from the list.
- **Pick the chapters.** All of them are listed in the order the batch will run them, with the chapters the folder is
  missing holding their places. Chapters the library already holds translated are tagged and left unticked. A From/To
  range selects a block of them.
- **Pre-flight before anything is written.** The batch reads both sides and turns everything it cannot decide into one
  question up front: a series folder it cannot tell apart, a cover it did not write, a chapter that already exists, a
  number used twice, a chapter with no number, an unreadable or empty chapter, a chapter over 400 pages, too many
  chapters. Nothing is written until the questions are answered, and a folder this tool did not create is never
  replaced.
- **One sheet for the run.** Font for dialogue and for sound effects, sound effects mode, context mode, inpaint quality
  and the page budget are set beside the chapter choice.
- **A run that survives the screen going off.** Chapters run one after another in a foreground service with a progress
  notification (Pause, Resume, Cancel), and a run pauses itself instead of pushing the phone: when it is hot, when the
  battery is low, when Battery Saver is on, when it is offline on a cloud engine, or while the reader is using the same
  on-device model.
- **Resume, not restart.** A batch that stopped partway asks on the next open whether to continue from the chapter and
  page it reached. The Running tab lists what is running and what is waiting, each with its own cancel, and a cancel
  takes back only what that batch wrote.
- **Choose where it lands.** Pick a save folder and a format: a folder of images, one CBZ per chapter, or one ZIP per
  chapter. Each chapter is written as `<series>/<chapter>`, its `ComicInfo.xml` is copied from the source with only
  `LanguageISO` updated, and a marker says the chapter came from Panelglass. Files this tool did not write are never
  replaced, and a chapter that fails halfway leaves nothing behind - including a chapter written again over a folder
  this tool made, whose new pages are staged and swapped in, so a failure leaves the chapter that was there whole.
  Deleting a chapter while a batch is running ends that chapter's run instead of leaving the queue waiting on it. The
  destination is re-checked for every chapter, so a revoked grant or a removed card stops the batch cleanly instead of
  failing mid-write.
- **A cover you picked.** Six pictures are offered from the series folder (its own cover file, then the opening page of
  the next chapters), and AniList's public API is searched for more. The chosen one is written as `cover.jpg`, and only
  when the folder has no cover already.
- **Point the save folder at Mihon's `local` folder** and the translated chapters show up in Mihon itself, because that
  is the layout its local source reads.

### Studio: your own chapters

- Import images (PNG, JPEG, WebP, AVIF), a PDF, or a comic archive (CBZ, ZIP, CB7, 7z). A `ComicInfo.xml` fills in the
  title, number and credits.
- Translate a chapter, then review it bubble by bubble: correct the original and the translation, re-translate one
  bubble, add a missed region, remove a wrong one, compare the original, cleaned and final page, undo and redo.
- Lettering: the app's font catalogue (two families inside the app, the rest downloaded when you pick one) or your own
  TTF, OTF and TTC files, with size, weight, italic and colour, outlines, fills, borders and rounded corners; sound
  effects can be moved, rotated, stretched and bent; a balloon is traced to its real shape for text placement; leftover
  lettering can be brushed away and LaMa inpainting rebuilds the art under it.
- Export a chapter as images, CBZ or ZIP, with `ComicInfo.xml` and a cover so comic libraries pick up the details.
- Deleted manga, chapters and pages wait in a trash you can restore from; how long it keeps them and how much room it
  may take are settings.

### Fonts

The app letters a page with one font per kind of text, and it ships two of them.

- **What ships.** Tajawal (dialogue and captions) and Lalezar (sound effects) are inside the app, so Arabic lettering
  works on the first page with nothing downloaded. They are part of the app: they cannot be deleted and they are not
  on the storage page.
- **What downloads.** The catalogue lists 34 families, every one of them with Arabic. The other 32 arrive when you pick
  one. Each is pinned to one commit of Google's font repository with its size and SHA-256, and a download is checked
  against both before it is used. A download that fails says "Download failed", and the row offers the download again.
- **Data.** A download may use a mobile connection. When the phone is not on Wi-Fi the row says "Uses mobile data", so
  the choice is yours before the transfer starts.
- **One pick per kind of text.** Dialogue, captions and sound effects are picked separately, and the reader has its own
  pick for the pages it draws. A family that serves two kinds appears under both, and Auto means the language's
  default.
- **Preview.** A family that is not on the phone still draws its own sample line in the picker. That sample is a
  subset carrying only the sentence it shows, and it is never used to letter a page (see the next section).
- **Your own fonts.** Add .ttf, .otf or .ttc files from My fonts. They are copied into the app's storage, listed beside
  the catalogue and can be starred. Deleting one removes its files and clears every pick that named it.
- **Storage.** Settings › Storage › Fonts lists every font byte the app keeps, with its size and a delete: downloaded
  families, the fonts you added, and the leftovers of a download that never finished. The two families the app ships
  are not there, because they are part of the app. A delete that cannot finish names the family it could not remove.
- **Backup and restore.** A backup carries your font choices, not the font files. When a restore finds a choice this
  phone cannot draw, it does not letter in something you did not pick: the choice waits in Settings › Backup › "Fonts
  from your backup", each row with the kind of text it was chosen for, a download for a catalogue family, and Ignore.
  A font you added on the other phone cannot be fetched; its row says to add it again from My fonts.
  A setting the file carries that is too long for this version is refused rather than cut - a list of your own Custom
  AI servers is one value, and half of it is not a shorter list - and the Backup page names what was left out. A number
  outside the range its setting allows comes back at the edge of that range, so a file from a version with a wider
  range never leaves a value no screen could have set.

### Backup and restore

Settings › Backup & restore writes one JSON file and reads it back. It holds the things you would have to type again:
your sites (with their languages, engine and ad-blocking choices), every series' glossary and notes, your translation
notes, your settings, and the names of the three folders you picked. It does not hold API keys, downloaded models,
Studio files, history or saved pages, and it never carries a font file.

- **Folders are named, not restored.** A folder grant belongs to the phone that made it, so a restore asks you to pick
  the folder again and shows the name the file remembered.
- **Fonts you picked but do not have.** A restore clears such a pick to Auto, so no page is lettered in a face you did
  not choose, and then offers it back in Settings › Backup › "Fonts from your backup": one row per kind of text, with a
  download for a catalogue family and Ignore for the rest. A font you added on the other phone cannot be fetched, and
  its row says so.
- **A setting too long for this version** is refused and named rather than cut in half, and a number outside the range
  its setting allows comes back at the edge of that range.
- **Version 2** added the settings and the folder names. A version 1 file still restores everything it holds, and a
  file from a newer version is refused before anything is written.

### The font catalogue

`core/render/src/main/assets/fonts/catalogue.json` is the one list the app reads. `tools/fonts/build_catalogue.py`
writes it and `tools/fonts/check_previews.py` checks the previews it ships.

**What an entry holds.** One entry per family: `id` (stored as `cat:<id>` wherever a choice is kept), `name`, `roles`
(dialogue, sfx, caption), `tags`, `licence`, `scripts`, `download` (`url`, `size`, `sha256`), `preview` (role to asset
path) and `previewSha256`. Tajawal and Lalezar also carry `bundled: true`, `files` (regular, bold) and a `sha256` per
file, because their files are in the app.

**The generator.** `python tools/fonts/build_catalogue.py` rebuilds the catalogue and the previews; add `--verify` to
check the shipped files against the catalogue without writing anything. It needs Python, fontTools and the network.

- Every family is pinned to one commit of google/fonts (`PIN`), and the generator records the size and SHA-256 of the
  file it found there. A file that does not match the recorded size stops the run instead of being written.
- `scripts` is read from the font's own character map against one sample line per script (Latin and Arabic), so the
  picker's script filter follows the files rather than a hand-written list.
- Previews are cut with `fontTools.subset` from one sample sentence per role, with all layout features kept
  (`--layout-features=*`) so the joins survive: dialogue "مهلاً! ما هذا؟", sound effects "بام! طاخ!", captions
  "بعد ساعات…". A family gets one preview per role it serves, 41 in all: 22 dialogue, 12 sound effects, 7 captions.
- The previews may cost 520,000 bytes together and 65,000 each, and the run stops if either is exceeded. They cost
  503,832 bytes today.
- The shipped previews were made with python 3.10, fontTools 4.65.0, uharfbuzz 0.56.4 and lxml 6.2.1, and `--verify`
  compares bytes, so it wants that toolchain: the same fontTools on python 3.12 makes the same shapes with different
  bytes. `check_previews.py` is the check that holds across versions, because it compares shaping rather than bytes.
  The `fonts` job in CI pins the same toolchain for that reason.
- Each family's `OFL.txt` is fetched from the same pinned commit and written beside its previews.
- A subset cannot keep a name its licence reserves for the unmodified file, so IBM Plex Sans Arabic's previews are
  renamed to "IBM Sans Arabic"; the run fails if the reserved name is still inside.

**The checks.** `python tools/fonts/check_previews.py` shapes each role's sentence twice with HarfBuzz, once with the
full pinned file and once with the shipped preview, and compares clusters, advances and offsets. Subsetting renumbers
glyph ids, so the comparison is on shape rather than id. A preview that lost a glyph, a join or a mark fails here, in
the repository, instead of on a phone.

`FontBudgetTest` holds everything the APK carries as a font to 1,150,000 bytes: 410,368 for the two shipped families,
503,832 for the previews and 176,288 for the interface face, 1,090,488 in all. A resource font is counted once even
though two modules carry a copy, because resources merge by name.

**How a preview is kept out of the lettering path.** A subset draws its own sentence and lets every other glyph fall
back to the system font, glyph by glyph, with nothing on the page saying so. Three guards, so that cannot happen:

1. `FontEntry.parse` drops any `files` path under `preview/`, so a preview cannot arrive as a lettering file, and the
   generator refuses to write one there.
2. `FontEntry.preview` is a separate field, and its only reader is `StudioFonts.previewFace`, which builds a Typeface
   for a picker row and nothing else.
3. `StudioFonts.letteringFile` returns null for any path under `preview/`, and the `Font.Builder` call that loads a
   lettering face checks the same thing again, so a preview that reached `files` would fail loudly.

**Adding or changing a family.** Add it to `FAMILIES` in the generator with the pinned file's path and size, run the
generator, run the checker, and commit the catalogue, the previews and their `OFL.txt` files together. Do not edit
`catalogue.json` by hand: the next run overwrites it.

### Translation engines

| Engine | Runs | Needs | Notes |
|---|---|---|---|
| Google Translate (ML Kit) | On the device | Nothing; language packs download on first use | Free, no key |
| Qwen 2.5 1.5B | On the device, LiteRT-LM | About 1.6 GB model download | GPU when the phone supports it |
| Gemma 4 E2B | On the device, LiteRT-LM | About 2.6 GB model; offered only on phones with 8 GB of RAM | The better offline quality of the two |
| Gemini | Google's cloud | Your own API key | Reads the bubble crops itself, so no on-device OCR runs |
| Custom AI | A server you configure: OpenAI-compatible, or Claude's Messages API | HTTPS address, model name, key | Text only; no image ever leaves the phone |

The Custom AI sheet offers DeepSeek, Grok, GPT, OpenRouter and Gemini by name, each filling in its own
OpenAI-compatible address, Claude on its own Messages API, and **Custom** for an address you type. The Gemini row
there is Google's OpenAI-compatible layer: it takes extracted text like every other row, while the Gemini engine above
is the one that reads the page crops itself.

### Setting up an engine and a key

1. **Settings › Engine** picks the translator. The on-device rows (Google Translate (ML Kit), Qwen, Gemma) need no key
   and no account; the cloud rows (Gemini, Custom AI) do.
2. **Gemini.** Make a key in Google AI Studio, paste it into the key field on the Engine page, and the app uses its
   default model (`gemini-flash-latest`). The key is encrypted with an Android Keystore AES/GCM key and is never
   written to a log.
3. **Custom AI.** Pick a provider row (DeepSeek, Grok, GPT, OpenRouter, Gemini's OpenAI-compatible layer, or Claude on
   its own Messages API) and the row fills in its own address; or pick Custom and type an HTTPS address and a model
   name. Then paste the provider's key. A server you run yourself on your own network is the usual Custom case.
4. **Models on the phone.** Qwen and Gemma are downloaded from Settings › Models on first use, and the same page
   chooses the Qwen backend (GPU or CPU) and the CPU thread count. ML Kit language packs download on first use and
   need nothing from you.
5. **Check it.** Each Custom AI entry has a test call, so a key and a model are proven before a chapter uses them, and
   the Studio's batch sheet names the engine the run will use before it starts.

**Settings the on-device engines read.** Settings › Models holds the Qwen backend (GPU or CPU) and CPU threads, whose
"Not specified" leaves the count to the engine; the count is used only while a model runs on the CPU, which means Qwen
set to CPU or a GPU that could not load. Settings › Languages holds the page size limit (8, 12, 18 or 24 megapixels; a
bigger page is shrunk before it is read, and a lower limit can lose very small text on long strips) and patch quality
(100, 90, 75 or 60, where 100 is lossless), both of which take effect from the next chapter. Settings › Studio holds
the pause between pages and how many pages apart it comes, "Pause while the phone is hot or the battery is low" (the
run waits, says why, and carries on by itself), and "Studio runs only while charging", which holds a Studio chapter on
Qwen or Gemma until the charger is in and leaves the reader, Gemini and ML Kit alone.

**A page that used up its requests.** A Custom AI server is asked at most 28 times for one page across every shape the
run tries. A page that reaches that is failed as that page's own failure, the batch carries on to the next page, and the
page's row says so instead of saying the engine was unavailable.

**The file a long page is saved as.** The page size limit decides what the page is *read* at: a long strip over the
limit is analysed at half size, and the lettering and the cleaning follow that. It no longer decides what the batch
writes. A chapter the Studio saves or exports is written at the page's own size, composed in bands so the memory stays
one band of about a megapixel: the original's pixels at full resolution, the cleaned balloons drawn back over them
inside their own shapes, and the lettering redrawn at full size. A long page therefore comes out sharper than before
and as a larger file - a page halved once is four times the pixels of the old output. The reader is not affected: it
still reads a page at the limit and draws what it read.

### Token usage

Settings › **Token usage** shows what the cloud engines reported spending. It is read from a local table on the phone
and is never sent anywhere.

- The period's total comes first, then one line per model with its input, output and total.
- The periods are 10 minutes, 1 hour, 12 hours, 24 hours, 3 days, 1 week, 1 month, 3 months and All. "All" means the
  whole log, and the log keeps 90 days: older rows are dropped each time the app starts.
- One row is written per call, only where the provider reports usage. Nothing is estimated: a reply that carries no
  usage block writes no row. A local engine reports nothing and writes nothing, so it never appears.
- **Hide** takes a model out of the list without changing the total. Hidden models are listed under the rest, with
  **Show** beside them.

### Languages

- **Interface:** 16 languages: English, Arabic (right to left), Chinese (Simplified and Traditional), French, German,
  Hindi, Indonesian, Italian, Japanese, Korean, Portuguese, Russian, Spanish, Thai and Vietnamese.
- **Read from:** Japanese, Korean, Chinese (Simplified and Traditional), English, Spanish, French, German, Italian,
  Portuguese, Russian, Indonesian and Vietnamese.
- **Translate into:** all 16.

### Appearance

Eight looks: four themes (Default, Panel Pop, Soft Bloom, Paper & Ink), each in light and dark, picked on first launch
and changeable in Settings.

### Privacy

- No account, no Panelglass backend.
- API keys are encrypted with an Android Keystore AES/GCM key and never logged.
- On-device engines keep the page on the phone. Gemini receives crops of the text; Custom AI receives extracted text.
- The Mihon folder grant is read-only, and a batch writes only into the save folder you pick.
- Imported Studio files stay in the app's private storage.

## Requirements

- **To run it:** Android 12 or later (API 31). `targetSdk` and `compileSdk` are 35.
- **To build it:** JDK 21, the Android SDK with Platform 35, and the Gradle wrapper that ships here (8.14.3).
  `gradle/gradle-daemon-jvm.properties` pins the daemon to JDK 21, because AGP 8.x does not run on newer JDKs.
- **On the phone:** room for the app plus any model and language pack you download. The two on-device language models
  are downloaded on first use, never bundled.

## Build and run

```bash
git clone -b mihon-batch https://github.com/MarwanTaha-0/Panelglass.git
cd Panelglass

# Android Studio writes this for you; from a terminal, point it at your SDK:
echo "sdk.dir=$ANDROID_HOME" > local.properties

./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/panelglass-0.7.0-debug.apk
```

The APK is named `panelglass-<versionName>-<buildType>.apk`; a local build without `-PversionName` uses the default in
`app/build.gradle.kts` (`0.7.0`). A debug build installs beside the release app as **Panelglass Debug** (`applicationIdSuffix = ".debug"`) and
carries only the `arm64-v8a` native libraries, which keeps the CI build short. Release builds keep every ABI.

### Tests

```bash
# JVM unit tests. :core:model is a plain Kotlin module, so its tests run under `test`, not testDebugUnitTest.
./gradlew testDebugUnitTest :core:model:test

# Coverage (reported, never a gate). Run it in its own invocation, after the tests.
./gradlew jacocoUnitTestReport
```

The screenshot tests live in `:feature:studio` and `:feature:browser` and run with their module's unit tests. They are
Robolectric tests, and the build resolves Robolectric's three runtime jars through Gradle into
`build/robolectric-runtime` so the test JVM never downloads them.

### Release builds

```bash
./gradlew :app:assembleRelease -PversionName=1.2.3
```

A release build is signed only when the signing environment variables are set (`PANELGLASS_KEYSTORE_FILE`,
`PANELGLASS_KEYSTORE_PASSWORD`, `PANELGLASS_KEY_ALIAS`, `PANELGLASS_KEY_PASSWORD`). Without them the APK is built
unsigned. `versionCode` is derived from `versionName`, so every release installs over the one before it.

### Continuous integration

| Workflow | When | What it does |
|---|---|---|
| `.github/workflows/debug-apk.yml` | every push to `mihon-batch`, and by hand on any branch | debug APK, JVM tests in three groups, screenshot tests, the font previews checked with HarfBuzz, artifacts |
| `.github/workflows/ci.yml` | pull requests and pushes to `main` | unit tests, coverage report, debug build |
| `.github/workflows/release.yml` | a `v*.*.*` tag on `main` | signed APK published as a GitHub Release |

On `mihon-batch`, each push gets its own run: the concurrency group is keyed by commit, so a newer push neither
cancels nor displaces an older commit's verdict.

### Where the debug APK comes from

`.github/workflows/debug-apk.yml` builds it, and its run page is where you download it. The workflow runs on every push
to `mihon-batch` and can be started by hand from the Actions tab (`workflow_dispatch`), which is how a commit on
another branch is built: choose the branch or give the ref. Each run uploads three artifacts:

| Artifact | Holds | Kept |
|---|---|---|
| `panelglass-debug-apk` | `panelglass-0.7.0-debug.apk` and `SHA256SUMS.txt` | 30 days |
| `unit-test-results-<group>` | the JVM and Robolectric test reports, one per group | 14 days |
| `screenshots` | the pictures the screenshot tests captured | 14 days |

The debug APK installs beside a release build rather than over it: it is signed with the debug key, carries the
`.debug` application id suffix and its own data, keys and model downloads, and holds the `arm64-v8a` libraries only,
which is also the only ABI the release ships. The release artifacts are not built by this workflow.

## Project layout

```
app/                     Android application: activity, navigation, startup, theme choice, updates
core/model/              Plain Kotlin: languages, engines, chapters, settings, batch and save types
core/data/               Room, DataStore, repositories, secure key store, backup, updates, export folders
core/engine/             Translation engines: ML Kit, Gemini, Custom AI, on-device LiteRT-LM models
core/ocr/                Text detection (RT-DETR-v2, PP-OCRv6), manga-ocr, ML Kit OCR, LaMa inpainting
core/render/             Typesetting: balloon fitting, text fitting, erasing, fonts, page cleaning
core/pipeline/           The translation pipeline: capture, detect, read, translate, render, anchor
core/ui/                 Compose design system: themes, components, all UI strings in 16 languages
feature/browser/         Sites and the reader: WebView, page translation, ad blocking, private window
feature/library/         Library and history
feature/settings/        The settings hub and its pages
feature/studio/          Import, Mihon folder, batch runs, review editor, lettering, export, trash
docs/                    Architecture, translation flow, detection, memory, testing, quality notes
tools/                   Test report generator, font catalogue builder
```

The Mihon folder code is in `feature/studio/src/main/kotlin/.../studio/source/`: `MihonScan` reads the folder,
`BatchPreflight` asks the questions, `StudioBatchRunner` runs the chapters, `LocalSave` writes them back and
`ChapterSaver` decides what became of each one.

## Documentation

| Document | What it covers |
|---|---|
| [docs/README.md](docs/README.md) | Where to start for any question |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Modules, components, engines, storage, security |
| [docs/FLOW.md](docs/FLOW.md) | From screen capture to rendered translation |
| [docs/DETECTION_AND_OCR.md](docs/DETECTION_AND_OCR.md) | Text detection, recognition and regions |
| [docs/TRANSLATION_QUALITY.md](docs/TRANSLATION_QUALITY.md) | Engines, glossary, pronouns, notes, sound effects |
| [docs/MEMORY_USAGE.md](docs/MEMORY_USAGE.md) | RAM per engine on a phone |
| [docs/TESTING.md](docs/TESTING.md) | Test coverage and what to check on a device |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Development guidelines |
| [CHANGELOG.md](CHANGELOG.md) | User-visible changes, release by release |

## FAQ

<details>
<summary>Is Panelglass free?</summary>

Yes. It is open source under Apache-2.0 and there is no paid tier. A cloud provider you configure (Gemini, or your own
server) bills you for its own usage.
</details>

<details>
<summary>Does it work offline?</summary>

The ML Kit, Qwen and Gemma engines run on the phone, so translation works without a connection once their language
packs or models are downloaded. Gemini and Custom AI need the network.
</details>

<details>
<summary>Do I need an API key?</summary>

No. The three on-device engines need no key. Gemini and Custom AI use your own provider key, encrypted on the device.
</details>

<details>
<summary>What does the Mihon folder feature do to my Mihon files?</summary>

Nothing. The folder grant is read-only, so a scan and a batch only read from it. A batch writes into the save folder
you pick, and that is a separate grant, one that allows writing.
</details>

<details>
<summary>Where do translated chapters go?</summary>

Into the save folder you choose, as `<series>/<chapter>` holding a folder of images, or one CBZ, or one ZIP per
chapter. Each chapter keeps its `ComicInfo.xml`, copied from the source with `LanguageISO` set to the language the
pages are now in.
</details>

<details>
<summary>Will Mihon show the translated chapters?</summary>

If you point the save folder at Mihon's `local` folder. Mihon's local source reads `local/<series>/<chapter>/`, which is
the layout a batch writes.
</details>

<details>
<summary>What happens to a page longer than the size limit?</summary>

The page is read at half size, and the cleaning and the lettering follow that, so a very long strip is not read at a
resolution the phone cannot hold. The file the batch saves is not cut down with it: a Studio save or export writes the
page at its own size, composed a band at a time, so the art outside the balloons keeps the detail the source had and
the lettering is drawn at full size. The reader is unaffected and still draws what it read.
</details>

<details>
<summary>Which formats can it read?</summary>

The Studio imports images, PDF, CBZ, ZIP, CB7 and 7z. RAR is recognised and refused, and the Mihon scan lists it as not
supported rather than hiding it.
</details>

<details>
<summary>What happens if a batch stops halfway?</summary>

Nothing is lost and nothing is guessed at. The next time you open the app it says which chapter and page it reached and
asks whether to continue. A cancelled batch takes back only the chapters it wrote itself.
</details>

<details>
<summary>Does it work with the reader sites I already use?</summary>

Yes. There is no site list built in: you add the reader sites you use, and each one gets its own language and ad
blocking settings.
</details>

<details>
<summary>Which Android versions are supported?</summary>

Android 12 (API 31) and later.
</details>

## Contributing

Read [CONTRIBUTING.md](CONTRIBUTING.md) first. In this fork, changes for the Mihon folder workflow go on the
`mihon-batch` branch, and `main` follows upstream. Bug reports and feature requests about Panelglass itself belong to
the upstream project, [smnexstudio/Panelglass](https://github.com/smnexstudio/Panelglass/issues).

## Acknowledgements

Panelglass is built by [smnexstudio](https://github.com/smnexstudio), and this fork exists because of that work.

Third-party pieces the app relies on, with their licences recorded in [NOTICE](NOTICE) and
[LICENSES.md](LICENSES.md):

- Comic text and bubble detection by [ogkalu](https://huggingface.co/ogkalu) (RT-DETR-v2, Apache-2.0), and PP-OCRv6
  tiny by PaddlePaddle for the second pass.
- [manga-ocr](https://github.com/kha-white/manga-ocr) for Japanese lettering, through its ONNX export.
- Qwen 2.5 1.5B (Alibaba) and Gemma 4 E2B (Google) through LiteRT-LM, and ONNX Runtime for the detector.
- ML Kit text recognition and translation by Google.
- [LaMa](https://github.com/advimman/lama) inpainting for the Studio's cleanup.
- Block lists by [AdGuard](https://github.com/AdguardTeam/AdGuardSDNSFilter),
  [HaGeZi](https://github.com/hagezi/dns-blocklists) and [StevenBlack](https://github.com/StevenBlack/hosts).
- The lettering fonts: 34 families under the SIL Open Font License 1.1, every one with its copyright line in NOTICE
  and its licence text beside its previews. Tajawal (Boutros International) and Lalezar ship inside the app; the other
  32 are downloaded from Google's font repository when picked, and the interface face is Plus Jakarta Sans.

## Disclaimer

Panelglass is a reading aid. It ships with no content and no site list. Respect the terms of the sites you visit and the
rights of the creators and publishers, and support official releases where they exist.

## License

Copyright 2026 smnexstudio. Panelglass is licensed under the [Apache License 2.0](LICENSE).

The licence covers the source code and documentation in this repository. Third-party files keep their own licences:
the detector and OCR models, the two bundled font families and the preview subsets cut from all 34, the interface
typeface and the archive libraries. [LICENSES.md](LICENSES.md) lists them by licence and [NOTICE](NOTICE) carries each
font's copyright line and the path of its licence text. Downloaded models and downloaded fonts keep their own licences
on the phone.
