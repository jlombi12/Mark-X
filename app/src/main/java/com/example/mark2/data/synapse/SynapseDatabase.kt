package com.example.mark2.data.synapse

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase

import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.sqlite.db.SimpleSQLiteQuery

@Entity(
    tableName = "notes_index",
    indices = [Index(value = ["path"], unique = true)]
)
data class NoteIndexEntity(
    @PrimaryKey
    val path: String,
    val title: String,
    val folder: String,
    val mtime: Long,
    val content: String,
    val embedding: String
)

@Fts4(contentEntity = NoteIndexEntity::class)
@Entity(tableName = "notes_fts")
data class NoteFtsEntity(
    val title: String,
    val content: String
)


@Dao
interface SynapseDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNote(note: NoteIndexEntity): Long

    @Query("SELECT mtime FROM notes_index WHERE path = :path LIMIT 1")
    suspend fun getModifiedTime(path: String): Long?

    @Query("DELETE FROM notes_index WHERE path = :path")
    suspend fun deleteNote(path: String): Int

    @Query("DELETE FROM notes_index")
    suspend fun clearAllNotes(): Int

    @Query("SELECT * FROM notes_index")
    suspend fun getAllNotes(): List<NoteIndexEntity>

    @RawQuery
    suspend fun searchFtsRaw(query: SupportSQLiteQuery): List<NoteIndexEntity>
    
    suspend fun searchFts(query: String, limit: Int): List<NoteIndexEntity> {
        val sql = "SELECT notes_index.* FROM notes_index JOIN notes_fts ON notes_index.rowid = notes_fts.rowid WHERE notes_fts MATCH ? LIMIT ?"
        return searchFtsRaw(SimpleSQLiteQuery(sql, arrayOf<Any>(query, limit)))
    }
}

@Database(entities = [NoteIndexEntity::class, NoteFtsEntity::class], version = 3, exportSchema = false)
abstract class SynapseDatabase : RoomDatabase() {
    abstract fun synapseDao(): SynapseDao

    companion object {
        @Volatile
        private var INSTANCE: SynapseDatabase? = null

        fun getDatabase(context: Context): SynapseDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    SynapseDatabase::class.java,
                    "synapse_index.db" // Force internal app SQLite storage
                ).fallbackToDestructiveMigration().build()
                INSTANCE = instance
                instance
            }
        }
    }
}
