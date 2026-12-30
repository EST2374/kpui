package dev.kpui.examples.platform

/**
 * Sends [json] to [address] in a `POST` and gives the answer's status. Nothing else goes along but
 * [agent], the program's name: no cookie, and no redirect to somewhere else is followed. Throws an
 * [IOException] when no answer comes, and on Linux and a web page always: neither has requests here
 * yet, and the feedback form, the only one who asks, then offers its other ways.
 */
expect suspend fun postJson(address: String, json: String, agent: String): Int
