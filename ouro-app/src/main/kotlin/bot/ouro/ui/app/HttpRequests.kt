package bot.ouro.ui.app

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.NoRouteToHostException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.io.encoding.Base64

/** Requests with the platform's own client, so an app carries no other. */
internal class HttpRequests(private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }) : Requests {
    override fun send(input: Json, stopWith: (() -> Unit) -> Unit): Json {
        val url = try {
            URL(input["url"] as String)
        } catch (failure: MalformedURLException) {
            throw JobFailed("refused", failure)
        }
        if (url.protocol !in listOf("https", "http") || url.host.isNullOrEmpty()) throw JobFailed("refused")
        val connection = open(url)
        stopWith { connection.disconnect() }
        try {
            connection.requestMethod = (input["method"] as String).uppercase(java.util.Locale.ROOT)
            connection.connectTimeout = CONNECT_MS
            connection.readTimeout = HostJobs.LIMITS.getValue("request").toInt()
            connection.useCaches = false
            for ((name, value) in HostMessages.obj(input["headers"]).orEmpty()) connection.setRequestProperty(name, value as String)
            if (input["retryable"] == true) connection.setRequestProperty("Idempotency-Key", input["idempotencyKey"] as String)
            (input["body"] as? String)?.let { body ->
                val bytes = Base64.decode(body)
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            if (status !in 100..599) throw JobFailed("damaged")
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val body = ByteArrayOutputStream()
            stream?.use { it.copyTo(body) }
            // Null names the status line. Header names are the same in any case, so they are given in lower case, as browsers do.
            val headers = connection.headerFields.orEmpty().filterKeys { it != null }
                .entries.associate { (name, values) -> name.lowercase(java.util.Locale.ROOT) to values.joinToString(", ") }
            return mapOf("status" to status.toLong(), "headers" to headers, "body" to Base64.encode(body.toByteArray()))
        } catch (failure: JobFailed) {
            throw failure
        } catch (failure: IOException) {
            throw JobFailed(reasonFor(failure), failure)
        } catch (failure: RuntimeException) {
            // No permission to use the network, or a header or a method that can't be sent.
            throw JobFailed("refused", failure)
        } finally {
            connection.disconnect()
        }
    }

    private fun reasonFor(failure: IOException) = when (failure) {
        is SocketTimeoutException -> "timed-out"
        is UnknownHostException, is ConnectException, is NoRouteToHostException -> "offline"
        is ProtocolException, is SSLException -> "refused"
        is SocketException, is EOFException -> "offline"
        // Android refuses plain http this way, unless the app's network security settings allow it.
        else -> if (failure.message?.contains("Cleartext") == true) "refused" else "damaged"
    }

    private companion object { const val CONNECT_MS = 15_000 }
}
