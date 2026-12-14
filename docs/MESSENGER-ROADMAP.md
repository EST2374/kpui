# Messenger roadmap

The chat in [examples/apps](../examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/chat)
is a messenger's look with nothing behind it. `ChatModel` holds made-up chats and answers with
canned replies. This roadmap turns it into a real messenger that depends on no single company.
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

- [ ] C1 A backend behind the chat
- [ ] C2 Signing in to a homeserver · Depends on: C1
- [ ] C3 Rooms and the timeline · Depends on: C2
- [ ] C4 End-to-end encryption and verified devices · Depends on: C3
- [ ] C5 Local store and offline use · Depends on: C3
- [ ] C6 Replies, reactions, edits and deletion · Depends on: C3, A2
- [ ] C7 Pictures and files · Depends on: C3, K5
- [ ] C8 Notifications without Google · Depends on: C3, K6
- [ ] C9 Groups, invites and profiles · Depends on: C3
- [ ] C10 Privacy and data protection · Depends on: C2, C5
- [ ] C11 A homeserver of our own for tests and use · Depends on: C2

Work order: C1 needs nothing new and comes first. C2 and C3 make the app real. C4 comes before
anyone uses it with real people, because a Matrix client without encryption is not something
to use for private messages. The others can follow in any order once their framework items exist.

## Decisions that hold for every item

- **SDK: [Trixnity](https://gitlab.com/trixnity/trixnity).** It is a Kotlin Multiplatform Matrix
  SDK for JVM, Android, Native and JS, so the same code runs on the desktop and on the phone. It
  handles sync, encryption, verification, key backup and media. Pin the version in
  `gradle/libs.versions.toml` at C2 and record the reason in the PR, as AGENTS.md asks for a new
  dependency. Before pinning, check that its crypto is vodozemac and not the deprecated libolm.
- **The dependency stays out of `examples/apps`.** `examples/apps` keeps the model, the view and
  the fake backend, and its tests keep running without a network. A new module,
  `examples/messenger-matrix` (desktop and Android, like `examples/apps`), implements
  `ChatBackend` with Trixnity. The desktop and Android examples choose it at start-up. No
  library module depends on it.
- **The tests never need a server.** Everything about the model and the view is tested against
  the fake backend in `AppsTest`. The Matrix module has its own tests against a local homeserver
  (C11) in a separate Gradle task, which `verify` does not run.
- **Nothing leaves the device except to the user's homeserver.** No analytics, no crash
  reporting to third parties, no Firebase. C8 and C10 hold to this.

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

- **K5 · Picking and sharing files.** `Window.pickFiles(types, multiple)` returns the files'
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

- `ChatBackend` in `examples/apps`: the chats as a `StateFlow`, the timeline of one chat,
  `send`, `markRead`, `setTyping`, `loadOlder`, and events for incoming messages. The model
  reads from it and keeps only what the view needs (selection, drafts, search).
- `Message` and `Chat` get string ids (Matrix event and room ids), a timestamp instead of a
  formatted time, a sender, and a state (sending, sent, read, failed). The view formats times
  and days from the timestamp in the user's time zone.
- `FakeChatBackend` holds today's sample chats and canned replies, on the model's virtual clock.
  The screenshots stay the same.
- Tests: `AppsTest` keeps passing unchanged in what it checks. New cases cover a message that
  fails to send and is retried, and messages that arrive in a chat that is not open.

### C2 · Signing in to a homeserver

- A first screen asks for the homeserver (`matrix.org` style name, found through
  `.well-known`) and signs in. Servers that use OIDC (Matrix 2.0, the Matrix Authentication
  Service) open the browser and come back through a redirect: on Android an intent filter, on
  the desktop a loopback port. Servers with a password login get a form.
- The session survives a restart (K7 for the token). Signing out ends the session on the server
  and deletes everything local.
- Registration happens on the server's page, not in the app.
- Check: sign in on the desktop and on the phone against C11's server and against a public one,
  restart, still signed in.

### C3 · Rooms and the timeline

- The chat list shows the user's rooms: direct chats with the other person's name and avatar,
  groups with theirs, sorted by the last event, with unread counts. Invites appear at the top.
- The timeline shows text messages, day separators, the sender in groups, and read receipts as
  the ticks the view already has. Older messages load when scrolling up (V2).
- Typing notifications both ways, and read receipts sent when a message is seen.
- Sync uses Simplified Sliding Sync where the server offers it, so the list appears fast on a
  phone with many rooms.
- Check: two accounts on C11's server, one on the desktop and one on the phone, write to each
  other. The ticks, typing and unread counts match on both sides.

### C4 · End-to-end encryption and verified devices

- New direct chats and groups are encrypted by default, and encrypted rooms are read and written
  transparently.
- Verifying a new device by comparing emoji (SAS) with another of the user's devices, and
  cross-signing, so that other people see the device as trusted.
- Key backup with a recovery key that the user writes down, so that a new device can read old
  messages. Losing every device and the recovery key loses the history. The app says so plainly
  when it shows the key.
- A message that cannot be decrypted says why and offers to ask the other devices for the key.
- Check: verify the phone from the desktop. Sign in on a third device and restore the history
  from the backup.

### C5 · Local store and offline use

- The rooms, the recent timeline and the encryption keys are kept on the device, encrypted with
  a key from K7: Room on Android, SQLite or H2 on the JVM, whatever Trixnity's repositories
  offer.
- The app opens on what is stored and syncs behind it. Messages written offline are queued and
  sent later, in order, shown as "sending" until then.
- Check: airplane mode, write two messages, back online, both arrive in order.

### C6 · Replies, reactions, edits and deletion

- A long press (touch) or right click (mouse) on a message opens its menu (A2): reply, react,
  copy, edit and delete (own messages), forward. On the phone, swiping a message to the right
  replies (I4).
- Replies quote the original above the bubble and jump to it when tapped. Reactions show under
  the bubble with counts. Edited messages say "edited". Deleted ones leave "Message deleted".
- Check: every action on the desktop and on the phone, seen from the other side.

### C7 · Pictures and files

- The paperclip picks files (K5). Pictures are sent with a thumbnail and their size, other files
  as a card with name and size. In encrypted rooms the media is encrypted before uploading.
- Pictures show in the timeline at their aspect ratio and open full size. Files are saved or
  opened with another app.
- Sharing a picture from another app to the messenger picks a chat and sends it.
- kpui decodes PNG on the native desktop only so far. JPEG and WebP, which phones send, must be
  decoded on every platform the app runs on (FEEDBACK if not).

### C8 · Notifications without Google

- Android: push through [UnifiedPush](https://unifiedpush.org/). The user's distributor (for
  example ntfy, self-hosted or in the EU) wakes the app, and a Matrix push gateway forwards
  notifications to it. Without a distributor the app keeps a foreground sync while the user
  allows it. No Firebase.
- Notifications through K6, grouped per chat, with a reply that sends from the notification and
  "mark as read". Encrypted messages are decrypted on the device for the notification. The
  server only ever sees that something arrived.
- Muted chats (the model already has `muted`) do not notify.
- Check: phone locked, a message from the desktop arrives as a notification, reply from it.

### C9 · Groups, invites and profiles

- Starting a direct chat by Matrix id or by searching the server's user directory. Creating a
  group with a name, a picture and members. Inviting, leaving, and accepting or rejecting
  invites.
- Own profile: display name and avatar. A room's info page: members, shared media, encryption
  state, notification setting.
- Check: make a group of three accounts, rename it, one leaves.

### C10 · Privacy and data protection

- What the app sends and to whom, in a short page in the app and in `examples/apps`. Only the
  user's homeserver, the push gateway the user chose (C8), and the OIDC provider of the server.
  Under the GDPR the homeserver's operator is the controller of what is stored there. The app
  makes it easy to see who that is: the server's name and its privacy policy link (from
  `/.well-known/matrix/support` and the terms the server asks to accept at registration).
- The user can export their messages (the room keys export plus a readable export of chats),
  sign out of other devices, and deactivate the account on the server, with erasure requested
  (`erase: true`).
- Read receipts and typing notifications can be turned off. Link previews are off by default,
  because fetching them tells a third site what was linked.
- Nothing in the app is analytics. A test checks that the Matrix module makes requests only to
  the configured homeserver (with a mock HTTP engine).

### C11 · A homeserver of our own for tests and use

- `examples/messenger-matrix/server/`: a Docker Compose file for a small homeserver (Tuwunel or
  Synapse) with two test accounts, used by the Matrix module's integration tests
  (`./gradlew :examples:messenger-matrix:serverTest`, which starts it and stops it).
- A short guide to run the same server for real use: a domain, TLS, an EU host, backups. It
  covers the push gateway and the authentication service if C2 needs one.

## Not planned

Voice and video calls (MatrixRTC needs WebRTC, which kpui cannot host yet), stories, bots and
bridges to other messengers. A web version waits on M10. Moving over from WhatsApp, with all
contacts and the exported history but without a bridge, is item X3 in
[ROADMAP.md](ROADMAP.md).

## How each item is checked

Every item has tests in `AppsTest` against the fake backend (headless, phone width, virtual
clock), integration tests in the Matrix module against C11's server where it talks to the
network, new screenshots where the look changes, and a check with two real accounts: one on the
desktop, one on a phone. What was hard goes into FEEDBACK.md.
