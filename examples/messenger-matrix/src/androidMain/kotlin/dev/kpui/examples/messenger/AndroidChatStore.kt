package dev.kpui.examples.messenger

import android.content.Context
import android.database.sqlite.SQLiteDatabaseCorruptException
import androidx.room3.Room
import androidx.room3.RoomDatabase
import de.connect2x.trixnity.client.store.repository.room.TrixnityRoomDatabase
import net.zetetic.database.DatabaseErrorHandler
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteNotADatabaseException
import net.zetetic.database.sqlcipher.driver.SQLCipherDriver
import okio.FileSystem
import java.io.File

/**
 * The [ChatStore] of the phone: a database of SQLCipher's among the app's files that no backup
 * takes along, since the key in Android's Keystore would not come with it.
 */
fun AndroidChatStore(context: Context): ChatStore =
    PhoneChatStore(context.applicationContext, File(context.noBackupFilesDir, "chats/chats.db"))

private class PhoneChatStore(private val context: Context, private val file: File) : DatabaseChatStore(file.path) {
    override val system get() = FileSystem.SYSTEM

    init {
        System.loadLibrary("sqlcipher")
    }

    override fun opens(key: ByteArray): Boolean {
        file.parentFile?.mkdirs()
        if (!file.exists()) return true
        return try {
            SQLiteDatabase.openDatabase(file.path, passphrase(key), null, SQLiteDatabase.OPEN_READWRITE, KEEPS_FILE, null).close()
            true
        } catch (_: SQLiteNotADatabaseException) {
            false
        } catch (_: SQLiteDatabaseCorruptException) {
            false
        }
    }

    override fun database(key: ByteArray): RoomDatabase.Builder<TrixnityRoomDatabase> =
        Room.databaseBuilder<TrixnityRoomDatabase>(context, file.path).setDriver(SQLCipherDriver(passphrase(key), null, KEEPS_FILE, true))

    override fun remove() {
        SQLiteDatabase.deleteDatabase(file)
        // Room's, for the time it opens the file.
        File(file.path + ".lck").delete()
    }

    private companion object {
        // By itself it deletes a damaged file while it is in use; here that happens before it is opened.
        val KEEPS_FILE = DatabaseErrorHandler { _, _ -> }

        // How SQLCipher takes a key as it is, instead of making one of a password, which takes long.
        fun passphrase(key: ByteArray): ByteArray =
            key.joinToString("", "x'", "'") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }.encodeToByteArray()
    }
}
