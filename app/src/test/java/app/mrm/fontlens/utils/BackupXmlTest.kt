package app.mrm.fontlens.utils

import app.mrm.fontlens.data.AppSettings
import app.mrm.fontlens.data.ColorTheme
import app.mrm.fontlens.data.ThemeMode
import org.junit.Assert.*
import org.junit.Test

class BackupXmlTest {
    private val base = AppSettings()
    private fun ok(xml: String) = BackupXml.parse(xml.toByteArray(), base) as BackupXml.Parsed.Ok
    private fun bad(xml: String) = BackupXml.parse(xml.toByteArray(), base) as BackupXml.Parsed.Invalid

    @Test fun roundTripKeepsEverything() {
        val s = base.copy(
            glyphShowAll = true, glyphShowEmpty = true, hideFavoritesFromLibrary = true, folderRecursive = false,
            colorTheme = ColorTheme.BLUE, themeMode = ThemeMode.NIGHT, preferMetaSample = true, langCoverageThreshold = 75,
            dedicatedExternalSample = true, dedicatedExternalSampleText = "Line 1 <&> \"q\"\nLine 2 😀",
            langSamplesByIso = base.langSamplesByIso + ("en" to "Hello\nWorld & <co>"), dividerPosition = 3
        )
        val r = ok(BackupXml.write(s, listOf("b_2", "a_1", "a_1")))
        assertEquals(s, r.backup.settings)
        assertEquals(setOf("a_1", "b_2"), r.backup.favoritePaths)
    }
    @Test fun everySettingIsWrittenAndRestored() {
        // Reflection guard: a new AppSettings field that is not in the backup fails here.
        val xml = BackupXml.write(base, emptyList())
        for (f in AppSettings::class.java.declaredFields.map { it.name }.filter { it != "Companion" && !it.startsWith("$") }) {
            val name = if (f == "langSamplesByIso") "langSamples" else f
            assertTrue("backup is missing $f", xml.contains("\"$name\"") || xml.contains("<$name>"))
        }
        val flipped = base.copy(
            glyphShowAll = true, glyphShowEmpty = true, glyphShowWhitespace = true, hideFavoritesFromLibrary = true,
            hideFloatingAddButton = true, folderRecursive = false, colorTheme = ColorTheme.PURPLE, themeMode = ThemeMode.SYSTEM,
            preferMetaSample = true, langCoverageThreshold = 30, dedicatedExternalSample = true, dedicatedExternalSampleText = "x",
            dividerPosition = 2, langOrder = base.langOrder.reversed()
        )
        assertEquals(flipped, ok(BackupXml.write(flipped, emptyList())).backup.settings)
    }
    @Test fun favoritesAreStoredAndMatchedByPath() {
        val b = ok(BackupXml.write(base, listOf("/storage/emulated/0/Fonts/A.ttf", "/gone/B.ttf"))).backup
        assertEquals(setOf("/storage/emulated/0/Fonts/A.ttf", "/gone/B.ttf"), b.favoritePaths)
        val lib = listOf("a_new" to "/storage/emulated/0/Fonts/A.ttf", "c_1" to "/storage/emulated/0/Fonts/C.ttf")
        val (hit, skipped) = BackupXml.resolveFavorites(b, lib)
        assertEquals(setOf("a_new"), hit)
        assertEquals(1, skipped)
    }
    @Test fun oldBackupsWithIdsStillRestore() {
        val xml = "<fontlens-backup version=\"1\"><settings/><favorites><font id=\"a_1\"/><font id=\"zz\"/></favorites></fontlens-backup>"
        val (hit, skipped) = BackupXml.resolveFavorites(ok(xml).backup, listOf("a_1" to "/p/a.ttf"))
        assertEquals(setOf("a_1"), hit); assertEquals(1, skipped)
    }
    @Test fun defaultThresholdIs60() = assertEquals(60, AppSettings().langCoverageThreshold)
    @Test fun rejectsGarbage() {
        bad("not xml at all"); bad("<other/>"); bad("<fontlens-backup version=\"1\"/>")
        assertTrue(BackupXml.parse(ByteArray(0), base) is BackupXml.Parsed.Invalid)
        assertTrue(BackupXml.parse(byteArrayOf(0, 1, 2, -1, -2), base) is BackupXml.Parsed.Invalid)
    }
    @Test fun rejectsNewerVersionAndBadValues() {
        bad("<fontlens-backup version=\"99\"><settings/><favorites/></fontlens-backup>")
        bad("<fontlens-backup version=\"1\"><settings><setting name=\"langCoverageThreshold\" value=\"500\"/></settings><favorites/></fontlens-backup>")
        bad("<fontlens-backup version=\"1\"><settings><setting name=\"glyphShowAll\" value=\"maybe\"/></settings><favorites/></fontlens-backup>")
        bad("<fontlens-backup version=\"1\"><settings><setting name=\"colorTheme\" value=\"PINK\"/></settings><favorites/></fontlens-backup>")
    }
    @Test fun rejectsDoctype() {
        bad("<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY a \"b\">]><fontlens-backup version=\"1\"><settings/><favorites/></fontlens-backup>")
    }
    @Test fun missingFieldsKeepCurrentValuesAndUnknownIgnored() {
        val r = ok("<fontlens-backup version=\"1\"><settings><setting name=\"futureThing\" value=\"1\"/><setting name=\"preferMetaSample\" value=\"true\"/></settings><favorites><font id=\"x\"/></favorites></fontlens-backup>")
        assertTrue(r.backup.settings.preferMetaSample)
        assertEquals(60, r.backup.settings.langCoverageThreshold)
    }
}
