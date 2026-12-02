package com.emir.gym.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Vucut fotografi kaydi. Dosyalar filesDir/body_photos altinda; burada yalniz dosya adlari tutulur. */
@Entity(tableName = "body_photos", indices = [Index(value = ["epochDay"])])
data class BodyPhoto(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Yerel tarih (epoch day). */
    val epochDay: Long,
    /** FRONT, SIDE, BACK ya da OTHER. */
    val angle: String,
    val fileName: String,
    val thumbName: String,
    val note: String = "",
    val createdAt: Long,
)

data class PhotoFiles(val fileName: String, val thumbName: String)

@Dao
interface BodyPhotoDao {
    @Query("SELECT * FROM body_photos ORDER BY epochDay DESC, id DESC")
    fun observeAll(): Flow<List<BodyPhoto>>

    @Query("SELECT fileName, thumbName FROM body_photos")
    suspend fun fileNames(): List<PhotoFiles>

    @Insert
    suspend fun insert(photo: BodyPhoto): Long

    /** Not, tarih ve aci guncellenir (dosya adlari degismez). Doner: etkilenen satir. */
    @Query("UPDATE body_photos SET epochDay = :epochDay, angle = :angle, note = :note WHERE id = :id")
    suspend fun update(id: Long, epochDay: Long, angle: String, note: String): Int

    @Query("SELECT * FROM body_photos WHERE id = :id")
    suspend fun get(id: Long): BodyPhoto?

    /** Doner: silinen satir (0: kayit zaten yok). */
    @Query("DELETE FROM body_photos WHERE id = :id")
    suspend fun delete(id: Long): Int
}
