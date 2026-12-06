package com.ahmadelmacho.nida.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.ahmadelmacho.nida.model.CitySearchResult
import com.ahmadelmacho.nida.model.LocationConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.ZoneId
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.resume

internal object Http {
    const val MAX_JSON_BYTES = 512 * 1024
    private const val DEADLINE_MS = 12_000

    fun appendCapped(body: ByteArrayOutputStream, chunk: ByteArray, length: Int) {
        if (body.size() + length > MAX_JSON_BYTES) {
            throw IOException("The server reply is too large")
        }
        body.write(chunk, 0, length)
    }

    fun getText(url: String): String {
        val started = System.nanoTime()
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = DEADLINE_MS
            connection.readTimeout = DEADLINE_MS
            connection.setRequestProperty("User-Agent", "Nida")
            connection.setRequestProperty("Accept", "application/json")
            if (connection.responseCode !in 200..299) {
                throw IOException("The server replied with status ${connection.responseCode}")
            }
            val body = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) {
                        break
                    }
                    appendCapped(body, buffer, read)
                    if ((System.nanoTime() - started) / 1_000_000 > DEADLINE_MS) {
                        throw IOException("The server took too long to reply")
                    }
                }
            }
            return body.toByteArray().toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }
}

object LocationService {
    private const val GEOCODING_URL = "https://geocoding-api.open-meteo.com/v1/search"
    private const val FORECAST_URL = "https://api.open-meteo.com/v1/forecast"
    private const val IP_LOCATION_URL = "https://freeipapi.com/api/json"
    private const val DEVICE_FIX_TIMEOUT_MS = 15_000L
    private const val GEOCODER_TIMEOUT_MS = 8_000L
    private const val MAX_FIX_AGE_NANOS = 900_000_000_000L

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    internal data class GeocodingResponse(val results: List<GeocodingCity> = emptyList())

    @Serializable
    internal data class GeocodingCity(
        val id: Long,
        val name: String,
        val admin1: String? = null,
        val country: String? = null,
        val latitude: Double,
        val longitude: Double,
        val timezone: String? = null
    )

    @Serializable
    internal data class IpLocation(
        val latitude: Double,
        val longitude: Double,
        val cityName: String? = null,
        val countryName: String? = null
    )

    @Serializable
    private data class TimezoneResponse(val timezone: String)

    fun systemTimezone(): String = TimeZone.getDefault().id

    internal fun parseCities(body: String): List<CitySearchResult> =
        json.decodeFromString<GeocodingResponse>(body).results.map { city ->
            CitySearchResult(
                id = city.id,
                name = city.name,
                admin1 = city.admin1,
                country = city.country.orEmpty(),
                latitude = city.latitude,
                longitude = city.longitude,
                timezone = city.timezone?.takeIf { zone -> runCatching { ZoneId.of(zone) }.isSuccess }
                    ?: systemTimezone()
            )
        }

    internal fun parseIpLocation(body: String): IpLocation = json.decodeFromString(body)

    suspend fun searchCities(query: String): List<CitySearchResult> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            return@withContext emptyList()
        }
        val name = URLEncoder.encode(trimmed, "UTF-8")
        parseCities(Http.getText("$GEOCODING_URL?name=$name&count=8&language=en&format=json"))
    }

    private fun timezoneFor(latitude: Double, longitude: Double): String? = runCatching {
        val url = "$FORECAST_URL?latitude=$latitude&longitude=$longitude&timezone=auto&forecast_days=1"
        val found = json.decodeFromString<TimezoneResponse>(Http.getText(url)).timezone
        ZoneId.of(found)
        found
    }.getOrNull()

    suspend fun detectLocationByIp(): LocationConfig = withContext(Dispatchers.IO) {
        val found = parseIpLocation(Http.getText(IP_LOCATION_URL))
        if (found.latitude !in -90.0..90.0 || found.longitude !in -180.0..180.0) {
            throw IOException("The location service returned an invalid position")
        }
        LocationConfig(
            city = found.cityName.orEmpty(),
            country = found.countryName.orEmpty(),
            latitude = found.latitude,
            longitude = found.longitude,
            timezone = timezoneFor(found.latitude, found.longitude) ?: systemTimezone()
        )
    }

    fun hasLocationPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    suspend fun detectLocationByDevice(context: Context): LocationConfig {
        val app = context.applicationContext
        if (!hasLocationPermission(app)) {
            throw SecurityException("Location permission is not granted")
        }
        val manager = app.getSystemService(LocationManager::class.java)
            ?: throw IOException("Location is not available on this device")
        if (!LocationManagerCompat.isLocationEnabled(manager)) {
            throw IOException("Location is turned off on this device")
        }
        val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .filter { provider -> runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false) }
        val lastKnown = providers
            .mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
            .filter { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos <= MAX_FIX_AGE_NANOS }
            .maxByOrNull { it.elapsedRealtimeNanos }
        val location = lastKnown
            ?: providers.firstNotNullOfOrNull { currentLocation(app, manager, it) }
            ?: throw IOException("Could not find your position. Try again or search for your city.")
        val address = reverseGeocode(app, location.latitude, location.longitude)
        return LocationConfig(
            city = address?.locality ?: address?.subAdminArea ?: address?.adminArea ?: "My location",
            country = address?.countryName.orEmpty(),
            latitude = location.latitude,
            longitude = location.longitude,
            timezone = systemTimezone()
        )
    }

    private suspend fun currentLocation(context: Context, manager: LocationManager, provider: String): Location? =
        withTimeoutOrNull(DEVICE_FIX_TIMEOUT_MS) {
            suspendCancellableCoroutine<Location?> { continuation ->
                val signal = CancellationSignal()
                continuation.invokeOnCancellation { signal.cancel() }
                try {
                    LocationManagerCompat.getCurrentLocation(
                        manager,
                        provider,
                        signal,
                        ContextCompat.getMainExecutor(context)
                    ) { location ->
                        if (continuation.isActive) {
                            continuation.resume(location)
                        }
                    }
                } catch (error: SecurityException) {
                    continuation.resume(null)
                } catch (error: IllegalArgumentException) {
                    continuation.resume(null)
                }
            }
        }

    private suspend fun reverseGeocode(context: Context, latitude: Double, longitude: Double): Address? {
        if (!Geocoder.isPresent()) {
            return null
        }
        val geocoder = Geocoder(context, Locale.ENGLISH)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return withTimeoutOrNull(GEOCODER_TIMEOUT_MS) {
                suspendCancellableCoroutine<Address?> { continuation ->
                    geocoder.getFromLocation(
                        latitude,
                        longitude,
                        1,
                        object : Geocoder.GeocodeListener {
                            override fun onGeocode(addresses: MutableList<Address>) {
                                if (continuation.isActive) {
                                    continuation.resume(addresses.firstOrNull())
                                }
                            }

                            override fun onError(errorMessage: String?) {
                                if (continuation.isActive) {
                                    continuation.resume(null)
                                }
                            }
                        }
                    )
                }
            }
        }
        return withContext(Dispatchers.IO) {
            runCatching {
                @Suppress("DEPRECATION")
                geocoder.getFromLocation(latitude, longitude, 1)?.firstOrNull()
            }.getOrNull()
        }
    }
}
