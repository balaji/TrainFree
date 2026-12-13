package dev.balaji.moonrose.trainfree.db

import androidx.room.RoomOpenDelegate
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Migration21To22Test {
    private class RecordingSQLiteConnection : SQLiteConnection {
        val executedSql = mutableListOf<String>()

        override fun inTransaction(): Boolean = false

        override fun prepare(sql: String): SQLiteStatement {
            executedSql += sql
            return object : SQLiteStatement {
                override fun bindBlob(index: Int, value: ByteArray) = Unit
                override fun bindDouble(index: Int, value: Double) = Unit
                override fun bindLong(index: Int, value: Long) = Unit
                override fun bindText(index: Int, value: String) = Unit
                override fun bindNull(index: Int) = Unit
                override fun getBlob(index: Int): ByteArray = ByteArray(0)
                override fun getDouble(index: Int): Double = 0.0
                override fun getLong(index: Int): Long = 0L
                override fun getText(index: Int): String = ""
                override fun isNull(index: Int): Boolean = true
                override fun getColumnCount(): Int = 0
                override fun getColumnName(index: Int): String = ""
                override fun getColumnType(index: Int): Int = 0
                override fun step(): Boolean = false
                override fun reset() = Unit
                override fun clearBindings() = Unit
                override fun close() = Unit
            }
        }

        override fun close() = Unit
    }

    @Test
    fun v22OpenDelegateMatchesExportedSchemaVersionAndHash() {
        val method = AppDatabase_Impl::class.java.getDeclaredMethod("createOpenDelegate")
        method.isAccessible = true
        val delegate = method.invoke(AppDatabase_Impl()) as RoomOpenDelegate

        assertEquals(22, delegate.version)
        assertEquals("977aa9009a46da3af60525b7c2b9d9bd", delegate.identityHash)
    }

    @Test
    fun migration21To22CreatesMarkdownSyncRecordsTable() {
        val connection = RecordingSQLiteConnection()
        assertEquals(21, MIGRATION_21_22.startVersion)
        assertEquals(22, MIGRATION_21_22.endVersion)

        MIGRATION_21_22.migrate(connection)

        assertEquals(1, connection.executedSql.size)
        assertTrue(connection.executedSql[0].contains("CREATE TABLE IF NOT EXISTS `markdown_sync_records`"))
        assertTrue(connection.executedSql[0].contains("REFERENCES `workout_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE"))
    }
}
