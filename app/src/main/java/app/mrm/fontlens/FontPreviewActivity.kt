package app.mrm.fontlens

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.os.bundleOf
import androidx.navigation.fragment.NavHostFragment
import app.mrm.fontlens.data.FontRepository
import app.mrm.fontlens.utils.FontLoader
import app.mrm.fontlens.utils.ThemeManager

/**
 * Opens a font handed over by another app ("Open with FontLens"). It hosts the same preview / glyph /
 * metadata / info screens as the main app; the start destination is the preview in `tempMode`.
 * The font file is parsed by [app.mrm.fontlens.ui.preview.PreviewFragment] itself, so rotation and
 * process death are handled in one place.
 */
class FontPreviewActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeManager.themeResId(FontRepository.settings))
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        app.mrm.fontlens.ui.Marquee.installForTitles(this)
        setContentView(R.layout.activity_font_preview)

        val uri = intent?.data
        if (uri == null) { finish(); return }

        val host = supportFragmentManager.findFragmentById(R.id.preview_nav_host) as NavHostFragment
        val controller = host.navController
        val graph = controller.navInflater.inflate(R.navigation.nav_graph).apply {
            setStartDestination(R.id.previewFragment)
        }
        val fontId = FontLoader.makeId(FontLoader.getFileName(this, uri), uri)
        controller.setGraph(graph, bundleOf("fontId" to fontId, "tempMode" to true, "initialSampleText" to ""))
    }
}
