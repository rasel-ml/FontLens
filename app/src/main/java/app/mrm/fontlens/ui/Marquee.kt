package app.mrm.fontlens.ui

import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import app.mrm.fontlens.R

/**
 * Long single-line names scroll slowly right-to-left instead of ending in "…". The platform marquee only moves when
 * the text really overflows its width, waits briefly before it starts and again before each restart, so text that fits
 * stays still. Needs a bounded width (0dp/weight or match_parent) to know when it overflows.
 */
object Marquee {
    fun apply(tv: TextView) {
        tv.isSingleLine = true
        tv.ellipsize = TextUtils.TruncateAt.MARQUEE
        tv.marqueeRepeatLimit = -1
        tv.isHorizontalFadingEdgeEnabled = true
        tv.isSelected = false
        tv.isSelected = true            // the marquee runs only on a selected/focused view; toggling restarts it after a rebind
    }

    /** A Toolbar keeps its title in a private TextView; find it by its text and give it the marquee. */
    fun toolbarTitle(tb: Toolbar) {
        val title = tb.title?.toString().orEmpty()
        if (title.isEmpty()) return
        for (i in 0 until tb.childCount) {
            val c = tb.getChildAt(i)
            if (c is TextView && c.text?.toString() == title) apply(c)
        }
    }

    /**
     * Every screen title of the activity: toolbar titles and the Library/Favorites title. Done once per fragment view,
     * so no screen has to remember it. Navigation icons and actions are untouched (only the title TextView changes).
     */
    fun installForTitles(activity: FragmentActivity) {
        activity.supportFragmentManager.registerFragmentLifecycleCallbacks(object : FragmentManager.FragmentLifecycleCallbacks() {
            override fun onFragmentViewCreated(fm: FragmentManager, f: Fragment, v: View, savedInstanceState: android.os.Bundle?) {
                v.findViewById<TextView>(R.id.tv_title)?.let { apply(it) }
                forEachToolbar(v) { toolbarTitle(it) }
            }
        }, true)
    }

    private fun forEachToolbar(v: View, action: (Toolbar) -> Unit) {
        if (v is Toolbar) { action(v); return }
        if (v is ViewGroup) for (i in 0 until v.childCount) forEachToolbar(v.getChildAt(i), action)
    }
}
