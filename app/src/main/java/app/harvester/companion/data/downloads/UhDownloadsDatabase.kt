package app.harvester.companion.data.downloads

import android.content.Context
import android.os.Environment
import androidx.annotation.VisibleForTesting
import androidx.paging.DataSource
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import mozilla.components.browser.state.state.content.DownloadState

// --- Section: UhDownloadEntity ---

@Entity(tableName = "downloads")
internal data class UhDownloadEntity(
    @PrimaryKey @ColumnInfo(name = "id") var id: String,
    @ColumnInfo(name = "url") var url: String,
    @ColumnInfo(name = "file_name") var fileName: String?,
    @ColumnInfo(name = "content_type") var contentType: String?,
    @ColumnInfo(name = "content_length") var contentLength: Long?,
    @ColumnInfo(name = "status") var status: DownloadState.Status,
    @ColumnInfo(name = "directory_path") var directoryPath: String,
    @ColumnInfo(name = "created_at") var createdAt: Long,
    @ColumnInfo(name = "etag") val etag: String?,
) {

    internal fun toDownloadState(): DownloadState {
        return DownloadState(
            url,
            fileName,
            contentType,
            contentLength,
            currentBytesCopied = 0,
            status = status,
            userAgent = null,
            directoryPath = directoryPath,
            referrerUrl = null,
            skipConfirmation = false,
            id = id,
            sessionId = null,
            createdTime = createdAt,
            etag = etag,
        )
    }
}

internal fun DownloadState.toUhDownloadEntity(): UhDownloadEntity {
    val isDataURL = url.startsWith("data:")
    val sanitizedURL = if (isDataURL) "" else url

    return UhDownloadEntity(
        id,
        sanitizedURL,
        fileName,
        contentType,
        contentLength,
        status = status,
        directoryPath = directoryPath,
        createdAt = createdTime,
        etag = etag,
    )
}

// --- Section: UhDownloadDao ---

@Dao
internal interface UhDownloadDao {

    @Insert suspend fun insert(entity: UhDownloadEntity): Long

    @Update suspend fun update(entity: UhDownloadEntity)

    @Query("SELECT * FROM downloads ORDER BY created_at DESC") fun getDownloads(): Flow<List<UhDownloadEntity>>

    @Query("SELECT * FROM downloads ORDER BY created_at DESC") suspend fun getDownloadsList(): List<UhDownloadEntity>

    @Delete suspend fun delete(entity: UhDownloadEntity)

    @Query("DELETE FROM downloads") suspend fun deleteAllDownloads()

    @Query("SELECT * FROM downloads ORDER BY created_at DESC")
    fun getDownloadsPaged(): DataSource.Factory<Int, UhDownloadEntity>
}

// --- Section: UhDownloadsDatabase ---

@Database(entities = [UhDownloadEntity::class], version = 6)
@TypeConverters(UhStatusConverter::class)
internal abstract class UhDownloadsDatabase : RoomDatabase() {
    abstract fun downloadDao(): UhDownloadDao

    companion object {
        @Volatile private var instance: UhDownloadsDatabase? = null

        @Synchronized
        fun get(context: Context): UhDownloadsDatabase {
            instance?.let { return it }

            return Room.databaseBuilder(
                context.applicationContext,
                UhDownloadsDatabase::class.java,
                "uh_downloads_database",
            )
            .addMigrations(
                UhMigrations.migration_1_2,
                UhMigrations.migration_2_3,
                UhMigrations.migration_3_4,
                UhMigrations.migration_4_5,
                UhMigrations.migration_5_6,
            )
            .build()
            .also { instance = it }
        }
    }
}

@Suppress("MaxLineLength", "MagicNumber")
internal object UhMigrations {
    val migration_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN is_private INTEGER NOT NULL DEFAULT 0")
        }
    }
    
    val migration_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE temp_downloads (`id` TEXT NOT NULL, `url` TEXT NOT NULL, `file_name` TEXT, `content_type` TEXT, `content_length` INTEGER, `status` INTEGER NOT NULL, `destination_directory` TEXT NOT NULL, `created_at` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("INSERT INTO temp_downloads (id,url,file_name,content_type,content_length,status,destination_directory,created_at) SELECT id,url,file_name,content_type,content_length,status,destination_directory,created_at FROM downloads where is_private = 0")
            db.execSQL("DROP TABLE downloads")
            db.execSQL("ALTER TABLE temp_downloads RENAME TO downloads")
        }
    }

    val migration_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("UPDATE downloads SET url='' WHERE url LIKE 'data:%' ")
        }
    }

    val migration_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN etag TEXT")
        }
    }
    
    val migration_5_6 = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            val publicDownloadsPath = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path
            db.execSQL("CREATE TABLE downloads_new ( `id` TEXT NOT NULL, `url` TEXT NOT NULL, `file_name` TEXT, `content_type` TEXT, `content_length` INTEGER, `status` INTEGER NOT NULL, `directory_path` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `etag` TEXT, PRIMARY KEY(`id`))")
            db.execSQL(
                "INSERT INTO downloads_new (id, url, file_name, content_type, content_length, status, directory_path, created_at, etag) SELECT id, url, file_name, content_type, content_length, status, ?, created_at, etag FROM downloads",
                arrayOf<Any>(publicDownloadsPath),
            )
            db.execSQL("DROP TABLE downloads")
            db.execSQL("ALTER TABLE downloads_new RENAME TO downloads")
        }
    }
}

@Suppress("unused")
internal class UhStatusConverter {
    private val statusArray = DownloadState.Status.entries.toTypedArray()

    @TypeConverter
    fun toInt(status: DownloadState.Status): Int {
        return status.id
    }

    @TypeConverter
    fun toStatus(index: Int): DownloadState.Status? {
        return statusArray.find { it.id == index }
    }
}

// --- Section: UhDownloadStorage ---

class UhDownloadStorage(context: Context) {

    @VisibleForTesting internal var database: Lazy<UhDownloadsDatabase> = lazy { UhDownloadsDatabase.get(context) }
    private val downloadDao by lazy { database.value.downloadDao() }

    suspend fun add(download: DownloadState) {
        downloadDao.insert(download.toUhDownloadEntity())
    }

    fun getDownloads(): Flow<List<DownloadState>> {
        return downloadDao.getDownloads().map { list ->
            list.map { entity -> entity.toDownloadState() }
        }
    }

    suspend fun getDownloadsList(): List<DownloadState> {
        return downloadDao.getDownloadsList().map { entity -> entity.toDownloadState() }
    }

    fun getDownloadsPaged(): DataSource.Factory<Int, DownloadState> =
        downloadDao.getDownloadsPaged().map { entity -> entity.toDownloadState() }

    suspend fun remove(download: DownloadState) {
        downloadDao.delete(download.toUhDownloadEntity())
    }

    suspend fun update(download: DownloadState) {
        downloadDao.update(download.toUhDownloadEntity())
    }

    suspend fun removeAllDownloads() {
        downloadDao.deleteAllDownloads()
    }

    companion object {
        fun isSameDownload(first: DownloadState, second: DownloadState): Boolean {
            return first.id == second.id &&
                first.fileName == second.fileName &&
                first.url == second.url &&
                first.contentType == second.contentType &&
                first.contentLength == second.contentLength &&
                first.status == second.status &&
                first.directoryPath == second.directoryPath &&
                first.createdTime == second.createdTime
        }
    }
}
