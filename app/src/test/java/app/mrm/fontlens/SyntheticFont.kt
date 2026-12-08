package app.mrm.fontlens

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/** Builds a tiny but structurally valid TrueType font in memory (head, maxp, name, cmap, OS/2). */
object SyntheticFont {

    fun build(
        family: String = "Test Sans",
        subfamily: String = "Regular",
        ranges: List<IntRange> = listOf(0x41..0x5A),       // A–Z
        weight: Int = 400,
        /** Optional variation axes: (tag, min, default, max, axis name). Adds an `fvar` table + name records 256+. */
        axes: List<VarAxis> = emptyList(),
        /** Optional raw GSUB table. */
        gsub: ByteArray? = null,
        glyphCount: Int? = null,
        extraTables: Map<String, ByteArray> = emptyMap()
    ): ByteArray {
        val names = linkedMapOf(1 to family, 2 to subfamily, 4 to "$family $subfamily")
        axes.forEachIndexed { i, a -> if (a.name.isNotEmpty()) names[256 + i] = a.name }
        val tables = linkedMapOf<String, ByteArray>(
            "OS/2" to os2(weight),
            "cmap" to cmap(ranges),
            "head" to head(),
            "maxp" to maxp(glyphCount ?: (ranges.sumOf { it.count() } + 1)),
            "name" to name(names)
        )
        if (axes.isNotEmpty()) tables["fvar"] = fvar(axes)
        if (gsub != null) tables["GSUB"] = gsub
        tables.putAll(extraTables)
        val out = ByteArrayOutputStream()
        val d = DataOutputStream(out)
        d.writeInt(0x00010000)
        d.writeShort(tables.size); d.writeShort(0); d.writeShort(0); d.writeShort(0)
        var offset = 12 + 16 * tables.size
        for ((tag, data) in tables) {
            d.write(tag.toByteArray(Charsets.US_ASCII))
            d.writeInt(checksum(data).toInt())
            d.writeInt(offset); d.writeInt(data.size)
            offset += (data.size + 3) and 3.inv()
        }
        for ((_, data) in tables) { d.write(data); repeat(((data.size + 3) and 3.inv()) - data.size) { d.writeByte(0) } }
        return out.toByteArray()
    }

    fun checksum(data: ByteArray): Long {
        var sum = 0L
        var i = 0
        while (i < data.size) {
            var w = 0L
            for (k in 0 until 4) w = (w shl 8) or (if (i + k < data.size) (data[i + k].toLong() and 0xFF) else 0L)
            sum = (sum + w) and 0xFFFFFFFFL
            i += 4
        }
        return sum
    }

    class VarAxis(val tag: String, val min: Float, val def: Float, val max: Float, val name: String = "")

    private fun fvar(axes: List<VarAxis>): ByteArray = bytes {
        writeShort(1); writeShort(0); writeShort(16); writeShort(2)
        writeShort(axes.size); writeShort(20); writeShort(0); writeShort(4)
        axes.forEachIndexed { i, a ->
            write(a.tag.toByteArray(Charsets.US_ASCII))
            writeInt((a.min * 65536).toInt()); writeInt((a.def * 65536).toInt()); writeInt((a.max * 65536).toInt())
            writeShort(0); writeShort(if (a.name.isNotEmpty()) 256 + i else 0)
        }
    }

    private fun head(): ByteArray = bytes {
        writeInt(0x00010000); writeInt(0x00010000); writeInt(0)       // version, revision, checkSumAdjustment
        writeInt(0x5F0F3CF5); writeShort(0); writeShort(1000)          // magic, flags, unitsPerEm
        writeLong(0); writeLong(0)                                      // created, modified
        repeat(4) { writeShort(0) }                                     // bbox
        writeShort(0); writeShort(8); writeShort(2)                     // macStyle, lowestRecPPEM, direction hint
        writeShort(0); writeShort(0)                                    // indexToLocFormat, glyphDataFormat
    }

    private fun maxp(numGlyphs: Int): ByteArray = bytes { writeInt(0x00005000); writeShort(numGlyphs) }

    private fun os2(weight: Int): ByteArray = bytes { writeShort(4); writeShort(500); writeShort(weight); writeShort(5); writeShort(0) }

    private fun name(entries: Map<Int, String>): ByteArray {
        val strings = entries.map { (id, s) -> id to s.toByteArray(Charsets.UTF_16BE) }
        val storageStart = 6 + 12 * strings.size
        return bytes {
            writeShort(0); writeShort(strings.size); writeShort(storageStart)
            var off = 0
            for ((id, b) in strings) {
                writeShort(3); writeShort(1); writeShort(0x409); writeShort(id); writeShort(b.size); writeShort(off)
                off += b.size
            }
            for ((_, b) in strings) write(b)
        }
    }

    /** cmap with one Windows/Unicode-BMP format 4 subtable; every code in [ranges] maps to a non-zero glyph. */
    private fun cmap(ranges: List<IntRange>): ByteArray {
        val segs = ranges.sortedBy { it.first } + listOf(0xFFFF..0xFFFF)
        val n = segs.size
        val sub = bytes {
            writeShort(4); writeShort(16 + 8 * n); writeShort(0)
            writeShort(n * 2); writeShort(0); writeShort(0); writeShort(0)
            segs.forEach { writeShort(it.last) }
            writeShort(0)
            segs.forEach { writeShort(it.first) }
            segs.forEach { writeShort(if (it.first == 0xFFFF) 1 else (1 - it.first) and 0xFFFF) }   // glyph id = code + delta ≥ 1
            segs.forEach { _ -> writeShort(0) }
        }
        return bytes { writeShort(0); writeShort(1); writeShort(3); writeShort(1); writeInt(12); write(sub) }
    }

    fun bytes(block: DataOutputStream.() -> Unit): ByteArray {
        val o = ByteArrayOutputStream(); DataOutputStream(o).block(); return o.toByteArray()
    }
}
