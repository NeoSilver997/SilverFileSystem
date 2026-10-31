package com.silverfs.archive

import java.io.InputStream
import java.security.MessageDigest

/**
 * MD5 + quickHash aligned bit-for-bit with the server:
 *  - md5  = MD5 over the "strip motion, before recompress" bytes (spec §3.3)
 *  - quickHash = MD5(head(64KB) + tail(64KB) + String(size))  (lib/daily-pipeline-job.js computeQuickHash)
 */
object HashUtil {
    const val QUICK_CHUNK = 65536

    fun md5Hex(data: ByteArray): String = md5Hex(data, 0, data.size)

    fun md5Hex(data: ByteArray, from: Int, len: Int): String {
        val md = MessageDigest.getInstance("MD5")
        md.update(data, from, len)
        return toHex(md.digest())
    }

    /** MD5 over an InputStream (streaming, for large files read from disk). */
    fun md5HexStream(input: InputStream): String {
        val md = MessageDigest.getInstance("MD5")
        val buf = ByteArray(65536)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n > 0) md.update(buf, 0, n)
        }
        return toHex(md.digest())
    }

    /**
     * quickHash over a byte array. head = first min(64KB, size), tail = last min(64KB, size)
     * (for size <= 64KB the same bytes are hashed twice, matching the server's head/tail buffers),
     * then the decimal size string as ASCII.
     */
    fun quickHash(data: ByteArray): String {
        val size = data.size
        val n = Math.min(QUICK_CHUNK, size)
        val md = MessageDigest.getInstance("MD5")
        md.update(data, 0, n)
        md.update(data, size - n, n)
        md.update(size.toString().toAsciiBytes())
        return toHex(md.digest())
    }

    fun quickHashFromStream(input: InputStream, size: Long): String {
        val n = Math.min(QUICK_CHUNK.toLong(), size).toInt()
        val head = ByteArray(n)
        val tail = ByteArray(n)
        readFully(input, head, n)
        if (size > n) {
            skipFully(input, size - n - n)
            readFully(input, tail, n)
        } else {
            System.arraycopy(head, 0, tail, 0, n)
        }
        val md = MessageDigest.getInstance("MD5")
        md.update(head)
        md.update(tail)
        md.update(size.toString().toAsciiBytes())
        return toHex(md.digest())
    }

    private fun skipFully(input: InputStream, count: Long) {
        var left = count
        while (left > 0) {
            val s = input.skip(left)
            if (s <= 0) {
                if (input.read() < 0) break
                left -= 1
            } else {
                left -= s
            }
        }
    }

    private fun readFully(input: InputStream, buf: ByteArray, n: Int) {
        var read = 0
        while (read < n) {
            val r = input.read(buf, read, n - read)
            if (r < 0) break
            read += r
        }
    }

    fun toHex(bytes: ByteArray): String {
        val sb = StringBuilder()
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            if (v < 16) sb.append("0")
            sb.append(Integer.toHexString(v))
        }
        return sb.toString()
    }

    private fun String.toAsciiBytes(): ByteArray {
        val out = ByteArray(length)
        for (i in 0 until length) out[i] = (this[i].toInt() and 0xFF).toByte()
        return out
    }

    fun isMd5Hex(s: String): Boolean {
        if (s.length != 32) return false
        for (c in s) {
            val ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')
            if (!ok) return false
        }
        return true
    }
}
