# Messenger roadmap

The chat in [examples/apps](../examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/chat)
is a messenger's look with nothing behind it. `ChatModel` holds made-up chats and answers with
canned replies ("The look" below says which screens there are). This roadmap turns it into a real messenger that depends on no single company.
It speaks [Matrix](https://spec.matrix.org/), an open and federated protocol with end-to-end
encryption, so it works with any homeserver: one the user runs, one run by an organisation, or
a public one in the EU.

Why Matrix and not something of our own: Matrix is an open standard with a public
specification, has years of review behind its encryption (Olm and Megolm, from vodozemac), and
is already used by European public bodies. Examples are the Bundeswehr's BwMessenger, France's
Tchap and Germany's TI-Messenger in health care. A protocol of our own would mean writing the
server and the cryptography ourselves, and nobody else could talk to it. Bridging to WhatsApp
is not planned. It breaks WhatsApp's terms and puts the user's account at risk.

As with the launcher, the messenger has two purposes. It becomes an app worth using, and it
tests kpui on what a real app needs: long lists of rows of any height, multi-line input, IME,
images, menus and notifications. What is missing goes into
[FEEDBACK.md](../examples/apps/FEEDBACK.md) and into a framework item, never into a workaround
in the example.

## Status

- [x] C1 A backend behind the chat
- [ ] C2 Signing in to a homeserver · Depends on: C1
- [x] C3 Rooms and the timeline · Depends on: C2
- [x] C4 End-to-end encryption and verified devices · Depends on: C3, C5's store
- [x] C5 Local store and offline use · Depends on: C3
- [x] C6 Replies, reactions, edits and deletion · Depends on: C3, A2
- [x] C7 Pictures and files · Depends on: C3, K5
- [x] C8 Notifications without Google · Depends on: C3, K6
- [x] C9 Groups, invites and profiles · Depends on: C3
- [x] C10 Privacy and data protection · Depends on: C2, C5
- [ ] C11 A homeserver of our own for tests and use · Depends on: C2
- [ ] C12 A hosted server for the app's users (Hetzner, Germany) · Depends on: C4, C8, C10, C11
- [x] C13 Voice messages and polls · Depends on: C4, C7
- [ ] C14 The messenger as a web page · Depends on: C1, C2, C4, C5

Work order: C1 needs nothing new and comes first. C2 and C3 make the app real. C4 comes before
anyone uses it with real people, because a Matrix client without encryption is not something
to use for private messages. The others can follow in any order once their framework items exist. C12 comes last: a server
for other people only once encryption, push and the privacy page are in.

## The look

Drawn first and chosen by the maintainer on 2026-12-23, then built in `examples/apps` on sample
data. Every screen the items below need is there, so an item puts something behind a screen
instead of inventing one. Its pages say that only the people in a chat can read it, which is true
on a server since C4.

- **Messages** are drops, the suite's shape: the square corner is at the top, on the writer's
  side. The user's own are light green (dark green in the dark), everybody else's have the
  colour of a surface, on a plain page without wallpaper. In a group the first of a run carries
  the name and the last the avatar. The time stands beside the last line where there is room.
- **The user's own shape and colour** ("Shape and colour" in the settings app, docs/LOOK.md) reach
  every button, field, menu and bubble: pills, leaves, squares or Material 3, and the user's own
  bubbles are always a light or dark shade of the picked colour. `bubbleCorners` and `control` in
  `ChatLook.kt` are the two places that cut them.
- **Three tabs**: Chats, People, You. Wide windows show the list and the chat side by side, and
  a page opens in the chat's place.
- **On a message**: a long press or a right click lifts the bubble out of the darkened page,
  with six emoji above it and reply, copy, forward, edit and delete below (C6).
- **Invites** stand above the list with "Accept" and a cross, never among the chats (C9).
- **"Private" with a lock** stands under a person's name, not "online": the project's server
  runs with presence off. The seven emoji of C4 are "Is this really Jonas?".
- **First start**: sign in, then the recovery key, which has to be kept before the app goes on
  (C2, C4). "Bring old chats along" is ROADMAP's X3.
- **The words are plain**: no "homeserver", "room", "verify" or "encryption" on a screen.

`ChatTest` drives all of it. What is made up is in `FakeChatBackend.kt`; the rest of the app knows
only the interface `ChatBackend`.

## Decisions that hold for every item

- **SDK: [Trixnity](https://gitlab.com/trixnity/trixnity).** It is a Kotlin Multiplatform Matrix
  SDK, so the same code runs on the desktop, on the phone and in the browser. It
  handles sync, encryption, verification, key backup and media. The version is pinned in
  `gradle/libs.versions.toml` together with Ktor's, whose engine has to fit it. C2 needs only
  `trixnity-clientserverapi-client`; the client with its store comes with C3. Take its vodozemac driver, not the one for the deprecated libolm.
  Looked up on 2026-12-23: 5.13.0 under the new group `de.connect2x.trixnity` (Apache 2.0) has the
  client, the vodozemac driver and an IndexedDB store for `wasmJs`, kpui's browser target. For
  native desktops it has `linuxX64`, but no `linuxArm64`.
- **It runs in the browser too** (asked for by the maintainer on 2026-12-23), from the same code.
  What goes into `chat/` and into the Matrix module's common code uses nothing of `java.*`, and
  each item is tried in a browser as well before it is done (C14 has what only the web needs).
- **The dependency stays out of `examples/apps`.** `examples/apps` keeps the model, the view and
  the fake backend, and its tests keep running without a network. A new module,
  `examples/messenger-matrix` (desktop and Android; `wasmJs` with C14), implements
  `ChatBackend` with Trixnity. The desktop, Android and web examples choose it at start-up. No
  library module depends on it.
- **The tests never need a server.** Everything about the model and the view is tested against
  the fake backend in `AppsTest`. The Matrix module has its own tests against a local homeserver
  (C11) in a separate Gradle task, which `verify` does not run.
- **Nothing leaves the device except to the user's homeserver.** No analytics, no crash
  reporting to third parties, no Firebase. C8 and C10 hold to this.
- **The project's homeserver runs in [kpui-backend](https://github.com/EST2374/kpui-backend)**
  (its D1 and B15, decided 2026-12-18): Tuwunel beside the backend, with federation off at
  first, so every message, member list and file stays on that server and erasure (GDPR
  Art. 17) is complete. Sign-in goes through kpui-backend as the homeserver's OpenID Connect
  provider, so one account serves notes, files and chat. The app still works with any other
  homeserver, federated or not (C2); only the project's own server starts without federation.

## Framework work this needs

Items that already exist in [ROADMAP.md](ROADMAP.md):

- **I1 · Multi-line text input.** The composer grows with what is typed, up to a few lines, and
  Shift+Enter makes a line break.
- **M7 part 2 · IME on Android.** Composing with a keyboard such as Gboard or Samsung's, for
  emoji suggestions, swipe typing and every non-Latin script, which today is emulated.
- **V2 · Lists with rows of any height.** A timeline of thousands of messages loads backwards in
  pages. It must keep its position when older messages arrive above it.
- **A2 · Menus.** The long-press and right-click menu on a message (C6).
- **I4 · Touch gestures.** A long press on a message, a swipe to reply.

New items continue the launcher's numbering (K1 to K4 are there). Each gets a branch of its
own and lands in the framework with tests. Once one starts, it moves into ROADMAP.md.

- **K5 · Picking and sharing files** (done as `Window.pickFiles` and `Window.shareFiles`, see
  ROADMAP.md). `Window.pickFiles(types, multiple)` returns the files'
  names, sizes and a way to read their bytes. Android uses the system's document picker
  (`ACTION_OPEN_DOCUMENT`), the JVM AWT's or the portal's file dialog, and native SDL's dialog.
  An app also receives files shared to it (Android's `ACTION_SEND`) and can share files with
  other apps.
- **K6 · System notifications** (done on Android as `Kpui.notifications`, see ROADMAP.md).
  `Kpui.notify(Notification(id, title, text, group, actions))`,
  with a reply action that takes text. Android uses `NotificationManager` with channels and
  `RemoteInput`, the desktop uses `org.freedesktop.Notifications` on Linux and the tray
  elsewhere. A tap opens the app at the place the notification names.
- **K7 · Secrets** (done as `Kpui.secrets` and `Kpui.settings`, see ROADMAP.md). A place to keep a session's access token and the store's key that no other
  app can read: Android's Keystore, the Secret Service (libsecret) on Linux, and the Keychain
  and Credential Manager once those platforms have windows. FEEDBACK, launcher point 7 (no place
  for settings) is the plain half of this; both may land together.

## Items

### C1 · A backend behind the chat

- `ChatBackend` in `examples/apps`: everything a server knows as one `StateFlow` (`ChatState`: the
  account, the chats with what of them is on the device, invites, people, devices), and a function
  for each thing the user can do. `ChatModel` reads from it and keeps only what the view needs
  (selection, drafts, search). A function that suspends throws a `ChatProblem` with words for the
  user when the server refuses; `send` never does, the message's state says what became of it.
- `Message` and `Chat` have string ids (Matrix event and room ids), a timestamp instead of a
  formatted time, a sender, and a state (sending, sent, read, failed). The view formats times
  and days with the backend's `Dates`: the device's clock and time zone, or the samples' own.
- A message that did not get through says so under its bubble and is sent again with a tap, or
  dropped from its menu.
- `FakeChatBackend` holds the sample chats and canned replies, on the window's virtual clock.
  The screenshots did not change by a pixel.
- Not in it yet: loading older messages and events for what arrives. They come with the items
  that show and use them (C3 and C8).
- `AppsTest` checks what it did before. New cases in `ChatTest`: a message that fails and is
  retried or dropped, messages that arrive in a closed and in the open chat, typing told to
  others only when that is on, a refusal.

### C2 · Signing in to a homeserver

Built in `examples/messenger-matrix`, for the desktop and the phone.

- **With the kpui account**, which is the first button: no browser and no second password.
  kpui-backend says where its homeserver is (`/api/v1/chat/config`), and the app walks through
  that server's OpenID Connect sign-in itself. The account's token goes to the user's kpui server
  and nowhere else, whatever address the homeserver names; the way back has to lead to the
  homeserver. A device without an account shows the account's page first and then goes on by itself.
- **At another server**, by its name (`example.org`, `@anna:example.org`), found through
  `.well-known`: with a name and a password, or on the server's own page in the browser, which
  comes back to a loopback port, on a phone to an address of the app's. That is `m.login.sso`,
  which servers with the Matrix Authentication Service offer too. Only `https://` is taken, except
  on this machine.
- The session is in the system's store for secrets (K7) and outlives a restart, also offline. One
  that the server ended is forgotten, and the welcome says so. Signing out ends it on the server
  when that can be reached, and removes everything local either way.
- `MatrixChatsTest` has the servers in memory and checks who is asked what. `serverTest` does the
  same with a real kpui-backend and a real Tuwunel; `ServerSignInTest` says how to start them.
- On the desktop: `./gradlew :examples:desktop:run --args="--app=chat --matrix"`. Without
  `--matrix` the chats are made up, and nothing on the screen offers a server yet.
- Registration happens on the server's page, not in the app; with a kpui account by invite.
- Left:
  - Servers that offer nothing but OAuth 2.0 (Trixnity has the flow; Tuwunel as set up here can't
    test it). Nothing has been tried against a public server.
  - A homeserver at home with a certificate of its own, which the account accepts and this does not.
- Check: sign in on the desktop and on the phone against C11's server and against a public one,
  restart, still signed in.

### C3 · Rooms and the timeline

Built in `examples/messenger-matrix` on Trixnity's client. `MatrixRooms` keeps the chats as the
server has them, `ChatLog` turns a room's events into messages and knows nothing of a network.

- The chat list shows the user's rooms: direct chats with the other person's name, groups with
  theirs, sorted by the last message, with unread counts. Invites appear at the top, a group's with
  who asks. Spaces and rooms that were replaced by another are left out.
- The timeline shows text messages, day separators, the sender in groups, and read receipts as
  the ticks. It is a virtual list, and asks for older messages before the user gets to the first one
  that is here (`ChatBackend.loadOlder`); what is on the screen stays where it is.
- Answers, emoji, edits and deletions go both ways already, since the view had them; pictures and
  files since C7, polls and voice messages since C13.
- Typing goes both ways if the user turns it on, and ends when the last key is a while ago. Read
  receipts are sent when a message is seen, private ones when the user doesn't want to tell.
  Nobody is told that the user is online.
- A chat that is not encrypted says "Not private". New ones are encrypted since C4.
- Without a network the list says so once, messages wait and are sent in order. After a pause the
  chat goes on where it stopped, however much was written meanwhile. One room with odd content does
  not take the others with it.
- On the phone: `ServerChatActivity`, only in the development APK (`:examples:android`) and without
  an icon; its comment in the manifest says how to start it. It asks the server for news while it is
  on the screen, and otherwise the way the user chose (C8). A server's own page leads back through an address of the
  app's, `dev.kpui.chat:/signed-in/...`, with a random word that nobody else knows.
- `serverTest` lets two and three made-up people write to each other on a real server
  (`ServerChatsTest`), `ChatLogTest` and `ChatTest` need none.
- Left:
  - Simplified Sliding Sync: Trixnity 5.13 does not have it. The first sign-in on a device reads the
    end of every room, which many rooms make slow; later starts ask only for what is new (C5).
- Check: two accounts on C11's server, one on the desktop and one on the phone, write to each
  other. The ticks, typing and unread counts match on both sides.

### C4 · End-to-end encryption and verified devices

Built in `MatrixKeys` of `examples/messenger-matrix`, on Trixnity's client with vodozemac; the pages
are `ChatStart.kt` and `ChatCompare.kt`.

- New direct chats and groups are encrypted, and encrypted rooms are read and written like any other.
  A chat from before stays what it is and says "Not private".
- The first device of an account makes its keys by itself, right after the sign-in, and shows the
  recovery key once: without it and without another device old messages are lost, and the page says
  so. The key is kept in the vault (K7) before the server hears of it, so none is lost half way.
- Every further device is locked at first: it gets no new messages' keys, and a row above the chats
  and a word in each unreadable message lead to "Unlock". That works with the recovery key or by
  comparing seven emoji with a device that is already in. Old messages then come from the backup on
  the server.
- Two people compare the same emoji from the page of the person (SAS); from then on that person
  counts as checked on all their devices. "They differ" says what that may mean.
- Whoever has lost everything makes a new key; the server asks them for a proof first (C10). Old
  messages stay locked, and other people have to compare again.
- A device whose store is damaged has lost its keys and can't go on with the same session, so it signs
  itself out and says why (see C5).
- Signing out waits up to four seconds until the newest keys are in the backup.
- `ServerKeysTest` runs all of it on a real server, also with a phone that hears everything five
  seconds late. Played through by hand on an Android 11 emulator with a second device beside it.
- Traps in Trixnity 5.13: whoever answers a question and begins the comparing before their own yes
  has come back from the server ends it without a word to either side; a step must not be cancelled
  while it is sent; a device that signs in while the list of its owner's devices is on its way is
  forgotten, so `MatrixKeys` asks once more; `bootstrapCrossSigning` changes the secrets on the
  server before the server may ask for a password.
- Left:
  - What is written to somebody in the first moment after their very first sign-in, before their keys
    are made (about 0.1 s), stays unreadable for them.
- Check: verify the phone from the desktop. Sign in on a third device and restore the history
  from the backup.

### C5 · Local store and offline use

Built: a `ChatStore` in `examples/messenger-matrix`, `FileChatStore` on the desktop and
`AndroidChatStore` on the phone. `NoChatStore` keeps everything in memory, as before.

- The rooms, the timeline as far as it was read, the messages that wait and the encryption keys are
  kept on the device in one SQLite file, through Trixnity's repositories for Room. A device keeps
  its keys between two starts, which C4 needs.
- The file is encrypted as a whole: with SQLCipher on Android, with SQLite3 Multiple Ciphers
  (ChaCha20) on the desktop. Its key is random, made at the sign-in and kept with the session in the
  vault (K7). Without the key the file is worth nothing, so on the phone it stays out of backups.
- The app opens on what is stored and syncs behind it, and says nothing of a server while the chats
  are on their way from the file. Messages written offline are queued and sent later, in order,
  shown as "sending" until then, also when the app ended in between. What was read is told to the
  server once it can be reached.
- One file belongs to one program: a second window waits and says so, until the first is closed.
- A file that is gone or can't be read is thrown away. The device's keys are gone with it, so since C4
  it has to sign in again, as a new device; the chats come back from the server and the key backup.
  Signing out deletes the file.
- Left:
  - The file only grows. Trixnity has nothing that drops old messages. Pictures and files lie beside it
    and don't (C7).
- Check: airplane mode, write two messages, back online, both arrive in order (`ServerStoreTest`,
  and by hand on an Android 11 emulator).

### C6 · Replies, reactions, edits and deletion

Built: `ChatConversation` and `ChatBubble` in `examples/apps`, `ChatLog` in
`examples/messenger-matrix`.

- A long press (touch) or right click (mouse) on a message opens its menu (A2): reply, react,
  copy, forward, and for the user's own edit and delete.
- **A finger that pulls a message to the right answers it**, from anywhere in its row. The message
  follows the finger, the sign beside it takes on colour once lifting the finger counts, and pulled
  back again nothing happens. The list still scrolls up and down, a mouse has the menu, and on the
  bars of a voice message the finger still moves through the recording.
- Only what the others have can be answered, and not in a chat that is closed to the user.
- Replies quote the original above the bubble and jump to it when tapped. Reactions show under
  the bubble with counts. Edited messages say "edited". Deleted ones leave "This message was deleted".
- Check: every action by finger and mouse (`ChatTest`), and seen from the other side
  (`ServerChatsTest`).

### C7 · Pictures and files

Built: `ChatFile` in `examples/apps`, `MatrixFiles`, `Pictures` and `KeptMedia` in
`examples/messenger-matrix`.

- The plus beside the words picks up to ten files (K5) as "Pictures and videos" or as "Files, as they
  are". They wait beside the draft, where each can be taken out again, and go with the next message:
  one file has the words as its caption, several go before them.
- On the desktop files can also be dropped on an open chat. While they are held over it, it names who
  they are for; let go they wait beside the draft like picked ones, and nothing is sent yet. Folders
  are refused, and so is everything while a message is edited or a voice message recorded.
- **What is on its way shows how much of it the server has**, as a ring around a cross that stops it.
  The ring only shows what has left for certain: up to 2 MB count as sent in Ktor while they still
  wait, so for a photo it turns instead. Without a network it rests.
  What was stopped is gone here and never reaches the others, and what waits behind it goes on. "Don't
  send" in the menu does the same for words that still wait. Had the server got it in that very
  moment, it is deleted for everyone instead.
- **A photo tells nothing but itself.** It is drawn anew with at most 2048 pixels on its longer side,
  so the place, the time and the camera in it stay behind. "Files, as they are" sends the original,
  and a picture that moves goes as it is as well.
- **A video neither** (`VideoOrigin.kt`): in an MP4, QuickTime or 3GP file all that a player does not
  need is filled with zeros, and so are the times and every track besides pictures and sound, which is
  where action cameras and drones write the place. Pictures and sound stay the same to the byte, and
  subtitles go. A file that is built in another way is not sent as a video, only as a file. Other kinds,
  such as WebM, come from programs and go as they are.
- **A video goes with a picture of itself**, taken a second in (the first one is often black), and says
  how large and how long it is. The chat shows that picture as wide as a photo, with a play sign and the
  length; a tap saves the video as it saves other files. The picture is made from what is sent, after
  the place was taken out, and drawn anew like a photo, also when one from another app goes on to
  another chat. On the phone Android reads the video. The JVM has nothing that can, so the desktop asks
  `ffmpeg` where it is installed, for MP4, QuickTime, 3GP, Matroska and WebM only, tells it which of
  those it gets and to open nothing else (`Videos.desktop.kt`). A video without a picture, from the
  desktop without ffmpeg or from another app, is a card with its name as before, and is not loaded to
  look for one.
- In an encrypted room Trixnity encrypts each file, and the small picture beside it, with a key of its
  own that is in the message. The server sees who uploads a file and how large it is, not what is in
  it.
- Pictures show at their aspect ratio, also before they are there, open large with zoom, and are saved
  from there. Other files are a card with name and size; a tap saves it where the user says
  (`SavePlace`). The name comes from the other side, so folders and signs that turn it around are
  taken out of it.
- What was loaded, and what waits to be sent, is kept beside the chats (C5), encrypted with the same
  key under names that say nothing. The oldest go once there are more than 500 MB, but nothing that
  still waits. A picture picked without a network is sent after a start, too.
- Forwarding loads a file and sends it anew, with a key of its own for the other chat.
- On the phone another app can share files to the chats (`ACTION_SEND`); the list then asks for the
  chat. Nothing offers this yet, as nothing on a screen leads to the real chats before C12. A path or
  an address of the app itself is refused.
- A file has at most 100 MB, or what the server allows, and is said to be too large before anything is
  sent. Pictures above 10 MB without a small one are not loaded by themselves.
- Traps in Trixnity 5.13: its own store for media is in memory, so what waited was gone after a start,
  and a message whose file is gone holds up every one behind it for ever (`MatrixRooms.dropLost`).
- Left:
  - Sounds and videos are saved, not played.
  - A video from a desktop without ffmpeg has no picture. Nothing was tried on a phone yet: Android's
    part was built, not run.
  - HEIC from another app's user shows only its small picture on the desktop; what kpui sends is JPEG or PNG.
- Check: a photo with a place in it from the phone to the desktop, and a PDF back (`ServerFilesTest`,
  and by hand on an Android 11 emulator).

### C8 · Notifications without Google

Built: `ChatNotifier` (what is said) and `PhoneAlerts` (how a message reaches a closed app) in
`examples/apps`, the server's part in `MatrixChats` (`catchUp`, `pushTo`), and Android's in
`ServerChats`, `UnifiedPush` and `ChatLink`, in the development APK only. On a computer
`ComputerAlerts` in `examples/apps`, and `DesktopChats` in `examples/desktop` on kpui-core's
`DesktopNotifications` (K6).

- The user chooses on a page of its own, "While the app is closed", and a row above the chats asks
  once. Until then, and with "Not at all", messages wait until the app is opened.
- **Through another app.** With [UnifiedPush](https://unifiedpush.org/) one app, for example ntfy,
  keeps a connection for all the others and wakes them. The user's homeserver tells the push server,
  the push server the waking app, and that one kpui, which looks at the homeserver itself, decrypts
  and posts the notification. This also works when Android has ended the process. The protocol is a
  few broadcasts, written by hand: its library would bring a cryptography library along for
  messages kpui does not read.
- **On its own.** Without such an app a foreground service keeps the sync open. Android wants a
  silent notification for that. It is there again after a restart of the phone and an update.
- What the push server learns: that something came, when, in which chat (its id, not its name), how
  many messages are unread, and an address that stands for this device. Not from whom, and not what
  (`event_id_only`). What it tells kpui is not looked at, so nobody can say something in its name.
- Only the push server that the user's waking app uses is told, and only if it says of itself that it
  takes messages from Matrix servers, as ntfy does. UnifiedPush has a public server for the others;
  the user has not chosen it, so the app says that it does not work instead.
- One notification for each chat, with its newest messages, "Reply" and "Mark as read", which work
  without opening the app, also when it was ended. An answer that could not be sent comes back with its
  words. Muted chats say nothing, and nothing is said while the app is on the screen. With
  "Words in notifications" off it only says that somebody wrote. A message that can't be decrypted
  yet is "New message".
- **On a Linux desktop** a notification comes while the chat's window is closed or another one has the
  keyboard: a click opens the chat, "Mark as read" needs no window. On the same page the user chooses
  whether the chat goes on without its window ("At once"); then it runs until they log out, and starting it
  again opens the window of the one that runs. It ends when the server signs the device out. The
  notifications go over the desktop's bus (K6; the calendar's still through `notify-send`, since they outlive
  the program) and are gone with the program.
- What comes into the open chat while the app is in the background, or its window behind another one, is
  not read (`ChatModel.watched`): the sender sees no ticks, the notification stays, and coming back shows
  the line above the first new one.
- The three switches of the "You" page are kept now, on the desktop too.
- Checked: `ChatNotifierTest` and `PhoneAlertsTest` without a server, `ServerPushTest` with one. By
  hand on Android 11 and 16 emulators with a real ntfy server and a small waking app in the place of ntfy's:
  a message, an answer and "Mark as read" with the process ended, a restart, a lost network. For the
  desktop with dunst on a virtual screen (Xvfb) and a real Tuwunel: a message with the window behind,
  closed and opened again, a click, "Mark as read", no program that shows notifications, a session the
  server ended.
- Left:
  - A real phone, with the ntfy app, with the screen off for a night, and what it costs of the battery.
    Makers of phones end services that Android would leave alone.
  - A push server beside the homeserver at home: Tuwunel calls no address in its own network unless its
    `ip_range_denylist` lets it, which is for kpui-backend's settings.
  - On the desktop: answering in the notification (`notify-send` has no field for it), coming back by itself
    after a login, and Windows and macOS, where nothing is shown. Without its window the program keeps
    about 320 MB.
- Check: phone locked, a message from the desktop arrives as a notification, reply from it.

### C9 · Groups, invites and profiles

Built: `ChatFaces` (pictures, the profile's dialog, `PeoplePicker`) and the group's page in `examples/apps`,
`GroupNotes`, `MatrixRooms` and `MatrixFiles.face` in `examples/messenger-matrix`. Starting a chat, making
a group, invites and leaving came with C3.

- **Pictures** of the user, of others and of groups, also while a group is made: then it is part of
  making it, and if it can't be sent there is no group either. One that is picked is made smaller,
  without what the camera wrote into it. Matrix keeps these pictures unencrypted, and the dialog says
  that the server sees them. Only addresses of chat servers (`mxc://`) are ever asked for one.
- **A group's page** changes its name and picture, adds people (from the user's chats or the server's
  search), removes them, takes invites back, and makes admins or ends that. It offers only what the
  server would allow (`GroupRights`, from the room's power levels). Who is the only admin reads so before
  leaving.
- **Moderators** stand between a member and an admin (level 50, as other Matrix apps count it): an admin
  makes them, and they may remove people and what others wrote. Their row says "Moderator", as an
  admin's says "Admin".
- **Removed for good** is a second way to remove somebody (Matrix's ban): nobody can ask them in again.
  They are listed at the foot of the group's page, where an admin or a moderator allows them back; that
  asks nobody in. A server that no longer names whom it keeps out leaves them the name they had.
- **A group with a link**: who may (an admin, in a group made here) lets anybody come in who has the
  group's link, and takes that back. Everybody in the group can copy the link. It is the kind other
  Matrix apps write and read (`https://matrix.to/#/…`); pasted into the field where people are looked
  for, it offers to join. Nothing is asked of a server before the user says so. Whoever comes this
  way reads what is written from then on, like everybody who comes later. `GroupLink` reads the links.
- **Asking to be let in** (Matrix's knock): with "Ask first" the same link only leads to a question. Whoever
  follows it sees the group above the list as "You asked to join", and can take that back. In the group a
  line over the messages says who waits, and its page has "Let in" for everybody who may ask others in, and
  a cross for who may send people away. Whoever is let in is there without another yes, also when their
  app was closed meanwhile. In the app's own words (`Chat.asksFirst`, `Chat.knocking`,
  `ChatState.requests`), so that another protocol can fill them.
- **What happened stands in the chat**: who made the group, came, left or was removed, for a while or for
  good, its new name and picture, new admins and moderators, and that joining or asking to join by link was
  turned on or off, who asked and who was let in. These lines are `Chat.notes` and no messages: they are not unread, don't notify and can't be
  answered. What several do in a row is one line. A chat of two has none.
- **Whoever comes later** sees what is written from their invite on. New groups say so to the server
  (`history_visibility: invited`), as the keys of what was before are not passed on, and it would only
  stand there as unreadable. In other apps' groups such messages are left out.
- Checked: `ChatTest` and `ChatLogTest` without a server; `ServerGroupsTest` with three and four accounts: a
  group is made, renamed, gets a picture, an admin and somebody new; one is removed, one leaves; a
  moderator removes somebody for good, the server refuses to ask them in, an admin allows them back;
  somebody comes in with the link of an open group, and nobody does once it is closed again; others ask to
  be let in, one is, one is not and asks again. `ServerStoreTest`: one is let in while their app is closed.
- Left:
  - A list of groups to find one in. A link that is tapped in another app does not open this one yet: it
    is copied and pasted.
  - No notification says that somebody asks to be let in: it stands in the group. Whoever is not let in
    is not told either, the question is just gone. On another device of theirs that never saw the
    question, being let in is an invite like others.
  - A link can't be made new: who has it has it for as long as the group is open.
  - Somebody who was never in a group can't be kept out of it, and no reason is given with it.
  - Levels other than the three: whoever has 50 to 99 is a moderator here, whatever that level allows
    in the room. After a restart, whoever was allowed back is called by their address in the line that
    says so, where the server did not keep their name.
- Check: make a group of three accounts, rename it, one leaves.

### C10 · Privacy and data protection

Built: `MatrixProof` in `examples/messenger-matrix`, `ChatExport` and `ChatProof` in `examples/apps`.

- **Who gets what.** The page "Server" names whoever the app talks to and why: the homeserver, the
  server its name leads to, the push server the user chose (C8) and the kpui server. The list comes
  from the backend (`ChatState.contacted`), and `ServerPrivacyTest` compares it with the hosts that
  were really asked. There are no analytics and no link previews, as fetching one tells a third site
  what was linked.
- **Who runs the server**, who is the controller under the GDPR of what is stored there: what the
  server says in `/.well-known/matrix/support`, to be copied. Most say nothing, and then so does the page.
- **Another device** is signed out from the page "Devices", which asks the server again when it opens.
- **All chats as a file**: a ZIP archive with a text for each chat and the same as JSON, back to the
  first message the server has, and with the chat's pictures and files. It goes where the user says (`SavePlace`), and a dialog says first
  that everybody who has the file can read it.
- **The account** is deleted on the server with `erase: true`, and everything on the device with it.
  Whoever wrote with them keeps the chat, which says that nobody else is in it.
- **The proof.** For a device, the account and a new key the server wants to know once more that it is
  the user. With a kpui account the app answers by itself, as at the sign-in, since no browser knows the
  user there. Else it asks for the password, or opens the server's page in the browser and waits.
- A kpui account outlives its chat account and can't open another: Tuwunel gives no address twice.
- Read ticks and typing can be turned off (C3). Signing out says how many messages were never sent.
- Left:
  - The server's privacy policy. A server names it only while somebody registers, and asking for that
    without wanting an account could leave one behind.
  - The keys of the chats as a file. The recovery key and the backup do that job (C4).
  - Servers with OAuth 2.0 only have their own page for devices and the account; C2 does not reach them yet.
- Check: sign the desktop out from the phone, save the chats and read them, delete a test account.

### C11 · A homeserver of our own for tests and use

The server itself is built in kpui-backend (its item B15): Tuwunel in its Compose file (the
`matrix` profile), federation off, sign-in through kpui-backend's OpenID Connect provider,
pushes through its ntfy, the test accounts `alice` and `bob`, and the guide to run it for real
use. This item is the app's side of it:

- `./gradlew :examples:messenger-matrix:serverTest` starts kpui-backend's `matrix` profile
  (from a checkout named by `-Pkpui.backendDir`, or the published image), signs in both test
  accounts, runs the Matrix module's integration tests and stops it.
- C2's sign-in works against it: the OIDC flow through kpui-backend, in the browser and back.
- C12 turns that server into one the project runs for its users.

### C12 · A hosted server for the app's users (Hetzner, Germany)

A Matrix app needs a homeserver: the server that holds the user's account, keeps the rooms
and passes messages on to other servers. Users may keep choosing any homeserver (their own,
an organisation's, a public one), and nobody has to run one to use the app. C12 adds a server
that the project runs, so that a new user gets an account with the app and has nothing to set
up. The first sign-in screen (C2) offers it as the default and keeps "another server" one tap
away.

- **Where:** Hetzner Cloud in Germany (Falkenstein or Nuremberg), so the data stays in the EU
  under German law, with Hetzner's data processing agreement (Art. 28 GDPR) signed for the
  account. One region; a second one only when the number of users asks for it.
- **What runs:** kpui-backend's hosted server (its B16): kpui-backend itself, which holds the
  accounts and is the OpenID Connect provider for sign-in and registration (C2), the Tuwunel
  homeserver of C11 (Synapse only if C11 shows Tuwunel lacks something the app needs), a ntfy
  server of our own that is also the Matrix push gateway for C8 with UnifiedPush, and Caddy in
  front for TLS. Media goes to
  Hetzner's object storage once the disk is not enough. No TURN server, as calls are not
  planned.
- **What the server can see:** messages and files of encrypted rooms (C4, on by default) are
  ciphertext on the server. It holds the account, who is in which room, when messages were
  sent, and the devices' public keys. The privacy policy says exactly that.
- **How it is set up:** everything in the repository under `deploy/` (OpenTofu for the
  Hetzner server, firewall and volumes; Compose files and the configuration for the
  services), so the server can be rebuilt from scratch in one command. Secrets never go into
  the repository; they live in the server's environment and in the maintainer's password
  manager. Updates of the homeserver follow its releases within a week, security fixes the same day.
- **Backups:** a nightly `pg_dump` and the media, encrypted with restic, to a Hetzner Storage
  Box in another location, kept for 30 days, and a restore tried on a fresh server before
  launch and then every quarter. The users' message keys are not in it: those are in each
  user's own key backup (C4), encrypted with their recovery key.
- **Registration and abuse:** registration through kpui-backend (invites at first, then open
  with a rate limit); a captcha only if spam starts. A contact for abuse reports and a way to
  report a message from the app (Matrix's report API), handled under the Digital Services
  Act's rules for hosting services (notice and action, with a reason given to the user).
  Federation is off at the start (kpui-backend's D4 decides when to turn it on): users of
  this server reach each other, and nothing is copied to other servers, so erasure stays
  complete. Turning it on later needs a new privacy policy and moderation for rooms and
  servers that spread abuse.
- **Legal pages** before the first user who is not the maintainer: an imprint, a privacy
  policy (the project as controller for the server, Hetzner as processor, what is stored and
  for how long, deletion on account deactivation with `erase: true`), terms of use, and the
  `/.well-known/matrix/support` file that C10 shows in the app. These need the maintainer's
  name and address and are checked by someone who knows the law, not written by an agent
  alone.
- **Watching it:** the services' health and the disk, with an alert to the maintainer;
  the metrics stay on the server (Prometheus and Grafana there, or nothing), so no
  third party sees how the server is used.
- **Stages:** first a server for the maintainer and a few testers (registration by invite
  token), then open registration with limits, and only with real load a larger server. Costs are a few euros a month at the first stage; the page of the project
  says who pays for it and what happens to the accounts if the server is ever shut down (a
  notice months ahead, and the export of C10).
- Check: rebuild the server from `deploy/` on an empty Hetzner project, restore last night's
  backup into it, sign in from the desktop and the phone, write between two accounts on it,
  check that it reaches no other server, get a push on the locked phone, report a message and deactivate a
  test account.

### C13 · Voice messages and polls

Built: `ChatSound` in `examples/apps`, `VoiceEvents`, `VoiceRecording`, `OpusSound` and `Polls` in
`examples/messenger-matrix`.

- **Voice messages** are Opus in an Ogg file, a minute some 180 KB, and encrypted like every file. How
  long one is and how loud over that time goes with it, so its bubble shows that before the sound is
  here. The microphone is held only while the bar with the time stands there; leaving the chat throws
  the recording away, and on a phone, leaving the app stops it and keeps it.
- Voice messages right behind each other play one after the other. Anything else in between ends
  that, and so does stopping one.
- Element marks a voice message in the form of an older draft (MSC3245, `org.matrix.msc3245.voice` in a
  sound), and so does this. Trixnity drops the marks, so `VoiceSerializer` keeps them.
- One encoder for Android and the desktop: Concentus, Opus in Java. The JVM has none and Android one only
  since 10. The desktop plays with it too and through Java's own sound; Android has a player.
- **Polls** are the events that Element and others send (MSC3381, `org.matrix.msc3381.poll.*`): the
  proposal allows the plain `m.poll.*` only in rooms with extensible events, which do not exist yet.
  Trixnity does not know them, so `Polls.kt` reads and writes them, and `ChatLog` counts the votes:
  the newest of everybody, and none that came after the end.
- A vote that this device can't open is in no count, and the poll says how many there are ("1 more
  vote can't be read on this device"). What an encrypted event is about stands outside of it, which is
  how one about a poll is known. What its sender picked before does not count either: it may be
  another answer now.
- The user picks an answer, another one instead, or none again, and ends a poll of their own after a
  question, since that can't be undone. The group's moderators can end others' too, in messengers
  that offer it. A group's chat says who ended which poll.
- Polls from other messengers may take several answers of one person, or keep the votes to
  themselves until the end; both work, and can't be chosen here when asking.
- `VoiceTest` checks the sound with ffmpeg's Opus on both ends, `ServerVoiceTest` sends some from one
  account to another. `PollsTest` holds the proposal's own examples, `ServerPollsTest` lets three people
  vote in an encrypted group. Both servers' tests also send what another messenger sends.
- Left:
  - The desktop plays Opus only. What else calls itself a voice message can be saved.
  - Whoever sent a voice message does not see whether it was heard.
  - The end of a poll that this device can't open reads as a vote that is missing, and the poll stays
    open here.
- Check: record on the phone, listen on the desktop. Vote from two accounts.

### C14 · The messenger as a web page

The look already runs in a browser on sample data (`examples/isle-web`). For the real thing the
web needs what the other platforms do not:

- **Sign-in** goes to the server's page and comes back to the messenger's own `https` address.
  The project's server knows only the app's redirect (`dev.kpui.chat:/signed-in`) so far, and has
  to allow the page's address, for the redirect and for requests from another origin (CORS).
- **Keys and messages** are kept in IndexedDB. A browser has no keystore; the store's key is a
  WebCrypto key that cannot be read out. Private windows and "clear site data" lose all of it, so
  the page says that the recovery key is the only way back (C4).
- **Trust.** Whoever serves the page could serve another one that reads the messages. So it comes
  from the user's own server or from the project's site, with a content security policy that
  allows no foreign scripts, and the page about privacy (C10) says so. The apps stay the choice
  for whoever wants to rule that out.
- **Notifications** only while a tab is open at first. Push to a closed page goes through the
  browser maker's servers, so it is left out until somebody asks for it, and off by default then.
- **Files, pictures and the clipboard** through the browser's own dialogs.
- Check: sign in on the page, in Chromium and in Firefox, compare the emoji with the phone, read
  the old messages with the recovery key, reload, still signed in.

**Built so far** (`examples/messenger-web`, served with
`./gradlew :examples:messenger-web:wasmJsBrowserDevelopmentRun`): the chat on a real Matrix
server in a page of its own. One signs in with the server's name, then with a name and a
password, or on the server's own page, which takes this page's place and leads back to it
(`WebSignInBrowser`; a random word in the tab's `sessionStorage` is what the way back has to
bring, and the server's word leaves the address at once). The session, with the key that says whose
store it is, and the recovery key are among the page's secrets (`BrowserSecrets` in kpui-web, a WebCrypto key
that cannot be read out), rooms, messages and the device's keys in IndexedDB (`WebChatStore`),
one tab at a time. Pictures and video stills are read and written by the browser, files and the
chats as a ZIP archive are downloads. Played in Chromium against Tuwunel 2.1.1 with two
accounts: both ways in, encrypted messages and a photo both ways, a second device unlocked with
the recovery key, a reload, a second tab that waits for the first, the archive, signing out.
Played in Firefox 162 as well, with a password: messages and a photo both ways, a reload, a
chat read after a start and one deleted, the second tab, the archive, signing out. That Firefox
had no graphics card and drew on the CPU; Chromium drew the same picture with WebGPU, with WebGL
and on the CPU.

The page's client has no part that works out notifications (`PageClient.kt`). In a browser's
database Trixnity 5.13 ends its own write when it removes a room's notifications without having
them in memory, which a chat read after a start was enough for: the client ended, nothing
arrived any more, and every later start ended the same way, in both browsers. The chat counts
what is unread itself, so nothing is missing. A client that ends by itself for another reason is
started again like one that lost its server.

**Left:**

- Safari and a phone's browser have not opened the page, and Firefox has not with a graphics
  card or through a server's own sign-in page; the emoji were not compared.
- Trixnity does not know of its write that ends (`NotificationStore.deleteNotificationsByRoomId`
  reads beside the write it is in): to be reported there, and the page's client gets the part
  back with the version that mends it, which notifications while a tab is open need.
- The project's own server: it has to allow the page's address for its redirect and for
  requests from another origin, and a kpui account has no way in on the page until then (the page
  shows only "Sign in" with a server's name).
- The content security policy, and the page on the project's site: the page is built but not
  published, and its `index.html` sets no policy yet (`'wasm-unsafe-eval'` is what the program
  needs; the development build's source maps want more, so it is to be tried on the production
  build).
- The databases in IndexedDB are not encrypted: the store's key only says whose they are. What
  is in them is what the server has as well (encrypted messages) and the device's keys, which
  whoever has the browser's files can read. To be weighed against wrapping them with the
  WebCrypto key.
- Notifications while a tab is open, and voice messages (recording and playing Opus): the page
  offers neither. "Words in notifications" is still among its settings.
- Something below the Matrix library listens for the page's `unload`, which Chromium reports as
  deprecated in its console.
- A development build is linked whole every time (`kotlin.incremental.wasm=false` in the
  module's `gradle.properties`): linked from what was kept of the last build, it gave WebAssembly
  that no browser takes.

## Not planned

Voice and video calls (MatrixRTC needs WebRTC, which kpui cannot host yet), stories, bots and
bridges to other messengers. Moving over from WhatsApp, with all
contacts and the exported history but without a bridge, is item X3 in
[ROADMAP.md](ROADMAP.md).

## How each item is checked

Every item has tests in `AppsTest` against the fake backend (headless, phone width, virtual
clock), integration tests in the Matrix module against C11's server where it talks to the
network, new screenshots where the look changes, and a check with two real accounts: one on the
desktop, one on a phone. What was hard goes into FEEDBACK.md.
