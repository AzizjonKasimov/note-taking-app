"""Makes a made-up notes repo with made-up people and files, to try the app on an emulator.

People keeps one JSON file per person in the repo's `people/` folder. Trying People on an emulator
needs such a repo, and never a copy of a real one. This writes a small git repo with a reminder
list, an inbox, the rule files you point it at (`ASSISTANT.md` and `reminders/README.md`, as the
assistant reads them), and nine made-up people at different points of keeping in touch, counted from
today: the user's own profile, an archived person, one never reminded about, one put off for five
days, one every month and late, one with no talk saved, and old and recent talks. A "Certificates"
notebook holds every kind of link a note can have, and the files they lead to (PDFs, a picture, a
table), so links, the folder screen, and opening, saving, and sharing a file can be tried. A "Lists"
notebook holds numbered lists past ten items and inside other lists, to-do lines (open, done, and
skipped), a short note that rich editing takes, and a note that names the marks of a clash without
holding one. Serve it with the sync test server:

    python -I tools/fake-life/make.py <new folder> --rules <a repo with ASSISTANT.md>
    git clone --bare <new folder> <root>/life.git
    python -I tools/sync-test-server/serve.py --root <root> --token <made-up token>

Then connect a debug build to http://10.0.2.2:8765/life.git with that token, and turn on "This test
build writes the people folder" in Settings, under People, for its changes to reach the files.
Nothing here is real: every name and note is made up.
"""

import argparse
import datetime
import json
import os
import shutil
import struct
import subprocess
import sys
import zlib

PEOPLE = [
    # id, name, days since added, notes (text, days ago), needs (text, days ago), work (role, organization), extra person fields
    (1, "Me Myself", 300, [], [], None, {"isSelf": True}),
    (2, "Tomas Reyes", 260, [("Tomas Reyes is building a robot arm for small farms.", 200)], [], ("Founder", "Axle Robotics"), {}),
    (3, "Ana Lee", 120, [], [], None, {"location": "Busan", "relationship": "Met at the book club"}),
    (4, "Dana Whitfield", 150,
     [("Dana Whitfield is moving to Seoul in December and is looking for a frontend developer job there.", 100)],
     [("Dana Whitfield is looking for a frontend developer job in Seoul.", 100)], ("Product designer", "Brightline"), {"location": "Berlin"}),
    (5, "Priya Raman", 90, [("Priya Raman wants to find a bookkeeper for her startup.", 40)], [], None, {"keepInTouchDays": 30}),
    (6, "Jordan Kim", 60, [("Jordan Kim's team at Quanta Health is hiring frontend developers.", 20)], [], ("Data scientist", "Quanta Health"), {}),
    (7, "Marta Okafor", 120, [("Marta Okafor volunteers at an animal shelter on weekends.", 95)], [], None, {"snoozedUntil": 5}),
    (8, "Sam Lee", 200, [("Sam Lee moved to Canada.", 150)], [], None, {"keepInTouchDays": 0}),
    (9, "Old Friend", 400, [("Old Friend left the city.", 380)], [], None, {"archived": True}),
]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("folder", help="a new folder for the made-up repo")
    parser.add_argument("--rules", help="a repo whose ASSISTANT.md and reminders/README.md to copy in")
    args = parser.parse_args()
    if os.path.exists(args.folder):
        sys.exit(f"{args.folder} is already there; give a new folder.")
    today = datetime.date.today()
    zone = datetime.datetime.now().astimezone().tzinfo

    def at(days_ago: int) -> int:
        day = today - datetime.timedelta(days=days_ago)
        return int(datetime.datetime(day.year, day.month, day.day, 12, 0, tzinfo=zone).timestamp() * 1000)

    for sub in ("people", "reminders/checklists", "inbox"):
        os.makedirs(os.path.join(args.folder, sub))
    if args.rules:
        for rel in ("ASSISTANT.md", "reminders/README.md"):
            if os.path.isfile(os.path.join(args.rules, rel)):
                shutil.copy(os.path.join(args.rules, rel), os.path.join(args.folder, rel))
    event = today + datetime.timedelta(days=8)
    write(args.folder, "reminders/upcoming.md",
          f"# Upcoming\n\n## Events\n\n### {event} 14:00 · Book club meetup\nwhere: Central Library, room 2\n\n"
          f"## Follow-ups\n\n- [ ] {today} Send the book list to the club\n\n## Questions\n")
    write(args.folder, "inbox/README.md", "# Inbox\n")
    write(args.folder, "people/README.md", "# Made-up people for trying People on an emulator\n")

    files(args.folder)
    lists(args.folder)

    ids = {"note": 100, "need": 200, "work": 300}
    for pid, name, added, notes, needs, work, extra in PEOPLE:
        person = {"id": pid, "name": name, "location": "", "contact": "", "relationship": "", "tags": "", "notes": "",
                  "isSelf": False, "archived": False, "createdAt": at(added), "updatedAt": at(added), "aliases": "", "formerAliases": ""}
        for key, value in extra.items():
            person[key] = str(today + datetime.timedelta(days=value)) if key == "snoozedUntil" else value
        records = {"affiliations": [], "interactions": [], "needs": [], "capabilities": [], "facts": []}
        for text, ago in notes:
            ids["note"] += 1
            records["interactions"].append({"id": ids["note"], "personId": pid, "note": text, "occurredAt": at(ago), "createdAt": at(ago), "origin": "assistant"})
        for text, ago in needs:
            ids["need"] += 1
            records["needs"].append({"id": ids["need"], "personId": pid, "text": text, "status": "active", "lastConfirmedAt": at(ago),
                                     "createdAt": at(ago), "sourceInteractionId": None, "helpedAt": None})
        if work:
            ids["work"] += 1
            records["affiliations"].append({"id": ids["work"], "personId": pid, "organization": work[1], "role": work[0], "current": True,
                                            "kind": "work", "lastConfirmedAt": at(added), "createdAt": at(added), "sourceInteractionId": None})
        records["interactions"].sort(key=lambda r: -r["occurredAt"])
        slug = "-".join("".join(c if c.isalnum() else " " for c in name.lower()).split())
        write(args.folder, f"people/{slug}-{pid}.json", person_file(person, records))

    git = ["git", "-C", args.folder, "-c", "user.name=PC", "-c", "user.email=pc@example.com", "-c", "core.autocrlf=false"]
    subprocess.run(["git", "init", "-q", "-b", "main", args.folder], check=True)
    subprocess.run(git + ["add", "-A"], check=True)
    subprocess.run(git + ["commit", "-q", "-m", "Made-up life for trying People"], check=True)
    print(f"Made {args.folder} with {len(PEOPLE)} made-up people.")


def files(root: str) -> None:
    """The "Certificates" notebook: each kind of link, and made-up files for them to lead to."""
    os.makedirs(os.path.join(root, "certificates", "forms", "older"))
    os.makedirs(os.path.join(root, "reading"))
    write(root, "certificates/README.md", CERTIFICATES)
    write(root, "certificates/forms/score table (draft).csv", "part,score\nlistening,9.0\nreading,8.5\n")
    write(root, "certificates/forms/how-to-read-a-form.md", "# How to read a form\n\nThe score is at the bottom.\n")
    write(root, "reading/book-club.md", BOOK_CLUB)
    for rel, line in {
        "certificates/forms/language-test-2026.pdf": "Made-up language test, 2026: overall 8.0",
        "certificates/forms/older/language-test-2019.pdf": "Made-up language test, 2019: overall 6.5",
        "certificates/forms/\ud55c\uad6d\uc5b4-\uc2dc\ud5d8.pdf": "Made-up Korean test",
    }.items():
        write_bytes(root, rel, pdf(line))
    write_bytes(root, "certificates/forms/language-test-2026-covered.png", png(320, 200))


def lists(root: str) -> None:
    """The "Lists" notebook: what the rich text library once showed or edited wrong."""
    os.makedirs(os.path.join(root, "lists"))
    write(root, "lists/README.md", LISTS)
    write(root, "lists/to-dos.md", TO_DOS)
    write(root, "lists/packing.md", "# Packing\n\nFor the trip\n\n- tent\n- lamp\n\nAsk Dana for the keys\n")
    write(root, "lists/two-versions.md", "# Two versions\n\nWhen the phone and the PC change the same line, both versions stay between\n"
          "`<<<<<<< phone` and `>>>>>>> PC`. This note only says so.\n")


THINGS = ("apples bread carrots dates eggs flour grapes honey icing jam kiwis lemons mangoes nuts").split()

LISTS = """# Lists

## Shopping, 14 things

""" + "\n".join(f"{n}. {thing}" for n, thing in enumerate(THINGS, start=1)) + """

## Lists inside a list

1. Fruit
   1. apples
   2. pears
   3. plums
   4. figs
2. Bread

## Text between the items

1. Mix the flour

   It should be smooth.

2. Bake it
3. Eat it

## Other

The club started in
2025. It has reached **~30 members, and wants ~50** by summer.
"""

TO_DOS = """# To-dos for the club day

- [ ] 2027-01-09 Ask Dana which room is free, and tell everyone in the group which one it is before
  the evening
- [x] 2027-01-05 Buy tea
- [-] 2027-01-06 Bake a cake
- a plain item

## Bags

1. [x] tent
2. [ ] lamp
   - [x] batteries
   - [ ] a spare bulb

- [ ] **Bold words**, and [a link](packing.md)
- type [x] when done
"""

CERTIFICATES = """# Certificates

A made-up notebook with every kind of link.

- The form: [forms/language-test-2026.pdf](forms/language-test-2026.pdf), and
  [a covered copy](forms/language-test-2026-covered.png) to show in public.
- Another note: [the book club](../reading/book-club.md), and [its next books](../reading/book-club.md#next-books).
- A heading below: [how to renew](#how-to-renew).
- A folder: [all the forms](forms/).
- A name with spaces and brackets: [the score table](<forms/score table (draft).csv>), written the
  other way too: [score table](forms/score%20table%20%28draft%29.csv).
- A Korean name: [Korean test](forms/\ud55c\uad6d\uc5b4-\uc2dc\ud5d8.pdf).
- A path in code marks: `forms/language-test-2026.pdf`, and one from the repo's top:
  `reading/book-club.md`. Code that is no file stays code: `forms/lost.pdf`, `git status`.
- A web page: [example.com](https://example.com/test), and a bare one: <https://example.com/bare>.
- A picture in the text: ![The covered form](forms/language-test-2026-covered.png)
- Links that lead nowhere: [a lost file](forms/lost.pdf), [outside the repo](../../outside.md),
  and [no such heading](#no-such-heading).

## What the scores mean

""" + "\n\n".join(f"Band {n}: a made-up line about band {n}, long enough to fill the screen of a phone." for n in range(1, 19)) + """

## How to renew

Take the test again after two years.
"""

BOOK_CLUB = """# Book club

The form for the club is `../certificates/forms/language-test-2026.pdf`.

## Books so far

""" + "\n".join(f"{n}. A made-up book with the number {n}, which everybody in the club has read." for n in range(1, 31)) + """

## Next books

- A made-up book about bridges
- A made-up book about rain
"""


def pdf(line: str) -> bytes:
    """A one-page PDF that shows [line]."""
    text = f"BT /F1 18 Tf 40 760 Td ({line}) Tj ET".encode("ascii")
    objects = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>",
        b"<< /Length %d >>\nstream\n%s\nendstream" % (len(text), text),
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
    ]
    out, offsets = b"%PDF-1.4\n", []
    for number, body in enumerate(objects, start=1):
        offsets.append(len(out))
        out += b"%d 0 obj\n%s\nendobj\n" % (number, body)
    start = len(out)
    out += b"xref\n0 %d\n0000000000 65535 f \n" % (len(objects) + 1)
    out += b"".join(b"%010d 00000 n \n" % offset for offset in offsets)
    return out + b"trailer << /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (len(objects) + 1, start)


def png(width: int, height: int) -> bytes:
    """A picture of a pale page with dark bars, as on a covered form."""
    def pixel(x: int, y: int) -> bytes:
        return b"\x20\x24\x2c" if 40 < x < 220 and y % 50 in range(15, 30) else b"\xee\xf2\xf6"
    rows = b"".join(b"\0" + b"".join(pixel(x, y) for x in range(width)) for y in range(height))

    def chunk(kind: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b"")


def person_file(person: dict, records: dict) -> str:
    """A person's file as the phone writes it: the person on one line, then one record a line."""
    def lines(items: list) -> str:
        return "[]" if not items else "[\n" + ",\n".join(json.dumps(i, ensure_ascii=False, separators=(",", ":")) for i in items) + "\n]"
    out = '{"format":"notes-people-person","version":1,"schemaVersion":10,\n"person":' + json.dumps(person, ensure_ascii=False, separators=(",", ":"))
    for name in ("affiliations", "interactions", "needs", "capabilities", "facts"):
        out += f',\n"{name}":' + lines(records[name])
    return out + "\n}\n"


def write(root: str, rel: str, text: str) -> None:
    with open(os.path.join(root, rel), "w", encoding="utf-8", newline="\n") as f:
        f.write(text)


def write_bytes(root: str, rel: str, data: bytes) -> None:
    with open(os.path.join(root, rel), "wb") as f:
        f.write(data)


if __name__ == "__main__":
    main()
