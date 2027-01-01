package dev.kpui.examples.apps.installer

import dev.kpui.examples.apps.SaidException
import dev.kpui.examples.apps.weather.Json

/** The released apps in the order they go out (docs/UPDATES-ROADMAP.md, "Which apps go first"). */
internal val RELEASE_ORDER = listOf("launcher", "calculator", "clock", "photos", "calendar", "maps", "notes")

/** A file the index names, by its path below the repository, its hash and its size. */
internal data class IndexFile(val name: String, val sha256: String, val size: Long?)

internal data class IndexedApp(val app: OfferedApp, val apk: IndexFile, val icon: IndexFile?)

/**
 * The apps of an F-Droid `index-v2.json`, each in its newest version, with the English texts
 * (or the first language there is). Their icons are not read here; [IndexedApp.icon] says where.
 */
internal fun parseIndexV2(text: String): List<IndexedApp> {
    val root = Json.parse(text) as? Map<*, *> ?: throw SaidException("The repository's index cannot be read")
    val packages = root["packages"] as? Map<*, *> ?: return emptyList()
    return packages.mapNotNull { (id, value) ->
        val pkg = value as? Map<*, *> ?: return@mapNotNull null
        val metadata = pkg["metadata"] as? Map<*, *> ?: emptyMap<String, Any?>()
        val newest = (pkg["versions"] as? Map<*, *>)?.values?.mapNotNull { it as? Map<*, *> }
            ?.maxByOrNull { ((it["manifest"] as? Map<*, *>)?.get("versionCode") as? Double) ?: -1.0 }
            ?: return@mapNotNull null
        val manifest = newest["manifest"] as? Map<*, *> ?: return@mapNotNull null
        val apk = fileOf(newest["file"]) ?: return@mapNotNull null
        val icon = fileOf(localized(metadata["icon"]))
        IndexedApp(
            OfferedApp(
                id = id as String,
                name = localized(metadata["name"]) as? String ?: id,
                summary = localized(metadata["summary"]) as? String ?: "",
                versionName = manifest["versionName"] as? String ?: "",
                versionCode = (manifest["versionCode"] as? Double)?.toLong() ?: 0L,
                icon = null,
                size = apk.size,
            ),
            apk,
            icon,
        )
    }.sortedBy { RELEASE_ORDER.indexOf(it.app.id.removePrefix("dev.kpui.")).let { at -> if (at < 0) Int.MAX_VALUE else at } }
}

private fun localized(value: Any?): Any? {
    val map = value as? Map<*, *> ?: return null
    return map["en-US"] ?: map["en"] ?: map.values.firstOrNull()
}

internal fun fileOf(value: Any?): IndexFile? {
    val map = value as? Map<*, *> ?: return null
    val name = map["name"] as? String ?: return null
    val sha = map["sha256"] as? String ?: return null
    return IndexFile(name, sha.lowercase(), (map["size"] as? Double)?.toLong())
}
