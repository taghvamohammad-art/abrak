package ir.abrak.parent.adb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/*
 * Just enough of adb's host side, over a USB cable from this phone (USB host /
 * OTG) to the child's phone: connect with our RSA key, run shell commands and
 * stream an APK into "cmd package install". Single-threaded and sequential —
 * one command at a time is all the installer needs.
 *
 * Message: six little-endian u32 (command, arg0, arg1, length, checksum,
 * magic = ~command), then the payload in a separate USB transfer.
 */

private const val A_CNXN = 0x4e584e43
private const val A_AUTH = 0x48545541
private const val A_OPEN = 0x4e45504f
private const val A_OKAY = 0x59414b4f
private const val A_CLSE = 0x45534c43
private const val A_WRTE = 0x45545257

private const val AUTH_TOKEN = 1
private const val AUTH_SIGNATURE = 2
private const val AUTH_RSAPUBLICKEY = 3

private const val VERSION = 0x01000000
private const val MAX_PAYLOAD = 4096

class AdbException(message: String) : IOException(message)

/** The adb interface of a USB device: vendor class 0xFF, subclass 0x42, protocol 1. */
fun UsbDevice.adbInterface(): UsbInterface? =
    (0 until interfaceCount).map { getInterface(it) }.firstOrNull {
        it.interfaceClass == 0xFF && it.interfaceSubclass == 0x42 && it.interfaceProtocol == 1
    }

class AdbMessage(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

/** Raw adb messages over USB bulk endpoints. */
class UsbAdbTransport(manager: UsbManager, device: UsbDevice) : Closeable {
    private val iface = device.adbInterface() ?: throw AdbException("این دستگاه حالت اشکال‌زدایی USB ندارد")
    private val conn: UsbDeviceConnection = manager.openDevice(device) ?: throw AdbException("اجازه‌ی USB داده نشد")
    private val epIn: UsbEndpoint
    private val epOut: UsbEndpoint

    init {
        if (!conn.claimInterface(iface, true)) {
            conn.close()
            throw AdbException("اتصال USB گرفته نشد")
        }
        var i: UsbEndpoint? = null
        var o: UsbEndpoint? = null
        for (k in 0 until iface.endpointCount) {
            val e = iface.getEndpoint(k)
            if (e.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
            if (e.direction == UsbConstants.USB_DIR_IN) i = e else o = e
        }
        epIn = i ?: throw AdbException("USB: endpoint ورودی پیدا نشد")
        epOut = o ?: throw AdbException("USB: endpoint خروجی پیدا نشد")
    }

    fun send(command: Int, arg0: Int, arg1: Int, data: ByteArray = ByteArray(0)) {
        val h = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        h.putInt(command).putInt(arg0).putInt(arg1).putInt(data.size)
        h.putInt(data.fold(0) { s, b -> s + (b.toInt() and 0xFF) })
        h.putInt(command.inv())
        write(h.array())
        if (data.isNotEmpty()) write(data)
    }

    private fun write(b: ByteArray) {
        var off = 0
        while (off < b.size) {
            val n = conn.bulkTransfer(epOut, b, off, minOf(16384, b.size - off), 10_000)
            if (n < 0) throw AdbException("ارسال روی USB نشد")
            off += n
        }
        // A transfer that ends on a packet boundary needs an empty packet after it.
        if (b.isNotEmpty() && b.size % epOut.maxPacketSize == 0) conn.bulkTransfer(epOut, ByteArray(0), 0, 2_000)
    }

    fun receive(timeoutMs: Int): AdbMessage {
        val h = readExactly(24, timeoutMs)
        val bb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = bb.int
        val a0 = bb.int
        val a1 = bb.int
        val len = bb.int
        bb.int // checksum (not checked: version 2 drops it)
        if (bb.int != cmd.inv()) throw AdbException("پیام USB خراب بود")
        val data = if (len > 0) readExactly(len, timeoutMs) else ByteArray(0)
        return AdbMessage(cmd, a0, a1, data)
    }

    private fun readExactly(n: Int, timeoutMs: Int): ByteArray {
        val out = ByteArray(n)
        var off = 0
        val buf = ByteArray(maxOf(epIn.maxPacketSize, 16384))
        while (off < n) {
            val want = minOf(buf.size, n - off)
            val r = conn.bulkTransfer(epIn, buf, want, timeoutMs)
            if (r < 0) throw AdbException("از گوشی جوابی نیامد")
            System.arraycopy(buf, 0, out, off, minOf(r, n - off))
            off += r
        }
        return out
    }

    override fun close() {
        runCatching { conn.releaseInterface(iface) }
        runCatching { conn.close() }
    }
}

/**
 * One adb session. [connect] does the handshake (the phone may show "Allow USB
 * debugging?" — [onAskApproval] tells the UI); then [shell] and [install].
 */
class AdbSession(private val t: UsbAdbTransport, private val key: AdbKey) : Closeable {
    private var maxData = MAX_PAYLOAD
    private var nextId = 1

    fun connect(onAskApproval: () -> Unit) {
        t.send(A_CNXN, VERSION, MAX_PAYLOAD, "host::abrak\u0000".toByteArray())
        var sentSignature = false
        val deadline = System.currentTimeMillis() + 90_000
        while (System.currentTimeMillis() < deadline) {
            val m = t.receive(if (sentSignature) 60_000 else 10_000)
            when (m.command) {
                A_CNXN -> {
                    maxData = minOf(m.arg1.takeIf { it > 0 } ?: MAX_PAYLOAD, 256 * 1024)
                    return
                }
                A_AUTH -> if (m.arg0 == AUTH_TOKEN) {
                    if (!sentSignature) {
                        t.send(A_AUTH, AUTH_SIGNATURE, 0, key.sign(m.data))
                        sentSignature = true
                    } else {
                        // Not known yet: offer our key; the phone asks the user.
                        t.send(A_AUTH, AUTH_RSAPUBLICKEY, 0, key.publicKeyPayload("kudakban@abrak"))
                        onAskApproval()
                    }
                }
            }
        }
        throw AdbException("گوشی کودک اجازه‌ی اتصال نداد")
    }

    /** Runs a shell command and returns its output. */
    fun shell(cmd: String, timeoutMs: Int = 30_000): String = stream("shell:$cmd", null, timeoutMs)

    /** "cmd package install -S" with the APK streamed in; returns the output ("Success"…). */
    fun install(apk: ByteArray, onProgress: (Float) -> Unit = {}): String =
        stream("exec:cmd package install -r -S ${apk.size}", apk, 120_000, onProgress)

    private fun stream(service: String, input: ByteArray?, timeoutMs: Int, onProgress: (Float) -> Unit = {}): String {
        val local = nextId++
        t.send(A_OPEN, local, 0, (service + "\u0000").toByteArray())
        var remote = 0
        val out = StringBuilder()
        // Wait for OKAY (stream open) or CLSE (refused).
        while (true) {
            val m = t.receive(timeoutMs)
            if (m.arg1 != local && m.command != A_CNXN) continue
            when (m.command) {
                A_OKAY -> { remote = m.arg0; break }
                A_CLSE -> throw AdbException("گوشی این دستور را نپذیرفت: $service")
            }
        }
        if (input != null) {
            var off = 0
            while (off < input.size) {
                val n = minOf(maxData, input.size - off)
                t.send(A_WRTE, local, remote, input.copyOfRange(off, off + n))
                off += n
                onProgress(off.toFloat() / input.size)
                // Each WRTE waits for its OKAY; output may arrive meanwhile.
                while (true) {
                    val m = t.receive(timeoutMs)
                    if (m.arg1 != local) continue
                    when (m.command) {
                        A_OKAY -> break
                        A_WRTE -> { out.append(String(m.data)); t.send(A_OKAY, local, remote) }
                        A_CLSE -> return out.toString()
                    }
                }
            }
        }
        while (true) {
            val m = t.receive(timeoutMs)
            if (m.arg1 != local) continue
            when (m.command) {
                A_WRTE -> { out.append(String(m.data)); t.send(A_OKAY, local, remote) }
                A_CLSE -> { t.send(A_CLSE, local, remote); return out.toString() }
            }
        }
    }

    override fun close() = t.close()
}
