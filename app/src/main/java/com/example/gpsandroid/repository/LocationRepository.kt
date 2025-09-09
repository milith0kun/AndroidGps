package com.example.gpsandroid.repository

import android.content.Context
import android.util.Log
import com.example.gpsandroid.database.LocationDatabase
import com.example.gpsandroid.database.LocationEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*

/**
 * Repositorio para manejar el almacenamiento y sincronización de ubicaciones
 */
class LocationRepository(context: Context) {
    
    companion object {
        private const val SERVER_URL = "http://3.19.27.29/api/ubicacion"
        private const val MAX_RETRY_ATTEMPTS = 3
        private const val CLEANUP_DAYS = 7 // Eliminar ubicaciones sincronizadas después de 7 días
    }
    
    private val database = LocationDatabase.getDatabase(context)
    private val locationDao = database.locationDao()
    private val coroutineScope = CoroutineScope(Dispatchers.IO)
    
    /**
     * Guarda una ubicación localmente
     */
    suspend fun saveLocation(
        latitude: Double,
        longitude: Double,
        accuracy: Float,
        timestamp: Long,
        deviceId: String,
        deviceName: String
    ): Long {
        val location = LocationEntity(
            latitude = latitude,
            longitude = longitude,
            accuracy = accuracy,
            timestamp = timestamp,
            deviceId = deviceId,
            deviceName = deviceName,
            isSynced = false
        )
        
        val locationId = locationDao.insertLocation(location)
        Log.d("LocationRepository", "💾 Ubicación guardada localmente: ID=$locationId")
        
        return locationId
    }
    
    /**
     * Intenta enviar una ubicación al servidor
     * Si falla, la guarda localmente para sincronizar después
     */
    fun sendLocationToServer(
        latitude: Double,
        longitude: Double,
        accuracy: Float,
        timestamp: Long,
        deviceId: String,
        deviceName: String,
        isNetworkAvailable: Boolean
    ) {
        coroutineScope.launch {
            if (isNetworkAvailable) {
                try {
                    // Intentar enviar al servidor
                    val success = sendToServerInternal(
                        latitude, longitude, accuracy, timestamp, deviceId, deviceName
                    )
                    
                    if (!success) {
                        // Si falla, guardar localmente
                        saveLocation(latitude, longitude, accuracy, timestamp, deviceId, deviceName)
                        Log.w("LocationRepository", "⚠️ Error enviando al servidor, guardado localmente")
                    } else {
                        Log.d("LocationRepository", "✅ Ubicación enviada al servidor exitosamente")
                    }
                } catch (e: Exception) {
                    // Si hay excepción, guardar localmente
                    saveLocation(latitude, longitude, accuracy, timestamp, deviceId, deviceName)
                    Log.e("LocationRepository", "❌ Excepción enviando al servidor: ${e.message}")
                }
            } else {
                // Sin red, guardar localmente
                saveLocation(latitude, longitude, accuracy, timestamp, deviceId, deviceName)
                Log.d("LocationRepository", "📱 Sin conectividad, ubicación guardada localmente")
            }
        }
    }
    
    /**
     * Sincroniza todas las ubicaciones pendientes cuando hay conectividad
     */
    fun syncPendingLocations(isNetworkAvailable: Boolean) {
        if (!isNetworkAvailable) {
            Log.d("LocationRepository", "📱 Sin conectividad para sincronizar")
            return
        }
        
        coroutineScope.launch {
            try {
                val unsyncedLocations = locationDao.getUnsyncedLocations()
                Log.d("LocationRepository", "🔄 Sincronizando ${unsyncedLocations.size} ubicaciones pendientes")
                
                val syncedIds = mutableListOf<Long>()
                
                for (location in unsyncedLocations) {
                    val success = sendToServerInternal(
                        location.latitude,
                        location.longitude,
                        location.accuracy,
                        location.timestamp,
                        location.deviceId,
                        location.deviceName
                    )
                    
                    if (success) {
                        syncedIds.add(location.id)
                        Log.d("LocationRepository", "✅ Ubicación ${location.id} sincronizada")
                    } else {
                        Log.w("LocationRepository", "⚠️ Error sincronizando ubicación ${location.id}")
                        break // Detener si hay errores para evitar spam
                    }
                }
                
                // Marcar como sincronizadas
                if (syncedIds.isNotEmpty()) {
                    locationDao.markAsSynced(syncedIds)
                    Log.d("LocationRepository", "✅ ${syncedIds.size} ubicaciones marcadas como sincronizadas")
                }
                
                // Limpiar ubicaciones antiguas
                cleanupOldLocations()
                
            } catch (e: Exception) {
                Log.e("LocationRepository", "❌ Error durante sincronización: ${e.message}")
            }
        }
    }
    
    /**
     * Obtiene el número de ubicaciones pendientes de sincronizar
     */
    suspend fun getUnsyncedCount(): Int {
        return locationDao.getUnsyncedCount()
    }
    
    /**
     * Envía una ubicación al servidor (método interno)
     */
    private suspend fun sendToServerInternal(
        latitude: Double,
        longitude: Double,
        accuracy: Float,
        timestamp: Long,
        deviceId: String,
        deviceName: String
    ): Boolean {
        return try {
            val locationData = JSONObject().apply {
                put("lat", latitude)
                put("lon", longitude)
                put("accuracy", accuracy.toDouble())
                put("timestamp", formatTimestamp(timestamp))
                put("deviceId", deviceId)
                put("deviceName", deviceName)
            }
            
            val url = URL(SERVER_URL)
            val connection = url.openConnection() as HttpURLConnection
            
            connection.apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                doOutput = true
                connectTimeout = 10000
                readTimeout = 10000
            }
            
            OutputStreamWriter(connection.outputStream).use { writer ->
                writer.write(locationData.toString())
                writer.flush()
            }
            
            val responseCode = connection.responseCode
            responseCode in 200..299
            
        } catch (e: Exception) {
            Log.e("LocationRepository", "❌ Error enviando al servidor: ${e.message}")
            false
        }
    }
    
    /**
     * Limpia ubicaciones sincronizadas antiguas
     */
    private suspend fun cleanupOldLocations() {
        val cutoffTime = System.currentTimeMillis() - (CLEANUP_DAYS * 24 * 60 * 60 * 1000L)
        locationDao.deleteOldSyncedLocations(cutoffTime)
        Log.d("LocationRepository", "🧹 Ubicaciones antiguas limpiadas")
    }
    
    /**
     * Formatea el timestamp para el servidor
     */
    private fun formatTimestamp(timestamp: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        return sdf.format(Date(timestamp))
    }
}