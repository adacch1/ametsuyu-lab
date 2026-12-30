package app.chargehub.ble

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private val CLIENT_CONFIG = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

/**
 * Android keeps a link for 4 s after the last app leaves it. If the app comes back in that time, the device never notices. It
 * continues the old session, and ignores a sign-in.
 */
private const val LINGER_MS = 4_500L

/** When the app left the link to each device, on the clock that never jumps. */
private val left = ConcurrentHashMap<String, Long>()

/**
 * One GATT connection with suspending calls. Android accepts one GATT operation at a time,
 * so each call waits for the callback of the call before it.
 */
@SuppressLint("MissingPermission")
class Gatt(private val context: Context, private val device: BluetoothDevice) {
    /** Each notification as its characteristic and value. Closes with an [IOException] when the link drops. */
    val notifications = Channel<Pair<UUID, ByteArray>>(Channel.UNLIMITED)

    var mtu = 23
        private set

    private var gatt: BluetoothGatt? = null

    /** Whether the link is up as far as this app knows. */
    @Volatile
    private var up = false
    private val lock = Mutex()
    private val connected = CompletableDeferred<Unit>()

    private enum class Op { MTU, DISCOVER, DESCRIPTOR, WRITE }

    // A device can start its own MTU exchange, so a callback completes only a call of its kind.
    @Volatile
    private var pending: Pair<Op, CompletableDeferred<Int>>? = null

    private fun finish(op: Op, status: Int) {
        pending?.takeIf { it.first == op }?.second?.complete(status)
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                up = true
                connected.complete(Unit)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                up = false
                val reason = when {
                    status in 19..21 -> "The device closed the connection"
                    connected.isCompleted -> "The connection was lost"
                    else -> "The device did not connect"
                }
                val error = IOException(reason, IOException("Bluetooth status $status"))
                connected.completeExceptionally(error)
                pending?.second?.completeExceptionally(error)
                notifications.close(error)
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) this@Gatt.mtu = mtu
            finish(Op.MTU, status)
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            finish(Op.DISCOVER, status)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            finish(Op.DESCRIPTOR, status)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            finish(Op.WRITE, status)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            notifications.trySend(c.uuid to value)
        }
    }

    /** Connects, asks for a 247-byte MTU, and discovers the services. */
    suspend fun connect() {
        delay(((left[device.address] ?: lastEnd()) + LINGER_MS - SystemClock.elapsedRealtime()).coerceIn(0, LINGER_MS))
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        withTimeoutOrNull(20_000) { connected.await() } ?: throw IOException("The device did not connect")
        run(Op.MTU, "The MTU request") { it.requestMtu(247) }
        run(Op.DISCOVER, "The service discovery") { it.discoverServices() }
    }

    suspend fun subscribe(service: UUID, char: UUID) {
        val c = characteristic(service, char)
        val descriptor = c.getDescriptor(CLIENT_CONFIG) ?: throw IOException("$char sends no notifications")
        run(Op.DESCRIPTOR, "The subscription") {
            it.setCharacteristicNotification(c, true) &&
                it.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                BluetoothStatusCodes.SUCCESS
        }
    }

    /** Writes [data]. Uses a write without response when [noResponse] is set and [char] allows it. */
    suspend fun write(service: UUID, char: UUID, data: ByteArray, noResponse: Boolean) {
        val c = characteristic(service, char)
        val canSkipResponse = c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
        val canWrite = c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
        val type = if ((noResponse && canSkipResponse) || !canWrite) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        run(Op.WRITE, "The write") { it.writeCharacteristic(c, data, type) == BluetoothStatusCodes.SUCCESS }
    }

    fun close() {
        if (up) left[device.address] = SystemClock.elapsedRealtime()
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        notifications.close(IOException("Closed"))
    }

    /** When Android ended the app the last time. The app had no chance to leave its links then. */
    private fun lastEnd(): Long {
        val end = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 1).firstOrNull() ?: return -LINGER_MS
        return SystemClock.elapsedRealtime() - (System.currentTimeMillis() - end.timestamp)
    }

    private fun characteristic(service: UUID, char: UUID): BluetoothGattCharacteristic =
        gatt?.getService(service)?.getCharacteristic(char) ?: throw IOException("The device has no characteristic $char")

    private suspend fun run(op: Op, what: String, start: (BluetoothGatt) -> Boolean) = lock.withLock {
        val g = gatt ?: throw IOException("Not connected")
        val done = CompletableDeferred<Int>()
        pending = op to done
        val started = try {
            start(g)
        } catch (e: SecurityException) {
            throw e
        } catch (e: RuntimeException) {
            // Android throws its own errors after somebody turns Bluetooth off, and their texts are not for people.
            throw IOException("The connection was lost", e)
        }
        if (!started) throw silent("$what did not start")
        val status = withTimeoutOrNull(10_000) { done.await() } ?: throw silent("$what timed out")
        if (status != BluetoothGatt.GATT_SUCCESS) throw silent("$what failed with Bluetooth status $status")
    }

    /** The message is for people. The cause carries [detail] to the connection log. */
    private fun silent(detail: String) = IOException("The device does not respond", IOException(detail))
}
