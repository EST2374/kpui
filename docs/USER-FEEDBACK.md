# Feedback from the apps

Every kpui example app has a feedback button (a speech bubble in its bar; the launcher's is in
its settings). It is for the people who use the apps, most of whom are not developers and have
no account on GitHub. This page says what happens to a report, what a build has to set, and what
the project's feedback service has to do. The code is `FeedbackButton` and `Feedback` in
`examples/apps/src/commonMain/kotlin/dev/kpui/examples/apps/Feedback.kt`, the tests are
`FeedbackTest`.

## What a sender sees

The button opens a form: wish, bug or anything else; a text; and a tick for "add the app, kpui's
version and the platform", which is on and can be taken off. Then one of three ways, and the
form itself says which one it will be:

| Way | When | What the sender does | Account |
| --- | --- | --- | --- |
| The project's feedback service | the build names one (`Feedback.server`) | presses "Send"; the form says "Thank you. Your report has arrived." | none |
| E-mail | no service is named, or it did not answer | presses "Send by e-mail"; the mail app opens with the report filled in, to look over and send | none (their own mailbox) |
| An issue on GitHub | always, as a line under the form | follows "On GitHub? Open it as an issue instead"; the browser opens a new issue, filled in | GitHub |

Rules that hold for all three:

- **Nothing leaves the device that the sender has not seen.** What goes is the text in the form
  and, with the tick, three lines (the app, kpui's version, the platform, which the tick's label
  spells out). No identifier, no log, no screenshot.
- **A report is never lost on the way.** When the service does not answer or says no, the form
  stays as written, says why in one line, and its button becomes "Send by e-mail". When no mail
  app takes the mail, the form shows the address to write to and a button that copies the text.
- **No token in the app.** The app cannot create issues itself; the service does that with its
  own key (see below), and a mail needs none.
- With the service, a sender who wants an answer can leave an e-mail address in a field of its
  own; it is optional and goes nowhere but into the report. A mail carries its sender's address
  anyway.

## Where the reports arrive

- **Mail:** `kpui2473@gmail.com` (`Feedback.MAIL`), the project's mailbox. The subject is
  `[App] Wish|Bug|Feedback: first line of the text`, so the mailbox can be filtered by app and
  kind. The maintainer answers from there and files an issue by hand where one is due. The
  address is one constant; changing it is a one-line change and a new build.
- **Service:** creates an issue in `EST2374/kpui` labelled `feedback` plus `bug`,
  `enhancement` or `question`, with the same title and text as the two other ways, so that all
  three end in the same list. GitHub mails the maintainer each new issue.
- **GitHub:** the sender's own issue, with the same title, text and labels.

## What a build sets

Nothing, for mail and GitHub. For the service, its address:

- Android: `./gradlew :examples:android:assembleRelease -Pkpui.feedbackServer=https://.../feedback`
  (it becomes the manifest's `dev.kpui.feedback.server` meta-data, which `ExamplesApplication`
  reads).
- Desktop: `-Dkpui.feedbackServer=https://.../feedback` or the environment variable
  `KPUI_FEEDBACK_SERVER`.
- Any other host: `Feedback.server = "https://.../feedback"` at its start, beside
  `Feedback.open`, `Feedback.openMail`, `Feedback.platform` and `Feedback.version`.

Only `https://` addresses count (and `http://localhost` or `http://127.0.0.1`, to try a service
out); anything else is treated as "no service", and the reports go by mail. The keyboard's own
APK has no feedback button: it has no `INTERNET` permission, and it stays that way.

## What the feedback service has to do

The service is part of kpui-backend's roadmap and does not exist yet; until it does, no build
names one and the apps use mail. This is the whole contract between the apps and it.

**Request.** `POST` to the address the build names, `Content-Type: application/json;
charset=utf-8`, `User-Agent: kpui-feedback/1 (+https://github.com/EST2374/kpui)`, no cookie, no
authentication. The body is one JSON object:

```json
{
  "app": "Maps",
  "kind": "wish",
  "text": "Show bike lanes on the map",
  "kpui": "0.3.0",
  "platform": "Android 17 (API 37, SM-S928B)",
  "contact": "anna@example.org"
}
```

| Field | | |
| --- | --- | --- |
| `app` | always | the app's name as the form's title has it |
| `kind` | always | `wish`, `bug` or `other` |
| `text` | always | what the sender wrote, trimmed, at most 8000 characters |
| `kpui`, `platform` | only with the tick | kpui's version and the platform, as text |
| `contact` | only when filled in | at most 200 characters, whatever the sender typed |

**Answer.** Any `2xx` means "taken": the app says thanks. `429` means "too many just now", any
other status or no answer within ten seconds means "failed"; in both cases the app offers the
mail instead and sends nothing again by itself. The app reads no body and follows no redirect.

**What the service should do with a report** (its side, not the app's):

- Check the fields and their lengths, refuse anything else with `400`.
- Limit reports per address and hour (`429`), since the endpoint is open to anyone.
- Create the issue with a token that may only create issues in the one repository: title
  `[app] Wish|Bug|Feedback: first line` (cut at 60 characters), body the text, then `---` and
  the `App:`, `kpui:` and `Platform:` lines when they came, labels `feedback` and `bug`,
  `enhancement` or `question`.
- Keep `contact` out of the public issue: store it beside the issue's number, or mail it to the
  project's mailbox, so that the maintainer can answer without the address being published.
- Keep no more than that: no address of the sender in a log beyond what the rate limit needs.

## Trying it

- `./gradlew :examples:apps:desktopTest --tests 'dev.kpui.examples.apps.FeedbackTest'`
- By hand on the desktop: `./gradlew :examples:desktop:runChat`, the speech bubble, a text,
  "Send by e-mail": the desktop's mail program opens with the report.
- With a stand-in service: `python3 -m http.server` answers a `POST` with `501`, which shows the
  failure path; any small script that answers `201` shows the success path, with
  `-Dkpui.feedbackServer=http://localhost:8000/feedback`.

## Left for later

A screenshot of the window, which the sender would have to see and agree to first; a list of
"my reports" with their answers, which needs the service; the form in the user's language (with
the apps' languages, ROADMAP "for later").
