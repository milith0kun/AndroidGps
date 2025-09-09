package com.example.gpsandroid.database

import androidx.room.*

/**
 * DAO para operaciones de base de datos de ubicaciones
 */
@Dao
interface LocationDao {
    
    /**
     * Insertar una nueva ubicación
     */
    @Insert
    suspend fun insertLocation(location: LocationEntity): Long
    
    /**
     * Obtener todas las ubicaciones no sincronizadas
     */
    @Query("SELECT * FROM locations WHERE isSynced = 0 ORDER BY timestamp ASC")
    suspend fun getUnsyncedLocations(): List<LocationEntity>
    
    /**
     * Marcar ubicaciones como sincronizadas
     */
    @Query("UPDATE locations SET isSynced = 1 WHERE id IN (:locationIds)")
    suspend fun markAsSynced(locationIds: List<Long>)
    
    /**
     * Obtener el número de ubicaciones no sincronizadas
     */
    @Query("SELECT COUNT(*) FROM locations WHERE isSynced = 0")
    suspend fun getUnsyncedCount(): Int
    
    /**
     * Eliminar ubicaciones sincronizadas más antiguas que X días
     */
    @Query("DELETE FROM locations WHERE isSynced = 1 AND createdAt < :cutoffTime")
    suspend fun deleteOldSyncedLocations(cutoffTime: Long)
    
    /**
     * Obtener todas las ubicaciones (para debug)
     */
    @Query("SELECT * FROM locations ORDER BY timestamp DESC LIMIT 100")
    suspend fun getAllLocations(): List<LocationEntity>
    
    /**
     * Eliminar todas las ubicaciones (para debug)
     */
    @Query("DELETE FROM locations")
    suspend fun deleteAllLocations()
}