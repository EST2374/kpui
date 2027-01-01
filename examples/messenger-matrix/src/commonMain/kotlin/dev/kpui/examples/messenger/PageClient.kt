package dev.kpui.examples.messenger

import de.connect2x.trixnity.client.MatrixClient
import de.connect2x.trixnity.client.ModuleFactory
import de.connect2x.trixnity.client.notification.createNotificationModule
import de.connect2x.trixnity.client.store.NotificationStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.merge

/*
 * What Trixnity's client needs to live in a browser's database.
 *
 * A browser ends a write to its database as soon as the write waits for anything but itself.
 * Trixnity 5.13 removes a room's notifications in a write and reads all of them beside it when it
 * has not got them in memory, as after a start (`NotificationStore.deleteNotificationsByRoomId`).
 * The write is over when the answer comes, its next step fails, and that ends the whole client:
 * nothing arrives any more, and the next start fails in the same place.
 */

/**
 * Trixnity's [parts] without the one that works out notifications. It is the one that removes
 * them once a chat is read, which is the first thing to happen in a page that is opened for
 * something new. Nothing here asks it for anything: the chat counts what is unread itself.
 */
internal fun withoutNotifications(parts: List<ModuleFactory>): List<ModuleFactory> {
    val rest = parts.filter { it != ::createNotificationModule }
    // A client that has the part after all would fail later, somewhere that says nothing of this.
    check(rest.size == parts.size - 1) { "Trixnity's notification module is not among its parts" }
    return rest
}

/**
 * Keeps the notifications that [client]'s store has in memory until it is cancelled. Leaving a
 * chat removes its notifications too, and that is safe where nothing has to be read for it: the
 * store lets go of none as long as somebody listens.
 */
internal suspend fun holdNotifications(client: MatrixClient) {
    val store = client.di.get<NotificationStore>()
    merge(store.getAll(), store.getAllUpdates()).collect()
}

/**
 * Waits for the [life] of a client and fails when it is over. One part of Trixnity's client that
 * fails ends all of it, and it tells nobody: the chats would stand still, as if nobody wrote.
 */
internal suspend fun failWhenOver(life: Job): Nothing {
    life.join()
    throw ClientEnded()
}

/** Trixnity's client ended by itself. A new one reads everything again. */
internal class ClientEnded : Exception("The chat's client ended by itself")
