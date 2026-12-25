package com.example.music_f1forhelp_dev.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.CookieHandler
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.GZIPInputStream

/**
 * All HTTP communication with the music server using standard-library
 * HttpURLConnection + CookieManager.
 */
object Server {

    class ServerException(message: String) : IOException(message)

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000

    init {
        CookieHandler.setDefault(CookieManager(null, CookiePolicy.ACCEPT_ALL))
    }

    fun clearSession() {
        (CookieHandler.getDefault() as? CookieManager)?.cookieStore?.removeAll()
    }

    fun login(baseUrl: String, password: String): String? {
        if (password.isBlank()) return "No password set."

        val connection = open("$baseUrl/login", "POST")
        connection.instanceFollowRedirects = false
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")

        return try {
            val body = "password=" + URLEncoder.encode(password, "UTF-8")
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val code = connection.responseCode
            val location = connection.getHeaderField("Location") ?: ""

            when {
                location.contains("error=1") -> "The password was not accepted."
                code in 300..399 -> null
                code == 200 -> null
                code == 404 -> "No login page at $baseUrl - is that the right address?"
                else -> "$baseUrl answered $code when logging in."
            }
        } catch (error: Exception) {
            describe(error, baseUrl)
        } finally {
            connection.disconnect()
        }
    }

    fun testConnection(baseUrl: String, password: String): String? {
        val failure = login(baseUrl, password)
        if (failure != null) return failure
        return try {
            getText(
                "$baseUrl/tracks?q=" + URLEncoder.encode("__probe_no_match__", "UTF-8"),
                baseUrl,
                password,
            )
            null
        } catch (error: Exception) {
            describe(error, baseUrl)
        }
    }

    fun fetchTracks(baseUrl: String, password: String): List<Track> {
        val body = getText("$baseUrl/tracks?status=active", baseUrl, password)
        return try {
            Track.listFromJson(body)
        } catch (_: Exception) {
            throw ServerException(
                "The server's track list could not be read. Is $baseUrl really the music server?"
            )
        }
    }

    fun fetchAppVersion(baseUrl: String, password: String): AppVersionInfo? {
        val body = getTextOrNullOn404("$baseUrl/apk/version", baseUrl, password) ?: return null
        return try {
            AppVersionInfo.fromJson(body)
        } catch (error: Exception) {
            throw ServerException("Invalid /apk/version response: ${error.message}")
        }
    }

    fun downloadTrack(
        baseUrl: String,
        password: String,
        track: Track,
        destination: File,
        allowResume: Boolean = true,
        onProgress: (receivedBytes: Long, totalBytes: Long) -> Boolean,
    ) {
        download(
            url = "$baseUrl/tracks/${track.songId}/download",
            baseUrl = baseUrl,
            password = password,
            destination = destination,
            allowResume = allowResume,
            expectedSize = track.sizeBytes,
            onProgress = onProgress,
        )
    }

    fun downloadDatabase(
        baseUrl: String,
        password: String,
        destination: File,
        onProgress: (receivedBytes: Long, totalBytes: Long) -> Boolean,
    ) {
        download(
            url = "$baseUrl/database",
            baseUrl = baseUrl,
            password = password,
            destination = destination,
            allowResume = false,
            expectedSize = -1L,
            onProgress = onProgress,
        )
    }

    fun downloadApk(
        versionCode: Long,
        expectedSize: Long,
        baseUrl: String,
        password: String,
        destination: File,
        onProgress: (receivedBytes: Long, totalBytes: Long) -> Boolean,
    ) {
        download(
            url = "$baseUrl/apk/download/$versionCode",
            baseUrl = baseUrl,
            password = password,
            destination = destination,
            allowResume = true,
            expectedSize = expectedSize,
            onProgress = onProgress,
        )
    }

    private fun open(url: String, method: String, acceptGzip: Boolean = true): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.setRequestProperty("ngrok-skip-browser-warning", "true")
        if (acceptGzip) {
            connection.setRequestProperty("Accept-Encoding", "gzip")
        }
        return connection
    }

    private fun getText(
        url: String,
        baseUrl: String,
        password: String,
        allowRetry: Boolean = true,
    ): String = getTextOrNullOn404(url, baseUrl, password, allowNotFound = false, allowRetry = allowRetry)!!

    private fun getTextOrNullOn404(
        url: String,
        baseUrl: String,
        password: String,
        allowNotFound: Boolean = true,
        allowRetry: Boolean = true,
    ): String? {
        val connection = open(url, "GET")
        try {
            val code = connection.responseCode
            if (code == 401 || code == 403) {
                connection.disconnect()
                if (!allowRetry) throw ServerException("The password was not accepted.")
                val failure = login(baseUrl, password)
                    ?: return getTextOrNullOn404(url, baseUrl, password, allowNotFound = allowNotFound, allowRetry = false)
                throw ServerException(failure)
            }
            if (allowNotFound && code == 404) {
                return null
            }
            if (code != 200) {
                throw ServerException("$baseUrl answered $code for ${URL(url).path}.")
            }
            return bodyStream(connection).use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (error: Exception) {
            throw asServerException(error, baseUrl)
        } finally {
            connection.disconnect()
        }
    }

    private fun download(
        url: String,
        baseUrl: String,
        password: String,
        destination: File,
        allowResume: Boolean,
        expectedSize: Long,
        onProgress: (receivedBytes: Long, totalBytes: Long) -> Boolean,
        allowRetry: Boolean = true,
    ) {
        destination.parentFile?.mkdirs()
        val existingBytes = if (allowResume && destination.exists()) destination.length() else 0L
        if (expectedSize > 0L && existingBytes == expectedSize) {
            onProgress(existingBytes, expectedSize)
            return
        }
        if (expectedSize > 0L && existingBytes > expectedSize) {
            destination.delete()
        }

        val resumeOffset = if (allowResume && destination.exists()) destination.length() else 0L
        // Disable gzip when requesting byte ranges so Content-Length / Range align with raw bytes.
        val connection = open(url, "GET", acceptGzip = resumeOffset == 0L)
        if (resumeOffset > 0L) {
            connection.setRequestProperty("Range", "bytes=$resumeOffset-")
        }

        try {
            val code = connection.responseCode
            if (code == 401 || code == 403) {
                connection.disconnect()
                if (!allowRetry) throw ServerException("The password was not accepted.")
                val failure = login(baseUrl, password)
                    ?: return download(
                        url, baseUrl, password, destination, allowResume, expectedSize, onProgress, allowRetry = false
                    )
                throw ServerException(failure)
            }

            // 416 means our local partial file is beyond or equal to remote EOF; restart cleanly.
            if (code == 416 && resumeOffset > 0L) {
                connection.disconnect()
                destination.delete()
                return download(
                    url, baseUrl, password, destination, allowResume = false, expectedSize, onProgress, allowRetry = false
                )
            }

            if (code != 200 && code != 206) {
                throw ServerException("$baseUrl answered $code for ${URL(url).path}.")
            }

            val append = (code == 206 && resumeOffset > 0L)
            if (!append && destination.exists()) {
                destination.delete()
            }

            val contentLength = connection.contentLengthLongCompat()
            val totalBytes = when {
                append && contentLength > 0L -> resumeOffset + contentLength
                contentLength > 0L -> contentLength
                expectedSize > 0L -> expectedSize
                else -> -1L
            }

            var received = if (append) resumeOffset else 0L
            bodyStream(connection).use { input ->
                FileOutputStream(destination, append).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        received += read
                        if (!onProgress(received, totalBytes)) {
                            throw ServerException("Cancelled.")
                        }
                    }
                }
            }
        } catch (error: Exception) {
            // Keep partial file on transient network drops if resume is enabled;
            // delete on explicit cancel or non-resumable download.
            if (!allowResume || error.message == "Cancelled.") {
                destination.delete()
            }
            throw asServerException(error, baseUrl)
        } finally {
            connection.disconnect()
        }
    }

    private fun HttpURLConnection.contentLengthLongCompat(): Long {
        val header = getHeaderField("Content-Length") ?: return -1L
        return header.toLongOrNull() ?: -1L
    }

    private fun bodyStream(connection: HttpURLConnection): InputStream {
        val stream = connection.inputStream
        return if (connection.contentEncoding?.equals("gzip", ignoreCase = true) == true) {
            GZIPInputStream(stream)
        } else {
            stream
        }
    }

    private fun asServerException(error: Exception, baseUrl: String): IOException =
        if (error is ServerException) error else ServerException(describe(error, baseUrl))

    private fun describe(error: Exception, baseUrl: String): String = when (error) {
        is java.net.UnknownHostException ->
            "Cannot find the server at $baseUrl. Check the address and connection."
        is java.net.SocketTimeoutException ->
            "The server at $baseUrl did not answer in time."
        is java.net.ConnectException ->
            "Nothing is listening at $baseUrl. Check that the port is reachable."
        is javax.net.ssl.SSLException ->
            "The secure connection to $baseUrl failed. ${error.message ?: ""}"
        else -> error.message ?: error.javaClass.simpleName
    }
}
