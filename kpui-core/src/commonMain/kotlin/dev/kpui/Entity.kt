package dev.kpui

import kotlin.concurrent.Volatile
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KClass
import kotlin.reflect.KProperty
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
 * Declare fields with [state] and every assignment notifies observers and schedules a redraw:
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
    private val ownedSubscriptions = ArrayList<Subscription>()
    private var scope: CoroutineScope? = null

    /** A property that calls [notifyChanged] whenever it is assigned a different value. */
    protected fun <T> state(initial: T): StateProperty<T> = StateProperty(this, initial)

    /**
     * Tells observers and all windows that this entity changed. [state] properties call this
     * for you; call it yourself after mutating something in place, such as a `MutableList`.
     */
    fun notifyChanged() {
        for (observer in observers) observer()
        Kpui.invalidate()
    }

    /** Sends [event] to everyone who called [subscribe] on this entity for its type. */
    fun emit(event: Any) {
        for (handler in eventHandlers) handler(event)
    }

    /** Runs [onChange] every time this entity changes. */
    fun observe(onChange: () -> Unit): Subscription {
        observers = observers + onChange
        return Subscription { observers = observers - onChange }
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
        eventHandlers = eventHandlers + filtered
        return Subscription { eventHandlers = eventHandlers - filtered }
    }

    /** Ties [subscription] to this entity's lifetime. */
    fun own(subscription: Subscription): Subscription {
        ownedSubscriptions.add(subscription)
        return subscription
    }

    /**
     * Starts a coroutine on the UI thread that is cancelled when this entity is [release]d.
     * Switch to another dispatcher inside it for blocking work; assigning [state] properties
     * from the coroutine redraws as usual.
     */
    protected fun launch(block: suspend CoroutineScope.() -> Unit): Job {
        val current = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.Main).also { scope = it }
        return current.launch(block = block)
    }

    /** Cancels this entity's coroutines and the subscriptions it owns. */
    open fun release() {
        scope?.cancel()
        scope = null
        for (subscription in ownedSubscriptions) subscription.cancel()
        ownedSubscriptions.clear()
    }
}

/** Runs [handler] for every event of type [E] that [source] emits; ends with this entity. */
inline fun <reified E : Any> Entity.subscribe(source: Entity, crossinline handler: (E) -> Unit): Subscription =
    own(source.subscribe(E::class) { handler(it as E) })

/** The delegate behind [Entity.state] and [globalState]. */
class StateProperty<T> internal constructor(private val owner: Entity?, private var value: T) :
    ReadWriteProperty<Any?, T> {
    override fun getValue(thisRef: Any?, property: KProperty<*>): T = value

    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        if (this.value == value) return
        this.value = value
        if (owner != null) owner.notifyChanged() else Kpui.invalidate()
    }
}

/** Reactive state that belongs to no entity, e.g. a top-level setting. Assigning it redraws. */
fun <T> globalState(initial: T): StateProperty<T> = StateProperty(null, initial)

/**
 * An entity that draws itself. [render] is called every time a frame is produced and returns a
 * fresh element tree, exactly like GPUI's `Render::render`:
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
 */
abstract class View : Entity() {
    abstract fun render(): Element
}

/** Process-wide runtime: keeps track of open windows so state changes can redraw them. */
object Kpui {
    @Volatile private var windows: List<Window> = emptyList()

    internal fun register(window: Window) { windows = windows + window }
    internal fun unregister(window: Window) { windows = windows - window }

    /** Schedules a new frame for every open window. Safe to call from any thread. */
    fun invalidate() {
        for (window in windows) window.requestFrame()
    }
}
