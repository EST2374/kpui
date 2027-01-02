package dev.kpui.android

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import dev.kpui.PickFilesAnswer
import dev.kpui.PickFilesRequest
import dev.kpui.PickedFile
import dev.kpui.SharedFile
import dev.kpui.ShareFilesRequest
import dev.kpui.Kpui
import dev.kpui.onReadThread
import dev.kpui.safeName
import dev.kpui.uniqueName
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Builds a [PickedFile] of [uri], as the system's pickers and sharers answer with one: its name,
 * size and type from the file's metadata, its bytes read when [PickedFile.read] asks for them.
 */
internal fun pickedFile(resolver: ContentResolver, uri: Uri): PickedFile {
    var name: String? = null
    var size: Long? = null
    try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                name = cursor.getString(0)
                if (!cursor.isNull(1)) size = cursor.getLong(1)
            }
        }
    } catch (e: RuntimeException) {
        // A grant that the restart since the pick took away, or another app's provider that
        // fails: name and type stay unknown, the read below fails on its own when the app comes
        // to it.
    }
    return PickedFile(
        name ?: uri.lastPathSegment.orEmpty().substringAfterLast('/'),
        size,
        try {
            resolver.getType(uri)
        } catch (e: RuntimeException) {
            null
        },
    ) {
        onReadThread {
            resolver.openInputStream(uri)?.use { stream -> stream.readBytes() }
                ?: throw IOException("The file would not open: $uri")
        }
    }
}

/** [pickedFile] for the several URIs a pick or a share answers with, in their order. */
internal fun pickedFiles(resolver: ContentResolver, uris: List<Uri>): List<PickedFile> = uris.map { pickedFile(resolver, it) }

/**
 * What a file picker's result was: the URIs its intent carries (one in [Intent.getData], more
 * in the clip data of [Intent.EXTRA_ALLOW_MULTIPLE]) as [PickedFile]s, or none when the user
 * cancelled.
 */
internal fun pickAnswer(resolver: ContentResolver, resultCode: Int, data: Intent?): PickFilesAnswer {
    if (resultCode != android.app.Activity.RESULT_OK || data == null) return PickFilesAnswer.None
    return PickFilesAnswer(pickedFiles(resolver, urisOf(data)))
}

/** The URIs of a picker's or a share's intent: the one in `data`, and the clip data's beside it. */
internal fun urisOf(data: Intent): List<Uri> {
    val uris = ArrayList<Uri>()
    data.data?.let { uris += it }
    data.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris += it } }
    return uris
}

/** The intent of the system's document picker for [request]; files only, none openable outside. */
internal fun pickIntent(request: PickFilesRequest): Intent =
    Intent(Intent.ACTION_OPEN_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType("*/*")
        .apply {
            if (request.types.isNotEmpty()) putExtra(Intent.EXTRA_MIME_TYPES, request.types.toTypedArray())
            if (request.multiple) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }

/**
 * Answers [request] by staging the files into the cache and handing their URIs to the share
 * sheet, which the user sends or leaves. The bytes are read and written off the UI thread; the
 * sheet opens when they are in. Nothing answers where staging fails or no app takes files: as
 * the request's fallback says, nothing is shared.
 */
internal fun share(context: Context, request: ShareFilesRequest, answer: (Any?) -> Unit) {
    staging.launch {
        val uris = try {
            stage(context, request.files)
        } catch (e: Exception) {
            // A file that cannot be read (a picked file whose grant ran out: SecurityException)
            // or written: nothing is shared, and the app stays up.
            withContext(Kpui.uiDispatcher) { answer(Unit) }
            return@launch
        }
        withContext(Kpui.uiDispatcher) {
            openShareSheet(context, uris, request.files, request.subject)
            answer(Unit)
        }
    }
}

/** Where staged files wait to be shared; the cache's own cleaning takes them in the end. */
private val staging = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** The folder of the cache staged files of one share wait in, under [KpuiShareProvider]'s reach. */
internal const val STAGED = "kpui-share"

/** Writes [files] into a folder of its own in the cache; answers the URIs to hand out. */
private suspend fun stage(context: Context, files: List<SharedFile>): List<Uri> {
    val root = File(context.cacheDir, STAGED)
    // Leftovers of shares whose reader is long done: a day after staging, a receiver has read.
    val kept = 24 * 60 * 60 * 1000L
    for (old in root.listFiles() ?: emptyArray()) if (old.lastModified() < System.currentTimeMillis() - kept) old.deleteRecursively()
    val folder = File(root, UUID.randomUUID().toString()).apply { mkdirs() }
    val taken = HashSet<String>()
    return files.map { file ->
        // The name may come from another app (a file shared to this one and passed on): only
        // its last part counts, so it stays inside the folder, and two of the same name do not
        // overwrite each other.
        val name = uniqueName(safeName(file.name), taken)
        File(folder, name).writeBytes(file.read())
        KpuiShareProvider.uriOf(context, folder.name, name)
    }
}


/** Opens the system's share sheet for [uris]; nothing answers where no app takes files. */
private fun openShareSheet(context: Context, uris: List<Uri>, files: List<SharedFile>, subject: String?) {
    val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    send.type = files.map { it.type }.filterNotNull().distinct().singleOrNull() ?: "*/*"
    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The sheet grants and previews what the clip data carries too, as a many-file share needs.
    send.clipData = ClipData.newRawUri("", uris[0]).apply { for (uri in uris.drop(1)) addItem(ClipData.Item(uri)) }
    if (context !is android.app.Activity) send.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(Intent.createChooser(send, subject))
    } catch (e: ActivityNotFoundException) {
        // Nothing takes files: there is nothing to share with.
    }
}

/**
 * What another app hands to the app, read from the intent its activity receives.
 */
object AndroidFiles {
    /**
     * The files another app hands to the app, as [PickedFile]s: the one an "open with" is about
     * ([Intent.ACTION_VIEW]), or what was shared with [Intent.ACTION_SEND] or
     * [Intent.ACTION_SEND_MULTIPLE] in [Intent.EXTRA_STREAM] (or, from senders that only set
     * it, the intent's clip data), as the app's activity receives it in `onCreate` and
     * `onNewIntent`. Shares of text only, and intents that share nothing, answer an empty list;
     * the text is the app's to read from the intent itself.
     *
     * Of a share only what may be another app's counts: a `content` address of a provider that is
     * not this app's own. The file is read with this app's rights, so a path, or an address of its
     * own provider, would have it open what only it may read. Whether the sender itself may read
     * the address is known to the activity alone, from Android 15 on: an app that keeps or passes
     * on what it is given asks its `initialCaller`, in `onNewIntent` its `currentCaller`.
     */
    fun received(intent: Intent): List<PickedFile> {
        val streams = when (intent.action) {
            // A link opens an app too; only what a provider or the file system has is a file.
            Intent.ACTION_VIEW -> return files(listOfNotNull(intent.data?.takeIf { it.scheme == "content" || it.scheme == "file" }))
            Intent.ACTION_SEND -> listOfNotNull(streamOf(intent))
            Intent.ACTION_SEND_MULTIPLE -> streamsOf(intent)
            else -> return emptyList()
        }
        val clip = intent.clipData
        val uris = streams.ifEmpty {
            if (clip == null) emptyList() else (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        }
        return files(uris.filter(::isAnothers))
    }

    private fun isAnothers(uri: Uri): Boolean {
        val context = KpuiInitProvider.context ?: return false
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return false
        // "10@authority" is the same provider for another user of the phone.
        val authority = uri.authority?.substringAfterLast('@') ?: return false
        return context.packageManager.resolveContentProvider(authority, 0)?.packageName != context.packageName
    }

    private fun files(uris: List<Uri>): List<PickedFile> {
        val resolver = KpuiInitProvider.context?.contentResolver ?: return emptyList()
        return pickedFiles(resolver, uris)
    }
}

// The typed getters came with Android 13; below it the untyped ones are the only ones there.
private fun streamOf(intent: Intent): Uri? =
    if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
    else @Suppress("DEPRECATION") (intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)

private fun streamsOf(intent: Intent): List<Uri> =
    if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
    else @Suppress("DEPRECATION") intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
