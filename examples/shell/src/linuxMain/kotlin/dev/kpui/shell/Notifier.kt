package dev.kpui.shell

import dev.kpui.Kpui
import kotlinx.coroutines.*

/**
 * What applications say to a desktop over the session bus: notifications
 * (org.freedesktop.Notifications) and tray icons (org.kde.StatusNotifierWatcher). While another
 * shell owns these names it stays the one that is told; its tray icons can be read all the same.
 * `dev.kpui.Shell` takes the commands of `kpui-shell msg`.
 */
internal class Notifier(
    private val model: ShellModel,
    private val scope: CoroutineScope,
    private val bus: Bus,
    private val pictures: Pictures,
    private val onMedia: () -> Unit,
    private val onCommand: (String) -> Unit,
) {
    private var lastId = 0
    /** The tray's icons as they registered, "sender/path"; only the listener's thread touches it. */
    private val registered = ArrayList<String>()
    private lateinit var refreshTray: () -> Unit

    private val listener = BusListener(
        system = false,
        names = listOf(NOTIFICATIONS, WATCHER, "dev.kpui.Shell"),
        rules = listOf(
            "type='signal',interface='org.kde.StatusNotifierItem'", "type='signal',interface='$WATCHER'",
            "type='signal',sender='org.freedesktop.DBus',member='NameOwnerChanged'",
            "type='signal',path='/org/mpris/MediaPlayer2',member='PropertiesChanged'",
        ),
        onCall = ::answer,
        // The applications that are still there register anew once the watcher's name is taken.
        onReconnect = { registered.clear(); refreshTray(); onMedia() },
        onSignal = ::signal,
    )

    /** [watcher] makes a function that runs what it is given soon after each call, see LinuxShell. */
    fun start(watcher: (suspend () -> Unit) -> () -> Unit) {
        refreshTray = watcher { readTray() }
        Threads.forever("kpui-shell-session-bus") { listener.run() }
    }

    fun closed(notice: Notice, reason: CloseReason) = listener.emit(NOTIFICATIONS_PATH, NOTIFICATIONS, "NotificationClosed", "uu", notice.id, reason.code)

    fun invoke(notice: Notice, action: String) = listener.emit(NOTIFICATIONS_PATH, NOTIFICATIONS, "ActionInvoked", "us", notice.id, action)

    private fun onUi(block: () -> Unit) { scope.launch(Kpui.uiDispatcher) { block() } }

    private fun signal(message: BusMessage) {
        when (message.member) {
            "NameOwnerChanged" -> {
                val name = message.args.getOrNull(0) as? String ?: return
                val gone = (message.args.getOrNull(2) as? String).isNullOrEmpty()
                if (gone && registered.removeAll { it.substringBefore('/') == name }) refreshTray()
                if (name == WATCHER) refreshTray()
                if (name.startsWith("org.mpris.")) onMedia()
            }
            // The bus says this to whoever gets a name: from now on applications register here.
            "NameAcquired" -> if (message.args.firstOrNull() == WATCHER) listener.emit(WATCHER_PATH, WATCHER, "StatusNotifierHostRegistered", "")
            "PropertiesChanged" -> onMedia()
            else -> refreshTray()
        }
    }

    private fun answer(call: BusMessage): Pair<String, List<Any?>>? = when (call.path) {
        NOTIFICATIONS_PATH -> notification(call)
        WATCHER_PATH -> watcher(call)
        "/dev/kpui/Shell" -> if (call.member == "Do") { onUi { onCommand(call.args.firstOrNull() as? String ?: "") }; NOTHING } else null
        else -> null
    }

    // -----------------------------------------------------------------------------------------
    // Notifications
    // -----------------------------------------------------------------------------------------

    private fun notification(call: BusMessage): Pair<String, List<Any?>>? = when (call.member) {
        "Notify" -> {
            val replaced = (call.args[1] as Long).toInt()
            val id = if (replaced > 0) replaced else ++lastId
            onUi { show(id, call.args) }
            "u" to listOf(id)
        }
        "CloseNotification" -> { val id = (call.args[0] as Long).toInt(); onUi { model.leave(id, CloseReason.ClosedByApp) }; NOTHING }
        "GetCapabilities" -> "as" to listOf(listOf("body", "actions", "icon-static", "persistence"))
        "GetServerInformation" -> "ssss" to listOf("kpui-shell", "kpui", "0.1", "1.2")
        else -> null
    }

    private fun show(id: Int, args: List<Any?>) {
        val hints = args[6] as Map<*, *>
        val named = (args[5] as List<*>).filterIsInstance<String>().chunked(2).filter { it.size == 2 }.map { it[0] to it[1] }
        val entry = hints["desktop-entry"] as? String
        val app = model.apps.find { it.name.equals(args[0] as String, ignoreCase = true) || entry != null && it.icon.equals(entry, ignoreCase = true) }
        // (width, height, stride, alpha, bits, channels, bytes); a message's own picture beats its application's icon.
        val image = ((hints["image-data"] ?: hints["image_data"] ?: hints["icon_data"]) as? List<*>)?.takeIf { it.size == 7 }?.let {
            val channels = it[5] as Int
            if (it[4] != 8 || channels !in 3..4) null
            else Pictures.fromPixels(it[0] as Int, it[1] as Int, it[2] as Int, channels, it[6] as ByteArray, intArrayOf(0, 1, 2, if (channels == 4) 3 else -1))
        }
        val icon = image?.let { pictures.keep("notice-$id-${lastId}", it) }
            ?: listOfNotNull(hints["image-path"] as? String, args[2] as String, app?.icon, entry).firstOrNull { it.isNotEmpty() }.orEmpty()
        val urgency = hints["urgency"] as? Int ?: 1
        val timeout = args[7] as Int
        model.notify(
            Notice(
                id, args[0] as String, plainText(args[3] as String), plainText(args[4] as String), icon, urgency == 2, named,
                millis = if (timeout == 0 || timeout < 0 && urgency == 2) 0L else if (timeout < 0) 5_000L else timeout.toLong().coerceAtLeast(1_500L),
            ),
        )
    }

    // -----------------------------------------------------------------------------------------
    // Tray
    // -----------------------------------------------------------------------------------------

    private fun watcher(call: BusMessage): Pair<String, List<Any?>>? {
        when (call.member) {
            "RegisterStatusNotifierItem" -> {
                // Some name their service, some only the path of their icon.
                val given = call.args.firstOrNull() as? String ?: return null
                val item = if (given.startsWith("/")) call.sender + given else "$given/StatusNotifierItem"
                if (item !in registered) registered.add(item)
                listener.emit(WATCHER_PATH, WATCHER, "StatusNotifierItemRegistered", "s", item)
                refreshTray()
                return NOTHING
            }
            "RegisterStatusNotifierHost" -> return NOTHING
            "Get" -> return "v" to listOf(watched(call.args.getOrNull(1) as? String) ?: return null)
            "GetAll" -> return "a{sv}" to listOf(WATCHED.associateWith { watched(it) })
            "Introspect" -> return "s" to listOf(INTROSPECTION)
        }
        return null
    }

    private fun watched(property: String?): Variant? = when (property) {
        "RegisteredStatusNotifierItems" -> Variant("as", registered.toList())
        "IsStatusNotifierHostRegistered" -> Variant("b", true)
        "ProtocolVersion" -> Variant("i", 0)
        else -> null
    }

    private suspend fun readTray() {
        // Whoever the watcher is, this shell or another, it knows the icons.
        val known = bus.call(WATCHER, WATCHER_PATH, Bus.PROPERTIES, "Get", "ss", WATCHER, "RegisteredStatusNotifierItems")?.firstOrNull() as? List<*>
        val read = known.orEmpty().filterIsInstance<String>().mapNotNull { id ->
            val all = bus.properties(id.substringBefore('/'), "/" + id.substringAfter('/'), ITEM) ?: return@mapNotNull null
            id to all
        }
        onUi {
            model.tray = read.map { (id, all) ->
                val attention = all["Status"] == "NeedsAttention"
                val tip = (all["ToolTip"] as? List<*>)?.getOrNull(2) as? String
                val title = listOf(tip, all["Title"] as? String, all["Id"] as? String).firstOrNull { !it.isNullOrEmpty() } ?: "Application"
                TrayItem(id, title, trayIcon(id, all, attention), (all["Menu"] as? String)?.takeIf { it.length > 1 }, attention)
            }
        }
    }

    private fun trayIcon(id: String, all: Map<*, *>, attention: Boolean): String {
        val which = if (attention && !(all["AttentionIconName"] as? String).isNullOrEmpty()) "AttentionIcon" else "Icon"
        val name = all["${which}Name"] as? String ?: ""
        val folder = all["IconThemePath"] as? String ?: ""
        if (name.isNotEmpty()) {
            for (path in listOf("$folder/$name.png", "$folder/$name.svg", "$folder/hicolor/scalable/apps/$name.svg")) if (folder.isNotEmpty() && exists(path)) return path
            if (pictures.request(name) != null) return name
        }
        // Sizes to choose from, each (width, height, bytes) in ARGB; the largest shrinks best.
        val pixmap = (all["${which}Pixmap"] as? List<*>)?.filterIsInstance<List<*>>()?.maxByOrNull { it[0] as Int } ?: return name
        val bytes = pixmap[2] as ByteArray
        val width = pixmap[0] as Int
        val image = Pictures.fromPixels(width, pixmap[1] as Int, width * 4, 4, bytes, intArrayOf(1, 2, 3, 0)) ?: return name
        return pictures.keep("tray-$id-${bytes.contentHashCode()}", image)
    }

    suspend fun activate(item: TrayItem) {
        var failed = false
        bus.call(item.id.substringBefore('/'), "/" + item.id.substringAfter('/'), ITEM, "Activate", "ii", 0, 0) { failed = true }
        // Many have nothing but their menu.
        if (failed && item.menu != null) onUi { model.openTrayMenu(item); model.open(Panel.Tray) }
    }

    suspend fun openMenu(item: TrayItem) {
        val name = item.id.substringBefore('/')
        val menu = item.menu ?: return
        // It may only now fill the menu.
        bus.call(name, menu, MENU, "AboutToShow", "i", 0, seconds = 1)
        val layout = bus.call(name, menu, MENU, "GetLayout", "iias", 0, -1, emptyList<String>())?.getOrNull(1) as? List<*> ?: return
        val entries = (layout[2] as List<*>).mapNotNull(::entry)
        onUi { if (model.trayItem?.id == item.id) model.trayMenu = entries }
    }

    private fun entry(value: Any?): TrayEntry? {
        val (id, properties, children) = value as? List<*> ?: return null
        properties as Map<*, *>
        if (properties["visible"] == false) return null
        // An underscore marks the next letter as the key for the entry, two are one.
        val label = (properties["label"] as? String).orEmpty().replace("__", "\u0000").replace("_", "").replace("\u0000", "_")
        return TrayEntry(
            id as Int, label, properties["enabled"] != false, (properties["toggle-state"] as? Int) == 1,
            properties["type"] == "separator", (children as List<*>).mapNotNull(::entry),
        )
    }

    suspend fun choose(item: TrayItem, entry: TrayEntry) {
        bus.call(item.id.substringBefore('/'), item.menu ?: return, MENU, "Event", "isvu", entry.id, "clicked", Variant("i", 0), 0)
    }

    private companion object {
        const val NOTIFICATIONS = "org.freedesktop.Notifications"
        const val NOTIFICATIONS_PATH = "/org/freedesktop/Notifications"
        const val WATCHER = "org.kde.StatusNotifierWatcher"
        const val WATCHER_PATH = "/StatusNotifierWatcher"
        const val ITEM = "org.kde.StatusNotifierItem"
        const val MENU = "com.canonical.dbusmenu"
        val NOTHING = "" to emptyList<Any?>()
        val WATCHED = listOf("RegisteredStatusNotifierItems", "IsStatusNotifierHostRegistered", "ProtocolVersion")

        /** Qt asks for this before it registers an icon. */
        const val INTROSPECTION = """<node><interface name="org.kde.StatusNotifierWatcher">
<method name="RegisterStatusNotifierItem"><arg name="service" type="s" direction="in"/></method>
<method name="RegisterStatusNotifierHost"><arg name="service" type="s" direction="in"/></method>
<property name="RegisteredStatusNotifierItems" type="as" access="read"/>
<property name="IsStatusNotifierHostRegistered" type="b" access="read"/>
<property name="ProtocolVersion" type="i" access="read"/>
<signal name="StatusNotifierItemRegistered"><arg type="s"/></signal>
<signal name="StatusNotifierItemUnregistered"><arg type="s"/></signal>
<signal name="StatusNotifierHostRegistered"/>
</interface></node>"""
    }
}
