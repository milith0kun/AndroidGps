package com.example.gpsandroid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.location.Location
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*
import com.example.gpsandroid.repository.LocationRepository

/**
 * Servicio en primer plano para rastreo GPS continuo
 * Permite que la aplicación siga obteniendo ubicaciones incluso cuando está en segundo plano
 */
class LocationService : Service() {
    
    companion object {
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "location_service_channel"
        private const val CHANNEL_NAME = "Servicio de Ubicación GPS"
        
        // Configuración optimizada para precisión y batería
        private const val UPDATE_INTERVAL = 5000L // 5 segundos
        private const val FASTEST_INTERVAL = 2000L // 2 segundos mínimo
        private const val MAX_WAIT_TIME = 10000L // 10 segundos máximo
        private const val MIN_ACCURACY_THRESHOLD = 50f // 50 metros de precisión mínima
        
        // URL del servidor
        private const val SERVER_URL = "http://3.19.27.29/api/ubicacion"
    }
    
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private lateinit var notificationManager: NotificationManager
    private lateinit var locationRepository: LocationRepository
    
    private val coroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    
    override fun onCreate() {
        super.onCreate()
        Log.d("LocationService", "🚀 Servicio de ubicación creado")
        
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        locationRepository = LocationRepository(this)
        
        createNotificationChannel()
        setupLocationCallback()
    }
    
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d("LocationService", "📍 Iniciando servicio de ubicación en primer plano")
        
        val notification = createNotification()
        startForeground(NOTIFICATION_ID, notification)
        
        startLocationUpdates()
        
        // Reiniciar el servicio si es terminado por el sistema
        return START_STICKY
    }
    
    override fun onBind(intent: Intent?): IBinder? = null
    
    override fun onDestroy() {
        super.onDestroy()
        Log.d("LocationService", "🛑 Servicio de ubicación destruido")
        stopLocationUpdates()
    }
    
    /**
     * Crea el canal de notificación para Android 8.0+
     */
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Canal para el servicio de rastreo GPS en segundo plano"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }
    
    /**
     * Crea la notificación persistente del servicio
     */
    private fun createNotification(): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("GPS Tracker Activo")
            .setContentText("Rastreando ubicación en segundo plano")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }
    
    /**
     * Configura el callback optimizado para recibir actualizaciones de ubicación
     */
    private fun setupLocationCallback() {
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(locationResult: LocationResult) {
                locationResult.lastLocation?.let { location ->
                    Log.d("LocationService", "📡 Nueva ubicación: lat=${location.latitude}, lon=${location.longitude}, accuracy=${location.accuracy}m")
                    
                    // Filtrar ubicaciones por precisión
                    if (location.accuracy <= MIN_ACCURACY_THRESHOLD) {
                        processLocation(location)
                    } else {
                        Log.w("LocationService", "⚠️ Ubicación descartada por baja precisión: ${location.accuracy}m")
                    }
                }
            }
            
            override fun onLocationAvailability(locationAvailability: LocationAvailability) {
                Log.d("LocationService", "📶 Disponibilidad de ubicación: ${locationAvailability.isLocationAvailable}")
                
                if (!locationAvailability.isLocationAvailable) {
                    updateNotification("GPS no disponible")
                } else {
                    updateNotification("Rastreando ubicación en segundo plano")
                }
            }
        }
    }
    
    /**
     * Procesa y envía la ubicación al servidor
     */
    private fun processLocation(location: Location) {
        // Actualizar ViewModel si la actividad está activa
        LocationViewModel.updateLocation(
            latitude = location.latitude,
            longitude = location.longitude,
            accuracy = location.accuracy,
            timestamp = location.time
        )
        
        // Enviar al servidor
        sendLocationToServer(location)
        
        // Actualizar notificación con la última ubicación
        updateNotification("Última actualización: ${formatTime(location.time)}")
    }
    
    /**
     * Inicia las actualizaciones de ubicación optimizadas
     */
    private fun startLocationUpdates() {
        if (!hasLocationPermissions()) {
            Log.e("LocationService", "❌ Sin permisos de ubicación")
            return
        }
        
        val locationRequest = LocationRequest.Builder(
            Priority.PRIORITY_HIGH_ACCURACY,
            UPDATE_INTERVAL
        ).apply {
            setMinUpdateIntervalMillis(FASTEST_INTERVAL)
            setMaxUpdateDelayMillis(MAX_WAIT_TIME)
            setWaitForAccurateLocation(true) // Esperar por ubicaciones más precisas
            setMinUpdateDistanceMeters(5f) // Solo actualizar si se mueve 5 metros
        }.build()
        
        try {
            fusedLocationClient.requestLocationUpdates(
                locationRequest,
                locationCallback,
                Looper.getMainLooper()
            )
            Log.d("LocationService", "✅ Actualizaciones de ubicación iniciadas")
        } catch (e: SecurityException) {
            Log.e("LocationService", "❌ Error de seguridad: ${e.message}")
        }
    }
    
    /**
     * Detiene las actualizaciones de ubicación
     */
    private fun stopLocationUpdates() {
        fusedLocationClient.removeLocationUpdates(locationCallback)
        Log.d("LocationService", "🛑 Actualizaciones de ubicación detenidas")
    }
    
    /**
     * Envía la ubicación usando el repositorio (con almacenamiento local como respaldo)
     */
    private fun sendLocationToServer(location: Location) {
        val deviceId = android.provider.Settings.Secure.getString(contentResolver, android.provider.Settings.Secure.ANDROID_ID)
        val deviceName = android.os.Build.MODEL
        val isNetworkAvailable = isNetworkAvailable()
        
        // Usar el repositorio para manejar el envío y almacenamiento local
        locationRepository.sendLocationToServer(
            latitude = location.latitude,
            longitude = location.longitude,
            accuracy = location.accuracy,
            timestamp = location.time,
            deviceId = deviceId,
            deviceName = deviceName,
            isNetworkAvailable = isNetworkAvailable
        )
        
        // Intentar sincronizar ubicaciones pendientes si hay conectividad
        if (isNetworkAvailable) {
            coroutineScope.launch {
                locationRepository.syncPendingLocations()
            }
        }
    }
    
    /**
     * Verifica si hay conectividad de red disponible
     */
    private fun isNetworkAvailable(): Boolean {
        val connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = connectivityManager.activeNetwork ?: return false
        val networkCapabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        return networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
    
    /**
     * Actualiza el texto de la notificación
     */
    private fun updateNotification(text: String) {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("GPS Tracker Activo")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .setSilent(true)
            .build()
            
        notificationManager.notify(NOTIFICATION_ID, notification)
    }
    
    /**
     * Verifica si la aplicación tiene permisos de ubicación
     */
    private fun hasLocationPermissions(): Boolean {
        return ActivityCompat.checkSelfPermission(
            this,
            android.Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED ||
        ActivityCompat.checkSelfPermission(
            this,
            android.Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }
    
    /**
     * Formatea el timestamp para el servidor
     */
    private fun formatTimestamp(timestamp: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        return sdf.format(Date(timestamp))
    }
    
    /**
     * Formatea la hora para mostrar en la notificación
     */
    private fun formatTime(timestamp: Long): String {
        val sdf = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        return sdf.format(Date(timestamp))
    }
}