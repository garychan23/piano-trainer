package com.pianotrainer.app.data

import com.pianotrainer.importer.ImportException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder

/**
 * Talks to the converter running on the PC (`python -m pianotrainer_omr serve`):
 * sends a PDF, gets back a score package zip.
 */
object ConverterClient {

    /** "192.168.1.20", "192.168.1.20:8765" or "http://pc.local:8765" -> base URL. */
    fun baseUrl(address: String): String? {
        val a = address.trim().trimEnd('/')
        if (a.isEmpty()) return null
        val withScheme = if (a.startsWith("http://") || a.startsWith("https://")) a else "http://$a"
        val hostPart = withScheme.substringAfter("://")
        return if (':' in hostPart) withScheme else "$withScheme:$DEFAULT_PORT"
    }

    /** Returns the converter's version, or throws with a readable reason. */
    suspend fun ping(address: String): String = withContext(Dispatchers.IO) {
        val base = baseUrl(address) ?: throw ImportException("Set the PC converter address in Settings first")
        val conn = (URL("$base/ping").openConnection() as HttpURLConnection).apply {
            connectTimeout = 4000; readTimeout = 4000
        }
        try {
            if (conn.responseCode != 200) throw ImportException("The PC answered with error ${conn.responseCode}")
            val o = JSONObject(conn.inputStream.bufferedReader().readText())
            if (o.optString("app") != "pianotrainer-omr") throw ImportException("Something else is running at $base")
            o.optString("version")
        } catch (e: IOException) {
            throw ImportException(unreachable(base, e), e)
        } finally {
            conn.disconnect()
        }
    }

    /** Uploads [pdf] and waits for the converted package (Audiveris takes 20 s to a few minutes). */
    suspend fun convert(address: String, fileName: String, pdf: ByteArray): ByteArray = withContext(Dispatchers.IO) {
        val base = baseUrl(address)
            ?: throw ImportException("To import a PDF, start the converter on your PC and enter its address in Settings.")
        val conn = (URL("$base/convert").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 5000
            readTimeout = 15 * 60 * 1000
            setFixedLengthStreamingMode(pdf.size)
            setRequestProperty("Content-Type", "application/pdf")
            setRequestProperty("X-Filename", URLEncoder.encode(fileName, "UTF-8").replace("+", "%20"))
        }
        try {
            conn.outputStream.use { it.write(pdf) }
            val code = conn.responseCode
            if (code != 200) {
                val msg = conn.errorStream?.bufferedReader()?.readText()?.take(400).orEmpty()
                throw ImportException("The PC couldn't convert $fileName: ${msg.ifBlank { "error $code" }}")
            }
            conn.inputStream.use { it.readBytes() }
        } catch (e: SocketTimeoutException) {
            throw ImportException("The PC took too long to convert $fileName", e)
        } catch (e: IOException) {
            throw ImportException(unreachable(base, e), e)
        } finally {
            conn.disconnect()
        }
    }

    private fun unreachable(base: String, e: IOException) =
        "Couldn't reach the converter at $base. Check it's running on the PC (python -m pianotrainer_omr serve), " +
            "the phone is on the same Wi-Fi, and Windows Firewall allows it. (${e.javaClass.simpleName})"

    const val DEFAULT_PORT = 8765
}
