package dev.kpui.skin

/** One file for [zip]: [packed] is what is in the archive of it, and each of the numbers can be a lie. */
class Zipped(
    val name: String,
    val content: ByteArray,
    val packed: ByteArray = content,
    val method: Int = 0,
    val flags: Int = 0,
    val size: Long = content.size.toLong(),
    val packedSize: Long = packed.size.toLong(),
    val checksum: Int = SkinZip.checksum(content),
    /** The name in the header before the file, where it is another than in the directory. */
    val nameBefore: String = name,
    /** Where the directory says that it begins. */
    val at: Long? = null,
) {
    constructor(name: String, text: String) : this(name, text.encodeToByteArray())
}

private class Bytes {
    private val out = ArrayList<Byte>()
    val size: Int get() = out.size
    fun number(value: Long, count: Int) = apply { for (i in 0 until count) out.add((value shr (8 * i)).toByte()) }
    fun bytes(bytes: ByteArray) = apply { for (byte in bytes) out.add(byte) }
    fun all() = out.toByteArray()
}

/** A ZIP file with [files] in it, as an honest tool would write it if what each says of itself were true. */
fun zip(vararg files: Zipped, comment: String = "", count: Int = files.size, disk: Int = 0): ByteArray {
    val out = Bytes()
    val starts = files.map { file ->
        out.size.also {
            out.number(0x04034b50, 4).number(20, 2).number(file.flags.toLong(), 2).number(file.method.toLong(), 2).number(0, 4)
            out.number(file.checksum.toLong(), 4).number(file.packedSize, 4).number(file.size, 4)
            out.number(file.nameBefore.encodeToByteArray().size.toLong(), 2).number(0, 2).bytes(file.nameBefore.encodeToByteArray()).bytes(file.packed)
        }
    }
    val directory = out.size
    for ((i, file) in files.withIndex()) {
        out.number(0x02014b50, 4).number(20, 2).number(20, 2).number(file.flags.toLong(), 2).number(file.method.toLong(), 2).number(0, 4)
        out.number(file.checksum.toLong(), 4).number(file.packedSize, 4).number(file.size, 4)
        out.number(file.name.encodeToByteArray().size.toLong(), 2).number(0, 2).number(0, 2).number(0, 2).number(0, 2).number(0, 4)
        out.number(file.at ?: starts[i].toLong(), 4).bytes(file.name.encodeToByteArray())
    }
    val end = out.size
    out.number(0x06054b50, 4).number(disk.toLong(), 2).number(disk.toLong(), 2).number(count.toLong(), 2).number(count.toLong(), 2)
    out.number((end - directory).toLong(), 4).number(directory.toLong(), 4).number(comment.length.toLong(), 2).bytes(comment.encodeToByteArray())
    return out.all()
}
