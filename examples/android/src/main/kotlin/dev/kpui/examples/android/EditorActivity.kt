package dev.kpui.examples.android

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import dev.kpui.android.setKpuiContent
import dev.kpui.editor.model.SafProjectFs
import dev.kpui.editor.ui.EditorView

/**
 * The editor of roadmap track E on a phone (stage EM1): it opens a file through the system's
 * file picker and edits it by touch and with the soft keyboard or a hardware one. A tap places
 * the caret, a long press selects a word, handles and a toolbar edit the selection, two fingers
 * change the font size, and a row of extra keys over the keyboard has Tab, Escape, a latching
 * Ctrl, the arrows, undo and redo and the symbols of code. The picker gives the activity the
 * right to read and write the file for as long as it lives; Save (or Ctrl+S) writes it back. The
 * phone shell of EM2 will keep folders across starts and save when the activity pauses.
 */
class EditorActivity : Activity() {
    private val editor by lazy {
        EditorView(SafProjectFs(contentResolver)).also {
            it.onOpenFile = ::pickFile
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setKpuiContent { editor }
        // A file handed over with a read grant, by an app that starts this activity with one.
        intent.data?.let { editor.open(it.toString()) }
    }

    private fun pickFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            // Source files have no MIME type Android knows (a .kt file is often
            // application/octet-stream), so the picker shows everything.
            .setType("*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        startActivityForResult(intent, REQUEST_OPEN)
    }

    // The Activity Result API that replaces this needs androidx; the examples use the platform only.
    @Deprecated("Activity results")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (requestCode == REQUEST_OPEN && resultCode == RESULT_OK && uri != null) {
            editor.open(uri.toString())
        } else {
            super.onActivityResult(requestCode, resultCode, data)
        }
    }

    private companion object {
        const val REQUEST_OPEN = 1
    }
}
