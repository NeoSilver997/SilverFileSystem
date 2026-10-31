package com.silverfs.archive

import kotlin.text.Regex

/**
 * Motion Photo detection / split / strip (spec §5 rules 1-4, §3.3 hashing).
 * All pure-JVM byte logic so it is unit-testable; file IO lives in Pipeline.
 *
 * Formats handled:
 *  - GContainer (G:Items with LocalFile + SeparateImage, G:Padding)
 *  - GMeta (GMeta:Items with GMeta:Bytes Start/Length ranges)
 *  - legacy G:Items (first item static, second motion)
 *  - Google legacy MicroVideo (MicroVideoOffset)
 * The MP4 trailer always begins with either the free-text "ExpectedCaptureId:"
 * header (Google) or directly an MP4 box ("ftyp" at offset +4).
 */
object MotionPhoto {

    class Parsed(
        var isMotion: Boolean = false,
        var trailerStart: Long = -1,
        var format: String = "",
        var xmpStart: Long = -1,
        var xmpEnd: Long = -1
    ) {}

    /** Detect motion photo and locate the MP4 trailer start. */
    fun parse(data: ByteArray): Parsed {
        val size = data.size
        val res = Parsed()

        val xmp = findXmpSegment(data)
        if (xmp != null) {
            res.xmpStart = xmp.start
            res.xmpEnd = xmp.end
        }

        var declared = false
        var trailerFromMeta: Long = -1

        if (xmp != null) {
            val packet = asciiSlice(data, xmp.start, xmp.end)

            if (packet.contains("GContainer:Items") || packet.contains("GContainer:SeparateImage")) {
                res.format = "GContainer"
                declared = true
                val padding = attr(packet, "GContainer:Padding")
                val hasSeparate = packet.contains("SeparateImage")
                if (hasSeparate && padding != null) {
                    // GContainer: MP4 sits at (end - padding); trailer includes header text.
                    trailerFromMeta = (size - padding).toLong()
                }
            } else if (packet.contains("GMeta:Items")) {
                res.format = "GMeta"
                declared = true
                // GMeta: items carry byte ranges relative to file end.
                val ranges = gmetaRanges(packet)
                if (ranges.isNotEmpty()) {
                    // still = first (StaticImage/Full) range; trailer starts right after it
                    val still = ranges.firstOrNull { r -> r.semantic.contains("StaticImage") || r.semantic == "Full" }
                    if (still != null) {
                        trailerFromMeta = (size - (still.start + still.length)).toLong()
                    }
                }
            } else if (packet.contains("G:Items")) {
                res.format = "G:Items"
                declared = true
            } else if (packet.contains("MicroVideo")) {
                res.format = "MicroVideo"
                declared = true
                val offVal = attrValue(packet, "MicroVideoOffset")
                if (offVal != null) trailerFromMeta = (size - offVal).toLong()
            }
        }

        if (!declared) {
            // No XMP motion declaration: still a plain JPEG (or HEIC handled upstream).
            return res
        }

        // Locate the MP4 trailer: prefer metadata, else scan for an MP4 box near EOF.
        var trailer = trailerFromMeta
        if (trailer < 0 || trailer >= size) {
            val ftyp = findFtyp(data)
            if (ftyp >= 0) {
                // free-text header (e.g. "ExpectedCaptureId:") precedes the first MP4 box
                val header = findCaptureIdHeader(data, ftyp)
                trailer = if (header >= 0) header else ftyp
            }
        }
        if (trailer < 0 || trailer >= size) {
            // motion declared but no trailer bytes found (e.g. already stripped)
            if (res.xmpEnd > 0 && res.xmpEnd < size) trailer = res.xmpEnd
        }
        if (trailer <= 0 || trailer >= size) {
            return res
        }

        res.isMotion = true
        res.trailerStart = trailer
        return res
    }

    /** Bytes of the still image (strip motion): [0, trailerStart). */
    fun stillBytes(data: ByteArray, p: Parsed): ByteArray {
        val end = if (p.isMotion) p.trailerStart.toInt() else data.size
        val out = ByteArray(end)
        System.arraycopy(data, 0, out, 0, end)
        return out
    }

    /** MP4 trailer bytes (split): [trailerStart, size). */
    fun trailerBytes(data: ByteArray, p: Parsed): ByteArray {
        if (!p.isMotion) return ByteArray(0)
        val len = data.size - p.trailerStart.toInt()
        val out = ByteArray(len)
        System.arraycopy(data, p.trailerStart.toInt(), out, 0, len)
        return out
    }

    // ---- helpers -------------------------------------------------------------

    private class Segment(var start: Long, var end: Long) {}

    /**
     * Find the trailing APP1 XMP segment: marker "xmpmeta" ... "</x:xmpmeta>".
     * Returns packet bounds (from the first '<' of the packet to the end tag).
     */
    private fun findXmpSegment(data: ByteArray): Segment? {
        val tailStart = Math.max(0, data.size - 65536 * 4).toLong()
        val marker = asciiIndexOf(data, "xmpmeta", tailStart)
        if (marker < 0) return null
        val packetStart = backToAngle(data, marker)
        val endTag = asciiIndexOf(data, "</x:xmpmeta>", marker)
        if (endTag < 0) return null
        return Segment(packetStart, endTag + "</x:xmpmeta>".length.toLong())
    }

    private fun asciiSlice(data: ByteArray, from: Long, to: Long): String {
        val s = Math.max(0, from).toInt()
        val e = Math.min(data.size.toLong(), to).toInt()
        if (e <= s) return ""
        val sb = StringBuilder()
        for (i in s until e) sb.append((data[i].toInt() and 0xFF).toChar())
        return sb.toString()
    }

    private fun asciiIndexOf(data: ByteArray, needle: String, from: Long): Long {
        if (needle.isEmpty()) return -1
        val first = (needle[0].toInt() and 0xFF).toByte()
        var i = Math.max(0, from)
        val limit = (data.size - needle.length).toLong()
        while (i <= limit) {
            if (data[i.toInt()] == first) {
                if (matchesAt(data, i, needle)) return i
            }
            i += 1
        }
        return -1
    }

    private fun matchesAt(data: ByteArray, at: Long, needle: String): Boolean {
        for (j in 0 until needle.length) {
            if (data[(at + j).toInt()] != (needle[j].toInt() and 0xFF).toByte()) return false
        }
        return true
    }

    private fun backToAngle(data: ByteArray, at: Long): Long {
        var i = at
        while (i > 0 && data[i.toInt()] != '<'.toByte()) i -= 1
        return i
    }

    /** Scan backwards for an MP4 "ftyp" box header with a plausible 4-byte BE length. */
    private fun findFtyp(data: ByteArray): Long {
        val tailStart = Math.max(0, data.size - 65536 * 8).toLong()
        var i = asciiIndexOf(data, "ftyp", tailStart)
        while (i >= 0 && i >= 4) {
            val len = beInt(data, i - 4)
            if (len >= 8 && len <= data.size) return i - 4
            i = asciiIndexOf(data, "ftyp", i + 1)
        }
        return -1
    }

    private fun beInt(data: ByteArray, at: Long): Int {
        if (at < 0 || at + 3 >= data.size) return -1
        val b0 = (data[at.toInt()].toInt() and 0xFF) shl 24
        val b1 = (data[(at + 1).toInt()].toInt() and 0xFF) shl 16
        val b2 = (data[(at + 2).toInt()].toInt() and 0xFF) shl 8
        val b3 = data[(at + 3).toInt()].toInt() and 0xFF
        return b0 or b1 or b2 or b3
    }

    private fun findCaptureIdHeader(data: ByteArray, ftypBox: Long): Long {
        val i = asciiIndexOf(data, "ExpectedCaptureId", Math.max(0, ftypBox - 256))
        if (i >= 0 && i < ftypBox) return i
        return -1
    }

    private fun attr(packet: String, name: String): Int? {
        val mm = java.util.regex.Pattern.compile("$name=\"([0-9]+)\"").matcher(packet)
        if (!mm.find()) return null
        return Integer.parseInt(mm.group(1) ?: "0")
    }

    private fun attrValue(packet: String, name: String): Int? = attr(packet, name)

    private class GRange(var semantic: String, var start: Long, var length: Long) {}

    /** Parse GMeta items: <rdf:li GMeta:Semantic="..." GMeta:Bytes:Start="N" GMeta:Bytes:Length="M"/> */
    private fun gmetaRanges(packet: String): List<GRange> {
        val out = mutableListOf<GRange>()
        val re = java.util.regex.Pattern.compile("GMeta:Semantic=\"([^\"]+)\"[^>]*GMeta:Bytes:Start=\"([0-9]+)\"[^>]*GMeta:Bytes:Length=\"([0-9]+)\"")
        var mm = re.matcher(packet)
        while (mm.find()) {
            out.add(GRange(mm.group(1) ?: "", (mm.group(2) ?: "0").toLong(), (mm.group(3) ?: "0").toLong()))
        }
        // attribute order may vary; try the swapped order too
        if (out.isEmpty()) {
            val re2 = java.util.regex.Pattern.compile("GMeta:Bytes:Start=\"([0-9]+)\"[^>]*GMeta:Bytes:Length=\"([0-9]+)\"[^>]*GMeta:Semantic=\"([^\"]+)\"")
            mm = re2.matcher(packet)
            while (mm.find()) {
                out.add(GRange(mm.group(3) ?: "", (mm.group(1) ?: "0").toLong(), (mm.group(2) ?: "0").toLong()))
            }
        }
        return out
    }
}
