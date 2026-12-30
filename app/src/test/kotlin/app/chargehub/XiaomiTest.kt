package app.chargehub

import dev.akhilnarang.cuktech.CloudException
import dev.akhilnarang.cuktech.CloudSession
import dev.akhilnarang.cuktech.cloud.MiEnvelope
import dev.akhilnarang.cuktech.cloud.XiaomiCloudClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

private const val TOKEN = "0123456789abcdef01234567"
private const val LAMP = """{"did":"1","pid":"0","model":"yeelink.light.nl1","name":"Lamp","mac":"AA:BB:CC:DD:EE:02","token":"00112233445566778899aabbccddeeff"}"""

private fun cable(model: String = "njcuk.fitting.c2c615", mac: String = "AA:BB:CC:DD:EE:FF") =
    """{"did":"blt.3.1","pid":"6","model":"$model","name":"CUKTECH 10 Cable Ultra","mac":"$mac","token":"$TOKEN","localip":"","isOnline":true}"""

/** Plays the servers of Xiaomi behind the real client. */
class XiaomiTest {
    private val secret = Base64.getEncoder().encodeToString(ByteArray(16) { it.toByte() })
    private val session = CloudSession("1", secret, "service", "device", 0.0, "cn")
    private val scanned = Found("AA:BB:CC:DD:EE:FF", "C2C615U", Kind.XIAOMI, Model.CUK_CABLE, "", -40)
    private val log = mutableListOf<String>()

    /** Looks for devices in an account whose regions hold [lists]. The regions in [broken] answer with an error. */
    private fun find(lists: Map<String, String>, wanted: Found? = scanned, broken: Set<String> = emptySet()): List<AccountDevice> {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val region = request.url.host.substringBefore("api.io.mi.com").trimEnd('.').ifEmpty { "cn" }
            val form = request.body as FormBody
            val nonce = form.value((0 until form.size).first { form.name(it) == "_nonce" })
            val key = Base64.getDecoder().decode(MiEnvelope.signedNonce(secret, nonce))
            val answer = """{"code":0,"message":"ok","result":{"list":[${lists[region].orEmpty()}]}}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(if (region in broken) 500 else 200).message("")
                .body(Base64.getEncoder().encodeToString(MiEnvelope.Rc4(key).crypt(answer.toByteArray())).toResponseBody()).build()
        }.build()
        val account = XiaomiAccount(CoroutineScope(Dispatchers.Unconfined), { synchronized(log) { log += it } }, XiaomiCloudClient(http))
        return runBlocking { account.findDevices(session, wanted) }
    }

    @Test
    fun findsTheCableInItsRegion() {
        val device = find(mapOf("cn" to LAMP, "sg" to "$LAMP,${cable()}"), broken = setOf("ru")).single()
        assertEquals("AA:BB:CC:DD:EE:FF", device.found.address)
        assertEquals(Model.CUK_CABLE, device.found.model)
        assertEquals(TOKEN, device.token)
        assertEquals("sg", device.region)
        // The log has to explain a failure without a secret in it.
        assertTrue(log.toString(), "Xiaomi sg: 2 devices, njcuk.fitting.c2c615 (type 6, address, token with 24 characters)" in log)
        assertFalse(log.toString(), log.any { TOKEN in it || "AA:BB" in it || "yeelink" in it })
    }

    @Test
    fun findsTheScannedDeviceByItsAddress() {
        // The name of the model is not the only way, and the bytes of the address can come in reverse order.
        assertEquals(Model.CUK_CABLE, find(mapOf("cn" to cable(model = "njcuk.fitting.other"))).single().found.model)
        assertEquals("AA:BB:CC:DD:EE:FF", find(mapOf("cn" to cable(mac = "FF:EE:DD:CC:BB:AA"))).single().found.address)
        assertEquals(1, find(mapOf("cn" to cable(model = "njcuk.fitting.c2c615u")), wanted = null).size)
        assertTrue(find(mapOf("cn" to cable(model = "njcuk.fitting.other")), wanted = null).isEmpty())
    }

    @Test
    fun aSilentRegionIsNotAnEmptyAccount() {
        assertTrue(find(mapOf("cn" to LAMP)).isEmpty())
        val error = assertThrows(CloudException::class.java) { find(mapOf("cn" to LAMP), broken = setOf("sg", "de")) }
        assertEquals("Xiaomi sent no device list for sg, de. Try again later.", error.message)
        // The account has another supported device, but the chosen one can be in the region without an answer.
        val other = cable(mac = "AA:BB:CC:DD:EE:01")
        assertThrows(CloudException::class.java) { find(mapOf("cn" to other), broken = setOf("sg")) }
        assertEquals(1, find(mapOf("cn" to other)).size)
        assertEquals(1, find(mapOf("cn" to other), wanted = null, broken = setOf("sg")).size)
    }
}
