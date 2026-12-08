package app.mrm.fontlens.utils

import app.mrm.fontlens.data.CharCoverage
import app.mrm.fontlens.data.FontMeta
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.Charset

/** Random-access byte source so we only read the font tables we need (CJK fonts can be 20 MB+). */
interface FontSource {
    val size: Long
    /** Reads exactly [len] bytes at [pos], or null if out of range / short read. */
    fun read(pos: Long, len: Int): ByteArray?
}

class BytesSource(private val bytes: ByteArray) : FontSource {
    override val size: Long get() = bytes.size.toLong()
    override fun read(pos: Long, len: Int): ByteArray? {
        if (pos < 0 || len < 0 || pos + len > bytes.size) return null
        return bytes.copyOfRange(pos.toInt(), pos.toInt() + len)
    }
}

class ChannelSource(private val channel: FileChannel) : FontSource {
    override val size: Long = channel.size()
    override fun read(pos: Long, len: Int): ByteArray? {
        if (pos < 0 || len < 0 || pos + len > size) return null
        val buf = ByteBuffer.allocate(len)
        var p = pos
        while (buf.hasRemaining()) {
            val n = channel.read(buf, p)
            if (n <= 0) return null
            p += n
        }
        return buf.array()
    }
}

/**
 * Minimal, bounds-checked sfnt reader (TrueType / OpenType-CFF / single or first font of a TTC).
 * Returns null for anything that is not a valid sfnt (WOFF/WOFF2, random binaries, truncated files).
 * Pure JVM — unit tested without Android.
 */
object FontParser {

    private const val SIG_TRUETYPE = 0x00010000
    private const val SIG_OTTO = 0x4F54544F   // 'OTTO'
    private const val SIG_TRUE = 0x74727565   // 'true'
    private const val SIG_TTCF = 0x74746366   // 'ttcf'
    private const val MAX_TABLE_BYTES = 96 shl 20

    internal data class Table(val offset: Long, val length: Int)

    private val macRoman: Charset = try { Charset.forName("x-MacRoman") } catch (_: Exception) { Charsets.ISO_8859_1 }

    fun parse(bytes: ByteArray, langCoverageThreshold: Int = 40): FontMeta? =
        parse(BytesSource(bytes), langCoverageThreshold)

    fun parse(source: FontSource, langCoverageThreshold: Int = 40): FontMeta? =
        try { parseInternal(source, langCoverageThreshold) } catch (_: Exception) { null }

    /** True if the first bytes look like a TTF/OTF/TTC (used to reject non-fonts cheaply). */
    fun looksLikeSfnt(header: ByteArray): Boolean {
        if (header.size < 4) return false
        val sig = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN).getInt(0)
        return sig == SIG_TRUETYPE || sig == SIG_OTTO || sig == SIG_TRUE || sig == SIG_TTCF
    }

    /** Reads the sfnt table directory (first font of a TTC). Null when the header is not a usable sfnt. */
    internal fun readDirectory(src: FontSource): LinkedHashMap<String, Table>? {
        val head12 = src.read(0, 12) ?: return null
        var dirBase = 0L
        var sig = u32(head12, 0)
        if (sig == SIG_TTCF) {
            val numFonts = u32(head12, 8)
            if (numFonts <= 0) return null
            val first = src.read(12, 4) ?: return null
            dirBase = u32(first, 0).toLong() and 0xFFFFFFFFL
            val inner = src.read(dirBase, 12) ?: return null
            sig = u32(inner, 0)
        }
        if (sig != SIG_TRUETYPE && sig != SIG_OTTO && sig != SIG_TRUE) return null

        val hdr = src.read(dirBase, 12) ?: return null
        val numTables = u16(hdr, 4)
        if (numTables == 0 || numTables > 512) return null
        val dir = src.read(dirBase + 12, numTables * 16) ?: return null

        val tables = LinkedHashMap<String, Table>()
        for (i in 0 until numTables) {
            val b = i * 16
            val tag = String(dir, b, 4, Charsets.ISO_8859_1)
            val off = u32(dir, b + 8).toLong() and 0xFFFFFFFFL
            val len = u32(dir, b + 12).toLong() and 0xFFFFFFFFL
            if (off + len > src.size || len > MAX_TABLE_BYTES) continue   // skip corrupt entries
            tables[tag] = Table(off, len.toInt())
        }
        return tables
    }

    /** Variation axes from the `fvar` table (empty for static fonts). Detection is by the real table, not the extension. */
    fun parseAxes(src: FontSource): List<FontAxis> = try {
        val tables = readDirectory(src) ?: LinkedHashMap()
        val fvar = tables["fvar"]?.let { src.read(it.offset, it.length) }
        if (fvar == null || fvar.size < 16) emptyList() else {
            val axesOff = u16(fvar, 4)
            val count = u16(fvar, 8)
            val size = u16(fvar, 10)
            val raw = ArrayList<Triple<String, FloatArray, Int>>()
            if (size >= 20) for (i in 0 until count.coerceAtMost(64)) {
                val o = axesOff + i * size
                if (o + 20 > fvar.size) break
                val tag = String(fvar, o, 4, Charsets.ISO_8859_1)
                val min = u32(fvar, o + 4) / 65536f
                val def = u32(fvar, o + 8) / 65536f
                val max = u32(fvar, o + 12) / 65536f
                raw.add(Triple(tag, floatArrayOf(min, def, max), u16(fvar, o + 18)))
            }
            val ids = raw.map { it.third }.toSet()
            val names = tables["name"]?.let { src.read(it.offset, it.length) }?.let { parseNames(it, ids) } ?: emptyMap()
            raw.map { (tag, v, id) ->
                FontAxis(tag, names[id].orEmpty(), minOf(v[0], v[2]), v[1].coerceIn(minOf(v[0], v[2]), maxOf(v[0], v[2])), maxOf(v[0], v[2]))
            }
        }
    } catch (_: Exception) { emptyList() }

    private fun parseInternal(src: FontSource, threshold: Int): FontMeta? {
        val tables = readDirectory(src) ?: return null
        if ("head" !in tables) return null

        fun table(tag: String): ByteArray? = tables[tag]?.let { src.read(it.offset, it.length) }

        // ── name ──
        val names = table("name")?.let { parseNames(it) } ?: emptyMap()
        val family    = names[16] ?: names[1] ?: ""
        val subfamily = names[17] ?: names[2] ?: ""
        val fullName  = names[4] ?: ""

        // ── OS/2 ──
        var weight = 400
        table("OS/2")?.let { if (it.size >= 6) weight = u16(it, 4) }
        if (weight in 1..9) weight *= 100
        if (weight == 0) weight = 400

        // ── post ──
        var italicAngle = 0f
        var isFixedPitch = false
        table("post")?.let {
            if (it.size >= 16) {
                italicAngle = u32(it, 4).toFloat() / 65536f
                isFixedPitch = u32(it, 12) != 0
            }
        }

        // ── head ──
        var unitsPerEm = 1000
        var macStyle = 0
        table("head")?.let {
            if (it.size >= 46) { unitsPerEm = u16(it, 18); macStyle = u16(it, 44) }
        }

        // ── maxp ──
        var numGlyphs = 0
        table("maxp")?.let { if (it.size >= 6) numGlyphs = u16(it, 4) }

        val coverage = table("cmap")?.let { parseCmap(it) } ?: CharCoverage()
        val scriptCodes = ScriptCoverageAnalyzer.analyze(coverage, threshold)

        val isAnsiLegacy = coverage.size < 256 &&
            (family.contains("ansi", ignoreCase = true) || fullName.contains("ansi", ignoreCase = true))

        return FontMeta(
            family = family, subfamily = subfamily, fullName = fullName,
            version = names[5] ?: "", postscript = names[6] ?: "", trademark = names[7] ?: "",
            manufacturer = names[8] ?: "", designer = names[9] ?: "", description = names[10] ?: "",
            vendorURL = names[11] ?: "", designerURL = names[12] ?: "",
            license = names[13] ?: "", licenseURL = names[14] ?: "", sampleText = names[19] ?: "",
            numGlyphs = numGlyphs, weight = weight, weightName = weightName(weight),
            unitsPerEm = unitsPerEm, italicAngle = italicAngle, isFixedPitch = isFixedPitch,
            boldSupport = macStyle and 0x01 != 0, italicSupport = macStyle and 0x02 != 0,
            condensedSupport = macStyle and 0x20 != 0, extendedSupport = macStyle and 0x40 != 0,
            tables = tables.keys.toList(), coverage = coverage,
            scriptCodes = scriptCodes, isAnsiLegacy = isAnsiLegacy
        )
    }

    fun weightName(weight: Int): String = when (weight) {
        100 -> "Thin"; 200 -> "ExtraLight"; 300 -> "Light"; 400 -> "Regular"; 500 -> "Medium"
        600 -> "SemiBold"; 700 -> "Bold"; 800 -> "ExtraBold"; 900 -> "Black"
        else -> "Weight $weight"
    }

    private val WANTED_NAME_IDS = setOf(1, 2, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19)

    /** Best (English, Windows/Unicode first) string per name id. */
    private fun parseNames(t: ByteArray, wanted: Set<Int> = WANTED_NAME_IDS): Map<Int, String> {
        if (t.size < 6) return emptyMap()
        val count = u16(t, 2)
        val strOff = u16(t, 4)
        val best = HashMap<Int, String>()
        val bestScore = HashMap<Int, Int>()
        for (i in 0 until count) {
            val b = 6 + i * 12
            if (b + 12 > t.size) break
            val platform = u16(t, b); val encoding = u16(t, b + 2); val language = u16(t, b + 4)
            val nameId = u16(t, b + 6); val len = u16(t, b + 8); val off = u16(t, b + 10)
            if (nameId !in wanted) continue
            val start = strOff + off
            if (len == 0 || start + len > t.size) continue
            val score = when {
                platform == 3 && language == 0x0409 -> 100
                platform == 3 && (language and 0xFF) == 0x09 -> 90
                platform == 0 -> 80
                platform == 1 && language == 0 -> 60
                platform == 3 -> 50
                else -> 10
            }
            if (score <= (bestScore[nameId] ?: -1)) continue
            val cs = when {
                platform == 3 || platform == 0 -> Charsets.UTF_16BE
                platform == 1 && encoding == 0 -> macRoman
                else -> Charsets.ISO_8859_1
            }
            val str = String(t, start, len, cs).trim().trim('\u0000')
            if (str.isNotBlank()) { best[nameId] = str; bestScore[nameId] = score }
        }
        return best
    }

    private fun parseCmap(t: ByteArray): CharCoverage {
        if (t.size < 4) return CharCoverage()
        val n = u16(t, 2)
        var bestOff = -1; var bestPriority = -1
        for (i in 0 until n) {
            val b = 4 + i * 8
            if (b + 8 > t.size) break
            val platform = u16(t, b); val encoding = u16(t, b + 2)
            val off = u32(t, b + 4)
            if (off < 0 || off + 4 > t.size) continue
            val format = u16(t, off)
            val priority = when {
                platform == 3 && encoding == 10 && format == 12 -> 5
                platform == 0 && format == 12 -> 4
                platform == 3 && encoding == 1 && format == 4 -> 3
                platform == 0 && format == 4 -> 2
                else -> -1
            }
            if (priority > bestPriority) { bestPriority = priority; bestOff = off }
        }
        if (bestOff < 0) return CharCoverage()
        val out = CharCoverage.Builder()
        try {
            when (u16(t, bestOff)) {
                4 -> parseFormat4(t, bestOff, out)
                12 -> parseFormat12(t, bestOff, out)
            }
        } catch (_: IndexOutOfBoundsException) { /* keep what we have */ }
        return out.build()
    }

    private fun parseFormat4(t: ByteArray, off: Int, out: CharCoverage.Builder) {
        val segCount = u16(t, off + 6) / 2
        val endPos = off + 14
        val startPos = endPos + segCount * 2 + 2
        val deltaPos = startPos + segCount * 2
        val rangePos = deltaPos + segCount * 2
        var runStart = -1; var runEnd = -1
        fun flush() { if (runStart >= 0) out.add(runStart, runEnd); runStart = -1 }
        for (i in 0 until segCount) {
            val end = u16(t, endPos + i * 2)
            val start = u16(t, startPos + i * 2)
            if (start == 0xFFFF || end < start) continue
            val delta = u16(t, deltaPos + i * 2)
            val ro = u16(t, rangePos + i * 2)
            for (c in maxOf(start, 0x20)..end) {
                var gid: Int
                if (ro == 0) {
                    gid = (c + delta) and 0xFFFF
                } else {
                    val addr = rangePos + i * 2 + ro + (c - start) * 2
                    gid = if (addr + 2 <= t.size) u16(t, addr) else 0
                    if (gid != 0) gid = (gid + delta) and 0xFFFF
                }
                if (gid != 0) {
                    if (runStart >= 0 && c == runEnd + 1) runEnd = c else { flush(); runStart = c; runEnd = c }
                } else flush()
            }
        }
        flush()
    }

    private fun parseFormat12(t: ByteArray, off: Int, out: CharCoverage.Builder) {
        val nGroups = u32(t, off + 12)
        if (nGroups < 0) return
        val max = minOf(nGroups.toLong(), ((t.size - off - 16) / 12).toLong()).toInt()
        for (i in 0 until max) {
            val b = off + 16 + i * 12
            val s = u32(t, b); val e = u32(t, b + 4)
            if (s < 0 || e < s) continue
            val start = maxOf(s, 0x20)
            val end = minOf(e, 0x10FFFF)
            if (end >= start) out.add(start, end)
        }
    }

    private fun u16(b: ByteArray, o: Int): Int {
        if (o < 0 || o + 2 > b.size) throw IndexOutOfBoundsException()
        return ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
    }

    private fun u32(b: ByteArray, o: Int): Int {
        if (o < 0 || o + 4 > b.size) throw IndexOutOfBoundsException()
        return ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)
    }
}
