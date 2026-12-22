package com.nova.app.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "messages",
    // Индекс по FK: без него Room предупреждает о full table scan
    // при каждом изменении родительской таблицы conversations.
    indices = [Index("conversationId")],
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    val role: String,
    val content: String,
    val createdAt: Long,
    /** Приближённая оценка числа токенов сообщения (см. TokenEstimator). */
    val tokensEstimate: Int = 0,
    /** Время генерации ответа в миллисекундах (0 для сообщений пользователя). */
    val latencyMs: Long = 0,
    /** Оценка ответа: 0 — нет, 1 — нравится, -1 — не нравится. */
    val feedback: Int = 0
)

@Entity(tableName = "memory")
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fact: String,
    val source: String = "user",
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(tableName = "memory_candidates", indices = [Index("createdAt")])
data class MemoryCandidateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fact: String,
    val source: String,
    val confidence: Double,
    val createdAt: Long
)

@Dao
interface ChatDao {

    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    fun observeConversations(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    fun observeMessages(conversationId: Long): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    suspend fun getMessages(conversationId: Long): List<MessageEntity>

    @Query("SELECT * FROM messages ORDER BY conversationId ASC, createdAt ASC")
    suspend fun getAllMessages(): List<MessageEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM conversations WHERE id = :conversationId)")
    suspend fun conversationExists(conversationId: Long): Boolean

    @Insert
    suspend fun insertConversation(conversation: ConversationEntity): Long

    @Insert
    suspend fun insertMessage(message: MessageEntity): Long

    @Query("UPDATE conversations SET updatedAt = :time WHERE id = :id")
    suspend fun touch(id: Long, time: Long)

    @Query("DELETE FROM messages WHERE id = :messageId")
    suspend fun deleteMessage(messageId: Long)

    @Query("UPDATE messages SET feedback = :feedback WHERE id = :messageId")
    suspend fun setMessageFeedback(messageId: Long, feedback: Int)

    @Query("SELECT * FROM memory ORDER BY updatedAt DESC")
    fun observeMemory(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memory ORDER BY updatedAt DESC")
    suspend fun getMemory(): List<MemoryEntity>

    @Insert
    suspend fun insertMemory(memory: MemoryEntity): Long

    @Query("SELECT * FROM memory_candidates ORDER BY confidence DESC, createdAt DESC")
    fun observeMemoryCandidates(): Flow<List<MemoryCandidateEntity>>

    @Query("SELECT * FROM memory_candidates ORDER BY createdAt DESC")
    suspend fun getMemoryCandidates(): List<MemoryCandidateEntity>

    @Query("SELECT * FROM memory_candidates WHERE id = :candidateId LIMIT 1")
    suspend fun getMemoryCandidate(candidateId: Long): MemoryCandidateEntity?

    @Insert
    suspend fun insertMemoryCandidate(candidate: MemoryCandidateEntity): Long

    @Query("DELETE FROM memory_candidates WHERE id = :candidateId")
    suspend fun deleteMemoryCandidate(candidateId: Long)

    @Query("DELETE FROM memory_candidates")
    suspend fun clearMemoryCandidates()

    @Query("DELETE FROM memory WHERE id = :memoryId")
    suspend fun deleteMemory(memoryId: Long)

    @Query("DELETE FROM memory")
    suspend fun clearMemory()

    @Delete
    suspend fun deleteConversation(conversation: ConversationEntity)
}

@Database(
    entities = [ConversationEntity::class, MessageEntity::class, MemoryEntity::class, MemoryCandidateEntity::class],
    version = 5,
    exportSchema = false
)
abstract class NovaDatabase : RoomDatabase() {

    abstract fun chatDao(): ChatDao

    companion object {
        /** v1 -> v2: добавляем индекс messages.conversationId (без потери данных). */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS " +
                        "index_messages_conversationId ON messages(conversationId)"
                )
            }
        }

        /** v2 -> v3: оценка токенов, время ответа и оценка сообщения. */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN tokensEstimate INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE messages ADD COLUMN latencyMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE messages ADD COLUMN feedback INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** v3 -> v4: explicit, user-controlled local memory. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS memory (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "fact TEXT NOT NULL, " +
                        "source TEXT NOT NULL, " +
                        "createdAt INTEGER NOT NULL, " +
                        "updatedAt INTEGER NOT NULL)"
                )
            }
        }

        /** v4 -> v5: candidates need explicit approval before becoming durable memory. */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS memory_candidates (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "fact TEXT NOT NULL, " +
                        "source TEXT NOT NULL, " +
                        "confidence REAL NOT NULL, " +
                        "createdAt INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_memory_candidates_createdAt " +
                        "ON memory_candidates(createdAt)"
                )
            }
        }

        @Volatile
        private var instance: NovaDatabase? = null

        fun get(context: Context): NovaDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NovaDatabase::class.java,
                    "nova.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                    .build()
                    .also { instance = it }
            }
    }
}
