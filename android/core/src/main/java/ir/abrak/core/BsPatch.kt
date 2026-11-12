package ir.abrak.core

import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream

/**
 * bspatch for the standard BSDIFF40 format (what `bsdiff` from the Ubuntu
 * package produces in CI). Header: "BSDIFF40", ctrl length, diff length,
 * new size (each 8-byte sign-magnitude little endian), then three bzip2
 * blocks: control triples, diff bytes, extra bytes.
 */
object BsPatch {
    private const val MAX_NEW_SIZE = 200L * 1024 * 1024

    fun apply(old: ByteArray, patch: ByteArray): ByteArray {
        if (patch.size < 32 || String(patch, 0, 8, Charsets.US_ASCII) != "BSDIFF40") {
            throw IOException("not a BSDIFF40 patch")
        }
        val ctrlLen = offtin(patch, 8)
        val diffLen = offtin(patch, 16)
        val newSize = offtin(patch, 24)
        if (ctrlLen < 0 || diffLen < 0 || newSize < 0 || newSize > MAX_NEW_SIZE ||
            32 + ctrlLen + diffLen > patch.size
        ) throw IOException("corrupt patch header")

        val ctrl = DataInputStream(bz(patch, 32, ctrlLen.toInt()))
        val diff = bz(patch, 32 + ctrlLen.toInt(), diffLen.toInt())
        val extraStart = 32 + ctrlLen.toInt() + diffLen.toInt()
        val extra = bz(patch, extraStart, patch.size - extraStart)

        val out = ByteArray(newSize.toInt())
        var newPos = 0L
        var oldPos = 0L
        val buf = ByteArray(8)
        while (newPos < newSize) {
            val x = readOff(ctrl, buf)
            val y = readOff(ctrl, buf)
            val z = readOff(ctrl, buf)
            if (x < 0 || y < 0 || newPos + x > newSize) throw IOException("corrupt patch (diff)")
            readFully(diff, out, newPos.toInt(), x.toInt())
            for (i in 0 until x.toInt()) {
                val o = oldPos + i
                if (o >= 0 && o < old.size) {
                    val n = (newPos + i).toInt()
                    out[n] = (out[n] + old[o.toInt()]).toByte()
                }
            }
            newPos += x
            oldPos += x
            if (newPos + y > newSize) throw IOException("corrupt patch (extra)")
            readFully(extra, out, newPos.toInt(), y.toInt())
            newPos += y
            oldPos += z
        }
        return out
    }

    private fun bz(b: ByteArray, off: Int, len: Int): InputStream =
        BZip2CompressorInputStream(ByteArrayInputStream(b, off, len))

    private fun readOff(input: DataInputStream, buf: ByteArray): Long {
        input.readFully(buf)
        return offtin(buf, 0)
    }

    private fun readFully(input: InputStream, dst: ByteArray, off: Int, len: Int) {
        var done = 0
        while (done < len) {
            val n = input.read(dst, off + done, len - done)
            if (n < 0) throw IOException("patch block ended early")
            done += n
        }
    }

    /** bsdiff's sign-magnitude little-endian 64-bit integer. */
    internal fun offtin(b: ByteArray, off: Int): Long {
        var y = (b[off + 7].toLong() and 0x7F)
        for (i in 6 downTo 0) y = (y shl 8) or (b[off + i].toLong() and 0xFF)
        return if (b[off + 7].toInt() and 0x80 != 0) -y else y
    }
}
