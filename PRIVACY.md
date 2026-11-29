# Notes: People and privacy

The People tab (Network App until Notes 2.5) keeps private information about people: who they are,
dated notes of conversations, what they need, and what they can offer. This page says what it keeps,
where, and what leaves the phone, including through the assistant, which reads your notes and your
people alike. The rest of Notes, the notes repo, is described in the [README](README.md).

## Where People's data lives

- In your notes repo, which must be private on GitHub, and nowhere else. Since Notes 2.8 its
  `people/` folder is the only place People keeps its records: one JSON file per person, contact
  values (phone numbers, emails) included, and `reports.json` (below). Anyone who can open your
  notes repo can read these files, and git keeps their earlier versions in the repo's history.
- On the phone, the files are in the clone of your notes repo that Notes keeps in the app's private
  storage. People reads them when the app starts and holds them in memory while it runs; each change
  is written to the person's file and committed at once, and the next sync pushes it with your
  notes. Right after each sync, People reads what changed in the files elsewhere, such as an edit by
  an agent on your PC (below). Until 2.7 People kept a database on the phone as well; 2.8 reads it
  once, on its first start, and deletes it.
- People asks GitHub whether the repo is private, at most once an hour and in the background, and
  writes nothing more once GitHub says it is public. A change made offline is still written to the
  phone's clone, and the next sync sends it.
- Android's own cloud backup and device-to-device transfer leave out every People file on the
  phone (its settings and the check-in's file). The notes repo's clone was never in that backup.
  The rest of Notes uses that backup for its settings.
- There is no account, analytics, telemetry, advertising, contact scraping, or automatic import of
  your address book.
- Manual editing, browsing, local search, and the check-in work without the AI gateway.

## Moving from Network App

Once, when you move: Network App 0.21 hands everything to Notes on the phone, app to app: every
person and record, the reports, and the check-in's answers. Nothing leaves the phone in that
hand-over. Network App sends it only to Notes signed with Notes' own key, and Notes takes it only
from Network App signed with Network App's key, and only while its People is empty. Notes then
writes the `people/` folder.

## The assistant

From Notes 2.6 there is one assistant, the "tell me anything" box on Today, for your notes and your
people alike: you tell it about people there, and ask it about them. The first message asks once for
permission to read your notes and people; you can take it back in Settings → Assistant, and without
it everything else still works.

Each message starts an agent turn on your self-hosted AI gateway, with the app's one AI key
(Settings → Assistant). The turn carries your message, any photos with it, a few earlier messages
and what they changed, the date and time zone, the assistant's instructions (with your notes repo's
`ASSISTANT.md` and the reminder list's rules), and the list of its tools, but no saved records. The
assistant then asks for tool calls; the phone runs each one, against your notes repo's clone or
against People's records, and sends back only that call's result. One turn may read both. A result can
hold a note's text, or people's names, positions and education, notes and their dates, needs,
capabilities, background facts, record ids, and statuses. It never holds a saved contact value; a
profile says only whether one is saved. A contact value you type into a message is sent with it.
The assistant's file tools never read or change the `people/` folder: People's records reach it only
through its people tools.

Tool results reach the gateway's operator and Anthropic, like the message. The gateway keeps no
tool results after the turn and logs only tool names.

**The assistant never searches the web or opens web pages.** Its turns never ask the gateway for
web tools. (Notes saved by Network App's earlier web lookups keep their label.)

What the assistant saves on people is written at once and listed under its reply with one **Undo**
for all of it. Deleting a person, a note, or a record, and merging two people, never happen on the
assistant's word: they wait on a card for your tap, and cannot be undone afterwards.

Earlier messages are sent again with a new one (at most four), from memory only; they are never
stored. While a reply is being worked out, a notification keeps the app running, so leaving the app
does not stop it.

## Photos

You can attach up to three photos to a message (the photo picker, the camera app, or a share from
another app); none needs a storage or camera permission. A photo goes only with its message, after
the phone makes a new, smaller JPEG of it, which drops its metadata, such as location. It is held in
memory only: never stored, saved to the repo, or sent again. The assistant's instructions forbid
recognizing anyone by face.

## Check-in

The **Check-in** asks about people your phone or chat apps show but your list does not have, and
about saved details that may be out of date. Each source is off until you turn it on:

- **Phone contacts**, with Android's contacts permission: only each contact's name and Android's
  lookup key are read.
- **Chat apps**, with Android's notification access: from Telegram, WhatsApp, KakaoTalk, and
  LinkedIn only, the sender's name, the app, and the time of one-to-one chats. Message text is never
  stored.
- **An evening reminder**, with Android's notification permission.

What the check-in collects stays on the phone, in a file of its own in the app's private storage: it is not in the `people/` files,
the assistant cannot read it, and nothing of it goes to the gateway. A name leaves the phone only in
a message you send.

## Drafts from your PC

`scripts/queue-draft.ps1` on your PC puts a draft, as a plain text file, in your notes repo's
`people/drafts/` through GitHub. After the phone's next sync it waits above the box on Today, and
the phone deletes the file once you send, edit, or discard it. A draft reaches the gateway only when
you tap **Send**.

## Reported answers

**Report a problem** under a reply stores, on the phone, your message, the reply, what it changed,
and its people tool calls (contact values removed). Reports are saved in `people/reports.json` in
your notes repo and never go to the gateway. Delete one in People's settings once its fault is
fixed.

## Lookups and edits on your PC

`scripts/network-lookup.ps1` reads the `people/` files of your notes repo's clone on a PC and prints
only what was asked for: one person's profile with their latest notes, or the people whose records
hold some words (never a contact value). Whatever it prints goes to whoever runs it, including an AI
coding agent and that agent's provider.

An agent on your PC may also change a person's file and push it; the phone takes the change in after
its next sync. To edit a file, an agent reads all of it, contact values included, so they reach that
agent's provider too. The folder's README asks agents to look people up with the script, to open
only the files they change, and never to copy a contact value anywhere else.

## Keys

The AI key and the GitHub token for your notes repo are entered by you, never built into the app
(releases are public), and kept sealed with the Android Keystore. A key stored on a phone can still
be taken from a rooted or compromised phone; revoke it if the phone is lost. People has no key or
passphrase of its own.

## Deleting

Deleting a person deletes their notes and records, and the next save removes their file from your
notes repo; earlier versions stay in the repo's git history. A save that would remove the files of
more than five people at once waits for you to confirm it in People's settings. A person's file
deleted elsewhere, as by an agent on your PC, removes them from the phone after its next sync; more
than five removed at once are kept, and their files put back. Taking back the
assistant's permission stops new requests but does not delete what the gateway's operator or
Anthropic already received.
