<img src="branding/icon.png" width="112" alt="Butler's icon: a butler's jacket with a turquoise silk bow tie">

# Butler

Butler (Notes until 2.15) is an offline-first note-taking app for Android: tell it anything, typed or
spoken, and its assistant files it in your notes. Native **Kotlin + Jetpack Compose** (Material 3).
Your notes are the Markdown files of your own private GitHub repo: the app keeps a git clone of it
on the phone (**JGit**) and syncs it, so the phone and your computer share one set of notes.

## Features

- Notes are the Markdown files of your private GitHub repo; notebooks are its top-level folders
- Sync with GitHub: commit, pull, and push, offline edits included, without ever losing an edit
  made on the phone or on your computer (see below)
- A Markdown editor that keeps each file exactly as written, and WYSIWYG editing (bold, italic,
  links, nested lists, Markdown paste) for notes it can't change by accident
- A read view made for the phone: a file's front matter is left out, lines wrapped on a computer are
  joined into their paragraph or list item, and to-do lines (`- [ ]`, `- [x]`) show a box that is
  ticked or not, so long notes read cleanly on a small screen
- Links that work on the phone: to another note, a heading, a folder, or a file such as a PDF, also
  where a note only names the file in code marks (see below)
- Open, save to Downloads, or share any file in the repo, such as a PDF or a picture
- Crash-safe local autosave with resumable editing after the app is closed or killed
- Search across titles and text, newest notes first, and for other files by the words of their name
  and folder
- Visual notebook markers: automatic initials, colored folders, emoji, preset covers, or cropped gallery photos
- Confirm before deleting a note; a copy waits in Trash on the phone until you restore it or delete it forever
- Light / dark theme with Android 12+ dynamic color and an in-app theme override
- In-app auto-update from GitHub Releases
- Voice notes: speech becomes text on the phone, offline, with an open speech model (see below)
- Today and reminders: the app opens on what is due from the repo's reminder list
  (`reminders/upcoming.md`), and reminds you at 8:00 and at 20:00 the evening before an event
  (see below)
- Files at hand: an event in the list can name the files it needs (`open: <path>`), such as a prep
  sheet for a meeting, and Today shows a button that opens each one
- Phone guides: self-contained HTML pages in a `guides/` folder, such as cooking guides with an
  ingredient checklist, pictures, and timers, open in a locked-down viewer that keeps the screen on
  while a timer runs and vibrates when one ends (see below)
- Tell me anything: a box on Today where you type, say, or photograph anything, and one AI assistant
  files it in your repo or on the people it is about, each change with Undo (see below)
- Keep in touch: a memory of the people you know, kept in your notes repo as one file per person,
  and reminders to contact each one again (every 3 months unless you choose otherwise), on Today and
  at 8:00, with ideas from the assistant on what to follow up about (see below and
  [PRIVACY.md](PRIVACY.md))

## Tech stack

| Area | Choice |
| --- | --- |
| Language | Kotlin 2.3 |
| UI | Jetpack Compose, Material 3 |
| Architecture | MVVM (`NotesViewModel`), manual DI in `NotesApplication` |
| Notes | A git clone of your repo, through JGit 5.13 (the last line that runs on Android 8); WorkManager for background syncs |
| Old notes | Room (`notes.db`), read once to move notes from the app's earlier local list into the repo |
| People | One JSON file per person in the notes repo, read into memory at start, written and committed with each change, merged record by record in a sync (no database since 2.8); androidx.security-crypto for the assistant box's unsent message |
| Navigation | navigation-compose |
| Speech to text | sherpa-onnx 2.0.3 (ONNX Runtime) with NVIDIA Parakeet TDT 0.6B v2 int8 and Silero VAD |
| Build | Gradle (wrapper), AGP 8.13, version catalog |
| SDK | minSdk 26, targetSdk 35, compileSdk 36 |

## Project layout

```
app/src/main/java/com/azizjon/notes/
  MainActivity.kt            # Compose entry point
  NotesApplication.kt        # owns the repository, voice, and assistant services
  assistant/                 # "Tell me anything": the one assistant, its gateway client, file tools, undo, and box
  life/                      # The notes repo: clone, files, sync, three-way merge, token store
  reminders/                 # The reminder list: its rules, changes from Today, alarms, notifications
  data/                      # The old Room list (read once), editor session, private marker images
  people/                    # People (Network App until 2.5): records, the assistant's people tools, keep in touch, files in the repo, the move
  ui/                        # Screens, marker picker/cropper, navigation, and theme
  voice/                     # Voice notes: recording, the speech model, speech to text
app/src/sharedTest/          # The clash harness, run on the PC and on a device
tools/speech-bench/          # Scores speech models on your own recordings (PC)
tools/sync-test-server/      # A local stand-in for GitHub, for trying sync on an emulator (PC)
tools/fake-gateway/          # A local stand-in for the AI gateway, for trying the assistant box on an emulator (PC)
tools/fake-life/             # A made-up notes repo with made-up people, links, and files, for trying the app on an emulator (PC)
scripts/                     # People on the PC: lookups, drafts for the phone, the live test
branding/                    # The app icon and the script that renders it (see App icon)
```

## Build & run

Prerequisites: JDK 17 and the Android SDK (build-tools 35, platform 35). `local.properties`
must point `sdk.dir` at your SDK (it is gitignored).

```powershell
# Debug APK -> app/build/outputs/apk/debug/app-debug.apk
# Convenience copy for sharing -> Butler-debug.apk in the project root
.\gradlew.bat assembleDebug

# Install onto a connected device / emulator (USB debugging enabled)
.\gradlew.bat installDebug
```

To put it on your phone: enable **Developer options → USB debugging**, connect via USB,
then `installDebug` — or copy `app-debug.apk` to the phone and open it (allow installs
from this source).

Debug builds install as a separate app, **Butler debug** (`com.azizjon.notes.debug`), beside the
released one, so a phone keeps its real notes while a build is tested. They skip the update check.

The speech engine, sherpa-onnx, ships as an AAR on its GitHub release rather than on Maven Central:
the first build downloads it into `app/libs/` (gitignored) and checks it against the release's
SHA-256. Release builds include only arm64 native code; debug builds add x86_64 for emulators.

## App icon

The icon wears a butler's jacket: a white wing collar and a bow tie of atlas, the ikat silk of
Uzbekistan. It is a small 3D scene in `branding/render-icon.py`, rendered with Blender's Python
package; `branding/icon-monochrome.svg` is the one-color version for Android's themed icons. After
changing either, render the adaptive icon's layers into `app/src/main/res/mipmap-*`, and
`branding/icon.png`, with:

```powershell
uv run branding/render-icon.py
```

The first run downloads Blender's package (340 MB); after that it takes about a minute on an NVIDIA
card, longer on the CPU. The application id stays `com.azizjon.notes`, so the new name in 2.16
changed only what people see: the update installs over the old app and keeps its notes and settings.

## Voice notes

Tap the mic in a note, or the small mic button above **+** for a new note, and talk for as long as
you like. The text is added where the cursor is, or as a new paragraph at the end.

- **On the phone, offline.** The first time, the app downloads the speech model once (661 MB, over
  Wi-Fi, with Android's download manager), pinned to one revision and checked file by file against
  its SHA-256. Audio never leaves the phone.
- **Heard while you talk.** The voice detector (Silero VAD) finds pauses, and every finished piece
  of about 8-20 s is turned into text in the background, so the wait after **Stop** stays short
  however long the note is. Parakeet loses words on long clips, so pieces are cut inside pauses.
- **Nothing lost.** The recording is written to a WAV file as it goes and kept until its text is
  in a note; a recording left by a crash is offered again on the next dictation. A foreground
  service keeps recording with the screen off, with **Stop** in its notification.
- **Names.** Settings → Voice notes takes names to spell right (one per line); they are boosted
  in decoding (sherpa-onnx hotwords with modified beam search).

Measured on 181 recordings of the owner's voice (`tools/speech-bench`): 4.9% word errors with the
names list (5.4% without), about the same as Whisper large-v3-turbo on a desktop GPU (4.8%), and
the same text on the phone as on a PC. Newer Parakeet versions (v3, Ultra, Redux) scored worse in
English on these recordings.

### Choosing or checking a model: `tools/speech-bench`

`speech_bench.py` (a uv script) transcribes a set of your recordings with a sherpa-onnx model on
the PC, the way the phone runs it, and scores the word errors; `export` writes the recordings in
the app's format for `TranscriberDeviceTest`, which runs the same check on a phone. Its docstring
has the commands. Keep recordings, model files, and results out of git (`out/` and `models/` are
ignored).

### Credits

- [NVIDIA Parakeet TDT 0.6B v2](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v2), CC-BY-4.0,
  exported for sherpa-onnx by its project.
- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx), Apache-2.0.
- [Silero VAD](https://github.com/snakers4/silero-vad), MIT (`app/src/main/assets/silero_vad.onnx`).

## Your notes repo and sync

On first run, the app asks for a GitHub **fine-grained token** that you make yourself: repository
access "Only select repositories" (your notes repo), permission **Contents: Read and write**. The
app asks GitHub which repo the token opens, clones its `main` branch into private app storage, and
from then on syncs: when the app comes to the front, a few seconds after a note is closed, when the
app goes to the background (waiting for a connection if there is none), every 30 minutes, and with
the sync button. The token is encrypted with an AES-256-GCM key held in the Android Keystore,
excluded from backups, and given to git only as a password, never in the repo's URL.

A sync commits the phone's edits, fetches, and, when both sides changed, merges every file in
memory and puts one new commit on top of GitHub's, so the history stays a straight line that
`git pull --ff-only` on a computer can always follow. Where the phone and the computer changed the
same lines, both versions stay in the note between `<<<<<<< phone` and `>>>>>>> PC`; the note is
flagged, and one tap keeps the phone's, the computer's, or both. A note deleted on one side and
edited on the other is kept, edited. The app never force-pushes. If Android stops the app in the
middle of a sync, a small journal lets the next sync finish it.

This is checked by a **clash harness** (`app/src/sharedTest/.../ClashHarness.kt`) that makes random,
clashing edits on a phone and a computer, kills syncs at every step, and checks that no line is
lost, that both sides end with the same files, and that GitHub's history only moves forward. It
runs as a unit test (40 runs of 150 rounds each, several runs side by side) and on a device:

```powershell
# All unit tests, the harness included (about 5 minutes on a PC with 8 cores)
.\gradlew.bat testDebugUnitTest
# A longer check, and run 26 alone
.\gradlew.bat testDebugUnitTest --tests *ClashHarnessTest "-Pclash.seeds=500" "-Pclash.rounds=300"
.\gradlew.bat testDebugUnitTest --tests *ClashHarnessTest "-Pclash.from=26" "-Pclash.seeds=26"
# On a device
adb shell am instrument -w -e class com.azizjon.notes.life.ClashHarnessDeviceTest -e seeds 8 com.azizjon.notes.debug.test/androidx.test.runner.AndroidJUnitRunner
```

On a PC the tests work in `butler-tests`, in the system's temporary folder, and delete their folders
when they end. What a failed or stopped run leaves there is deleted by the first test run a week later.

To try sync on an emulator without GitHub, serve a bare copy of a repo with
`tools/sync-test-server/serve.py` (git's http-backend behind a made-up token) and connect the debug
app to `http://10.0.2.2:8765/<name>.git`; only debug builds may use plain HTTP, and only to 10.0.2.2.

## Links and files

Links in the read view open where they lead. Files written on a computer link to each other the way
GitHub and the editors there read them, by a path from the note's own folder (`../places/cafes.md`)
or from the repo's top (`/places/cafes.md`):

- A link to a note opens it, at a heading if the link names one (`plan.md#next-steps`), and Back
  returns to the same place in the note you came from.
- A link to a folder lists what is in it, and a link to a [phone guide](#phone-guides) opens the guide.
- A link to any other file, such as a PDF or a picture, offers to **open** it in another app, **save**
  it to the phone's Downloads, or **share** it.
- A web address opens in the browser. A link that leads nowhere says so.

A file or folder that a note only names in code marks (`` `forms/test.pdf` ``) is a link too when the
repo has it, and so are a bare address (`<https://example.com>`) and a picture, which the rich text
view would leave out. This is only what the read view shows (`life/RepoLinks.kt`); the note's file
never changes.

Search finds those other files as well, by the words of their name and folder: "language certificate"
finds `career/certificates/language-test.pdf`. They come above the notes. People's records in
`people/` are left out.

Another app gets a copy of the file, never the repo itself. A copy to open or share stays in the app's
cache for a day; a saved one is an ordinary file in Downloads, where other apps may read it. (Android
8 and 9 let an app into Downloads only with a permission, so there Save asks where to put the file.)

To see where every link in a repo's notes leads, and which lead nowhere, give the test that checks
them the repo's folder; it only reads:

```powershell
.\gradlew.bat testDebugUnitTest --tests *ReadViewLinksTest "-Plinks.census=<folder>"
```

`*ReadViewTextTest` with the same folder compares every note, word for word, with what the read view
shows of it. Run it, and `*RichEditorTest`, which types into the rich editor, after each update of the
rich text library (`richeditorCompose` in `gradle/libs.versions.toml`): an earlier version wrote the
number of the next item over the words of a long numbered list, and lost letters while typing.
`RichEditorCutTest` cuts, copies, and pastes in that editor on a device or an emulator, as the library
still puts the wrong words on the clipboard by itself when some are cut (`ui/RichEditorCut.kt`):

```powershell
.\gradlew.bat assembleDebug assembleDebugAndroidTest
adb -s emulator-5554 install -r app\build\outputs\apk\debug\app-debug.apk
adb -s emulator-5554 install -r app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk
adb -s emulator-5554 shell am instrument -w -e class com.azizjon.notes.ui.RichEditorCutTest com.azizjon.notes.debug.test/androidx.test.runner.AndroidJUnitRunner
```

(Gradle's `connectedAndroidTest` runs on every connected device and removes the app from each one
afterwards, with its data: don't use it while a phone is connected.)

## Today and reminders

If the repo has a reminder list, `reminders/upcoming.md` (dated events with their tasks, follow-ups,
and questions, written as `- [ ] YYYY-MM-DD text`), the app opens on **Today**: the day's events
and tasks, tasks up to a week late, open questions, and the next 7 days' events. Tap an event to see
everything still open for it. Tick a task to mark it done (with Undo), or use its menu to skip it or
move it to another day; tap a question to answer it, typed or spoken. Each change edits that one
line and is a commit of its own, synced like any edit; while the list holds both versions of a
clash, Today changes nothing until you settle it.

So the few things that matter stand out, a task can be marked right after its date:
`- [ ] 2026-12-01 (do first) Pre-register before Friday` or `(can wait)`. Today shows the tasks to do
first in a red box at the top, with the tasks of an event that is today or tomorrow among them
unless they are marked to wait, and folds the ones that can wait into one line at the bottom,
"Can wait (3)", which opens with a tap. A task's menu sets or takes away either mark. The
reminders below list the tasks to do first at the top and only count the ones that can wait.

An event can name files to have at hand, each on a line of its own, as a path from the repo's top:

```
### 2026-12-09 17:00 · Book club meeting
where: the corner café
open: meetups/plans/2026-12-09-book-club-cheat-sheet.md
```

Today shows a button for each under the event, and in its sheet, named by the file's title: a
Markdown file opens in the read view, and an HTML page in the guide viewer ([Phone
guides](#phone-guides)). A file the phone's copy of the repo lacks shows "(not found)". To the
list's rules an `open:` line is one more of the event's `key: value` lines, so the daily upkeep
keeps it in place and moves it to `reminders/past.md` with its event (`ReminderPlanTest`).

At 8:00 a notification lists what is due, with the people to [keep in touch](#keep-in-touch) with
after it, and at 20:00 the evening before an event another lists what to prepare; tapping either opens Today. Both arrive quietly: they wait in the
notification list, with no sound, vibration, or pop-up. They come from exact alarms, set again after a restart
or a change of the clock, and a reminder missed while the phone was off comes when it starts, until
noon (morning) or 23:00 (evening). Once a day, after taking in GitHub's changes, the app also keeps
the list up: it adds the steps of an event's checklist (`reminders/checklists/<name>.md`), adds the
coming events of a checklist that repeats (`repeat: weekly Thu 10:30`, `monthly 1st,3rd Sat`, or
`yearly 06-18`), and moves events two weeks old to `reminders/past.md`. An answer to a question goes
to `reminders/inbox.md`.

These rules are a port of a small Python tool that the same list was written for, kept in step with
it: `ReminderPlanTest` holds its tests, and `ReminderParityTest` compares the two on a real list, day
after day, when given that tool's output (`-Preminders.parity=<folder>`).

## Phone guides

A notebook can hold phone pages: self-contained HTML files in a folder named `guides`, such as
`cooking/guides/bulgogi.html`, a cooking guide with an ingredient checklist, a picture for each step,
and timer buttons. The list shows them beside the notes (📱, "Guide"), named by their first heading
and found by search, and they open in the guide viewer, never in the editor. Other HTML files in the
repo, which need pictures or styles beside them, stay out of the list; they are [files](#links-and-files)
like any other.

The viewer shows the page as it is, in a WebView that reaches nothing but the page: no network (any
other address gets an empty "403"), no files, no links to follow, no camera, microphone, or
location, and no storage. It follows the app's light or dark theme (the page's
`prefers-color-scheme`). A WebView has no Screen Wake Lock, and its vibrations depend on its
version, so a small script, added before the page's own (`ui/GuidePage.kt`), hands the page's
`navigator.wakeLock` and `navigator.vibrate` to the app: while a timer runs the app keeps the screen
on, and when one ends it vibrates as an alarm does; the page beeps by itself. Turning the phone, or a
switch between light and dark, keeps the page, running timers and ticked boxes included, and leaving
the guide while a timer runs asks first, since its timers stop with it.

## Tell me anything

At the bottom of Today is a box: type or say anything ("remind me to call the bank on Monday", "idea:
an app that knows which bus to take when it rains", "I met Jane at the meetup, she is hiring Android
developers"), and one AI assistant puts it where it belongs: a dated to-do into the reminder list,
an idea with your ideas, a fact into its topic's file, what you learn about a person on that person
in [People](#people), and whatever it cannot place into the `inbox/` folder. One message can do
several of these at once. Ask it a question and it answers from your files and your people ("what
do the people coming on Saturday need?"). Speaking fills the box, so you can fix a misheard word
before you send. Up to three photos can go with a message, such as a business card or a screenshot
of someone's profile.

The assistant is Claude, reached through your own [AI gateway](#the-ai-gateway): Claude plans there,
and every tool runs here on the phone. Six work on your clone: list a folder, read a file, search,
and change a Markdown file (replace text, add text, or create a file). Each such change is a commit
of its own, listed under the reply with **Undo**, which takes it back while keeping later edits to
other lines. It never deletes or moves a file, never touches a file holding both versions of a
clash, never reads or changes People's `people/` folder, and an edit that would leave lines the
reminder list cannot read is turned down so it can try again. Seventeen work on People's records
(find people, read one, add a note with the records it supports, and so on); what one reply saves
there is listed under it with one **Undo** for all of it, since a fact about a person often touches
several records, and deleting or merging people waits on a card for your tap. Under each reply,
**Report a problem** keeps a copy of the exchange with your people, for fixing the rules later.
**Copy** puts the whole reply on the clipboard, and holding a word in a reply picks any part of it
to copy. Ask for a message or a post to send, and the reply is that text alone, so Copy takes just it.
Follow-up ideas for a person ([Keep in touch](#keep-in-touch)) end with a message to send, and their
button, **Copy message**, takes just that message.

Before the first message the box asks once to let the assistant read your notes and people (Settings
→ Assistant can take that back). Drafts that Claude sessions on your PC queue for it wait above the
box, to be sent, edited, or discarded, and text or photos shared from another app land in the box
unsent.

Where things go is up to your repo, not the app: the assistant reads `ASSISTANT.md` at the repo's
top with every message, and the reminder list's rules from `reminders/README.md`. The app's own
instructions are general, with People's rules for its records (`assistant/AssistantPrompt.kt`).

### The AI gateway

Settings → Assistant takes the key to a self-hosted gateway that runs Claude agent turns (`POST
/v1/agent/turns`): an app sends its own tools, the gateway's Claude calls them one at a time, and
the app runs each one and posts the result back. The key is entered by you, never built into the
app, since releases are public, and kept sealed with the Android Keystore like the GitHub token.
`AssistantLiveTest` tries the assistant against a real gateway on a throwaway copy of a repo and
made-up people in memory (`-Passistant.live=<repo>`, with `GATEWAY_TOKEN` in its environment),
printing each reply, its time, its changes as diffs, and what it saved on people.

To try the box on an emulator without the gateway, run `tools/fake-gateway/serve.py` on the PC: it
answers every message with one fixed reply and no tool calls, behind a made-up key. Build the debug
app with `-Pgateway.url=http://10.0.2.2:8772` and type that key in Settings → Assistant. A debug
build made without the flag uses the real gateway, and release builds always do.

## People

People is a private memory of the people you know (Network App until 2.5). For each person it keeps
their names, work and study, dated notes of what you talked about, what they need, and what they can
offer. You tell the assistant on Today about people, and its replies link to the people they
changed. Since 2.14 the People tab keeps you in touch with them (below), in place of Network App's
check-in, needs board, and edit screens; its settings are a card in the app's Settings. What People
keeps and what leaves the phone is in [PRIVACY.md](PRIVACY.md).

### Keep in touch

- **Everyone, every 3 months.** Each person comes up again 90 days after the latest note about them
  (their last talk), unless you chose another rhythm for them (1, 2, 3, or 6 months, a year, or
  never). Telling the assistant about a talk saves a note, so the count starts again on its own.
  Your own profile and archived people never come up. A note from an old web lookup is not a talk.
- **On Today.** A "Keep in touch" section shows the three people who are longest overdue, each with
  what you last talked about. **Ideas** asks the assistant (below), **Done** saves a note that you
  reached out today, and **Later** puts them off for a week; each with Undo. Tapping a card opens the
  person. The 8:00 reminder names them too, after the reminder list's part.
- **The People tab.** Everyone by when they are due: due now (longest overdue first), coming up,
  and, folded at the bottom, the people you are never reminded about; a search finds anyone by name,
  other name, work, place, or how you know them. A person's page shows your last talk, the next
  reminder, the rhythm to pick, Ideas, Done, and Later, then their needs, what they can help with,
  their work and study, background, and every note. Anything else changes through the assistant.
- **Ideas.** The button sends "Ideas to follow up with <name> (person <id>)" from the box on Today.
  The assistant reads that person's records, your coming events in the reminder list, and who you
  know who could help with their needs, changes nothing, and answers with two or three ideas and a
  short message to send. **Copy message** under the reply copies just that message. You send it
  yourself; the assistant never contacts anyone.
- **In the files.** A person's file holds `"keepInTouchDays"` (a number of days, `0` for never) only
  when you chose a rhythm other than every 3 months, and `"snoozedUntil": "YYYY-MM-DD"` while they
  are put off; agents on your PC may set both, as the folder's README says. You can also tell the
  assistant ("keep in touch with Dana every month", "stop reminding me about Sam", "not now").

- **Kept in your notes repo, and nowhere else.** Since 2.8 the repo's `people/` folder is the only
  place People keeps its records, with no database: one JSON file per person
  (`dana-whitfield-12.json`), contact details included, and `reports.json`. The app reads them when
  it starts and holds them in memory while it runs. Each change is written to the person's file and
  committed at once, and the next sync pushes it; a change that cannot be written is taken back,
  with the reason. A new phone gets everyone with the notes repo itself. The phone that had 2.7 read
  its old database once, on 2.8's first start, and then deleted it.
- **Changed on your PC too.** A sync runs while no People change does, and git merges the phone's
  and the PC's changes to one person record by record; where both changed the same record, the
  PC's version wins. Right after each sync People reads what changed: an agent on your PC may edit
  a person's file, add someone as `jordan-kim-new.json` without ids (the phone gives them an id and
  a file named after it), or delete a person's file. Git keeps every version, so a wrong edit can
  be taken back.
- **Guards.** People writes nothing more once GitHub says the repo is public; it asks at most once
  an hour, in the background, so changes work offline. More than five files removed elsewhere at
  once are not taken as removals: the people stay and their files go back. A file the phone cannot
  read is named under People in Settings, and the phone's version goes back. A debug build writes
  the folder only when you switch that on under People in its Settings; while off, it reads the
  files and keeps its own changes in memory, so a test build never replaces your people's files.
- **What stays on the phone.** Android's own backup leaves all of People out. Until 2.14 the
  check-in kept the names of contacts and chat senders it had seen in a file of its own on the
  phone; 2.14 deletes that file, the check-in's settings, and its evening reminder at start.
- **The assistant.** People's own assistant became the one on Today in 2.6 ([Tell me
  anything](#tell-me-anything)): tell it about someone, ask who could help with something, or ask
  for follow-up ideas. It reads only the records a request needs and never searches the web.
- **On your PC.** `scripts/network-lookup.ps1` prints one person, or the people whose records hold
  some words, from the `people/` folder of your repo's clone on the PC, so a session never needs to
  read the whole folder. A session that changes someone edits their file and pushes it, as the
  folder's own README says. For a change you would rather see first, `scripts/queue-draft.ps1` puts
  a draft in `people/drafts/` on GitHub; after the next sync it waits above the box on Today until
  you tap Send, Edit, or Discard, and the phone then deletes the file. With `-WhatIf` it says where
  a draft would go and sends nothing.

### Moving from Network App

Once, in this order (Network App calls Butler by its earlier name, Notes):

1. Update Butler to 2.5 or later, and Network App to 0.21 or later.
2. In Network App, send or discard any drafts from your PC still waiting on its Assistant tab, then
   tap **Move to Notes**. It gives everything to Butler on the phone, app to app: every person and
   record, and the reports (each app first checks the other's signing key; Butler leaves aside the
   check-in's answers it also sends, since 2.14 has no check-in). Butler takes them only while its
   People is empty, and saves the `people/` folder at once. Network App then saves nothing more.

## Deletion and recovery

Notes cannot be deleted by swiping the list. Use the delete button inside a note and confirm; the
file is removed from the repo at the next sync, and a copy waits in **Notebooks -> Trash** on the
phone until you restore it or choose **Delete forever**. The deleted note also stays in the repo's
history on GitHub.

## Autosave and editor recovery

Editing is local-first: each change is written to the note's file after 350 ms of idle time and at
least every two seconds during uninterrupted typing, and moving the app to the background also
writes at once. Each write replaces the file whole (a temporary file is renamed over it), so a crash
leaves the old text or the new, never half. A new note gets its file on its first save, and is named
after its title when you close it.

If Android closes the app while an editor is active, the app reopens that note in edit mode on the
next cold launch. **Back** and **Done** both wait for the latest local write and end that resumable
session. A failed write keeps the editor open with Retry and an explicit discard-and-leave option.
A new note left empty is removed.

## Notebook appearance

Every notebook starts with a stable colored initial. Open **Notebooks**, use a notebook's overflow
menu, and choose **Appearance** to switch to a colored folder, initial, emoji, one of twelve bundled
photo covers, or a photo from the Android system picker. Gallery photos can be positioned with
pinch-to-zoom and drag before saving. The app keeps an optimized full-frame editing source (up to
2048 px) and a 256 px square crop in private app storage; it never needs broad photo-library
permission.

## Releasing a new version

Updates reach the phone through the in-app updater, which reads `version.json` from the
public [releases repo](https://github.com/AzizjonKasimov/note-taking-app-releases). To cut
a release:

```powershell
.\release.ps1 -VersionName 1.2 -VersionCode 3 -Notes "What changed"
```

This bumps the version, builds a signed APK, publishes a GitHub release, and updates
`version.json` with the APK's size and SHA-256. The app offers the update on next launch, and
installs it only when the download comes from that releases repo and matches both.

## Signing

Release builds are signed with `release.keystore` using credentials in `keystore.properties`
(both gitignored). **Back these up** — the same key must sign every update, or installs fail
with a signature mismatch.

## Status

- Working: notes in your GitHub repo with sync and clash handling, Markdown and rich editing, nested lists, automatic Markdown paste, crash-safe autosave/editor resume, links between notes and files, opening, saving, and sharing files, search, visual notebook markers, recoverable Trash, themes, in-app auto-update, voice notes, Today and reminders from the repo's list with files at hand for events, phone guides with timers, the "tell me anything" assistant, and People with keep-in-touch reminders
- Backlog: tags, pinning, sharing a note's text
