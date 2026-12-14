package dev.balaji.moonrose.trainfree.db

import androidx.room.RoomOpenDelegate
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Migration22To23Test {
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
    fun v23OpenDelegateMatchesExportedSchemaVersionAndHash() {
        val method = AppDatabase_Impl::class.java.getDeclaredMethod("createOpenDelegate")
        method.isAccessible = true
        val delegate = method.invoke(AppDatabase_Impl()) as RoomOpenDelegate

        assertEquals(23, delegate.version)
        assertEquals("e91990183ccc161a28b7f930f9ebbc05", delegate.identityHash)
    }

    @Test
    fun migration22To23AddsSupersetGroupColumns() {
        val connection = RecordingSQLiteConnection()
        assertEquals(22, MIGRATION_22_23.startVersion)
        assertEquals(23, MIGRATION_22_23.endVersion)

        MIGRATION_22_23.migrate(connection)

        assertEquals(2, connection.executedSql.size)
        assertTrue(connection.executedSql[0].contains("ALTER TABLE `work_sets` ADD COLUMN `superset_group` INTEGER"))
        assertTrue(connection.executedSql[1].contains("ALTER TABLE `workout_session_details` ADD COLUMN `superset_group` INTEGER"))
    }
}
