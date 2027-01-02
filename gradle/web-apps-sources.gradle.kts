// Which of the example apps' sources (examples/apps/src/commonMain/kotlin) a page in the browser is
// made of, for the modules that compile them once more for Kotlin/Wasm: examples/isle-web, the page
// of all the apps, and examples/messenger-web, the messenger's own. The classes of Java's library
// these sources use are in examples/isle-web/src/commonMain/kotlin.

// The launchers and the apps.
extra["webAppSources"] = listOf(
    "*.kt", "isle/**", "launcher/**", "calculator/**", "skin/**", "weather/**",
    "toolbox/**", "camera/**", "pdf/**", "clock/**", "notes/**", "logs/**", "calendar/**", "files/**", "gallery/**", "viewer/**",
    "db/**", "chat/**", "phone/**", "contacts/**", "messages/**", "settings/**",
    "maps/**", "health/**", "steps/**", "installer/**", "links/**",
)

// Of these apps, what keeps contacts, calendars and notes in step with a server, contacts with a phone's, chats in a file,
// what fetches calendars with the JDK's client and the pages behind links from the web, what starts programs and what hands the log viewer
// Java's channels and streams: it needs the JVM's files and sockets. The views name interfaces, which nothing fills in a page; NoChatExport.kt
// stands in for what the chat names of it.
extra["webJvmSources"] = listOf(
    "calendar/CalendarSync.kt", "calendar/IcalMerge.kt", "calendar/StoreEvent.kt", "calendar/UrlCalendarFetch.kt", "chat/ChatExport.kt",
    "contacts/stored/ContactsSync.kt", "contacts/stored/Phone*.kt",
    "launcher/ShellRunner.kt", "links/UrlLinkHttp.kt", "logs/JavaLogFiles.kt", "notes/NotesSync.kt",
)
