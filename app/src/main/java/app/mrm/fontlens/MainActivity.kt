package app.mrm.fontlens

import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavOptions
import androidx.navigation.fragment.NavHostFragment
import app.mrm.fontlens.data.FontRepository
import app.mrm.fontlens.databinding.ActivityMainBinding
import app.mrm.fontlens.databinding.ItemDrawerFolderBinding
import app.mrm.fontlens.utils.FolderScanner
import app.mrm.fontlens.utils.ThemeManager
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var navController: NavController
    private var backPressedOnce = false
    private val handler = Handler(Looper.getMainLooper())

    private val topDestinations by lazy { setOf(R.id.fontListFragment, R.id.favoritesFragment, R.id.settingsFragment) }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeManager.themeResId(FontRepository.settings))
        ThemeManager.applyTheme(this)          // palette must be ready before any fragment binds
        super.onCreate(savedInstanceState)
        app.mrm.fontlens.ui.Marquee.installForTitles(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyBottomNavTint()
        navController = (supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment).navController

        binding.bottomNav.setOnItemSelectedListener { item ->
            val dest = when (item.itemId) {
                R.id.nav_library -> R.id.fontListFragment
                R.id.nav_favorites -> R.id.favoritesFragment
                R.id.nav_settings -> R.id.settingsFragment
                else -> return@setOnItemSelectedListener false
            }
            navController.navigate(dest, null,
                NavOptions.Builder().setPopUpTo(R.id.fontListFragment, false).setLaunchSingleTop(true).build())
            true
        }

        navController.addOnDestinationChangedListener { _, destination, _ ->
            binding.bottomNav.visibility = if (destination.id in topDestinations) View.VISIBLE else View.GONE
            when (destination.id) {
                R.id.fontListFragment -> binding.bottomNav.menu.findItem(R.id.nav_library)?.isChecked = true
                R.id.favoritesFragment -> binding.bottomNav.menu.findItem(R.id.nav_favorites)?.isChecked = true
                R.id.settingsFragment -> binding.bottomNav.menu.findItem(R.id.nav_settings)?.isChecked = true
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = onBack()
        })

        // Drawer follows the saved-folder list automatically.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { FontRepository.folders.collect { renderDrawer() } }
        }

        // Look for new/removed files once per launch (not on rotation).
        if (savedInstanceState == null) {
            FolderScanner.scanAll(this)
            if (FontRepository.consumePendingReanalyse()) FolderScanner.reanalyseAll(this)   // set by Restore (threshold changed)
        }
    }

    private fun onBack() {
        if (binding.drawerLayout.isDrawerOpen(GravityCompat.START)) { closeDrawer(); return }
        val current = navController.currentDestination?.id
        when {
            current !in topDestinations -> navController.popBackStack()
            current != R.id.fontListFragment -> binding.bottomNav.selectedItemId = R.id.nav_library
            backPressedOnce -> finish()
            else -> {
                backPressedOnce = true
                Toast.makeText(this, R.string.press_back_again, Toast.LENGTH_SHORT).show()
                handler.postDelayed({ backPressedOnce = false }, 2000)
            }
        }
    }

    private fun applyBottomNavTint() {
        val p = ThemeManager.activePalette
        val tint = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(p.accent, p.textMuted))
        binding.bottomNav.itemIconTintList = tint
        binding.bottomNav.itemTextColor = tint
    }

    fun openDrawer() {
        renderDrawer()          // the Add Folder row depends on a setting that may have changed
        binding.drawerLayout.openDrawer(GravityCompat.START)
    }
    private fun closeDrawer() = binding.drawerLayout.closeDrawer(GravityCompat.START)

    private fun renderDrawer() {
        val container = binding.folderListContainer
        container.removeAllViews()
        val folders = FontRepository.getSavedFolderUris()
        binding.tvDrawerEmpty.visibility = if (folders.isEmpty()) View.VISIBLE else View.GONE
        val inflater = LayoutInflater.from(this)
        for (uri in folders) {
            val row = ItemDrawerFolderBinding.inflate(inflater, container, false)
            row.tvFolderPath.text = FolderScanner.folderLabel(uri)
            app.mrm.fontlens.ui.Marquee.apply(row.tvFolderPath)
            row.btnReload.setOnClickListener {
                closeDrawer()
                FolderScanner.scanFolder(this, uri, reparseAll = true)
            }
            row.btnRemoveFolder.setOnClickListener { confirmRemoveFolder(uri) }
            container.addView(row.root)
        }
        if (FontRepository.settings.hideFloatingAddButton) {
            val add = LayoutInflater.from(this).inflate(R.layout.item_drawer_add, container, false)
            add.setOnClickListener {
                closeDrawer()
                // same handler as the floating "+" (lives in the Library fragment)
                val host = supportFragmentManager.findFragmentById(R.id.nav_host_fragment)
                (host?.childFragmentManager?.primaryNavigationFragment as? app.mrm.fontlens.ui.list.FontListFragment)?.addFolder()
            }
            container.addView(add)
        }
    }

    private fun confirmRemoveFolder(uri: Uri) {
        AlertDialog.Builder(this)
            .setTitle(R.string.remove_folder_title)
            .setMessage(getString(R.string.remove_folder_message, FolderScanner.folderLabel(uri)))
            .setPositiveButton(R.string.remove) { _, _ -> FontRepository.removeSavedFolder(uri) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
