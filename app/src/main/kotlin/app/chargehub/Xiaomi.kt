package app.chargehub

import dev.akhilnarang.cuktech.CloudDevice
import dev.akhilnarang.cuktech.CloudException
import dev.akhilnarang.cuktech.CloudSession
import dev.akhilnarang.cuktech.LoginPrompts
import dev.akhilnarang.cuktech.bind.Fe95
import dev.akhilnarang.cuktech.cloud.XiaomiCloudClient
import dev.akhilnarang.cuktech.firmware.FirmwareInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** What the Xiaomi sign-in does, or what it waits for. */
sealed interface SignIn {
    data object Idle : SignIn
    data class Working(val text: String) : SignIn
    class Captcha(val image: ByteArray) : SignIn
    data class Code(val sms: Boolean) : SignIn
    data class Browser(val url: String) : SignIn
    data class Failed(val reason: String) : SignIn

    /** The devices of the account that the app supports. */
    data class Done(val devices: List<AccountDevice>) : SignIn
}

/** A supported device of a Xiaomi account. */
class AccountDevice(val found: Found, val token: String, val region: String, val did: String)

/** The product number of the CUKTECH cable in advertisements. */
const val CABLE_PRODUCT = 0x76CF

/**
 * Recognizes a device in the device list of a Xiaomi account by the name of its model. The `pid` in this list is the type of
 * the connection. The product number exists only in advertisements.
 */
private fun modelOf(name: String?): Model? = when {
    name == null -> null
    // The registry of Xiaomi calls the cable `c2c615`, and other projects call it `c2c615u`.
    name.startsWith("njcuk.fitting.c2c615") -> Model.CUK_CABLE
    name in Fe95.MODELS.values -> Model.CUK_BRICK
    else -> null
}

/**
 * Turns the device list of one [region] into the devices that the app supports and has a token for.
 *
 * @param wanted the device from the scan that the owner wants to add. Its address is enough to find it.
 */
fun supported(devices: List<CloudDevice>, region: String, wanted: Found? = null): List<AccountDevice> = devices.mapNotNull { d ->
    val mac = d.mac?.uppercase()?.takeIf { it.matches(Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}")) } ?: return@mapNotNull null
    // The app of akhilnarang accepts both byte orders of the address, too.
    val address = wanted?.address?.takeIf { it == mac || it == mac.split(':').reversed().joinToString(":") } ?: mac
    val model = wanted?.model?.takeIf { address == wanted.address } ?: modelOf(d.model) ?: return@mapNotNull null
    // The first 12 bytes of the token are the Bluetooth sign-in token.
    val token = d.token?.take(24)?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{24}")) } ?: return@mapNotNull null
    AccountDevice(Found(address, d.name ?: model.title, Kind.XIAOMI, model, address, 0), token, region, d.did)
}

/**
 * Signs in to Xiaomi to read the Bluetooth tokens of the CUKTECH devices.
 *
 * The session stays in memory. The app stores neither the password nor the session.
 */
class XiaomiAccount(
    private val scope: CoroutineScope,
    private val log: (String) -> Unit,
    private val cloud: XiaomiCloudClient = XiaomiCloudClient(),
) : LoginPrompts {
    val state = MutableStateFlow<SignIn>(SignIn.Idle)
    private var session: CloudSession? = null
    private var devices = emptyList<AccountDevice>()
    private var answer: CompletableDeferred<String?>? = null
    private var job: Job? = null

    /** Signs in, and looks for the devices of the account. [wanted] is the device from the scan, if there is one. */
    fun signIn(username: String, password: String, wanted: Found?) {
        job?.cancel()
        job = scope.launch {
            state.value = SignIn.Working("Signing in")
            state.value = try {
                val signedIn = cloud.login(username, password, REGIONS.first(), this@XiaomiAccount)
                session = signedIn
                state.value = SignIn.Working("Looking for your devices")
                devices = findDevices(signedIn, wanted)
                SignIn.Done(devices)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudException) {
                SignIn.Failed(e.message.orEmpty().replaceFirstChar { it.uppercase() })
            }
        }
    }

    /** Asks every region, so the owner does not need to know the region of a device. */
    internal suspend fun findDevices(session: CloudSession, wanted: Found?): List<AccountDevice> = coroutineScope {
        val answers = REGIONS.map { region -> async { region to runCatching { cloud.listDevices(session.at(region)) } } }.awaitAll()
        val devices = answers.flatMap { (region, answer) ->
            log("Xiaomi $region: ${answer.fold({ it.summary() }, { it.message })}")
            supported(answer.getOrDefault(emptyList()), region, wanted)
        }.distinctBy { it.found.address }
        val silent = answers.filter { it.second.isFailure }
        if (silent.size == answers.size) throw silent.first().second.exceptionOrNull()!!
        // The device can be in a region that did not answer, so the app must not say that the account doesn't have it.
        if (silent.isNotEmpty() && devices.none { wanted == null || it.found.address == wanted.address }) throw CloudException("Xiaomi sent no device list for ${silent.joinToString { it.first }}. Try again later.")
        devices
    }

    /** One line for the connection log. It leaves out addresses, tokens, and the devices of other vendors. */
    private fun List<CloudDevice>.summary() = "$size devices" + filter { it.model?.startsWith("njcuk.") == true }.joinToString("") {
        ", ${it.model} (type ${it.pid}, ${if (it.mac == null) "no address" else "address"}, token with ${it.token?.length ?: 0} characters)"
    }

    private fun CloudSession.at(region: String) = CloudSession(userId, ssecurity, serviceToken, deviceId, skewSeconds, region)

    /** Passes the text that the owner typed to the sign-in. Null cancels the sign-in. */
    fun answer(text: String?) {
        state.value = SignIn.Working("Signing in")
        answer?.complete(text)
    }

    fun cancel() {
        job?.cancel()
        state.value = SignIn.Idle
    }

    /** Asks Xiaomi for the firmware of the device at [address]. Returns null when this session does not know the device. */
    suspend fun firmware(address: String): FirmwareInfo? {
        val device = devices.find { it.found.address == address } ?: return null
        val s = session ?: return null
        return cloud.latestFirmware(s.at(device.region), device.did, FIRMWARE_MODEL)
    }

    private suspend fun ask(prompt: SignIn): String? {
        val waiting = CompletableDeferred<String?>()
        answer = waiting
        state.value = prompt
        return waiting.await()
    }

    override suspend fun captcha(image: ByteArray) = ask(SignIn.Captcha(image))
    override suspend fun verificationCode(sms: Boolean) = ask(SignIn.Code(sms))
    override suspend fun browserConfirmation(url: String) = ask(SignIn.Browser(url)) != null

    private companion object {
        /** The CUKTECH products belong to the first region in most accounts. */
        val REGIONS = listOf("cn", "sg", "de", "us", "ru", "tw", "in", "i2")
        const val FIRMWARE_MODEL = "njcuk.fitting.ad1204"
    }
}
