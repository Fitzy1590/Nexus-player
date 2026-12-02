package com.nexus.player

import com.nexus.player.player.SubtitleFonts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer

class SubtitleFontsTest {
    /** Minimal sfnt with one `name` table holding (platform, nameId, text) records. */
    private fun font(magic: Int, vararg names: Triple<Int, Int, String>): ByteArray {
        val strings = names.map { (p, _, t) -> t.toByteArray(if (p == 3) Charsets.UTF_16BE else Charsets.ISO_8859_1) }
        val nameLen = 6 + 12 * names.size + strings.sumOf { it.size }
        val b = ByteBuffer.allocate(12 + 16 + nameLen)
        b.putInt(magic).putShort(1).putShort(0).putShort(0).putShort(0)
        b.putInt(0x6E616D65).putInt(0).putInt(28).putInt(nameLen)
        b.putShort(0).putShort(names.size.toShort()).putShort((6 + 12 * names.size).toShort())
        var off = 0
        names.forEachIndexed { i, (p, id, _) ->
            b.putShort(p.toShort()).putShort(if (p == 3) 1 else 0).putShort(if (p == 3) 0x409 else 0)
                .putShort(id.toShort()).putShort(strings[i].size.toShort()).putShort(off.toShort())
            off += strings[i].size
        }
        strings.forEach { b.put(it) }
        return b.array()
    }

    @Test fun readsWindowsFamily() =
        assertEquals("Fira Sans", SubtitleFonts.familyName(font(0x00010000, Triple(3, 1, "Fira Sans"))))

    @Test fun prefersTypographicFamilyAndWindowsPlatform() = assertEquals(
        "Inter",
        SubtitleFonts.familyName(font(0x4F54544F, Triple(1, 1, "Inter Mac"), Triple(3, 1, "Inter Medium"), Triple(3, 16, "Inter"))),
    )

    @Test fun fallsBackToMacRoman() =
        assertEquals("Old Font", SubtitleFonts.familyName(font(0x74727565, Triple(1, 1, "Old Font"))))

    @Test fun rejectsNonFonts() {
        assertNull(SubtitleFonts.familyName("not a font at all".toByteArray()))
        assertNull(SubtitleFonts.familyName(ByteArray(2)))
        assertNull(SubtitleFonts.familyName(font(0x12345678, Triple(3, 1, "X"))))
    }

    @Test fun truncatedTableIsNull() =
        assertNull(SubtitleFonts.familyName(font(0x00010000, Triple(3, 1, "Fira Sans")).copyOf(40)))
}
