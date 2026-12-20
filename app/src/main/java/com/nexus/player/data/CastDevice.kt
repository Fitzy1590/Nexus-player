package com.nexus.player.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Remembered cast target (SPEC §24 C1). Added in DB v3. */
@Entity(tableName = "cast_device")
data class CastDeviceEntity(
    @PrimaryKey @ColumnInfo(name = "device_id") val deviceId: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "ip_address") val ipAddress: String,
    val port: Int,
    @ColumnInfo(name = "last_connected_timestamp") val lastConnectedTimestamp: Long,
    @ColumnInfo(name = "is_favorite") val isFavorite: Boolean,
    /** Pairing token from the TV; never log. */
    @ColumnInfo(name = "pair_token") val pairToken: String? = null,
)

@Dao
interface CastDeviceDao {
    @Query("SELECT * FROM cast_device ORDER BY is_favorite DESC, last_connected_timestamp DESC")
    fun observe(): Flow<List<CastDeviceEntity>>

    @Query("SELECT * FROM cast_device WHERE device_id = :id")
    suspend fun get(id: String): CastDeviceEntity?

    @Upsert
    suspend fun upsert(d: CastDeviceEntity)

    /** A rescan found the same device on a new address: keep favourite and token. */
    @Query("UPDATE cast_device SET ip_address = :ip, port = :port, display_name = :name WHERE device_id = :id")
    suspend fun updateAddress(id: String, ip: String, port: Int, name: String)

    @Query("DELETE FROM cast_device WHERE device_id = :id")
    suspend fun forget(id: String)
}
