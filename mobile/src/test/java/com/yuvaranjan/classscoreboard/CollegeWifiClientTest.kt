package com.yuvaranjan.classscoreboard

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

class CollegeWifiClientTest {

    private data class RecordedRequest(
        val url: String,
        val method: String,
        val headers: Map<String, String>,
        val body: String
    )

    private class FakeHttpURLConnection(
        url: URL,
        private val statusCode: Int,
        private val responseBody: String,
        private val responseHeaders: Map<String, List<String>> = emptyMap(),
        private val onDisconnect: (RecordedRequest) -> Unit
    ) : HttpURLConnection(url) {

        private val requestHeadersMap = mutableMapOf<String, String>()
        private val outputBuffer = ByteArrayOutputStream()

        override fun setRequestProperty(key: String?, value: String?) {
            if (key != null && value != null) {
                requestHeadersMap[key] = value
            }
        }

        override fun getRequestProperty(key: String?): String? = requestHeadersMap[key]

        override fun getOutputStream(): OutputStream = outputBuffer

        override fun getResponseCode(): Int = statusCode

        override fun getHeaderFields(): Map<String, List<String>> = responseHeaders

        override fun getHeaderField(name: String?): String? =
            responseHeaders.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }
                ?.value
                ?.firstOrNull()

        override fun getInputStream(): InputStream =
            ByteArrayInputStream(responseBody.toByteArray(Charsets.UTF_8))

        override fun getErrorStream(): InputStream? = null

        override fun disconnect() {
            onDisconnect(
                RecordedRequest(
                    url = url.toString(),
                    method = requestMethod,
                    headers = requestHeadersMap.toMap(),
                    body = outputBuffer.toString(Charsets.UTF_8.name())
                )
            )
        }

        override fun usingProxy(): Boolean = false

        override fun connect() {}
    }

    @Test
    fun login_normalSuccess_sendsDesktopHeadersAndVerifiesStatus() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val client = CollegeWifiClient(
            connectionFactory = { url ->
                when (url.toString()) {
                    "http://172.100.64.1:2280/submit/user_login.php" -> FakeHttpURLConnection(
                        url = url,
                        statusCode = 200,
                        responseBody = "<html><body>Submitting...</body></html>",
                        responseHeaders = mapOf("Set-Cookie" to listOf("PHPSESSID=abc123; Path=/"))
                    ) { recorded.add(it) }

                    "http://172.100.64.1:2281/submit/status_popup.php" -> FakeHttpURLConnection(
                        url = url,
                        statusCode = 200,
                        responseBody = "<html><body>You are Logged In</body></html>"
                    ) { recorded.add(it) }

                    else -> error("Unexpected URL: $url")
                }
            }
        )

        val result = client.login(CollegeWifiConfig())

        assertTrue(result is WifiLoginResult.Success)
        val success = result as WifiLoginResult.Success
        assertEquals("College Wi-Fi connected", success.message)
        assertEquals(false, success.alreadyLoggedIn)
        assertEquals(2, recorded.size)

        val loginReq = recorded[0]
        assertEquals("POST", loginReq.method)
        assertEquals(CollegeWifiClient.DESKTOP_USER_AGENT, loginReq.headers["User-Agent"])
        assertEquals("\"Windows\"", loginReq.headers["Sec-CH-UA-Platform"])
        assertTrue(loginReq.body.contains("usrname=25am040"))
        assertTrue(loginReq.body.contains("newpasswd=123456"))

        val statusReq = recorded[1]
        assertEquals("GET", statusReq.method)
        assertEquals("PHPSESSID=abc123", statusReq.headers["Cookie"])
    }

    @Test
    fun login_alreadyLoggedIn_returnsSuccessWithoutStatusCheck() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val client = CollegeWifiClient(
            connectionFactory = { url ->
                FakeHttpURLConnection(
                    url = url,
                    statusCode = 200,
                    responseBody = "<html>Already logged in</html>"
                ) { recorded.add(it) }
            }
        )

        val result = client.login(CollegeWifiConfig())

        assertTrue(result is WifiLoginResult.Success)
        assertTrue((result as WifiLoginResult.Success).alreadyLoggedIn)
        assertEquals(1, recorded.size)
    }

    @Test
    fun login_concurrentLoginsExceeded_clearsOldSessionAndRetries() = runBlocking {
        var loginAttempts = 0
        val recorded = mutableListOf<RecordedRequest>()
        val client = CollegeWifiClient(
            connectionFactory = { url ->
                when (url.toString()) {
                    "http://172.100.64.1:2280/submit/user_login.php" -> {
                        loginAttempts++
                        val body = if (loginAttempts == 1) {
                            "<html>Concurrent logins exceeded</html>"
                        } else {
                            "<html>Accepted</html>"
                        }
                        FakeHttpURLConnection(url, 200, body) { recorded.add(it) }
                    }

                    "http://172.100.64.1:2280/submit/del_old_user_session.php" -> FakeHttpURLConnection(
                        url = url,
                        statusCode = 200,
                        responseBody = "<html>Old session Deleted</html>"
                    ) { recorded.add(it) }

                    "http://172.100.64.1:2281/submit/status_popup.php" -> FakeHttpURLConnection(
                        url = url,
                        statusCode = 200,
                        responseBody = "<html>You are Logged In</html>"
                    ) { recorded.add(it) }

                    else -> error("Unexpected URL: $url")
                }
            }
        )

        val result = client.login(CollegeWifiConfig())

        assertTrue(result is WifiLoginResult.Success)
        assertEquals(4, recorded.size)
        assertEquals("http://172.100.64.1:2280/submit/del_old_user_session.php", recorded[1].url)
        assertTrue(recorded[1].body.contains("update_btn=Logout"))
    }

    @Test
    fun login_invalidCredentials_returnsFailure() = runBlocking {
        val client = CollegeWifiClient(
            connectionFactory = { url ->
                FakeHttpURLConnection(url, 200, "<html>Invalid username or password</html>") {}
            }
        )

        val result = client.login(CollegeWifiConfig())

        assertTrue(result is WifiLoginResult.Failure)
        assertEquals("Invalid credentials", (result as WifiLoginResult.Failure).title)
    }

    @Test
    fun login_noWifi_returnsWifiNotConnectedFailure() = runBlocking {
        val client = CollegeWifiClient(
            connectionFactory = {
                throw WifiNotConnectedException("Not connected to Wi-Fi. Connect to college Wi-Fi first.")
            }
        )

        val result = client.login(CollegeWifiConfig())

        assertTrue(result is WifiLoginResult.Failure)
        assertEquals("Wi-Fi Not Connected", (result as WifiLoginResult.Failure).title)
    }
}
