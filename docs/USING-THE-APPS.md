# Using the kpui apps

This page is for people who want to use the apps. You need to know nothing about programming.

kpui is a toolkit for making apps, and the project makes a set of everyday apps with it: a home
screen, a keyboard, notes, weather and more, for Android phones. They have no ads and no tracking,
and none of them needs an account.

## Try them now, without installing anything

Open **[est2374.github.io/kpui/try](https://est2374.github.io/kpui/try/)** in Chrome or Firefox,
on a computer or a phone. Each app opens like a web page. The contacts, messages, photos and files
in it are made up, so you can press everything and break nothing.

Maps, Health and the keyboard are not on that page.

## Getting them onto your phone

**There is no download yet.** The first four apps, the home screen ("Launcher"), the calculator,
the clock and the photos, are being prepared for their first release. When they are out, they
will be on [est2374.github.io/kpui/apps](https://est2374.github.io/kpui/apps/), a page that
starts to exist with the first release. It will explain how to add the apps to F-Droid, a free
app store without ads, which then keeps them up to date.

The other apps follow later. Messages and Phone come last: a lost message or a missed call is
worse than a wrong sum in a calculator, so they are tested longest.

Please install kpui apps only from the project's own pages. Whoever offers you one elsewhere is
not this project.

## What there is

| App | What it does |
| --- | --- |
| **Launcher** | Your home screen: pages, folders, widgets, a search for apps and contacts, a kids' mode behind a PIN |
| **Keyboard** | German and English, with suggestions, corrections and emoji |
| **Phone** | Dial pad, recent calls, the call screen |
| **Contacts** | Look up, add and change contacts |
| **Messages** | SMS, with a backup you can keep |
| **Photos** | Your photos and videos by day and album, with simple edits |
| **Camera** | Photos and videos, reads QR codes |
| **Notes** | Notes with checklists, tables and pictures |
| **Files** | Folders, previews, zip files, a trash you can undo |
| **Calculator** | Simple and scientific, and converts units |
| **Clock** | Alarms, timer, stopwatch, world clock |
| **Calendar** | Month, week, day and list, birthdays, reminders, tasks |
| **Health** | Steps, screen time, and how much water you drank |
| **Weather** | Now, the next hours and ten days, and widgets for the home screen |
| **Maps** | A map, search, and routes on foot, by bike, by car and by public transport |
| **PDF reader** | Read and search PDF files |
| **Settings** | Your phone's settings in one place, and the look of all kpui apps |

Chat and Music are demos: Chat has only made-up conversations, and Music has a made-up library.
Isle is a second home screen on a small island in 3D, made for fun. There are also tools for people
who write programs (a code editor, a log viewer, a database viewer, an animation viewer).

All texts in the apps are in English for now.

## What the apps may see, and why

An app asks for a permission when you use what needs it, not before. You can say no: that one part
then does not work, and the rest does.

| App | What it asks for | What for |
| --- | --- | --- |
| Launcher | Contacts | To find people in its search |
| | Access to notifications | For the dots and numbers on app icons |
| | Accessibility service | Only to lock the screen with a double tap and to show kpui's own status bar. It does not read what is on your screen. Both are off until you turn them on |
| Keyboard | Nothing | |
| Calculator, Notes, PDF reader | Nothing | |
| Phone, Contacts | Contacts, calls, the call list | To call and to show who called |
| Messages | Text messages, contacts | To read and send them. For sending, Android makes it your app for text messages |
| | Access to notifications | Only if you want chats from other apps to show up here too |
| Photos | Photos and videos | You may allow only some of them. Where a photo was taken is read when you open the search or a photo's details |
| Camera | Camera, microphone | The microphone only for videos |
| Files | All files | To show and sort your folders |
| Clock | Alarms | To ring on time |
| Calendar | Calendar, contacts | Contacts only if you want to see birthdays |
| Health | Physical activity, usage access | The first counts steps, the second shows your screen time |
| Weather | Your rough location | Only if you tap "Use my location"; you can type a place instead |
| Maps | Your location | To show where you are and to follow a journey |
| Settings | Several, one by one | Each is explained on a page of its own before Android asks |

Apps that ring, remind you or tell you of something new (Clock, Calendar, Messages, Phone, Maps,
Health) also ask whether they may show notifications.

## What leaves your phone

**The keyboard cannot go online at all.** Android does not let it, because it never asks for
internet access. What you type stays on the phone. The released launcher, calculator, clock and
photos will have no internet access either.

These apps ask a server for something. The last column says what that server learns:

| App | Asks | Learns |
| --- | --- | --- |
| Weather | [Open-Meteo](https://open-meteo.com), and in Austria also [GeoSphere Austria](https://www.geosphere.at) for warnings | The place whose weather you look at |
| Maps | [OpenFreeMap](https://openfreemap.org) for the map, [Nominatim](https://nominatim.org) for the search, [Transitous](https://transitous.org) for routes | The part of the map you look at, the words you search for, where a route begins and ends |
| Weather, Photos | Android itself, for the name of a place. On most phones that asks Google | Your rough location if you use it in Weather; where your photos were taken, once you open the search in Photos |
| Messages | The website behind a link, when you tap to see its preview | That somebody looked at it |
| Calendar | The address of a web calendar, if you add one | That somebody reads it |
| Launcher | The search engine you pick in its settings (Startpage at first), in your browser | The words you search the web for, when you tap that row |

Notes, Calendar and Contacts can keep a phone and a computer the same. For that you need a kpui
server of your own or of somebody you trust. The project does not run one for the public. If you
never sign in, your notes, events and contacts stay where they are.

## If something does not work

- **The double tap no longer locks the screen, or kpui's status bar is gone.** This happens after
  an update. Open your phone's settings, then "Accessibility", and turn "kpui Launcher" off and on
  again.
- **Android says "Restricted setting" and will not let you turn something on.** Android does this
  with apps that do not come from a store. Hold the app's icon, open "App info", tap the three dots
  at the top right and choose "Allow restricted settings". Then try again.
- **You want your old home screen, keyboard or messages app back.** Nothing is lost. In your
  phone's settings under "Apps", then "Default apps", pick the old one. For the keyboard, look for
  "Keyboard" in the settings' search.
- **An alarm must not fail.** Before you rely on the clock, set an alarm for in five minutes, lock
  the phone and see that it rings.

The names in your phone's settings can differ a little from maker to maker.

## Tell us what is wrong or missing

Tap the speech bubble at the top of an app (in the launcher it is in the settings) and write what
you think, in German or English. You need no account: the app opens a mail with your text, and
you send it. You see everything that goes along before it is sent.

You can also write to <kpui2473@gmail.com>, or, if you have an account on GitHub,
[open an issue](https://github.com/EST2374/kpui/issues/new).

What happens to a report is described in [USER-FEEDBACK.md](USER-FEEDBACK.md). What is planned for
the apps is in the [apps' roadmap](APPS-ROADMAP.md), which is written for developers.
