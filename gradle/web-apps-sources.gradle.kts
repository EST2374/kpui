// Which of the example apps' sources (examples/apps/src/commonMain/kotlin) a page in the browser is
// made of, for the modules that compile them once more for Kotlin/Wasm: examples/isle-web, the page
// of all the apps, and examples/messenger-web, the messenger's own. The classes of Java's library
// these sources use are in examples/isle-web/src/commonMain/kotlin.

// The launchers and the apps.
extra["webAppSources"] = listOf(
    "*.kt", "isle/**", "launcher/**", "calculator/**", "skin/**", "weather/**",
    "toolbox/**", "camera/**", "pdf/**", "clock/**", "notes/**", "logs/**", "calendar/**", "files/**", "gallery/**", "viewer/**",
    "db/**", "chat/**", "music/**", "phone/**", "contacts/**", "messages/**", "settings/**",
    "maps/**", "health/**", "steps/**", "installer/**",
)

// Of these apps, what keeps contacts, calendars and notes in step with a server, contacts with a phone's, chats in a file,
// and what starts programs: it needs the JVM's files and sockets, and No*.kt stand in for what the views name of it.
extra["webJvmSources"] = listOf(
    "calendar/CalendarSync.kt", "calendar/IcalMerge.kt", "calendar/StoreEvent.kt", "calendar/SubscribedCalendars.kt", "chat/ChatExport.kt",
    "contacts/stored/ContactsSync.kt", "contacts/stored/Phone*.kt",
    "launcher/ShellRunner.kt", "notes/NotesSync.kt",
)
