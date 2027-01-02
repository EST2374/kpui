package dev.kpui

import kotlin.concurrent.Volatile
import kotlin.jvm.JvmName
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KClass
import kotlin.reflect.KProperty
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Handle returned by [Entity.observe] and [subscribe]; cancel it to stop receiving callbacks. */
fun interface Subscription {
    fun cancel()
}

/**
 * A piece of application state, GPUI's `Entity`. Subclass it for models (data without UI) and
 * use [View] for entities that render.
 *
 * Declare fields with [state] and every assignment notifies observers and redraws the views
 * that show the entity:
 *
 * ```
 * class Counter : Entity() {
 *     var count by state(0)
 * }
 * ```
 *
 * Other entities react with [observe]; one-off messages go through [emit] and [subscribe].
 */
open class Entity {
    @Volatile private var observers: List<() -> Unit> = emptyList()
    @Volatile private var eventHandlers: List<(Any) -> Unit> = emptyList()
    // Made with the first one, since most entities own none. Changed under `Kpui.exclusive`: a
    // `saved` property subscribes on the thread that reads it first.
    private var ownedSubscriptions: LinkedHashSet<OwnedSubscription>? = null
    private var scope: CoroutineScope? = null

    /**
     * Replaced by a new object on every [notify]. A window keeps the one it saw when it rendered
     * and compares by identity, which cannot miss a change the way a counter incremented from
     * two threads can.
     */
    @Volatile internal var version: Any = Any()
        private set

    // Windows whose last frame shows this entity: it is a view they rendered, or a view they
    // rendered read its state. Windows write under `Kpui.exclusive`, since two of them may live
    // on different threads and show the same model; `notify` reads the list from anywhere.
    @Volatile private var windows: List<Window> = emptyList()
    private var windowUses = IntArray(0)

    /** The windows whose last frame shows this entity. */
    internal val shownIn: List<Window> get() = windows

    /** The view cache that recorded a read of this entity last; spares a search for duplicates. */
    internal var trackedBy: Any? = null

    /**
     * A property that calls [notify] whenever it is assigned a different value.
     *
     * That reaches every view that read anything of this entity, not only those that read this
     * property: a view depends on whole entities. What changes with every step of a gesture or an
     * animation therefore belongs in a small entity of its own, or everything drawn from its
     * neighbours renders with it. `FrameStats.rendered` names the views a frame rendered.
     */
    protected fun <T> state(initial: T): StateProperty<T> = StateProperty(this, initial)

    /**
     * A [state] property kept in [settings] under [key], so it survives the app's end: read from
     * there the first time it is read ([initial] if nothing is saved), and saved there on every
     * assignment of a different value.
     *
     * It follows its key from then on: a value another entity or screen writes there (its own
     * `saved` property, or `settings[key] = ...`) becomes this property's, and the views that read
     * it are drawn again, as after an assignment; a removed key gives [initial] again. That lasts
     * until this entity is [release]d.
     *
     * ```
     * class GridModel : Entity() {
     *     var columns by saved("grid.columns", 3)
     * }
     * ```
     */
    protected fun saved(key: String, initial: String, settings: SettingsStore = Kpui.settings): SavedProperty<String> =
        SavedProperty(this, settings, key, initial, { it }) { it }

    /** A [state] property kept in [settings] under [key] (see the [String] overload). */
    protected fun saved(key: String, initial: Int, settings: SettingsStore = Kpui.settings): SavedProperty<Int> =
        SavedProperty(this, settings, key, initial, String::toIntOrNull) { it.toString() }

    /** A [state] property kept in [settings] under [key] (see the [String] overload). */
    protected fun saved(key: String, initial: Long, settings: SettingsStore = Kpui.settings): SavedProperty<Long> =
        SavedProperty(this, settings, key, initial, String::toLongOrNull) { it.toString() }

    /** A [state] property kept in [settings] under [key] (see the [String] overload). */
    protected fun saved(key: String, initial: Float, settings: SettingsStore = Kpui.settings): SavedProperty<Float> =
        SavedProperty(this, settings, key, initial, String::toFloatOrNull) { it.toString() }

    /** A [state] property kept in [settings] under [key] (see the [String] overload). */
    protected fun saved(key: String, initial: Double, settings: SettingsStore = Kpui.settings): SavedProperty<Double> =
        SavedProperty(this, settings, key, initial, String::toDoubleOrNull) { it.toString() }

    /** A [state] property kept in [settings] under [key] (see the [String] overload). */
    protected fun saved(key: String, initial: Boolean, settings: SettingsStore = Kpui.settings): SavedProperty<Boolean> =
        SavedProperty(this, settings, key, initial, String::toBooleanStrictOrNull) { it.toString() }

    /**
     * A [state] property of any type kept in [settings] under [key], written as text by [encode]
     * and read back by [decode]; a text [decode] cannot read (`null`) counts as nothing saved.
     *
     * ```
     * var sort by saved("sort", Sort.Newest, encode = { it.name }, decode = { name -> Sort.entries.find { it.name == name } })
     * ```
     */
    protected fun <T> saved(
        key: String,
        initial: T,
        settings: SettingsStore = Kpui.settings,
        encode: (T) -> String,
        decode: (String) -> T?,
    ): SavedProperty<T> = SavedProperty(this, settings, key, initial, decode, encode)

    /**
     * Says that this entity changed: runs its observers and redraws the views that depend on
     * it. Those are the entity itself if it is a [View], and every view that read one of its
     * [state] properties when it last rendered. Other views are left as they are.
     *
     * [state] properties call this for you. Call it yourself after changing something in place,
     * such as a `MutableList`, and keep such data in the view that draws it: a view that reads
     * plain fields of another entity cannot know when they change (see [View.cacheable]).
     */
    @JvmName("notifyEntity") // `notify()` itself is taken by java.lang.Object on the JVM.
    fun notify() {
        version = Any()
        for (observer in observers) observer()
        for (window in windows) window.notified(this)
        Kpui.entityChanged()
    }

    /** Whether a window shows this entity, or shows a view that read its state. */
    internal val shown: Boolean get() = windows.isNotEmpty()

    /** The former name of [notify]. */
    @Deprecated("Use notify()", ReplaceWith("notify()"))
    fun notifyChanged() = notify()

    internal fun retainedBy(window: Window) = Kpui.exclusive {
        val index = windows.indexOf(window)
        if (index >= 0) {
            windowUses[index]++
        } else {
            windowUses = windowUses + 1
            windows = windows + window
        }
    }

    internal fun releasedBy(window: Window) = Kpui.exclusive {
        val index = windows.indexOf(window)
        if (index >= 0 && --windowUses[index] == 0) {
            windowUses = IntArray(windowUses.size - 1) { windowUses[if (it < index) it else it + 1] }
            windows = windows - window
        }
    }

    /** Sends [event] to everyone who called [subscribe] on this entity for its type. */
    fun emit(event: Any) {
        for (handler in eventHandlers) handler(event)
    }

    /** Runs [onChange] every time this entity changes. Safe to call from any thread. */
    fun observe(onChange: () -> Unit): Subscription {
        // Under the lock: two threads that replace the list at once would lose one's change.
        Kpui.exclusive { observers = observers + onChange }
        return Subscription { Kpui.exclusive { observers = withoutFirst(observers, onChange) } }
    }

    /**
     * Runs [onChange] every time [entity] changes. The subscription is tied to this entity and
     * ends when it is [release]d.
     */
    protected fun <T : Entity> observe(entity: T, onChange: (T) -> Unit): Subscription =
        own(entity.observe { onChange(entity) })

    /** Prefer the reified [subscribe] extension. */
    fun subscribe(type: KClass<*>, handler: (Any) -> Unit): Subscription {
        val filtered: (Any) -> Unit = { if (type.isInstance(it)) handler(it) }
        Kpui.exclusive { eventHandlers = eventHandlers + filtered }
        return Subscription { Kpui.exclusive { eventHandlers = withoutFirst(eventHandlers, filtered) } }
    }

    /**
     * Ties [subscription] to this entity's lifetime. To end it earlier cancel the one returned:
     * the entity forgets it then, with all it holds.
     */
    fun own(subscription: Subscription): Subscription {
        val owned = OwnedSubscription(subscription)
        Kpui.exclusive { (ownedSubscriptions ?: LinkedHashSet<OwnedSubscription>().also { ownedSubscriptions = it }).add(owned) }
        return owned
    }

    private inner class OwnedSubscription(val subscription: Subscription) : Subscription {
        override fun cancel() {
            Kpui.exclusive { ownedSubscriptions?.remove(this) }
            subscription.cancel()
        }
    }

    /**
     * Starts a coroutine on the UI thread ([Kpui.uiDispatcher]) that is cancelled when this
     * entity is [release]d. Switch to another dispatcher inside it for blocking work; assigning
     * [state] properties from the coroutine redraws as usual.
     */
    protected fun launch(block: suspend CoroutineScope.() -> Unit): Job {
        val current = scope ?: CoroutineScope(SupervisorJob()).also { scope = it }
        // The dispatcher as it is now: a test's clock may have come after the entity.
        return current.launch(Kpui.uiDispatcher, block = block)
    }

    /** Cancels this entity's coroutines and the subscriptions it owns. */
    open fun release() {
        scope?.cancel()
        scope = null
        val owned = Kpui.exclusive { ownedSubscriptions.also { ownedSubscriptions = null } } ?: return
        for (each in owned) each.subscription.cancel()
    }
}

/** Runs [handler] for every event of type [E] that [source] emits; ends with this entity. */
inline fun <reified E : Any> Entity.subscribe(source: Entity, crossinline handler: (E) -> Unit): Subscription =
    own(source.subscribe(E::class) { handler(it as E) })

/** The delegate behind [Entity.state] and [globalState]. */
class StateProperty<T> internal constructor(private val owner: Entity?, initial: T) :
    ReadWriteProperty<Any?, T> {
    // Assigned on one thread and read on the UI thread, which must see what was assigned.
    @Volatile private var value: T = initial

    override fun getValue(thisRef: Any?, property: KProperty<*>): T {
        if (owner != null) Kpui.trackRead(owner)
        return value
    }

    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        if (this.value == value) return
        this.value = value
        if (owner != null) owner.notify() else Kpui.invalidate()
    }
}

/**
 * The delegate behind [Entity.saved]: a [StateProperty] whose value is read from [SettingsStore] the
 * first time and written there whenever it changes, and which takes over what others write
 * there ([SettingsStore.observe]) until its entity is released.
 */
class SavedProperty<T> internal constructor(
    private val owner: Entity,
    private val settings: SettingsStore,
    private val key: String,
    private val initial: T,
    private val decode: (String) -> T?,
    private val encode: (T) -> String,
) : ReadWriteProperty<Any?, T> {
    // Read lazily, so an entity made before the app set its settings host still finds its value.
    @Volatile private var loaded = false
    @Volatile private var value: T = initial

    override fun getValue(thisRef: Any?, property: KProperty<*>): T {
        Kpui.trackRead(owner)
        load()
        return value
    }

    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        load()
        if (this.value == value) return
        this.value = value
        settings[key] = encode(value)
        owner.notify()
    }

    private fun load() {
        if (loaded) return
        // The store may have to read its file, and [decode] is the app's: neither under the lock
        // that every thread which shows something waits for. When two threads read it first at the
        // same time, both do this, and the value of one of them counts.
        val text = settings[key]
        val saved = text?.let(decode) ?: initial
        val first = Kpui.exclusive {
            if (loaded) {
                false
            } else {
                value = saved
                loaded = true
                true
            }
        }
        if (!first) return
        owner.own(settings.observe(key, ::follow))
        // Nobody told of what was written in between.
        val now = settings[key]
        if (now != text) follow(now)
    }

    // A value written to the key, by this property (then it is this value already) or elsewhere.
    private fun follow(text: String?) {
        val next = text?.let(decode) ?: initial
        if (next == value) return
        value = next
        owner.notify()
    }
}

/**
 * Reactive state that belongs to no entity, e.g. a top-level setting. Assigning it renders
 * every view of every window again, so keep it for things that change rarely, like the theme.
 */
fun <T> globalState(initial: T): StateProperty<T> = StateProperty(null, initial)

/**
 * An entity that draws itself. [render] returns a fresh element tree, like GPUI's
 * `Render::render`:
 *
 * ```
 * class Counter : View() {
 *     var count by state(0)
 *
 *     override fun render() = div {
 *         flex(); gap(8.px)
 *         text("Count: $count")
 *         div { text("+1"); onClick { count++ } }
 *     }
 * }
 * ```
 *
 * A window keeps what a view rendered, laid out and painted, and reuses it for as long as the
 * view is unchanged. [render] runs again after [notify] (so after every [state] assignment)
 * and after a change of a [state] property of another entity that the last [render] read. It
 * does not run because a view embedded in this one changed, nor for anything only the window
 * knows about, such as the pointer hovering or a list scrolling: the elements it returned are
 * then laid out and painted again as they are. That makes [render] a function of `state`
 * properties: whatever else it reads, such as a field a parent sets or a plain field of an
 * embedded view, must be a `state` property too, or be followed by [notify] on this view.
 *
 * A parent hands data to a child view with `child(key, create) { it.prop = value }`: the
 * update block assigns the child's `state` properties, so the child renders again when, and
 * only when, a value differs. [Kpui.staleReadCheck] finds views that read something else.
 */
abstract class View : Entity() {
    /**
     * Plays the device's touch feedback for [kind] in the windows that show this view
     * ([Window.performHaptic]), from code that has no event at hand, such as a model's change
     * that a view turns into a page or a drop.
     */
    fun performHaptic(kind: Haptic) {
        for (window in shownIn) window.performHaptic(kind)
    }

    /**
     * Set to `false` for a view that draws data the framework cannot watch: plain fields of
     * other objects, a clock, a global. Such a view renders in every frame its window draws,
     * and every [notify] of any entity asks that window for a frame, which is how all views
     * behaved before they were cached.
     */
    var cacheable: Boolean = true

    /**
     * The cache a window made of this view last. Nearly every view is shown once, in one
     * window, so looking here first spares the window a search by element id.
     */
    internal var cache: ViewCache? = null

    // The views this one shows with `child(key, create, update)`, by key. It owns them: each
    // lives while a window shows it and is released when none does any more (see [hidden]).
    @Volatile private var keyed: KeyedViews? = null

    // The view that made this one for `child(key, ...)`, and the key it made it for.
    private var owner: View? = null
    private var ownerKey: Any? = null

    abstract fun render(): Element

    /** The view this one made for `child(key, ...)` under [key], if it still has it. */
    internal fun keyedChild(key: Any): View? = keyed?.locked { it[key] }

    /** Takes [child] in as the view for [key]; one made for the key before is released. */
    internal fun adopt(key: Any, child: View) {
        child.owner = this
        child.ownerKey = key
        val views = keyed ?: Kpui.exclusive { keyed ?: KeyedViews().also { keyed = it } }
        val replaced = views.locked { it.put(key, child) }
        if (replaced != null && replaced !== child) {
            replaced.owner = null
            replaced.release()
        }
    }

    /**
     * Called when a window let go of this view. A view made by `child(key, ...)` that no window
     * shows any more is gone from its owner's elements: the owner forgets and releases it, and
     * makes a new one if the key comes back.
     */
    internal fun hidden() {
        val parent = owner ?: return
        val key = ownerKey ?: return
        val siblings = parent.keyed ?: return
        val gone = siblings.locked {
            if (shown || it[key] !== this) {
                false
            } else {
                it.remove(key)
                true
            }
        }
        if (gone) {
            owner = null
            ownerKey = null
            release()
        }
    }

    /** Also releases the views this one made with `child(key, ...)`. */
    override fun release() {
        super.release()
        val children = keyed?.locked { views -> views.values.toList().also { views.clear() } } ?: return
        for (child in children) {
            child.owner = null
            child.release()
        }
    }
}

/**
 * The views one view made with `child(key, ...)`. Behind a lock of their own rather than
 * [Kpui.exclusive]: looking a key up runs its `equals` and `hashCode`, which are the caller's
 * code and might take a while, and every other thread would wait for them.
 */
private class KeyedViews {
    // Two threads meet here only if two windows on them show the same view.
    private val lock = ThreadLock()
    private val views = HashMap<Any, View>()

    inline fun <T> locked(block: (HashMap<Any, View>) -> T): T = lock.locked { block(views) }
}

/** Process-wide runtime: keeps track of open windows so state changes can redraw them. */
object Kpui {
    @Volatile private var windows: List<Window> = emptyList()

    @Volatile internal var hostDispatcher: CoroutineDispatcher? = null

    /**
     * The dispatcher of the thread that handles input and draws, on which [Entity.launch] runs
     * its coroutines. On the JVM desktop and on Android it is `Dispatchers.Main` (Swing's event
     * thread, Android's main looper). Hosts without one, the Kotlin/Native desktop for instance,
     * set their event loop's dispatcher here before the first entity launches anything; so may
     * tests. Reading it on a platform where nothing provides one fails with an explanation.
     */
    var uiDispatcher: CoroutineDispatcher
        get() = hostDispatcher ?: platformUiDispatcher()
            ?: error("No UI dispatcher: the host must set Kpui.uiDispatcher before Entity.launch is used")
        set(value) { hostDispatcher = value }

    /**
     * The key bindings of every window: an app adds its defaults here at start, and a user's
     * keymap after them, which overrides them. A window's own [Window.keymap] comes after this
     * one. Change it on the UI thread.
     */
    val keymap = Keymap()

    /**
     * Loads and keeps the pictures that `img(request)` shows, for every window (see
     * [ImageLoader]). Use it on the UI thread; set its [ImageLoader.maxBytes] to what the
     * device can spare.
     */
    val images = ImageLoader()

    /**
     * The app's notifications in the system's status bar and shade ([Notifications]): post,
     * replace and cancel them, and handle what the user does with them. Safe from any thread.
     */
    val notifications = Notifications()

    @Volatile private var chosenSettingsHost: SettingsHost? = null
    @Volatile private var settingsStores: Map<String, SettingsStore> = emptyMap()

    /**
     * Where [settings] keeps its values: on Android the app's `SharedPreferences`, found without
     * any setup; on the desktop memory until the app sets a `dev.kpui.desktop.FileSettingsHost`
     * (`DesktopStorage.install(app)` does); in tests whatever the test sets, a
     * [MemorySettingsHost] for instance. Set it before the first [settings] call: a [SettingsStore]
     * got before keeps the host it had.
     */
    @ExperimentalKpuiApi
    var settingsHost: SettingsHost
        get() = chosenSettingsHost ?: exclusive {
            chosenSettingsHost ?: (platformSettingsHost() ?: MemorySettingsHost()).also { chosenSettingsHost = it }
        }
        set(value) = exclusive {
            chosenSettingsHost = value
            settingsStores = emptyMap()
        }

    /**
     * The app's settings, a few values kept between runs ([SettingsStore]): `Kpui.settings["sort"]`,
     * `Kpui.settings.int("columns")`. In an entity, [Entity.saved] keeps a property there.
     */
    val settings: SettingsStore get() = settings(SettingsStore.DEFAULT)

    /**
     * The app's settings store [name], for an app that keeps several apart (one per screen or
     * per feature); on Android the preferences file of that name, on the desktop `name.properties`.
     */
    fun settings(name: String): SettingsStore = settingsStores[name] ?: exclusive {
        @OptIn(ExperimentalKpuiApi::class)
        settingsStores[name] ?: SettingsStore(name, settingsHost).also { settingsStores = settingsStores + (name to it) }
    }

    /** The store [name] if [settings] has made it already. */
    internal fun openSettings(name: String): SettingsStore? = settingsStores[name]

    /**
     * The app's secrets, such as an access token or the key of a database ([Secrets]): kept
     * encrypted, where no other app can read them. Android's Keystore; the Secret Service on the
     * Linux desktop once the app names itself (`DesktopStorage.install(app)`).
     */
    val secrets = Secrets()

    /**
     * Where the window size classes begin, for every window ([windowSizeClass]). Assigning it
     * renders every view again.
     */
    var breakpoints: Breakpoints by globalState(Breakpoints())

    internal val lock = ThreadLock()

    /**
     * Runs [block] while no other thread is inside one. For the few places that replace a
     * shared list by a changed copy, which loses a change when two threads do it at once.
     * Keep the caller's code out of [block]: every thread that shows something waits for it.
     */
    internal inline fun <T> exclusive(block: () -> T): T = lock.locked(block)

    internal fun register(window: Window) = exclusive { windows = windows + window }
    internal fun unregister(window: Window) = exclusive { windows = windows - window }

    /**
     * Schedules a new frame for every open window and renders all their views again. This is
     * for changes that can affect anything, like the theme; a change of one entity goes through
     * [Entity.notify]. Safe to call from any thread.
     */
    fun invalidate() {
        for (window in windows) window.refresh()
    }

    /** Windows showing a view that opted out of caching draw after every change, wherever it was. */
    internal fun entityChanged() {
        for (window in windows) if (window.hasUncachedViews) window.scheduleFrame()
    }

    /**
     * Called for every read of a `state` property. The read belongs to the view that the
     * calling thread is rendering or painting, if it is drawing a window at all. Each window
     * keeps its own record, so windows drawn on different threads do not mix theirs up, and
     * state read by a background thread is nobody's.
     */
    internal fun trackRead(entity: Entity) {
        windowDrawingHere()?.trackRead(entity)
    }

    /**
     * The window whose views are being rendered on the calling thread, or `null` outside a
     * frame. Components that need the window while they are built use it: a menu entry asks
     * it whether its action is available and which keys send it.
     */
    fun currentWindow(): Window? = windowDrawingHere()

    /** The window the calling thread is drawing, or `null` if it is drawing none. */
    internal fun windowDrawingHere(): Window? {
        val open = windows
        var thread: Any? = null
        for (i in open.indices) {
            val drawing = open[i].drawingThread ?: continue
            if (thread == null) thread = currentThread()
            if (drawing === thread) return open[i]
        }
        return null
    }

    /**
     * A debug aid that finds `render` functions which read something other than `state`: a
     * plain field, a constructor argument a parent passed, a global. Such a view is reused
     * while that data changes, and goes on showing the old elements without an error.
     *
     * While this is set, every window renders each view it reused a second time at the end of
     * the frame and compares the elements with those it kept. If they differ, it calls this with
     * the view and the first difference, once per view until the view renders again. It costs a
     * render of every reused view in every frame, so leave it `null` (the default) in release
     * builds; set it in debug builds and tests:
     *
     * ```
     * Kpui.staleReadCheck = { println(it.message) }   // or fail(it.message) in a test
     * ```
     *
     * Lambdas (handlers, what a [Canvas] draws) cannot be compared; whether there is one can.
     * A view that counts its renders (a test that checks caching) counts the second ones too.
     */
    @Volatile var staleReadCheck: ((StaleRead) -> Unit)? = null
}

/** Identifies the calling thread; compared by identity. */
internal expect fun currentThread(): Any

/** The platform's own UI dispatcher, or null where the host has to provide [Kpui.uiDispatcher]. */
internal expect fun platformUiDispatcher(): CoroutineDispatcher?

/**
 * A lock for the few places where threads meet. A thread that finds it taken sleeps until it is
 * free rather than trying again in a loop: on Android a spinning UI thread can keep a background
 * thread of lower priority, which holds the lock, from ever finishing. The thread that holds it
 * may take it again. In the browser, which runs Kotlin on one thread, it does nothing.
 */
internal expect class ThreadLock() {
    fun lock()
    fun unlock()
}

/** Runs [block] holding this lock. */
internal inline fun <T> ThreadLock.locked(block: () -> T): T {
    lock()
    try {
        return block()
    } finally {
        unlock()
    }
}

/** [list] without the first element that is [item] itself; `equals`, the caller's code, is not asked. */
internal fun <T> withoutFirst(list: List<T>, item: T): List<T> {
    val index = list.indexOfFirst { it === item }
    return if (index < 0) list else list.filterIndexed { i, _ -> i != index }
}
