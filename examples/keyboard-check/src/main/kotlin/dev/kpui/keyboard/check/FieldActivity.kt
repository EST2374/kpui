package dev.kpui.keyboard.check

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout

/** A field the check types into: what it holds, and when it changed. */
interface CheckedField {
    /** When the text changed (`SystemClock.uptimeMillis`) and its length after each change. */
    val changes: ArrayList<LongArray>

    /** The field's text; read on the main thread. */
    val typed: String
}

/**
 * One plain Android text field, as any app has it, for the keyboard under test to type into.
 * It notes when its text changed and how long it was then, so that [TypingCheck] can tell how
 * long a key took to arrive.
 */
class FieldActivity : Activity(), CheckedField {
    /** The field typed into. */
    lateinit var edit: EditText
        private set

    override val changes = ArrayList<LongArray>()

    override val typed: String get() = edit.text.toString()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        edit = EditText(this)
        edit.inputType = inputTypeOf(intent.getStringExtra(KIND) ?: "text")
        edit.gravity = Gravity.TOP
        edit.textSize = 14f
        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable) {
                synchronized(changes) { changes.add(longArrayOf(SystemClock.uptimeMillis(), s.length.toLong())) }
            }
        })
        val frame = FrameLayout(this)
        frame.fitsSystemWindows = true
        frame.addView(edit, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(frame)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        edit.requestFocus()
    }

    companion object {
        /** The intent's extra that says what kind of field this is, see [inputTypeOf]. */
        const val KIND = "kind"

        /**
         * The field kinds the check knows: `text` (one line of text; a keyboard suggests and
         * corrects), `message` (several lines, sentences capitalised, corrections asked for, as
         * a chat's box), `plain` (text without suggestions), `password`, `email`, `url`, `number`.
         */
        fun inputTypeOf(kind: String): Int = when (kind) {
            "message" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            "plain" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            "password" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            "email" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            "url" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            "number" -> InputType.TYPE_CLASS_NUMBER
            else -> InputType.TYPE_CLASS_TEXT
        }
    }
}
