package app.mrm.fontlens.utils

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SfntEditException(message: String) : Exception(message)

/**
 * Rewrites the `name` table of a single TrueType/OpenType font and returns a spec-conformant file:
 *  - name records sorted by (platform, encoding, language, nameID)
 *  - table directory sorted by tag, search params recomputed
 *  - per-table checksums correct; `head` entry computed with checkSumAdjustment = 0 (per spec)
 *  - whole-file checksum adjusted so the full sum equals 0xB1B0AFBA
 *  - 16-bit name offsets/lengths validated instead of silently overflowing
 *
 * Pure JVM (no Android) so it is unit-tested on the JVM.
 */
object SfntNameEditor {

    private const val MAGIC = 0xB1B0AFBAL
    private const val MASK = 0xFFFFFFFFL

    private class Rec(val platform: Int, val encoding: Int, val language: Int, val nameId: Int, val data: ByteArray)
    private class Tbl(val tag: String, val data: ByteArray)

    /** Which nameIDs a field edits. Mirrors the parser, which prefers 16/17 over 1/2 when present. */
    private fun idsFor(key: String, existing: Set<Int>): List<Int> = when (key) {
        "family"       -> listOf(if (16 in existing) 16 else 1)
        "subfamily"    -> listOf(if (17 in existing) 17 else 2)
        "fullName"     -> listOf(4)
        "version"      -> listOf(5)
        "postscript"   -> listOf(6)
        "trademark"    -> listOf(7)
        "manufacturer" -> listOf(8)
        "designer"     -> listOf(9)
        "description"  -> listOf(10)
        "vendorURL"    -> listOf(11)
        "designerURL"  -> listOf(12)
        "license"      -> listOf(13)
        "licenseURL"   -> listOf(14)
        "sampleText"   -> listOf(19)
        else           -> emptyList()
    }

    /** @param updates field key -> new value; blank value removes the field. */
    fun rewrite(original: ByteArray, updates: Map<String, String>): ByteArray {
        if (updates.isEmpty()) throw SfntEditException("Nothing to change")
        val buf = ByteBuffer.wrap(original).order(ByteOrder.BIG_ENDIAN)
        if (original.size < 12) throw SfntEditException("Not a font file")
        val sig = buf.getInt(0)
        if (sig == 0x74746366) throw SfntEditException("Font collections (.ttc) can't be edited")
        if (sig != 0x00010000 && sig != 0x4F54544F && sig != 0x74727565) throw SfntEditException("Unsupported font format")

        val header = original.copyOfRange(0, 4)
        val numTables = buf.getShort(4).toInt() and 0xFFFF
        if (numTables == 0 || 12 + numTables * 16 > original.size) throw SfntEditException("Corrupt table directory")

        val tables = ArrayList<Tbl>()
        for (i in 0 until numTables) {
            val b = 12 + i * 16
            val tag = String(original, b, 4, Charsets.ISO_8859_1)
            val off = buf.getInt(b + 8).toLong() and MASK
            val len = buf.getInt(b + 12).toLong() and MASK
            if (off + len > original.size) throw SfntEditException("Corrupt table '$tag'")
            tables.add(Tbl(tag, original.copyOfRange(off.toInt(), (off + len).toInt())))
        }

        val oldName = tables.find { it.tag == "name" }
        val records = if (oldName != null) readRecords(oldName.data) else ArrayList()
        val existingIds = records.mapTo(HashSet()) { it.nameId }

        for ((key, value) in updates) {
            val ids = idsFor(key, existingIds)
            if (ids.isEmpty()) continue
            records.removeAll { it.nameId in ids }
            val text = value.trim()
            if (text.isEmpty()) continue
            for (id in ids) {
                records.add(Rec(3, 1, 0x0409, id, text.toByteArray(Charsets.UTF_16BE)))
                if (text.all { it.code in 0x20..0x7E || it == '\n' || it == '\t' })
                    records.add(Rec(1, 0, 0, id, text.toByteArray(Charsets.ISO_8859_1)))
            }
        }
        val newName = buildNameTable(records)

        tables.removeAll { it.tag == "name" }
        tables.add(Tbl("name", newName))
        tables.sortBy { it.tag }
        return assemble(header, tables)
    }

    private fun readRecords(t: ByteArray): ArrayList<Rec> {
        val out = ArrayList<Rec>()
        if (t.size < 6) return out
        val b = ByteBuffer.wrap(t).order(ByteOrder.BIG_ENDIAN)
        val format = b.getShort(0).toInt() and 0xFFFF
        val count = b.getShort(2).toInt() and 0xFFFF
        val strOff = b.getShort(4).toInt() and 0xFFFF
        for (i in 0 until count) {
            val p = 6 + i * 12
            if (p + 12 > t.size) break
            val lang = b.getShort(p + 4).toInt() and 0xFFFF
            if (format == 1 && lang >= 0x8000) continue     // language-tag records are not rewritten
            val len = b.getShort(p + 8).toInt() and 0xFFFF
            val off = b.getShort(p + 10).toInt() and 0xFFFF
            if (strOff + off + len > t.size) continue
            out.add(Rec(
                b.getShort(p).toInt() and 0xFFFF, b.getShort(p + 2).toInt() and 0xFFFF, lang,
                b.getShort(p + 6).toInt() and 0xFFFF, t.copyOfRange(strOff + off, strOff + off + len)
            ))
        }
        return out
    }

    private fun buildNameTable(records: List<Rec>): ByteArray {
        val sorted = records.sortedWith(compareBy({ it.platform }, { it.encoding }, { it.language }, { it.nameId }))
        if (sorted.size > 0xFFFF) throw SfntEditException("Too many name records")
        val storage = ByteArrayOutputStream()
        val seen = HashMap<String, Int>()
        val offsets = IntArray(sorted.size)
        sorted.forEachIndexed { i, r ->
            if (r.data.size > 0xFFFF) throw SfntEditException("A name string is longer than 65535 bytes")
            val key = r.data.joinToString("") { "%02x".format(it) }
            offsets[i] = seen.getOrPut(key) { val o = storage.size(); storage.write(r.data); o }
            if (offsets[i] > 0xFFFF) throw SfntEditException("Name data too large (limit 64 KB); shorten the License/Description text")
        }
        val stringOffset = 6 + sorted.size * 12
        if (stringOffset > 0xFFFF) throw SfntEditException("Too many name records")
        val out = ByteBuffer.allocate(stringOffset + storage.size()).order(ByteOrder.BIG_ENDIAN)
        out.putShort(0).putShort(sorted.size.toShort()).putShort(stringOffset.toShort())
        sorted.forEachIndexed { i, r ->
            out.putShort(r.platform.toShort()).putShort(r.encoding.toShort()).putShort(r.language.toShort())
            out.putShort(r.nameId.toShort()).putShort(r.data.size.toShort()).putShort(offsets[i].toShort())
        }
        out.put(storage.toByteArray())
        return out.array()
    }

    private fun assemble(sfntVersion: ByteArray, tables: List<Tbl>): ByteArray {
        val n = tables.size
        var entrySelector = 0
        while ((1 shl (entrySelector + 1)) <= n) entrySelector++
        val searchRange = 16 * (1 shl entrySelector)
        val rangeShift = n * 16 - searchRange

        var cursor = 12 + n * 16
        val offsets = IntArray(n)
        for (i in 0 until n) { cursor = align4(cursor); offsets[i] = cursor; cursor += tables[i].data.size }
        val total = align4(cursor)
        val out = ByteBuffer.allocate(total).order(ByteOrder.BIG_ENDIAN)
        out.put(sfntVersion)
        out.putShort(n.toShort()).putShort(searchRange.toShort()).putShort(entrySelector.toShort()).putShort(rangeShift.toShort())

        var headDataPos = -1
        for (i in 0 until n) {
            val t = tables[i]
            var data = t.data
            if (t.tag == "head" && data.size >= 12) {
                data = data.copyOf(); data[8] = 0; data[9] = 0; data[10] = 0; data[11] = 0   // adjustment := 0
                headDataPos = offsets[i]
            }
            out.position(12 + i * 16)
            out.put(t.tag.toByteArray(Charsets.ISO_8859_1))
            out.putInt(checksum(data).toInt()).putInt(offsets[i]).putInt(data.size)
            out.position(offsets[i]); out.put(data)
        }
        val bytes = out.array()
        if (headDataPos >= 0) {
            val adj = (MAGIC - checksum(bytes)) and MASK
            ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN).putInt(headDataPos + 8, adj.toInt())
        }
        return bytes
    }

    private fun align4(x: Int) = (x + 3) and 3.inv()

    /** Sum of big-endian uint32 words (zero padded), modulo 2^32. */
    fun checksum(data: ByteArray): Long {
        var sum = 0L
        var i = 0
        while (i < data.size) {
            var w = 0L
            for (k in 0 until 4) {
                w = (w shl 8) or (if (i + k < data.size) (data[i + k].toLong() and 0xFF) else 0L)
            }
            sum = (sum + w) and MASK
            i += 4
        }
        return sum
    }
}
