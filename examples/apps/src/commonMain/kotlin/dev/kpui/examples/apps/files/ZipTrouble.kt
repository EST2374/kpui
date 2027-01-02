package dev.kpui.examples.apps.files

import dev.kpui.examples.apps.SaidException

/**
 * What keeps a zip file from being unpacked, in words for whoever wanted it, the same wherever the
 * app runs. Each takes the zip's name, and as the cause what the system said, which names headers
 * and streams and is for nobody to read.
 */
object ZipTrouble {
    /** Its content is not what the zip says of it. */
    fun damaged(name: String, cause: Exception? = null) =
        SaidException("“$name” is damaged and cannot be unpacked. If you can, download or copy it again", cause)

    /** It begins as a zip and has no end, as a download that was broken off. */
    fun cutShort(name: String, cause: Exception? = null) =
        SaidException("“$name” ends too early, a part of it is missing. If you can, download or copy it again", cause)

    /** Its content is encrypted. */
    fun locked(name: String, cause: Exception? = null) =
        SaidException("“$name” is locked with a password, and this app cannot unlock it", cause)

    /** It was made smaller in another way than nearly all are. */
    fun unknownPacking(name: String, cause: Exception? = null) =
        SaidException("“$name” is packed in a way this app does not know", cause)

    /** It only has the name of one, or nothing in it. */
    fun notAZip(name: String, cause: Exception? = null) =
        SaidException("“$name” is no zip file this app can open", cause)

    /** A name in it leads out of the folder it is unpacked into. */
    fun leadsOutside(name: String, cause: Exception? = null) =
        SaidException("“$name” holds a file outside its folder, so it was not unpacked", cause)

    /** It holds more than the [most] files and folders that are unpacked. */
    fun tooMany(name: String, most: Int) = SaidException("“$name” holds more than $most files, too many to unpack")

    /** What is in it would fill the storage. */
    fun tooLarge(name: String) = SaidException("“$name” is too large: unpacked, it would leave too little free space")
}
