# Files: an own order over the phone's folders (concept)

A concept for the Files app (W4 in [APPS-ROADMAP.md](APPS-ROADMAP.md)), written on the
maintainer's wish of 2026-12-17: a file structure of its own, better than the plain one,
because apps store their files wherever they like. Nothing of it is built yet; this page is
for deciding what to build.

## The problem

The shared storage of an Android phone is ordered by whoever wrote last, not by what the files
are to their owner:

- Chats keep what they receive deep inside their own folders:
  `Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/`, `Telegram/Telegram Images/`,
  `Pictures/Signal/`.
- Screenshots land in `DCIM/Screenshots/` or `Pictures/Screenshots/`, depending on the phone;
  screen recordings, scans and edited photos in folders of the app that made them
  (`Pictures/Snapseed/`, `Documents/Scans/`, `Movies/Instagram/`).
- Downloads collect everything from the browser, the mail and the chats, and nobody clears them.
- Apps leave folders at the root (`Bluetooth/`, `MIUI/`, a game's `com.example/`), and keep
  them after they are uninstalled.

Moving these files into a tidy tree is not the answer: the apps keep their paths, WhatsApp
would no longer find its media, a gallery's albums would break, and the next file lands in the
old place again. So the order this concept proposes lies **over** the folders. It reads where
files are and shows them by what they are and where they came from, and it moves a file only
where that is safe and the owner asks for it.

## The idea: a library over the folders

### 1. Spaces instead of folders at the top

The start of the app gets a **Library** with a few spaces that answer "where is that file?"
the way people think about it:

| Space | What is in it |
| --- | --- |
| **Mine** | Photos and videos taken with the camera, documents the owner made or saved on purpose, notes, recordings |
| **From people** | What came through chats and sharing: WhatsApp, Telegram, Signal, Messages (MMS), Bluetooth, Quick Share |
| **From the web** | Downloads from the browser and the mail |
| **From apps** | What apps made: screenshots, screen recordings, scans, edited pictures, exports |
| **Clutter** | Leftovers, duplicates, empty folders, folders of apps that are gone, large old files |

Inside a space the files are grouped by **origin** (the app, with its icon and name), then by
**kind** (pictures, videos, audio, documents, archives, APKs, other), then by **month**. A
file always shows where it came from ("From WhatsApp · 3 Dec") and has *Show in folder*,
which opens the real path in the folder view. The plain folder view stays as it is, one tap
away.

### 2. Origins from rules, not from guessing

Where a file came from is read from facts the phone has:

1. **Known places.** A table of path patterns per origin, for example
   `Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/**` → WhatsApp, pictures;
   `DCIM/Screenshots/**` and `Pictures/Screenshots/**` → Screenshots; `Download/**` → From the
   web; `DCIM/Camera/**` → Mine. The table is data (a file in the app), so a new app is one
   line, and it covers the common apps from the start.
2. **The owner in MediaStore.** Since Android 10, `MediaStore` keeps `OWNER_PACKAGE_NAME` for
   files an app wrote through it. That gives the app of a file in an unknown place; the
   package manager gives its name and icon.
3. **The owner's own rules.** "This folder belongs to Uni", "files from this app are mine":
   a long press on a folder or an origin sets it, and it is stored as a rule like the others.

What no rule knows goes to **From apps · Unknown**, with its folder named, never hidden.

### 3. Collections: one file, many places, no copies

The owner makes **collections** ("Tax 2026", "Uni · Analysis", "Flat") and adds files to them
from anywhere: from a chat's media, from the downloads, from the camera. A collection holds
references, not copies. A file can be in several collections and stays where its app wants
it. A reference is the path plus size, modification time and a short hash of the content, so
a file that was moved or renamed is found again by its content. Collections are stored in the
app's own storage, never in the shared folders. They can later sync with the desktop through
the editor's project server (EM4), if wanted.

### 4. An inbox for new files

New files in **From the web** and **From people** come into an **Inbox**, a list of what
arrived since the last look. Each file has three quick choices: *Keep* (it stays where it is
and leaves the inbox), *Into a collection* (with the last used ones first), or *Delete* (to
the trash, with undo). That is where the order is made, a few files at a time, rather than in
a big clean-up once a year.

### 5. Real moves only where they are safe

Some files may really move, and only when the owner asks:

- out of `Download/` and loose files at the root, into the owner's own folders under
  `Documents/` (one folder per collection, if the owner wants collections as folders);
- never out of an app's folders (`Android/media/…`, `DCIM/Camera`, a chat's folders), since
  that breaks the app.

A move goes through `MediaStore` (updating `RELATIVE_PATH`), so the gallery and the other apps
see the new place, and every move is written to an undo log.

### 6. The clutter finder

**Clutter** is a space that finds what wastes room, each with a size and a reason:

- **duplicates**, found by size first and a hash of the content second (the same picture
  forwarded in three chats);
- **folders of apps that are gone**: a folder named like a package that is not installed;
- **empty folders**, `.thumbnails`, leftovers of old phones;
- **large old files**: videos and archives not opened for a year;
- **APKs** that were installed long ago.

Nothing is deleted without a look: the finder lists, the owner ticks, the files go to the
trash (W4's, with thirty days and undo).

## How it stays current and fast

- An **index** in the app's own storage, one row per file: path, size, modification time,
  kind, origin, hash (only where needed), collections. It is built once from `MediaStore`
  (fast, for pictures, videos, audio and downloads) plus a walk for the rest. The walk is
  what W4 does now for its categories.
- **Updates** come from `MediaStore`'s generation numbers (`getGeneration`, Android 11+):
  only rows newer than the last generation are read again. A `ContentObserver` tells the app
  while it is open; a walk at start catches what `MediaStore` does not see.
- The model and the rules live in `commonMain` (`files/library/`), so the desktop gets the
  same library with its own table (`~/Downloads`, `~/Pictures/Screenshots`, …). Android only
  adds the `MediaStore` reader and the package names.

## Limits

- `Android/data/` and `Android/obb/` cannot be read since Android 11, even with access to all
  files. App-private files stay invisible, which is fine: they are the apps' business.
  `Android/media/` can be read, and that is where the chats keep their media.
- `OWNER_PACKAGE_NAME` is only there for files written through `MediaStore` on Android 10 or
  later; older files have only their path, hence the table of places.
- A hash means reading the whole file; it is made only for files of the same size (duplicates)
  and for files in collections, in the background.

## Steps

1. **The library, read-only.** Index, the table of places, origins from `MediaStore`, the
   spaces with origins, kinds and months, *Show in folder*. Tests on a made-up storage tree as
   in `FilesTest`; checked on the S24 in a test folder only.
2. **Collections.** Making them, adding from anywhere, finding moved files again.
3. **The inbox.** New files since the last look, with the three choices.
4. **The clutter finder.** Duplicates, gone apps, empty folders, large old files.
5. **Safe moves.** Out of the downloads into the owner's folders, through `MediaStore`, with
   an undo log.

## Questions for the maintainer

- Are the five spaces the right ones, and their names?
- Should collections be folders on the phone too (step 5), or only lists in the app?
- Should the inbox show by itself (a badge on the app, a notification for a full downloads
  folder), or only when opened?
- Should collections sync with the desktop?
