package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "session_history")
data class SessionEntity(
    @androidx.room.PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val startedAtEpochMs: Long,
    val endedAtEpochMs: Long,
    val durationMs: Long,
    val outcome: String,
    val controlMode: String,
    val verifiedScore: Int?,
    val averageConfidence: Float,
    val framesAnalyzed: Int,
    val gesturesSent: Int,
)

@Dao
interface SessionDao {
    @Query("SELECT * FROM session_history ORDER BY startedAtEpochMs DESC LIMIT 200")
    fun observeAll(): Flow<List<SessionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: SessionEntity): Long

    @Query("DELETE FROM session_history")
    suspend fun deleteAll()
}

@Database(
    entities = [SessionEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class SessionDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao

    companion object {
        private const val DB_NAME = "drago_dino_sessions.db"

        @Volatile
        private var instance: SessionDatabase? = null

        fun getInstance(context: Context): SessionDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SessionDatabase::class.java,
                    DB_NAME,
                ).build().also { instance = it }
            }
        }
    }
}
