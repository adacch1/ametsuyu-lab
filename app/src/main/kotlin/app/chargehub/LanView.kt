package app.chargehub

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Serves one page with the current readings to browsers on the local network.
 *
 * The server only reads: it knows two addresses, ignores everything else in a request, and never changes a device.
 */
class LanView(context: Context, private val hub: Hub) : AutoCloseable {
    private val host = localAddress(context)
    private val server = host?.let { runCatching { ServerSocket(PORT, 8, it) }.getOrNull() }
    private val workers = ThreadPoolExecutor(4, 4, 0, TimeUnit.SECONDS, ArrayBlockingQueue(8))
    private val page = context.resources.openRawResource(R.raw.lan).use { it.readBytes() }

    init {
        if (host == null || server == null) {
            hub.log("The network page needs a Wi-Fi connection.")
        } else {
            hub.log("The network page is at http://${host.hostAddress}:$PORT")
            thread(name = "lan-view", isDaemon = true) {
                while (!server.isClosed) {
                    val client = try {
                        server.accept()
                    } catch (e: IOException) {
                        break
                    }
                    try {
                        workers.execute { client.use { runCatching { answer(it) } } }
                    } catch (e: RejectedExecutionException) {
                        // More clients than any household has. Another one would only use up memory.
                        client.close()
                    }
                }
            }
        }
    }

    private fun answer(client: Socket) {
        client.soTimeout = 3_000
        val input = client.getInputStream()
        // A browser sends far less. A longer request is not from the page.
        val head = input.readHead(8_192)
        val reply = lanReply(head, "${host!!.hostAddress}:$PORT", page) { readings(hub.devices.value) }
        client.getOutputStream().run {
            write(reply)
            flush()
        }
    }

    override fun close() {
        server?.close()
        workers.shutdownNow()
    }

    companion object {
        private const val PORT = 8765

        private fun localAddress(context: Context): InetAddress? {
            val network = context.getSystemService(ConnectivityManager::class.java)
            val active = network.activeNetwork ?: return null
            // Never offer the page on a mobile network.
            val kind = network.getNetworkCapabilities(active) ?: return null
            if (!kind.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !kind.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return null
            return network.getLinkProperties(active)?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
        }

        fun address(context: Context): String? = localAddress(context)?.let { "http://${it.hostAddress}:$PORT" }
    }
}

/** Reads up to the blank line that ends the header of a request. Stops after [millis], so a slow client cannot keep a worker. */
fun java.io.InputStream.readHead(limit: Int, millis: Long = 5_000): String {
    val out = StringBuilder()
    val end = System.nanoTime() + millis * 1_000_000
    while (out.length < limit && !out.endsWith("\r\n\r\n") && System.nanoTime() < end) {
        val c = read()
        if (c < 0) break
        out.append(c.toChar())
    }
    return out.toString()
}

/** Returns the complete answer to the request in [head]. [host] is the only name that the page accepts. */
fun lanReply(head: String, host: String, page: ByteArray, readings: () -> String): ByteArray {
    val lines = head.split("\r\n")
    val request = lines.first().split(' ')
    val name = lines.firstOrNull { it.startsWith("host:", ignoreCase = true) }?.substringAfter(':')?.trim()
    val (status, type, body) = when {
        // A page on the internet could point its own name at this phone to read the values.
        name != host -> Triple("403 Forbidden", "text/plain", "Open http://$host".toByteArray())
        request.first() != "GET" -> Triple("405 Method Not Allowed", "text/plain", "Read only".toByteArray())
        request.getOrNull(1) == "/" -> Triple("200 OK", "text/html; charset=utf-8", page)
        request.getOrNull(1) == "/data" -> Triple("200 OK", "application/json", readings().toByteArray())
        else -> Triple("404 Not Found", "text/plain", "Not found".toByteArray())
    }
    val header = "HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nCache-Control: no-store\r\n" +
        "X-Content-Type-Options: nosniff\r\nContent-Security-Policy: default-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'\r\n" +
        "Connection: close\r\n\r\n"
    return header.toByteArray() + body
}

/** The readings for the page. They leave out serial numbers and Bluetooth addresses. */
fun readings(devices: List<DeviceUi>): String = JSONObject()
    .put("total", watts(devices.delivered()))
    .put(
        "devices",
        JSONArray(
            devices.map { d ->
                JSONObject().put("name", d.name).put("live", d.live).put("watts", watts(d.watts))
                    .put("battery", d.battery?.percent)
                    .put(
                        "ports",
                        JSONArray(
                            d.ports.map { p ->
                                JSONObject().put("name", p.label).put("off", p.on == false).put("watts", watts(p.watts))
                                    .put("volts", "%.2f V".format(p.volts)).put("amps", "%.2f A".format(p.amps))
                            },
                        ),
                    )
            },
        ),
    ).toString()
