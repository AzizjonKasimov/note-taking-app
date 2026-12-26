# Butler: People and privacy

Butler was called Notes until 2.15.

People (Network App until 2.5) keeps private information about people: who they are, dated
notes of conversations, what they need, and what they can offer. Since 2.14 its tab reminds you to
keep in touch with them. This page says what it keeps,
where, and what leaves the phone, including through the assistant, which reads your notes and your
people alike. The rest of Butler, the notes repo, is described in the [README](README.md).

## Where People's data lives

- In your notes repo, which must be private on GitHub, and nowhere else. Since 2.8 its
  `people/` folder is the only place People keeps its records: one JSON file per person, contact
  values (phone numbers, emails) included, and `reports.json` (below). Anyone who can open your
  notes repo can read these files, and git keeps their earlier versions in the repo's history.
- On the phone, the files are in the clone of your notes repo that Butler keeps in the app's private
  storage. People reads them when the app starts and holds them in memory while it runs; each change
  is written to the person's file and committed at once, and the next sync pushes it with your
  notes. Right after each sync, People reads what changed in the files elsewhere, such as an edit by
  an agent on your PC (below). Until 2.7 People kept a database on the phone as well; 2.8 reads it
  once, on its first start, and deletes it.
- People asks GitHub whether the repo is private, at most once an hour and in the background, and
  writes nothing more once GitHub says it is public. A change made offline is still written to the
  phone's clone, and the next sync sends it.
- Android's own cloud backup and device-to-device transfer leave out every People file on the
  phone (its settings and the box's unsent message). The notes repo's clone was never in that
  backup. The rest of Butler uses that backup for its settings.
- There is no account, analytics, telemetry, advertising, contact scraping, or automatic import of
  your address book.
- Browsing, search, and the keep-in-touch reminders (Done, Later, how often) work without the AI
  gateway.

## Moving from Network App

Once, when you move: Network App 0.21 hands everything to Butler on the phone, app to app: every
person and record, and the reports (it also sends the check-in's answers, which Butler leaves aside
since 2.14). Nothing leaves the phone in that hand-over. Network App sends it only to Butler signed
with Butler's own key, and Butler takes it only from Network App signed with Network App's key, and
only while its People is empty. Butler then writes the `people/` folder.

## The assistant

From 2.6 there is one assistant, the "tell me anything" box on Today, for your notes and your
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

## Keeping in touch

Since 2.14 the app reminds you to contact each person again: on Today, on the People tab, and in the
8:00 notification, which shows on the lock screen only as Android's settings for private
notifications allow. It works out who is due on the phone, from the dates of the notes about each
person, and keeps your choices (how often, and "Later") in that person's file in the notes repo.
Done saves a short dated note there. None of this goes to the gateway.

**Ideas** sends one message to the assistant on Today, "Ideas to follow up with <name> (person
<id>)", as if you had typed it. That turn reads what any question about the person reads (their
records, your reminder list, and the records of people who might help them), within the limits
above, and changes nothing. The message it suggests is yours to send or not, from your own app; the
assistant never contacts anyone.

Until 2.14 People had a **Check-in**, which read the names of your phone's contacts and the senders
of one-to-one chats (with Android's contacts permission and notification access, each source off
until you turned it on), kept them in a file on the phone, and could remind you in the evening. It is
gone: 2.14 no longer asks for those permissions, and at start it deletes that file, the check-in's
settings, and its evening reminder. Butler no longer has the part that read chat notifications, so
notification access you gave it earlier reads nothing.

## Drafts from your PC

`scripts/queue-draft.ps1` on your PC puts a draft, as a plain text file, in your notes repo's
`people/drafts/` through GitHub. After the phone's next sync it waits above the box on Today, and
the phone deletes the file once you send, edit, or discard it. A draft reaches the gateway only when
you tap **Send**.

## Reported answers

**Report a problem** under a reply stores, on the phone, your message, the reply, what it changed,
and its people tool calls (contact values removed). Reports are saved in `people/reports.json` in
your notes repo and never go to the gateway. Delete one under People in Settings once its fault
is fixed.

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

Deleting a person deletes their notes and records and removes their file from your notes repo at
once, one person at a time; earlier versions stay in the repo's git history. A person's file
deleted elsewhere, as by an agent on your PC, removes them from the phone after its next sync; more
than five removed at once are kept, and their files put back. Taking back the
assistant's permission stops new requests but does not delete what the gateway's operator or
Anthropic already received.
