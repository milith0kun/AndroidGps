package com.example.gpsandroid

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Network
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.android.gms.location.*
import java.text.SimpleDateFormat
import java.util.*
import kotlinx.coroutines.*
import java.net.HttpURLConnection
import java.net.URL
import java.io.OutputStreamWriter
import org.json.JSONObject
import java.util.TimeZone
import android.util.Log
import com.example.gpsandroid.repository.LocationRepository

/**
 * Actividad principal que muestra la información de ubicación GPS en tiempo real
 * Utiliza Jetpack Compose para la interfaz de usuario
 */
class MainActivity : ComponentActivity() {
    
    // Cliente para obtener la ubicación usando Google Play Services
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    
    // Callback para recibir actualizaciones de ubicación
    private lateinit var locationCallback: LocationCallback
    
    // Repositorio para manejar almacenamiento local y sincronización
    private lateinit var locationRepository: LocationRepository
    
    // URL del servidor backend - configurado para AWS
    private val serverUrl = "http://3.19.27.29/api/ubicacion" // IP de AWS EC2
 
    // Scope para corrutinas
    private val coroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    
    // Manager de conectividad para verificar el estado de la red
    private lateinit var connectivityManager: ConnectivityManager
    
    // Callback para monitorear cambios de red
    private lateinit var networkCallback: ConnectivityManager.NetworkCallback
    
    // Launcher para solicitar permisos de ubicación
    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        Log.d("GPS_TRACKING", "📋 Respuesta de permisos recibida: $permissions")
        when {
            permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true -> {
                Log.d("GPS_TRACKING", "✅ Permiso de ubicación precisa concedido")
                startLocationService()
            }
            permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true -> {
                Log.d("GPS_TRACKING", "✅ Permiso de ubicación aproximada concedido")
                startLocationService()
            }
            else -> {
                Log.e("GPS_TRACKING", "❌ Permisos de ubicación denegados por el usuario")
                LocationViewModel.setError("Permisos de ubicación denegados. La aplicación no puede funcionar sin estos permisos.")
            }
        }
    }
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Log básico para verificar que onCreate se ejecuta
        Log.d("GPS_TRACKING", "🚀 ===== INICIANDO APLICACIÓN GPS TRACKER =====")
        Log.d("GPS_TRACKING", "📱 onCreate() llamado")
        System.out.println("GPS_TRACKER: 🚀 ===== INICIANDO APLICACIÓN GPS TRACKER =====")
        System.out.println("GPS_TRACKER: 📱 onCreate() llamado")
        
        // Inicializar el cliente de ubicación
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        Log.d("GPS_TRACKING", "🔧 Cliente de ubicación inicializado")
        System.out.println("GPS_TRACKER: 🔧 Cliente de ubicación inicializado")
        
        // Inicializar el repositorio de ubicaciones
        locationRepository = LocationRepository(this)
        Log.d("GPS_TRACKING", "🗄️ Repositorio de ubicaciones inicializado")
        
        // Inicializar el manager de conectividad
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        
        // Configurar el callback para recibir actualizaciones de ubicación
        setupLocationCallback()
        
        // Configurar el callback de red
        setupNetworkCallback()
        
        // Verificar permisos
        val hasPermissions = hasLocationPermissions()
        Log.d("GPS_TRACKING", "🔐 ¿Tiene permisos de ubicación? $hasPermissions")
        
        // Solicitar permisos automáticamente al iniciar la aplicación
        if (!hasPermissions) {
            Log.d("GPS_TRACKING", "📋 Solicitando permisos de ubicación automáticamente...")
            requestLocationPermissions()
        } else {
            Log.d("GPS_TRACKING", "✅ Permisos ya concedidos, iniciando servicio de ubicación...")
            startLocationService()
        }
        
        setContent {
            GpsAndroidTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    LocationScreen(
                        onRequestPermissions = { requestLocationPermissions() },
                        onOpenSettings = { openLocationSettings() },
                        onOpenMaps = { lat, lng -> openGoogleMaps(lat, lng) }
                    )
                }
            }
        }
    }
    
    /**
     * Configura el callback para recibir actualizaciones de ubicación
     */
    private fun setupLocationCallback() {
        Log.d("GPS_TRACKING", "🔧 Configurando callback de ubicación...")
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(locationResult: LocationResult) {
                Log.d("GPS_TRACKING", "📡 LocationCallback.onLocationResult llamado")
                locationResult.lastLocation?.let { location ->
                    Log.d("GPS_TRACKING", "📍 Nueva ubicación recibida: lat=${location.latitude}, lon=${location.longitude}, accuracy=${location.accuracy}m")
                    
                    // Filtrar ubicaciones por precisión (solo aceptar ubicaciones con precisión <= 50 metros)
                    val maxAccuracy = 50f
                    if (location.accuracy <= maxAccuracy) {
                        Log.d("GPS_TRACKING", "✅ Ubicación aceptada - Precisión: ${location.accuracy}m")
                        
                        // Actualizar el estado de ubicación en el ViewModel
                        LocationViewModel.updateLocation(
                            latitude = location.latitude,
                            longitude = location.longitude,
                            accuracy = location.accuracy,
                            timestamp = location.time
                        )
                        
                        // Enviar ubicación al servidor
                        sendLocationToServer(
                            latitude = location.latitude,
                            longitude = location.longitude,
                            accuracy = location.accuracy,
                            timestamp = location.time
                        )
                    } else {
                        Log.w("GPS_TRACKING", "⚠️ Ubicación descartada por baja precisión: ${location.accuracy}m (máximo: ${maxAccuracy}m)")
                        LocationViewModel.setError("Esperando ubicación más precisa... (actual: ${String.format("%.1f", location.accuracy)}m)")
                    }
                } ?: Log.w("GPS_TRACKING", "⚠️ No se pudo obtener la ubicación")
            }
            
            override fun onLocationAvailability(locationAvailability: LocationAvailability) {
                Log.d("GPS_TRACKING", "📶 Estado de disponibilidad de ubicación: ${locationAvailability.isLocationAvailable}")
            }
        }
        Log.d("GPS_TRACKING", "✅ Callback de ubicación configurado correctamente")
    }
    
    /**
     * Configura el callback para monitorear cambios de red
     */
    private fun setupNetworkCallback() {
        Log.d("GPS_TRACKING", "🌐 Configurando callback de red...")
        
        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                Log.d("GPS_TRACKING", "🌐 Red disponible: $network")
                checkNetworkType()
            }
            
            override fun onLost(network: Network) {
                Log.d("GPS_TRACKING", "🌐 Red perdida: $network")
                checkNetworkType()
            }
            
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                Log.d("GPS_TRACKING", "🌐 Capacidades de red cambiadas: $networkCapabilities")
                checkNetworkType()
            }
        }
        
        // Registrar el callback para monitorear todas las redes
        val networkRequest = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
            
        connectivityManager.registerNetworkCallback(networkRequest, networkCallback)
        
        // Verificar el estado inicial de la red
        checkNetworkType()
        
        Log.d("GPS_TRACKING", "✅ Callback de red configurado correctamente")
    }
    
    /**
     * Verifica el tipo de red activa y registra la información
     */
    private fun checkNetworkType() {
        val activeNetwork = connectivityManager.activeNetwork
        val networkCapabilities = connectivityManager.getNetworkCapabilities(activeNetwork)
        
        when {
            networkCapabilities == null -> {
                Log.w("GPS_TRACKING", "⚠️ No hay red activa disponible")
            }
            networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                Log.d("GPS_TRACKING", "📶 Conectado a Wi-Fi")
            }
            networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                Log.d("GPS_TRACKING", "📱 Conectado a datos móviles")
            }
            networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> {
                Log.d("GPS_TRACKING", "🔌 Conectado a Ethernet")
            }
            else -> {
                Log.d("GPS_TRACKING", "🌐 Conectado a red desconocida")
            }
        }
    }
    
    /**
     * Verifica si hay conectividad a internet disponible
     */
    private fun isNetworkAvailable(): Boolean {
        val activeNetwork = connectivityManager.activeNetwork ?: return false
        val networkCapabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
        
        return networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
               networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
    
    /**
     * Envía los datos de ubicación usando el repositorio (con almacenamiento local como respaldo)
     */
    private fun sendLocationToServer(latitude: Double, longitude: Double, accuracy: Float, timestamp: Long) {
        Log.d("GPS_TRACKING", "🚀 Enviando ubicación: lat=$latitude, lon=$longitude")
        
        val deviceId = android.provider.Settings.Secure.getString(contentResolver, android.provider.Settings.Secure.ANDROID_ID)
        val deviceName = android.os.Build.MODEL
        val isNetworkAvailable = isNetworkAvailable()
        
        // Usar el repositorio para manejar el envío y almacenamiento local
        locationRepository.sendLocationToServer(
            latitude = latitude,
            longitude = longitude,
            accuracy = accuracy,
            timestamp = timestamp,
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
     * Formatea el timestamp a formato ISO 8601
     */
    private fun formatTimestamp(timestamp: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.getDefault())
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(timestamp))
    }
    
    /**
     * Solicita permisos de ubicación al usuario
     */
    private fun requestLocationPermissions() {
        Log.d("GPS_TRACKING", "🔐 Solicitando permisos de ubicación al usuario...")
        requestPermissionLauncher.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        )
        Log.d("GPS_TRACKING", "📋 Diálogo de permisos mostrado al usuario")
    }
    
    /**
     * Inicia las actualizaciones de ubicación optimizadas para precisión y batería
     */
    private fun startLocationUpdates() {
        if (hasLocationPermissions()) {
            Log.d("GPS_TRACKING", "🎯 Iniciando actualizaciones de ubicación optimizadas...")
            
            val locationRequest = LocationRequest.Builder(
                Priority.PRIORITY_HIGH_ACCURACY,
                5000L // Actualizar cada 5 segundos para balance entre precisión y batería
            ).apply {
                setMinUpdateIntervalMillis(2000L) // Mínimo 2 segundos entre actualizaciones
                setMaxUpdateDelayMillis(10000L) // Máximo 10 segundos de retraso
                setWaitForAccurateLocation(true) // Esperar por ubicaciones más precisas
                setMinUpdateDistanceMeters(3f) // Solo actualizar si se mueve 3 metros
            }.build()
            
            try {
                fusedLocationClient.requestLocationUpdates(
                    locationRequest,
                    locationCallback,
                    Looper.getMainLooper()
                )
                LocationViewModel.setLocationUpdatesActive(true)
                Log.d("GPS_TRACKING", "✅ Actualizaciones de ubicación iniciadas con configuración optimizada")
            } catch (e: SecurityException) {
                Log.e("GPS_TRACKING", "❌ Error de seguridad al iniciar actualizaciones: ${e.message}")
                LocationViewModel.setError("Error de seguridad: ${e.message}")
            }
        } else {
            Log.e("GPS_TRACKING", "❌ Permisos de ubicación no concedidos")
        }
    }
    
    /**
     * Detiene las actualizaciones de ubicación
     */
    private fun stopLocationUpdates() {
        fusedLocationClient.removeLocationUpdates(locationCallback)
        LocationViewModel.setLocationUpdatesActive(false)
    }
    
    /**
     * Verifica si la aplicación tiene permisos de ubicación
     */
    private fun hasLocationPermissions(): Boolean {
        val fineLocationGranted = ActivityCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        
        val coarseLocationGranted = ActivityCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        
        Log.d("GPS_TRACKING", "🔍 Permiso ACCESS_FINE_LOCATION: $fineLocationGranted")
        Log.d("GPS_TRACKING", "🔍 Permiso ACCESS_COARSE_LOCATION: $coarseLocationGranted")
        
        val hasPermissions = fineLocationGranted || coarseLocationGranted
        Log.d("GPS_TRACKING", "🔍 Resultado final hasLocationPermissions: $hasPermissions")
        
        return hasPermissions
    }
    
    /**
     * Abre la configuración de ubicación del sistema
     */
    private fun openLocationSettings() {
        val intent = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        startActivity(intent)
    }
    
    /**
     * Abre Google Maps con la ubicación actual
     */
    private fun openGoogleMaps(latitude: Double, longitude: Double) {
        val uri = Uri.parse("geo:$latitude,$longitude?q=$latitude,$longitude(Mi Ubicación)")
        val intent = Intent(Intent.ACTION_VIEW, uri)
        intent.setPackage("com.google.android.apps.maps")
        
        if (intent.resolveActivity(packageManager) != null) {
            startActivity(intent)
        } else {
            // Si Google Maps no está instalado, abrir en el navegador
            val webUri = Uri.parse("https://maps.google.com/?q=$latitude,$longitude")
            val webIntent = Intent(Intent.ACTION_VIEW, webUri)
            startActivity(webIntent)
        }
    }
    
    override fun onResume() {
        super.onResume()
        if (hasLocationPermissions()) {
            startLocationUpdates()
        }
    }
    
    override fun onPause() {
        super.onPause()
        // NO detener las actualizaciones de ubicación para permitir funcionamiento en segundo plano
        // stopLocationUpdates() - Comentado para permitir tracking continuo
    }
    
    /**
     * Inicia el servicio de ubicación
     */
    private fun startLocationService() {
        Log.d("GPS_TRACKING", "🚀 Iniciando servicio de ubicación...")
        
        // Verificar si el GPS está habilitado
        val locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        if (!locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            Log.w("GPS_TRACKING", "⚠️ GPS no está habilitado")
            LocationViewModel.setError("GPS no está habilitado. Por favor, actívalo en la configuración.")
            return
        }
        
        // Iniciar actualizaciones de ubicación
        startLocationUpdates()
        
        Log.d("GPS_TRACKING", "✅ Servicio de ubicación iniciado")
    }
    
    /**
     * Detiene el servicio de ubicación
     */
    private fun stopLocationService() {
        Log.d("GPS_TRACKING", "🛑 Deteniendo servicio de ubicación...")
        
        // Detener actualizaciones de ubicación
        stopLocationUpdates()
        
        Log.d("GPS_TRACKING", "✅ Servicio de ubicación detenido")
    }
    
    override fun onDestroy() {
        super.onDestroy()
        Log.d("GPS_TRACKING", "🔄 MainActivity onDestroy")
        
        // Detener servicio de ubicación
        stopLocationService()
        
        // Cancelar todas las corrutinas
        coroutineScope.cancel()
        
        // Desregistrar callback de red
        try {
            if (::networkCallback.isInitialized) {
                connectivityManager.unregisterNetworkCallback(networkCallback)
                Log.d("GPS_TRACKING", "✅ Callback de red desregistrado")
            }
        } catch (e: Exception) {
            Log.w("GPS_TRACKING", "⚠️ Error al desregistrar callback de red: ${e.message}")
        }
    }
}

/**
 * ViewModel simple para manejar el estado de la ubicación
 */
object LocationViewModel {
    private val _locationState = mutableStateOf(LocationState())
    val locationState: State<LocationState> = _locationState
    
    fun updateLocation(latitude: Double, longitude: Double, accuracy: Float, timestamp: Long) {
        _locationState.value = _locationState.value.copy(
            latitude = latitude,
            longitude = longitude,
            accuracy = accuracy,
            timestamp = timestamp,
            hasLocation = true,
            error = null
        )
    }
    
    fun setError(error: String) {
        _locationState.value = _locationState.value.copy(error = error)
    }
    
    fun setLocationUpdatesActive(active: Boolean) {
        _locationState.value = _locationState.value.copy(isUpdating = active)
    }
}

/**
 * Clase de datos para representar el estado de la ubicación
 */
data class LocationState(
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val accuracy: Float = 0f,
    val timestamp: Long = 0L,
    val hasLocation: Boolean = false,
    val isUpdating: Boolean = false,
    val error: String? = null
)

/**
 * Pantalla principal que muestra la información de ubicación
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationScreen(
    onRequestPermissions: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMaps: (Double, Double) -> Unit
) {
    val context = LocalContext.current
    val locationState by LocationViewModel.locationState
    val scrollState = rememberScrollState()
    
    // Verificar si el GPS está habilitado
    val isGpsEnabled = remember {
        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
    }
    
    // Verificar permisos
    val hasPermissions = remember {
        ActivityCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED ||
                ActivityCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
    }
    
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(scrollState),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Título de la aplicación
        Text(
            text = "📍 GPS Tracker",
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(bottom = 24.dp)
        )
        
        // Estado de permisos y GPS
        StatusCard(
            hasPermissions = hasPermissions,
            isGpsEnabled = isGpsEnabled,
            isUpdating = locationState.isUpdating,
            onRequestPermissions = onRequestPermissions,
            onOpenSettings = onOpenSettings
        )
        
        Spacer(modifier = Modifier.height(16.dp))
        
        // Información de ubicación
        if (locationState.hasLocation) {
            LocationInfoCard(
                locationState = locationState,
                onOpenMaps = onOpenMaps
            )
        } else if (hasPermissions && isGpsEnabled) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Obteniendo ubicación...",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
        
        // Mostrar errores si los hay
        locationState.error?.let { error ->
            Spacer(modifier = Modifier.height(16.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                )
            ) {
                Text(
                    text = "Error: $error",
                    modifier = Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }
        
        // Información del desarrollador
        Spacer(modifier = Modifier.height(24.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer
            )
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Desarrollado por:",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Text(
                    text = "Edmil Jampier Saire Bustamante",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "Código: 174449",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    }
}

/**
 * Tarjeta que muestra el estado de permisos y GPS
 */
@Composable
fun StatusCard(
    hasPermissions: Boolean,
    isGpsEnabled: Boolean,
    isUpdating: Boolean,
    onRequestPermissions: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = when {
                hasPermissions && isGpsEnabled -> MaterialTheme.colorScheme.primaryContainer
                else -> MaterialTheme.colorScheme.errorContainer
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {
            Text(
                text = "Estado del Sistema",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            
            Spacer(modifier = Modifier.height(8.dp))
            
            // Estado de permisos
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (hasPermissions) "✅" else "❌",
                    fontSize = 16.sp
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Permisos de ubicación: ${if (hasPermissions) "Concedidos" else "Denegados"}",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            
            Spacer(modifier = Modifier.height(4.dp))
            
            // Estado del GPS
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isGpsEnabled) "✅" else "❌",
                    fontSize = 16.sp
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "GPS: ${if (isGpsEnabled) "Activado" else "Desactivado"}",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            
            Spacer(modifier = Modifier.height(4.dp))
            
            // Estado de actualizaciones
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isUpdating) "🔄" else "⏸️",
                    fontSize = 16.sp
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Actualizaciones: ${if (isUpdating) "Activas" else "Inactivas"}",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            
            // Botones de acción
            if (!hasPermissions || !isGpsEnabled) {
                Spacer(modifier = Modifier.height(12.dp))
                
                if (!hasPermissions) {
                    Button(
                        onClick = onRequestPermissions,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Solicitar Permisos")
                    }
                }
                
                if (!isGpsEnabled) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Abrir Configuración GPS")
                    }
                }
            }
        }
    }
}

/**
 * Tarjeta que muestra la información de ubicación
 */
@Composable
fun LocationInfoCard(
    locationState: LocationState,
    onOpenMaps: (Double, Double) -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()) }
    
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {
            Text(
                text = "📍 Información de Ubicación",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 16.dp)
            )
            
            // Latitud
            LocationInfoRow(
                label = "Latitud:",
                value = String.format("%.6f°", locationState.latitude)
            )
            
            // Longitud
            LocationInfoRow(
                label = "Longitud:",
                value = String.format("%.6f°", locationState.longitude)
            )
            
            // Precisión
            LocationInfoRow(
                label = "Precisión:",
                value = String.format("%.1f metros", locationState.accuracy)
            )
            
            // Última actualización
            LocationInfoRow(
                label = "Última actualización:",
                value = dateFormat.format(Date(locationState.timestamp))
            )
            
            // Botón para abrir en Google Maps
            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = {
                    onOpenMaps(locationState.latitude, locationState.longitude)
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("🗺️ Abrir en Google Maps")
            }
        }
    }
}

/**
 * Componente para mostrar una fila de información de ubicación
 */
@Composable
fun LocationInfoRow(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * Tema de la aplicación
 */
@Composable
fun GpsAndroidTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = lightColorScheme(),
        content = content
    )
}