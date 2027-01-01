package app.acraceengineer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.NetworkInterface
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder

const val HTTP_PORT = 9680
const val DISCOVERY_PORT = 9681

data class Pc(val name: String, val host: String, val port: Int = HTTP_PORT) {
    val address get() = if (port == HTTP_PORT) host else "$host:$port"
}

/** The PC answered, but with an error it can explain. */
class PcError(message: String, val status: Int) : IOException(message)

/** The address itself is wrong, whatever the network is doing. */
class AddressError(message: String) : IOException(message)

/** A reply, and when it was saved if the PC couldn't be reached just now. */
data class Reply<T>(val value: T, val savedAt: Long? = null)

/** For requests about one car on one track. */
fun Combo?.query(before: String = ""): String {
    if (this == null) return ""
    fun e(s: String) = URLEncoder.encode(s, "UTF-8")
    return before + "car=${e(car)}&track=${e(track)}&layout=${e(layout)}"
}

/** "192.168.1.24", "192.168.1.24:9680" or "gaming-pc.local", or null. */
fun parseAddress(text: String): Pair<String, Int>? {
    val m = Regex("""(?:http://)?([A-Za-z0-9.-]{1,253})(?::(\d{1,5}))?/?""").matchEntire(text.trim()) ?: return null
    val port = m.groupValues[2].ifEmpty { "$HTTP_PORT" }.toInt()
    return if (port in 1..65535) m.groupValues[1] to port else null
}

fun InetAddress.isHome() = isSiteLocalAddress || isLoopbackAddress || isLinkLocalAddress ||
    (this is Inet6Address && (address[0].toInt() and 0xFE) == 0xFC)

class PcClient(private val saved: File) {
    private fun open(pc: Pc, path: String): HttpURLConnection {
        val ip = InetAddress.getAllByName(pc.host).firstOrNull { it.isHome() }
            ?: throw AddressError("That address isn't on your home network.")
        val host = ip.hostAddress!!.let { if (ip is Inet6Address) "[$it]" else it }
        return (URL("http://$host:${pc.port}/api/$path").openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
            connectTimeout = 3000
            readTimeout = 30000
            instanceFollowRedirects = false
            useCaches = false
        }
    }

    private fun send(pc: Pc, token: String?, path: String, body: JSONObject?): String = bytes(pc, token, path, body).decodeToString()

    private fun bytes(pc: Pc, token: String?, path: String, body: JSONObject?): ByteArray {
        val c = open(pc, path)
        try {
            token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            val raw = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
            if (code == 200) return raw
            val why = try { JSONObject(raw.decodeToString()).getString("error") } catch (_: JSONException) { "Your PC sent an unexpected answer." }
            throw PcError(why, code)
        } finally {
            c.disconnect()
        }
    }

    suspend fun hello(pc: Pc): Pc = withContext(Dispatchers.IO) {
        val o = json(send(pc, null, "hello", null))
        if (o.optString("app") != "ac-race-engineer") throw AddressError("That address isn't running the PC helper.")
        pc.copy(name = o.getString("name"))
    }

    suspend fun pair(pc: Pc, code: String, phone: String): String = withContext(Dispatchers.IO) {
        json(send(pc, null, "pair", JSONObject().put("code", code).put("name", phone))).getString("token")
    }

    suspend fun setGoal(pc: Pc, token: String, lapId: Int, corner: Int) = withContext(Dispatchers.IO) {
        send(pc, token, "goal", JSONObject().put("lap_id", lapId).put("corner", corner))
        Unit
    }

    /** Falls back to the last copy when the PC is off or away. */
    suspend fun <T> get(pc: Pc, token: String, path: String, parse: (JSONObject) -> T): Reply<T> = withContext(Dispatchers.IO) {
        val copy = File(saved, URLEncoder.encode(path, "UTF-8") + ".json")
        try {
            val text = send(pc, token, path, null)
            val value = parse(json(text))
            saved.mkdirs()
            val tmp = File.createTempFile("get", null, saved)
            tmp.writeText(text)
            tmp.renameTo(copy)
            trim()
            Reply(value)
        } catch (e: PcError) {
            throw e
        } catch (e: IOException) {
            if (!copy.exists()) throw IOException("Can't reach your PC. Check that the helper is running and both are on the same Wi-Fi.", e)
            Reply(parse(json(copy.readText())), copy.lastModified())
        }
    }

    /** The game's picture of a car, or null. Asked for again after a day, in case the skin changed. */
    suspend fun photo(pc: Pc, token: String, car: String): ByteArray? = withContext(Dispatchers.IO) {
        val copy = File(File(saved, "photos"), URLEncoder.encode(car, "UTF-8") + ".jpg")
        if (System.currentTimeMillis() - copy.lastModified() < 86_400_000) return@withContext copy.readBytes()
        try {
            bytes(pc, token, "photos/" + URLEncoder.encode(car, "UTF-8").replace("+", "%20"), null).also {
                copy.parentFile!!.mkdirs()
                copy.writeBytes(it)
            }
        } catch (e: PcError) {
            if (e.status != 404) throw e
            null
        } catch (e: IOException) {
            if (copy.exists()) copy.readBytes() else throw e
        }
    }

    /** Not kept, for figures that change several times a second. */
    suspend fun live(pc: Pc, token: String): Live = withContext(Dispatchers.IO) { parseLive(json(send(pc, token, "live", null))) }

    private fun trim() {
        saved.listFiles { f -> f.isFile }?.sortedByDescending { it.lastModified() }?.drop(60)?.forEach { it.delete() }
    }

    fun forget() {
        saved.deleteRecursively()
    }

    private fun json(text: String) = try {
        JSONObject(text)
    } catch (e: JSONException) {
        throw IOException("Your PC sent an unexpected answer.", e)
    }
}

/** Asks everyone on the Wi-Fi and reports each PC helper that answers. */
suspend fun findPcs(port: Int = DISCOVERY_PORT, extra: List<InetAddress> = emptyList(), onFound: suspend (Pc) -> Unit) =
    withContext(Dispatchers.IO) {
        val seen = HashSet<String>()
        val ask = "AC-RACE-ENGINEER?".toByteArray()
        val targets = extra + InetAddress.getByName("255.255.255.255") +
            (NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast })
        DatagramSocket().use { s ->
            s.broadcast = true
            s.soTimeout = 200
            repeat(3) {
                for (t in targets.distinct()) try { s.send(DatagramPacket(ask, ask.size, t, port)) } catch (_: IOException) {}
                val until = System.nanoTime() + 900_000_000
                while (System.nanoTime() < until) {
                    val p = DatagramPacket(ByteArray(1024), 1024)
                    try { s.receive(p) } catch (_: SocketTimeoutException) { continue }
                    val o = try { JSONObject(String(p.data, 0, p.length)) } catch (_: JSONException) { continue }
                    val host = p.address.hostAddress ?: continue
                    val http = o.optInt("port")
                    if (o.optString("app") == "ac-race-engineer" && p.address.isHome() && http in 1..65535 && seen.add("$host:$http"))
                        withContext(Dispatchers.Main) { onFound(Pc(o.optString("name", "Gaming PC"), host, http)) }
                }
            }
        }
    }

/** The other addresses next to this phone's own on Wi-Fi, at most 253 of them. */
fun neighbours(own: Inet4Address, prefix: Int): List<InetAddress> {
    val me = own.address.fold(0) { n, b -> (n shl 8) or (b.toInt() and 0xFF) }
    val mask = -1 shl (32 - prefix.coerceIn(24, 30))
    return ((me and mask) + 1 until (me or mask.inv())).filter { it != me }
        .map { InetAddress.getByAddress(byteArrayOf((it shr 24).toByte(), (it shr 16).toByte(), (it shr 8).toByte(), it.toByte())) }
}

private fun wifiNeighbours() = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
    // Mobile data has no broadcast address, so this never scans the carrier's network.
    .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }.flatMap { it.interfaceAddresses }
    .filter { it.broadcast != null && it.address is Inet4Address && it.address.isSiteLocalAddress }
    .flatMap { neighbours(it.address as Inet4Address, it.networkPrefixLength.toInt()) }

/** For routers that don't pass broadcasts on: tries the helper's port at each address on the Wi-Fi. */
suspend fun PcClient.scanForPcs(port: Int = HTTP_PORT, hosts: List<InetAddress>? = null, onFound: suspend (Pc) -> Unit) = coroutineScope {
    val limit = Semaphore(40)
    withContext(Dispatchers.IO) { hosts ?: wifiNeighbours() }.map { ip ->
        async(Dispatchers.IO) {
            limit.withPermit {
                try {
                    Socket(Proxy.NO_PROXY).use { it.connect(InetSocketAddress(ip, port), 700) }
                    val pc = hello(Pc("Gaming PC", ip.hostAddress!!, port))
                    withContext(Dispatchers.Main) { onFound(pc) }
                } catch (_: IOException) {
                }
            }
        }
    }.awaitAll()
    Unit
}
