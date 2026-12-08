package app.mrm.fontlens.utils

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.appcompat.app.AppCompatDelegate
import app.mrm.fontlens.R
import app.mrm.fontlens.data.AppSettings
import app.mrm.fontlens.data.ColorTheme
import app.mrm.fontlens.data.ThemeMode

/**
 * Theme selection. The palettes live ONLY in res/values/colors.xml + themes.xml; [activePalette] is read
 * back from the active theme's attributes so there is a single source of truth.
 */
object ThemeManager {

    data class Palette(
        val bgPrimary: Int,
        val bgSurface: Int,
        val bgElevated: Int,
        val bgSidebar: Int,
        val accent: Int,
        val accentDim: Int,
        val textPrimary: Int,
        val textSecondary: Int,
        val textMuted: Int,
        val divider: Int,
        val border: Int
    )

    /** Palette of the theme last passed to [applyTheme]. Always set before any fragment binds. */
    lateinit var activePalette: Palette
        private set

    private fun isDark(settings: AppSettings): Boolean = when (settings.themeMode) {
        ThemeMode.SYSTEM -> isSystemDark()
        ThemeMode.DAY    -> false
        ThemeMode.NIGHT  -> true
    }

    fun themeResId(settings: AppSettings): Int {
        val dark = isDark(settings)
        return when (settings.colorTheme) {
            ColorTheme.GREEN  -> if (dark) R.style.Theme_FontLens_Green_Dark  else R.style.Theme_FontLens_Green_Light
            ColorTheme.BLUE   -> if (dark) R.style.Theme_FontLens_Blue_Dark   else R.style.Theme_FontLens_Blue_Light
            ColorTheme.RED    -> if (dark) R.style.Theme_FontLens_Red_Dark    else R.style.Theme_FontLens_Red_Light
            ColorTheme.YELLOW -> if (dark) R.style.Theme_FontLens_Yellow_Dark else R.style.Theme_FontLens_Yellow_Light
            ColorTheme.MONO   -> if (dark) R.style.Theme_FontLens_Mono_Dark   else R.style.Theme_FontLens_Mono_Light
            ColorTheme.PURPLE -> if (dark) R.style.Theme_FontLens_Purple_Dark else R.style.Theme_FontLens_Purple_Light
        }
    }

    fun applyNightMode(settings: AppSettings) {
        AppCompatDelegate.setDefaultNightMode(when (settings.themeMode) {
            ThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            ThemeMode.DAY    -> AppCompatDelegate.MODE_NIGHT_NO
            ThemeMode.NIGHT  -> AppCompatDelegate.MODE_NIGHT_YES
        })
    }

    /** Call right after `setTheme(themeResId(...))` and before `super.onCreate`: reads colors from that theme. */
    @SuppressLint("ResourceType")   // indices into the attrs array above, not resource ids
    fun applyTheme(context: Context) {
        val attrs = intArrayOf(
            R.attr.bgPrimary, R.attr.bgSurface, R.attr.bgElevated, R.attr.bgSidebar,
            R.attr.accentColor, R.attr.accentDim, R.attr.textPrimary, R.attr.textSecondary,
            R.attr.textMuted, R.attr.dividerColor, R.attr.borderColor
        )
        val a = context.theme.obtainStyledAttributes(attrs)
        try {
            activePalette = Palette(
                bgPrimary = a.getColor(0, 0), bgSurface = a.getColor(1, 0), bgElevated = a.getColor(2, 0),
                bgSidebar = a.getColor(3, 0), accent = a.getColor(4, 0), accentDim = a.getColor(5, 0),
                textPrimary = a.getColor(6, 0), textSecondary = a.getColor(7, 0), textMuted = a.getColor(8, 0),
                divider = a.getColor(9, 0), border = a.getColor(10, 0)
            )
        } finally { a.recycle() }
    }

    /** Light-theme accent of [theme], for the colour chips in Settings. */
    fun bulletColor(context: Context, theme: ColorTheme): Int = context.getColor(when (theme) {
        ColorTheme.GREEN  -> R.color.green_light_accent
        ColorTheme.BLUE   -> R.color.blue_light_accent
        ColorTheme.RED    -> R.color.red_light_accent
        ColorTheme.YELLOW -> R.color.yellow_light_accent
        ColorTheme.MONO   -> R.color.mono_light_accent
        ColorTheme.PURPLE -> R.color.purple_light_accent
    })

    private fun isSystemDark(): Boolean =
        Configuration.UI_MODE_NIGHT_YES ==
            (Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
}
