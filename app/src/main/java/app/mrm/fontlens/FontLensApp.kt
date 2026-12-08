package app.mrm.fontlens

import android.app.Application
import app.mrm.fontlens.data.FontRepository
import app.mrm.fontlens.utils.ThemeManager

class FontLensApp : Application() {
    override fun onCreate() {
        super.onCreate()
        FontRepository.init(this)
        ThemeManager.applyNightMode(FontRepository.settings)
    }
}
