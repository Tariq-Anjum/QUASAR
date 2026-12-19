package dev.localnotes.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import dev.localnotes.core.model.Folder
import dev.localnotes.core.model.Note
import dev.localnotes.core.model.NoteType
import dev.localnotes.core.model.Tags
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "notes", indices = [Index("folderId"), Index("updatedAt"), Index("type")])
data class NoteEntity(
    @PrimaryKey val id: String,
    val type: String,
    val title: String,
    val body: String,
    val data: String,
    val folderId: String?,
    /** Stored as ",tag1,tag2," so a single LIKE finds one tag. */
    val tags: String,
    val pinned: Boolean,
    val dueAt: Long?,
    val audioFile: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean,
)

@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val parentId: String?,
    val createdAt: Long,
)

@Entity(tableName = "sync_state", primaryKeys = ["provider", "noteId"])
data class SyncStateEntity(
    val provider: String,
    val noteId: String,
    val rev: String,
    val syncedUpdatedAt: Long,
    val hash: String,
)

fun NoteEntity.toModel() = Note(
    id = id, type = NoteType.fromKey(type), title = title, body = body, data = data,
    folderId = folderId, tags = Tags.decode(tags), pinned = pinned, dueAt = dueAt,
    audioFile = audioFile, createdAt = createdAt, updatedAt = updatedAt, deleted = deleted,
)

fun Note.toEntity() = NoteEntity(
    id = id, type = type.key, title = title, body = body, data = data, folderId = folderId,
    tags = Tags.encode(tags), pinned = pinned, dueAt = dueAt, audioFile = audioFile,
    createdAt = createdAt, updatedAt = updatedAt, deleted = deleted,
)

fun FolderEntity.toModel() = Folder(id, name, parentId, createdAt)
fun Folder.toEntity() = FolderEntity(id, name, parentId, createdAt)

@Dao
interface NoteDao {
    /**
     * The main list. Every filter is optional: pass null (or false / empty) to skip it.
     * Pinned notes come first, then the most recently changed.
     */
    @Query(
        """
        SELECT * FROM notes
        WHERE deleted = 0
          AND (:folderId IS NULL OR folderId = :folderId)
          AND (:type IS NULL OR type = :type)
          AND (:tag IS NULL OR tags LIKE '%,' || :tag || ',%')
          AND (:pinnedOnly = 0 OR pinned = 1)
          AND (:query = '' OR title LIKE '%' || :query || '%' ESCAPE '\'
               OR body LIKE '%' || :query || '%' ESCAPE '\'
               OR tags LIKE '%' || :query || '%' ESCAPE '\'
               OR data LIKE '%' || :query || '%' ESCAPE '\')
        ORDER BY pinned DESC, updatedAt DESC
        """
    )
    fun observe(query: String, folderId: String?, type: String?, tag: String?, pinnedOnly: Boolean): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE deleted = 1 AND (title != '' OR body != '' OR data != '' OR audioFile IS NOT NULL) ORDER BY updatedAt DESC")
    fun observeTrash(): Flow<List<NoteEntity>>

    @Query("SELECT tags FROM notes WHERE deleted = 0 AND tags != ''")
    fun observeTagStrings(): Flow<List<String>>

    @Query("SELECT * FROM notes WHERE id = :id")
    suspend fun get(id: String): NoteEntity?

    @Query("SELECT * FROM notes WHERE id = :id")
    fun observeOne(id: String): Flow<NoteEntity?>

    @Query("SELECT * FROM notes")
    suspend fun all(): List<NoteEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(note: NoteEntity)

    /** Empties notes for good but keeps their "deleted" marker, so the next sync empties the copies too. */
    @Query(
        """
        UPDATE notes SET title = '', body = '', data = '', tags = '', audioFile = NULL, folderId = NULL,
            dueAt = NULL, pinned = 0, deleted = 1, updatedAt = :now
        WHERE id IN (:ids) AND id IN (SELECT noteId FROM sync_state)
        """
    )
    suspend fun wipeSynced(ids: List<String>, now: Long)

    @Query("DELETE FROM notes WHERE id IN (:ids) AND id NOT IN (SELECT noteId FROM sync_state)")
    suspend fun deleteUnsynced(ids: List<String>)

    @Query("SELECT title FROM notes WHERE deleted = 0 AND title != '' ORDER BY updatedAt DESC LIMIT 250")
    suspend fun recentTitles(): List<String>

    @Query("SELECT audioFile FROM notes WHERE audioFile IS NOT NULL")
    suspend fun audioFiles(): List<String>

    @Query("UPDATE notes SET folderId = NULL, updatedAt = :now WHERE folderId = :folderId")
    suspend fun clearFolder(folderId: String, now: Long)

    @Query("SELECT id FROM notes WHERE deleted = 1 AND updatedAt < :cutoff AND (title != '' OR body != '' OR data != '' OR audioFile IS NOT NULL)")
    suspend fun oldTrash(cutoff: Long): List<String>

    @Query("SELECT * FROM notes WHERE deleted = 0 AND dueAt IS NOT NULL")
    suspend fun withDueDate(): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE deleted = 0 AND dueAt IS NOT NULL")
    fun observeWithDueDate(): Flow<List<NoteEntity>>
}

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders")
    suspend fun all(): List<FolderEntity>

    @Query("SELECT * FROM folders WHERE id = :id")
    suspend fun get(id: String): FolderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(folder: FolderEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun putIfAbsent(folder: FolderEntity)

    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun delete(id: String)

    @Query("UPDATE folders SET parentId = :newParent WHERE parentId = :oldParent")
    suspend fun reparent(oldParent: String, newParent: String?)
}

@Dao
interface SyncStateDao {
    @Query("SELECT * FROM sync_state WHERE provider = :provider")
    suspend fun forProvider(provider: String): List<SyncStateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(state: SyncStateEntity)
}

@Database(
    entities = [NoteEntity::class, FolderEntity::class, SyncStateEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class NotesDatabase : RoomDatabase() {
    abstract fun notes(): NoteDao
    abstract fun folders(): FolderDao
    abstract fun syncState(): SyncStateDao

    companion object {
        fun create(context: Context): NotesDatabase =
            Room.databaseBuilder(context, NotesDatabase::class.java, "notes.db").build()
    }
}
