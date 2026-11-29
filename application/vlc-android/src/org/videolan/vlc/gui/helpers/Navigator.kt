/*
 * *************************************************************************
 *  Navigator.kt
 * **************************************************************************
 *  Copyright © 2018-2019 VLC authors and VideoLAN
 *  Author: Geoffrey Métais
 *
 *  This program is free software; you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation; either version 2 of the License, or
 *  (at your option) any later version.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with this program; if not, write to the Free Software
 *  Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston MA 02110-1301, USA.
 *  ***************************************************************************
 */

package org.videolan.vlc.gui.helpers

import android.app.Activity
import android.content.SharedPreferences
import android.os.Bundle
import android.view.MenuItem
import androidx.core.content.edit
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.navigation.NavigationBarView
import org.videolan.medialibrary.media.MediaLibraryItem
import org.videolan.resources.EXTRA_FOR_ESPRESSO
import org.videolan.resources.EXTRA_TARGET
import org.videolan.resources.ID_AUDIO
import org.videolan.resources.ID_DIRECTORIES
import org.videolan.resources.ID_VIDEO
import org.videolan.resources.util.parcelableList
import org.videolan.tools.KEY_FRAGMENT_ID
import org.videolan.tools.isStarted
import org.videolan.tools.setGone
import org.videolan.tools.setVisible
import org.videolan.vlc.BuildConfig
import org.videolan.vlc.R
import org.videolan.vlc.gui.BaseFragment
import org.videolan.vlc.gui.MainActivity
import org.videolan.vlc.gui.MoreFragment
import org.videolan.vlc.gui.PlaylistFragment
import org.videolan.vlc.gui.audio.AudioBrowserFragment
import org.videolan.vlc.gui.browser.BaseBrowserFragment
import org.videolan.vlc.gui.browser.MainBrowserFragment
import org.videolan.vlc.gui.helpers.UiTools.isTablet
import org.videolan.vlc.gui.video.VideoBrowserFragment
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.coordinatorlayout.widget.CoordinatorLayout
import com.google.android.material.floatingactionbutton.FloatingActionButton
import org.videolan.vlc.gui.HomeFragment
import org.videolan.vlc.util.getScreenWidth

private const val TAG = "Navigator"

class Navigator : NavigationBarView.OnItemSelectedListener, DefaultLifecycleObserver, INavigator {

    private val defaultFragmentId = R.id.nav_home
    private var isSidebarExpanded = false
    override var currentFragmentId: Int = 0
    private var currentFragment: Fragment? = null
    private lateinit var activity: MainActivity
    private lateinit var settings: SharedPreferences
    override lateinit var navigationView: List<NavigationBarView>
    override lateinit var appbarLayout: AppBarLayout
    private var forExpresso: ArrayList<MediaLibraryItem>? = null


    override fun MainActivity.setupNavigation(state: Bundle?) {
        activity = this
        this@Navigator.settings = settings
        forExpresso = intent.parcelableList(EXTRA_FOR_ESPRESSO)
        currentFragmentId = intent.getIntExtra(EXTRA_TARGET, 0)
        if (state !== null) {
            currentFragment = supportFragmentManager.getFragment(state, "current_fragment")
        }
        lifecycle.addObserver(this@Navigator)
        navigationView = listOf(findViewById(R.id.navigation), findViewById(R.id.navigation_rail))
        appbarLayout = findViewById(R.id.appbar)
        findViewById<View?>(R.id.mlp_sidebar_toggle)?.setOnClickListener {
            isSidebarExpanded = !isSidebarExpanded
            updateSidebarMode()
        }
        val expMap = mapOf(
            R.id.mlp_exp_home to R.id.nav_home,
            R.id.mlp_exp_video to R.id.nav_video,
            R.id.mlp_exp_audio to R.id.nav_audio,
            R.id.mlp_exp_playlists to R.id.nav_playlists,
            R.id.mlp_exp_more to R.id.nav_more
        )
        expMap.forEach { (viewId, navId) ->
            findViewById<View?>(viewId)?.setOnClickListener {
                if (currentFragmentId != navId) {
                    activity.slideDownAudioPlayer()
                    showFragment(navId)
                }
            }
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        if (currentFragment === null && !currentIdIsExtension()) showFragment(if (currentFragmentId != 0) currentFragmentId else defaultFragmentId)
        updateSidebarMode()
        updateFabAnchor()
        navigationView.forEach { it.setOnItemSelectedListener(this) }
    }

    override fun onStop(owner: LifecycleOwner) {
        navigationView.forEach { it.setOnItemSelectedListener(null) }
    }

    private fun getNewFragment(id: Int): Fragment {
        return when (id) {
            R.id.nav_home -> HomeFragment()
            R.id.nav_video -> VideoBrowserFragment()
            R.id.nav_audio -> AudioBrowserFragment()
            R.id.nav_directories -> MainBrowserFragment().apply {
                arguments = bundleOf(EXTRA_FOR_ESPRESSO to forExpresso)
            }
            R.id.nav_playlists -> PlaylistFragment()
            R.id.nav_more -> MoreFragment()
            else -> HomeFragment()
        }
    }

    private fun showFragment(id: Int) {
        val tag = getTag(id)
        val fragment = getNewFragment(id)
        showFragment(fragment, id, tag)
    }

    private fun showFragment(fragment: Fragment, id: Int, tag: String = getTag(id)) {
        val fm = activity.supportFragmentManager
        if (currentFragment is BaseBrowserFragment) fm.popBackStackImmediate("root", FragmentManager.POP_BACK_STACK_INCLUSIVE)
        val ft = fm.beginTransaction()
        ft.replace(R.id.fragment_placeholder, fragment, tag)
        if (BuildConfig.DEBUG) ft.commit()
        else ft.commitAllowingStateLoss()
        updateCheckedItem(id)
        currentFragment = fragment
        currentFragmentId = id
    }

    override fun currentIdIsExtension() = idIsExtension(currentFragmentId)

    private fun idIsExtension(id: Int) = id in 1..100

    override fun reloadPreferences() {
        currentFragmentId = settings.getInt(KEY_FRAGMENT_ID, defaultFragmentId)
    }

    override fun configurationChanged(size: Int) {
        navigationView.forEach {
            when (it) {
                is BottomNavigationView -> if (activity.isTablet()) it.setGone() else it.setVisible()
                else -> if (!activity.isTablet()) it.setGone() else it.setVisible()
            }
        }
        updateSidebarMode()
        updateFabAnchor()
    }

    override fun getFragmentWidth(activity: Activity): Int {
        val screenWidth = activity.getScreenWidth()
        return screenWidth - activity.resources.getDimension(R.dimen.navigation_margin).toInt()
    }

    private fun getTag(id: Int) = when (id) {
        R.id.nav_home -> "home"
        R.id.nav_video -> ID_VIDEO
        R.id.nav_audio -> ID_AUDIO
        R.id.nav_directories -> ID_DIRECTORIES
        else -> ID_VIDEO
    }

    override fun onNavigationItemSelected(item: MenuItem): Boolean {
        val id = item.itemId
        val current = currentFragment

        appbarLayout.setExpanded(true, true)

        if (current == null) {
            return false
        }
        if (current is BaseFragment && current.actionMode != null) current.stopActionMode()

        if (currentFragmentId == id) { /* Already selected */
            // Go back at root level of current mProvider
            if ((current as? BaseBrowserFragment)?.isStarted() == false) {
                activity.supportFragmentManager.popBackStackImmediate("root", FragmentManager.POP_BACK_STACK_INCLUSIVE)
            } else {
                return false
            }
        } else {
            activity.slideDownAudioPlayer()
            showFragment(id)
        }
        return true
    }


    private fun updateCheckedItem(id: Int) {
        val currentId = currentFragmentId
        navigationView.forEach {
            val target = it.menu.findItem(id)
            if (id != it.selectedItemId && target != null) {
                val current = it.menu.findItem(currentId)
                if (current != null) current.isChecked = false
                target.isChecked = true
                /* Save the tab status in pref */
                settings.edit { putInt(KEY_FRAGMENT_ID, id) }
            }
        }
        updateExpandedSelection(id)
    }
    private fun updateSidebarMode() {
        val toggleBtn = activity.findViewById<View?>(R.id.mlp_sidebar_toggle)
        val rail = activity.findViewById<View?>(R.id.navigation_rail)
        val expanded = activity.findViewById<View?>(R.id.mlp_expanded_sidebar)
        val placeholder = activity.findViewById<View?>(R.id.fragment_placeholder)
        val density = activity.resources.displayMetrics.density
        val targetMargin = if (activity.isTablet()) {
            toggleBtn?.visibility = View.VISIBLE
            if (isSidebarExpanded) {
                rail?.visibility = View.GONE
                expanded?.visibility = View.VISIBLE
                (200 * density).toInt()
            } else {
                rail?.visibility = View.VISIBLE
                expanded?.visibility = View.GONE
                activity.resources.getDimensionPixelSize(R.dimen.navigation_margin)
            }
        } else {
            isSidebarExpanded = false
            toggleBtn?.visibility = View.GONE
            rail?.visibility = View.GONE
            expanded?.visibility = View.GONE
            0
        }
        (placeholder?.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
            if (lp.marginStart != targetMargin || lp.leftMargin != targetMargin) {
                lp.marginStart = targetMargin
                lp.leftMargin = targetMargin
                placeholder.layoutParams = lp
            }
        }
        placeholder?.requestLayout()
        activity.findViewById<View?>(R.id.appbar)?.elevation = (8 * density)
        updateExpandedSelection(currentFragmentId)
    }

    private fun updateExpandedSelection(activeId: Int) {
        val rows = listOf(
            Triple(R.id.mlp_exp_home, R.id.mlp_exp_home_text, R.id.nav_home),
            Triple(R.id.mlp_exp_video, R.id.mlp_exp_video_text, R.id.nav_video),
            Triple(R.id.mlp_exp_audio, R.id.mlp_exp_audio_text, R.id.nav_audio),
            Triple(R.id.mlp_exp_playlists, R.id.mlp_exp_playlists_text, R.id.nav_playlists),
            Triple(R.id.mlp_exp_more, R.id.mlp_exp_more_text, R.id.nav_more)
        )
        rows.forEach { (rowId, textId, navId) ->
            val row = activity.findViewById<View?>(rowId)
            val tv = activity.findViewById<TextView?>(textId)
            val isSel = activeId == navId
            row?.alpha = if (isSel) 1.0f else 0.65f
            tv?.setTypeface(null, if (isSel) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun updateFabAnchor() {
        val fab = activity.findViewById<FloatingActionButton?>(R.id.fab) ?: return
        val lp = fab.layoutParams as? CoordinatorLayout.LayoutParams ?: return
        if (lp.anchorId == R.id.audio_player_container) return
        val density = activity.resources.displayMetrics.density
        if (activity.isTablet()) {
            lp.anchorId = View.NO_ID
            lp.gravity = Gravity.BOTTOM or Gravity.END
            lp.bottomMargin = (16 * density).toInt()
            lp.marginEnd = (16 * density).toInt()
        } else {
            lp.anchorId = R.id.navigation
            lp.anchorGravity = Gravity.TOP or Gravity.END
            lp.gravity = Gravity.TOP or Gravity.END
            lp.bottomMargin = activity.resources.getDimensionPixelSize(R.dimen.default_margin)
            lp.marginEnd = (16 * density).toInt()
        }
        fab.layoutParams = lp
    }

}

interface INavigator {
    var navigationView: List<NavigationBarView>
    var appbarLayout: AppBarLayout
    var currentFragmentId: Int

    fun MainActivity.setupNavigation(state: Bundle?)
    fun currentIdIsExtension(): Boolean
    fun reloadPreferences()
    fun configurationChanged(size: Int)
    fun getFragmentWidth(activity: Activity): Int
}
