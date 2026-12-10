package com.yuvaranjan.classscoreboard

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.resume

/**
 * Configuration for the college Wi-Fi captive portal login.
 */
data class CollegeWifiConfig(
    val username: String = DEFAULT_USERNAME,
    val password: String = DEFAULT_PASSWORD,
    val serverIp: String = DEFAULT_SERVER_IP
) {
    companion object {
        const val DEFAULT_USERNAME = "25am040"
        const val DEFAULT_PASSWORD = "123456"
        const val DEFAULT_SERVER_IP = "172.100.64.1"
    }
}

/**
 * Thrown when no active Wi-Fi transport network can be resolved.
 */
class WifiNotConnectedException(message: String) : IOException(message)

/**
 * Abstraction for opening [HttpURLConnection] instances, allowing Wi-Fi network binding on Android
 * and mock connections in JVM unit tests.
 */
fun interface UrlConnectionFactory {
    suspend fun openConnection(url: URL): HttpURLConnection
}

/**
 * Outcome of a college captive portal login attempt.
 */
sealed class WifiLoginResult {
    data class Success(val message: String, val alreadyLoggedIn: Boolean = false) : WifiLoginResult()
    data class Failure(val title: String, val detail: String) : WifiLoginResult()
    data class Unclear(val serverMessage: String) : WifiLoginResult()
}

/**
 * Binds HTTP traffic explicitly to the device's Wi-Fi [Network] so captive portal requests reach
 * the local gateway even when mobile data is active and Wi-Fi has no validated internet yet.
 */
class AndroidWifiConnectionFactory(context: Context) : UrlConnectionFactory {

    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    @Volatile
    private var cachedNetwork: Network? = null

    override suspend fun openConnection(url: URL): HttpURLConnection {
        val network = resolveWifiNetwork()
        val connection = network.openConnection(url)
        return connection as? HttpURLConnection
            ?: throw IOException("Expected HttpURLConnection for $url")
    }

    private suspend fun resolveWifiNetwork(): Network {
        val active = connectivityManager.activeNetwork
        if (active != null && isWifiNetwork(active)) {
            cachedNetwork = active
            return active
        }

        val cached = cachedNetwork
        if (cached != null && isWifiNetwork(cached)) {
            return cached
        }

        val discovered = discoverWifiNetwork()
        if (discovered != null) {
            cachedNetwork = discovered
            return discovered
        }

        throw WifiNotConnectedException("Not connected to Wi-Fi. Connect to college Wi-Fi first.")
    }

    private suspend fun discoverWifiNetwork(): Network? {
        var registeredCallback: ConnectivityManager.NetworkCallback? = null
        return try {
            withTimeoutOrNull(NETWORK_WAIT_TIMEOUT_MS) {
                suspendCancellableCoroutine { continuation ->
                    val request = NetworkRequest.Builder()
                        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                        .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .build()

                    val callback = object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network: Network) {
                            if (continuation.isActive) {
                                continuation.resume(network)
                            }
                        }
                    }

                    registeredCallback = callback
                    try {
                        connectivityManager.registerNetworkCallback(request, callback)
                    } catch (_: SecurityException) {
                        if (continuation.isActive) {
                            continuation.resume(null)
                        }
                        return@suspendCancellableCoroutine
                    }

                    continuation.invokeOnCancellation {
                        runCatching { connectivityManager.unregisterNetworkCallback(callback) }
                    }
                }
            }
        } finally {
            registeredCallback?.let { callback ->
                runCatching { connectivityManager.unregisterNetworkCallback(callback) }
            }
        }
    }

    private fun isWifiNetwork(network: Network): Boolean {
        val caps = connectivityManager.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private companion object {
        const val NETWORK_WAIT_TIMEOUT_MS = 1_500L
    }
}

/**
 * Checks real internet connectivity (detecting captive-portal blocks) and executes the college
 * Wi-Fi captive portal login flow using Windows Desktop Chrome headers and a per-run cookie jar.
 */
class CollegeWifiClient(
    private val connectionFactory: UrlConnectionFactory,
    private val loginPort: Int = 2280,
    private val statusPort: Int = 2281,
    private val connectTimeoutMs: Int = 8_000,
    private val readTimeoutMs: Int = 8_000
) {

    suspend fun login(config: CollegeWifiConfig): WifiLoginResult = withContext(Dispatchers.IO) {
        val baseLoginUrl = "http://${config.serverIp}:$loginPort"
        val loginPageUrl = "$baseLoginUrl/cportal/ip/user_login.php"
        val loginPostUrl = "$baseLoginUrl/submit/user_login.php"
        val statusUrl = "http://${config.serverIp}:$statusPort/submit/status_popup.php"
        val clearPageUrl = "$baseLoginUrl/cportal/ip/del_old_session_by_auth.php"
        val clearSubmitUrl = "$baseLoginUrl/submit/del_old_user_session.php"

        val loginData = mapOf(
            "usrname" to config.username,
            "newpasswd" to config.password,
            "terms" to "on",
            "page_sid" to "internal",
            "org_url" to "$baseLoginUrl/",
            "update_btn" to "Login"
        )

        val clearData = mapOf(
            "usrname" to config.username,
            "newpasswd" to config.password,
            "pcomp" to "hotspot",
            "update_btn" to "Logout"
        )

        val cookies = mutableMapOf<String, String>()

        try {
            var html = executeRequest(
                urlString = loginPostUrl,
                method = "POST",
                referer = loginPageUrl,
                origin = baseLoginUrl,
                formData = loginData,
                cookies = cookies
            )

            if (html.contains("Concurrent logins exceeded", ignoreCase = true) ||
                html.contains("Maximum session limit", ignoreCase = true)
            ) {
                val delHtml = executeRequest(
                    urlString = clearSubmitUrl,
                    method = "POST",
                    referer = clearPageUrl,
                    origin = baseLoginUrl,
                    formData = clearData,
                    cookies = cookies
                )

                if (delHtml.contains("Deleted", ignoreCase = true)) {
                    html = executeRequest(
                        urlString = loginPostUrl,
                        method = "POST",
                        referer = loginPageUrl,
                        origin = baseLoginUrl,
                        formData = loginData,
                        cookies = cookies
                    )
                } else {
                    val cleanMsg = stripHtml(delHtml).ifEmpty { "Empty response from deletion endpoint." }
                    return@withContext WifiLoginResult.Failure("Auto-logout failed", cleanMsg)
                }
            }

            when {
                html.contains("Already logged in", ignoreCase = true) -> {
                    WifiLoginResult.Success("College Wi-Fi already logged in", alreadyLoggedIn = true)
                }

                html.contains("Invalid input source", ignoreCase = true) -> {
                    WifiLoginResult.Failure("Invalid input source", "Portal rejected request headers.")
                }

                html.contains("Invalid username", ignoreCase = true) -> {
                    WifiLoginResult.Failure(
                        "Invalid credentials",
                        "Check portal username and password."
                    )
                }

                else -> {
                    val statusHtml = executeRequest(
                        urlString = statusUrl,
                        method = "GET",
                        referer = loginPageUrl,
                        origin = null,
                        formData = null,
                        cookies = cookies
                    )
                    if (statusHtml.contains("You are Logged In", ignoreCase = true)) {
                        WifiLoginResult.Success("College Wi-Fi connected")
                    } else {
                        val serverMsg = stripHtml(html).ifEmpty { "No response details." }
                        WifiLoginResult.Unclear(serverMsg)
                    }
                }
            }
        } catch (e: WifiNotConnectedException) {
            WifiLoginResult.Failure(
                "Wi-Fi Not Connected",
                e.message ?: "Connect to college Wi-Fi first."
            )
        } catch (e: IOException) {
            val detail = e.message ?: e.javaClass.simpleName
            WifiLoginResult.Failure("Connection Error", detail)
        } catch (e: Exception) {
            val detail = e.message ?: e.javaClass.simpleName
            WifiLoginResult.Failure("Connection Error", detail)
        }
    }

    private suspend fun executeRequest(
        urlString: String,
        method: String,
        referer: String,
        origin: String?,
        formData: Map<String, String>?,
        cookies: MutableMap<String, String>
    ): String {
        var currentUrl = URL(urlString)
        var currentMethod = method
        var currentBody = formData?.let(::encodeFormData)

        for (hop in 0..MAX_REDIRECTS) {
            val conn = connectionFactory.openConnection(currentUrl)
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = connectTimeoutMs
                conn.readTimeout = readTimeoutMs
                conn.requestMethod = currentMethod

                applyDesktopHeaders(conn, referer, origin.takeIf { currentMethod == "POST" })

                if (cookies.isNotEmpty()) {
                    conn.setRequestProperty(
                        "Cookie",
                        cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
                    )
                }

                if (currentMethod == "POST" && currentBody != null) {
                    val bytes = currentBody.toByteArray(Charsets.UTF_8)
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    conn.setFixedLengthStreamingMode(bytes.size)
                    conn.outputStream.use { it.write(bytes) }
                }

                val statusCode = conn.responseCode
                extractCookies(conn, cookies)

                if (statusCode in REDIRECT_CODES) {
                    val location = conn.getHeaderField("Location")
                        ?: return readResponseBody(conn)
                    if (hop == MAX_REDIRECTS) {
                        throw IOException("Too many redirects ($MAX_REDIRECTS)")
                    }
                    currentUrl = URL(currentUrl, location)
                    if (statusCode == 301 || statusCode == 302 || statusCode == 303) {
                        currentMethod = "GET"
                        currentBody = null
                    }
                    continue
                }

                return readResponseBody(conn)
            } finally {
                conn.disconnect()
            }
        }

        throw IOException("Too many redirects")
    }

    private fun applyDesktopHeaders(
        conn: HttpURLConnection,
        referer: String,
        origin: String?
    ) {
        conn.setRequestProperty("User-Agent", DESKTOP_USER_AGENT)
        conn.setRequestProperty("Sec-CH-UA", SEC_CH_UA)
        conn.setRequestProperty("Sec-CH-UA-Mobile", "?0")
        conn.setRequestProperty("Sec-CH-UA-Platform", "\"Windows\"")
        conn.setRequestProperty(
            "Accept",
            "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8"
        )
        conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        conn.setRequestProperty("Upgrade-Insecure-Requests", "1")
        conn.setRequestProperty("Connection", "keep-alive")
        conn.setRequestProperty("Referer", referer)
        if (origin != null) {
            conn.setRequestProperty("Origin", origin)
        }
    }

    private fun extractCookies(conn: HttpURLConnection, cookies: MutableMap<String, String>) {
        val headerFields = conn.headerFields ?: return
        for ((key, values) in headerFields) {
            if (key != null && key.equals("Set-Cookie", ignoreCase = true)) {
                for (rawCookie in values) {
                    val pair = rawCookie.substringBefore(';').trim()
                    val eqIndex = pair.indexOf('=')
                    if (eqIndex > 0) {
                        val name = pair.substring(0, eqIndex).trim()
                        val value = pair.substring(eqIndex + 1).trim()
                        cookies[name] = value
                    }
                }
            }
        }
    }

    private fun readResponseBody(conn: HttpURLConnection): String {
        val stream = try {
            if (conn.responseCode >= HttpURLConnection.HTTP_BAD_REQUEST) {
                conn.errorStream ?: conn.inputStream
            } else {
                conn.inputStream
            }
        } catch (_: IOException) {
            conn.errorStream
        } ?: return ""

        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private fun encodeFormData(data: Map<String, String>): String =
        data.entries.joinToString("&") { (key, value) ->
            "${URLEncoder.encode(key, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}"
        }

    internal fun stripHtml(raw: String): String =
        raw.replace(Regex("<[^>]+>"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    companion object {
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/100.0.0.0 Safari/537.36"
        const val SEC_CH_UA =
            "\" Not A;Brand\";v=\"99\", \"Chromium\";v=\"100\", \"Google Chrome\";v=\"100\""

        private const val MAX_REDIRECTS = 5
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private const val PROBE_URL = "http://connectivitycheck.gstatic.com/generate_204"
        private const val PROBE_TIMEOUT_MS = 3_000

        /**
         * Verifies live internet access by checking Android network validation capabilities
         * followed by a fast HTTP 204 probe so silently expired portal sessions are detected.
         */
        suspend fun hasInternetAccess(context: Context): Boolean = withContext(Dispatchers.IO) {
            val cm = context.applicationContext
                .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return@withContext false

            val activeNetwork = cm.activeNetwork ?: return@withContext false
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return@withContext false
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            ) {
                return@withContext false
            }

            var conn: HttpURLConnection? = null
            try {
                conn = activeNetwork.openConnection(URL(PROBE_URL)) as? HttpURLConnection
                    ?: return@withContext false
                conn.instanceFollowRedirects = false
                conn.connectTimeout = PROBE_TIMEOUT_MS
                conn.readTimeout = PROBE_TIMEOUT_MS
                conn.requestMethod = "GET"
                conn.responseCode == HttpURLConnection.HTTP_NO_CONTENT
            } catch (_: Exception) {
                false
            } finally {
                conn?.disconnect()
            }
        }
    }
}
