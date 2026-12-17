package com.androidscan.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "scans")
data class ScanEntity(
    @PrimaryKey val localId: String,
    val serverId: String?,
    val title: String,
    val preset: String,
    val status: String,
    val progress: Int = 0,
    val error: String? = null,
    val artifactUrl: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Dao
interface ScanDao {
    @Query("SELECT * FROM scans ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<ScanEntity>>

    @Query("SELECT * FROM scans WHERE localId = :localId LIMIT 1")
    suspend fun getById(localId: String): ScanEntity?

    @Query("SELECT * FROM scans WHERE status NOT IN ('done', 'failed')")
    suspend fun getActive(): List<ScanEntity>

    @Upsert
    suspend fun upsert(scan: ScanEntity)
}

@Database(entities = [ScanEntity::class], version = 1, exportSchema = false)
abstract class ScanDatabase : RoomDatabase() {
    abstract fun scanDao(): ScanDao

    companion object {
        @Volatile
        private var instance: ScanDatabase? = null

        fun get(context: Context): ScanDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    ScanDatabase::class.java,
                    "androidscan.db",
                ).build().also { instance = it }
            }
    }
}
