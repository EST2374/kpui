package java.text

/** Takes letters and their accents apart or puts them together, as Unicode says; the browser knows how. */
object Normalizer {
    enum class Form { NFD, NFC, NFKD, NFKC }

    fun normalize(text: CharSequence, form: Form): String = jsNormalize(text.toString(), form.name)
}

private fun jsNormalize(text: String, form: String): String = js("text.normalize(form)")
