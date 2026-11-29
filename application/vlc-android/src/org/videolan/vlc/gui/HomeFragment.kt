package org.videolan.vlc.gui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.view.ActionMode
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.videolan.medialibrary.interfaces.Medialibrary
import org.videolan.medialibrary.interfaces.media.MediaWrapper
import org.videolan.resources.PLAYLIST_TYPE_ALL
import org.videolan.tools.KEY_MEDIA_LAST_PLAYLIST
import org.videolan.tools.Settings
import org.videolan.vlc.R
import org.videolan.vlc.gui.audio.AudioBrowserFragment
import org.videolan.vlc.gui.dialogs.CtxActionReceiver
import org.videolan.vlc.gui.dialogs.SavePlaylistDialog
import org.videolan.vlc.gui.dialogs.showContext
import org.videolan.vlc.gui.helpers.AudioUtil.setRingtone
import org.videolan.vlc.gui.helpers.UiTools.addToPlaylist
import org.videolan.vlc.gui.helpers.loadImage
import org.videolan.vlc.interfaces.Filterable
import org.videolan.vlc.media.MediaUtils
import org.videolan.vlc.media.isOTG
import org.videolan.vlc.media.isSD
import org.videolan.vlc.util.ContextOption
import org.videolan.vlc.util.ContextOption.CTX_ADD_TO_PLAYLIST
import org.videolan.vlc.util.ContextOption.CTX_APPEND
import org.videolan.vlc.util.ContextOption.CTX_DELETE
import org.videolan.vlc.util.ContextOption.CTX_DOWNLOAD_SUBTITLES
import org.videolan.vlc.util.ContextOption.CTX_FAV_ADD
import org.videolan.vlc.util.ContextOption.CTX_FAV_REMOVE
import org.videolan.vlc.util.ContextOption.CTX_INFORMATION
import org.videolan.vlc.util.ContextOption.CTX_PLAY
import org.videolan.vlc.util.ContextOption.CTX_PLAY_AS_AUDIO
import org.videolan.vlc.util.ContextOption.CTX_PLAY_NEXT
import org.videolan.vlc.util.ContextOption.CTX_SET_RINGTONE
import org.videolan.vlc.util.generateResolutionClass
import org.videolan.vlc.util.FlagSet
import org.videolan.vlc.util.isSchemeSMB
import org.videolan.vlc.gui.InfoActivity
import java.io.File

class HomeFragment : BaseFragment(), Filterable, CtxActionReceiver, TabLayout.OnTabSelectedListener {

    override val hasTabs = true

    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyView: View
    private lateinit var gridLayoutManager: GridLayoutManager
    private var tabLayout: TabLayout? = null
    private val adapter = HomeAdapter()

    private var allVideos: List<MediaWrapper> = emptyList()
    private var allAudios: List<MediaWrapper> = emptyList()
    private var playableList: List<MediaWrapper> = emptyList()
    private var currentSubTab = 0
    private var filterQuery: String? = null

    private var displayInCards = true
    private var sortMode = 0
    private var onlyFavorites = false

    sealed class HomeEntry {
        data class Header(val title: String) : HomeEntry()
        data class VideoItem(val media: MediaWrapper) : HomeEntry()
        data class AudioItem(val media: MediaWrapper) : HomeEntry()
    }

    override fun getTitle(): String = getString(R.string.home)
    override fun hasFAB(): Boolean = true
    override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean = false
    override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false
    override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean = false
    override fun onDestroyActionMode(mode: ActionMode) {}

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_home, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val prefs = Settings.getInstance(requireContext())
        displayInCards = prefs.getBoolean(KEY_HOME_CARDS, true)
        sortMode = prefs.getInt(KEY_HOME_SORT, 0)
        onlyFavorites = prefs.getBoolean(KEY_HOME_FAVS, false)

        recyclerView = view.findViewById(R.id.home_recycler)
        emptyView = view.findViewById(R.id.home_empty_view)

        val density = resources.displayMetrics.density
        swipeRefreshLayout.setProgressViewOffset(false, (-64 * density).toInt(), (48 * density).toInt())
        swipeRefreshLayout.setOnRefreshListener { loadMedia() }

        val initialSpans = computeTotalSpans(resources.displayMetrics.widthPixels)
        gridLayoutManager = GridLayoutManager(requireContext(), initialSpans)
        gridLayoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                val total = gridLayoutManager.spanCount
                return when (adapter.getItemViewType(position)) {
                    TYPE_VIDEO_GRID -> 2
                    TYPE_AUDIO_GRID -> 1
                    else -> total
                }
            }
        }
        recyclerView.layoutManager = gridLayoutManager
        recyclerView.adapter = adapter

        recyclerView.addOnLayoutChangeListener { v, l, _, r, _, ol, _, or, _ ->
            val newW = r - l
            if (newW > 0 && newW != or - ol) {
                val newSpans = computeTotalSpans(newW)
                if (gridLayoutManager.spanCount != newSpans) {
                    gridLayoutManager.spanCount = newSpans
                    v.post { recyclerView.requestLayout() }
                }
            }
        }
    }

    private fun computeTotalSpans(widthPx: Int): Int {
        val availDp = widthPx / resources.displayMetrics.density
        val videoCols = when {
            availDp >= 1050f -> 4
            availDp >= 680f -> 3
            else -> 2
        }
        return videoCols * 2
    }

    override fun onStart() {
        super.onStart()
        setupTabs()
        fabPlay?.setImageResource(R.drawable.ic_fab_play)
        setFabPlayVisibility(true)
        activity?.invalidateOptionsMenu()
    }

    override fun onStop() {
        super.onStop()
        teardownTabs()
    }

    private fun setupTabs() {
        tabLayout = requireActivity().findViewById(R.id.sliding_tabs)
        (activity as? AudioPlayerContainerActivity)?.setTabLayoutVisibility(true)
        tabLayout?.let { tl ->
            tl.removeOnTabSelectedListener(this)
            tl.removeAllTabs()
            tl.addTab(tl.newTab().setText(getString(R.string.mlp_tab_all)), currentSubTab == 0)
            tl.addTab(tl.newTab().setText(getString(R.string.video)), currentSubTab == 1)
            tl.addTab(tl.newTab().setText(getString(R.string.audio)), currentSubTab == 2)
            tl.addOnTabSelectedListener(this)
        }
    }

    private fun teardownTabs() {
        tabLayout?.removeOnTabSelectedListener(this)
    }

    override fun onTabSelected(tab: TabLayout.Tab) {
        currentSubTab = tab.position
        rebuildVisibleList()
        recyclerView.scrollToPosition(0)
    }

    override fun onTabUnselected(tab: TabLayout.Tab) {}
    override fun onTabReselected(tab: TabLayout.Tab) {
        recyclerView.smoothScrollToPosition(0)
    }

    override fun onResume() {
        super.onResume()
        viewLifecycleOwner.lifecycleScope.launch {
            var attempts = 0
            while (!Medialibrary.getInstance().isInitiated && attempts < 20) {
                delay(300)
                attempts++
            }
            loadMedia()
        }
    }

    override fun onPrepareOptionsMenu(menu: Menu) {
        super.onPrepareOptionsMenu(menu)
        val settings = Settings.getInstance(requireContext())
        menu.findItem(R.id.ml_menu_last_playlist)?.isVisible = settings.contains(KEY_MEDIA_LAST_PLAYLIST)
        menu.findItem(R.id.ml_menu_display_options)?.isVisible = true
        menu.findItem(R.id.ml_menu_sortby)?.isVisible = false
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.ml_menu_last_playlist -> {
                MediaUtils.loadlastPlaylist(activity, PLAYLIST_TYPE_ALL)
                true
            }
            R.id.ml_menu_display_options -> {
                showHomeDisplayOptionsDialog()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun showHomeDisplayOptionsDialog() {
        val viewModeLabel = if (displayInCards) getString(R.string.display_in_list) else getString(R.string.display_in_grid)
        val favLabel = (if (onlyFavorites) "✓ " else "") + getString(R.string.favorites)
        val items = arrayOf(
            viewModeLabel,
            (if (sortMode == 0) "✓ " else "") + getString(R.string.sortby_name),
            (if (sortMode == 1) "✓ " else "") + getString(R.string.sortby_date),
            (if (sortMode == 2) "✓ " else "") + getString(R.string.sortby_length),
            favLabel
        )
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.display_settings)
            .setItems(items) { _, which ->
                val prefs = Settings.getInstance(requireContext())
                when (which) {
                    0 -> {
                        displayInCards = !displayInCards
                        prefs.edit().putBoolean(KEY_HOME_CARDS, displayInCards).apply()
                        rebuildVisibleList()
                    }
                    1 -> {
                        sortMode = 0
                        prefs.edit().putInt(KEY_HOME_SORT, sortMode).apply()
                        loadMedia()
                    }
                    2 -> {
                        sortMode = 1
                        prefs.edit().putInt(KEY_HOME_SORT, sortMode).apply()
                        loadMedia()
                    }
                    3 -> {
                        sortMode = 2
                        prefs.edit().putInt(KEY_HOME_SORT, sortMode).apply()
                        loadMedia()
                    }
                    4 -> {
                        onlyFavorites = !onlyFavorites
                        prefs.edit().putBoolean(KEY_HOME_FAVS, onlyFavorites).apply()
                        loadMedia()
                    }
                }
            }
            .show()
    }

    override fun onFabPlayClick(view: View) {
        if (playableList.isNotEmpty()) {
            MediaUtils.openList(requireContext(), playableList, 0)
        }
    }

    override fun getFilterQuery(): String? = filterQuery
    override fun enableSearchOption(): Boolean = true
    override fun allowedToExpand(): Boolean = true
    override fun setSearchVisibility(visible: Boolean) {}

    override fun filter(query: String) {
        filterQuery = query
        rebuildVisibleList()
    }

    override fun restoreList() {
        filterQuery = null
        rebuildVisibleList()
    }

    private fun loadMedia() {
        viewLifecycleOwner.lifecycleScope.launch {
            val ml = Medialibrary.getInstance()
            val mlSort = when (sortMode) {
                1 -> Medialibrary.SORT_LASTMODIFICATIONDATE
                2 -> Medialibrary.SORT_DURATION
                else -> Medialibrary.SORT_ALPHA
            }
            val desc = sortMode == 1 || sortMode == 2
            val (videos, audios) = withContext(Dispatchers.IO) {
                if (ml.isInitiated) {
                    val v = ml.getVideos(mlSort, desc, Settings.includeMissing, onlyFavorites).toList()
                    val a = ml.getAudio(mlSort, desc, Settings.includeMissing, onlyFavorites).toList()
                    v to a
                } else {
                    emptyList<MediaWrapper>() to emptyList<MediaWrapper>()
                }
            }
            allVideos = videos
            allAudios = audios
            rebuildVisibleList()
            swipeRefreshLayout.isRefreshing = false
        }
    }

    private fun rebuildVisibleList() {
        val q = filterQuery?.trim()?.lowercase()
        val filteredVideos = if (q.isNullOrEmpty()) allVideos else allVideos.filter {
            it.title.lowercase().contains(q) || (it.fileName?.lowercase()?.contains(q) == true)
        }
        val filteredAudios = if (q.isNullOrEmpty()) allAudios else allAudios.filter {
            it.title.lowercase().contains(q) || (it.description?.lowercase()?.contains(q) == true)
        }

        val items = ArrayList<HomeEntry>()
        val playable = ArrayList<MediaWrapper>()

        if (currentSubTab == 0 || currentSubTab == 1) {
            if (filteredVideos.isNotEmpty()) {
                if (currentSubTab == 0) items.add(HomeEntry.Header("${getString(R.string.video)} (${filteredVideos.size})"))
                filteredVideos.forEach {
                    items.add(HomeEntry.VideoItem(it))
                    playable.add(it)
                }
            }
        }
        if (currentSubTab == 0 || currentSubTab == 2) {
            if (filteredAudios.isNotEmpty()) {
                if (currentSubTab == 0) items.add(HomeEntry.Header("${getString(R.string.audio)} (${filteredAudios.size})"))
                filteredAudios.forEach {
                    items.add(HomeEntry.AudioItem(it))
                    playable.add(it)
                }
            }
        }

        playableList = playable
        adapter.submit(items)
        emptyView.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        setFabPlayVisibility(playable.isNotEmpty())
    }

    private fun openItemContext(position: Int, media: MediaWrapper, isVideo: Boolean) {
        val flags = FlagSet(ContextOption::class.java).apply {
            add(CTX_PLAY)
            if (isVideo) add(CTX_PLAY_AS_AUDIO)
            add(CTX_APPEND)
            add(CTX_PLAY_NEXT)
            add(CTX_ADD_TO_PLAYLIST)
            add(CTX_INFORMATION)
            if (isVideo) add(CTX_DOWNLOAD_SUBTITLES) else add(CTX_SET_RINGTONE)
            add(if (media.isFavorite) CTX_FAV_REMOVE else CTX_FAV_ADD)
            add(CTX_DELETE)
        }
        showContext(requireActivity(), this, position, media, flags)
    }

    override fun onCtxAction(position: Int, option: ContextOption) {
        val media = adapter.getMediaAt(position) ?: return
        val act = activity ?: return
        when (option) {
            CTX_PLAY -> MediaUtils.openMedia(act, media)
            CTX_PLAY_AS_AUDIO -> {
                media.addFlags(MediaWrapper.MEDIA_FORCE_AUDIO)
                MediaUtils.openMedia(act, media)
            }
            CTX_APPEND -> MediaUtils.appendMedia(act, media)
            CTX_PLAY_NEXT -> MediaUtils.insertNext(act, media.tracks)
            CTX_ADD_TO_PLAYLIST -> act.addToPlaylist(media.tracks, SavePlaylistDialog.KEY_NEW_TRACKS)
            CTX_DOWNLOAD_SUBTITLES -> MediaUtils.getSubs(act, media)
            CTX_SET_RINGTONE -> act.setRingtone(media)
            CTX_INFORMATION -> {
                val i = Intent(act, InfoActivity::class.java)
                i.putExtra(AudioBrowserFragment.TAG_ITEM, media)
                startActivity(i)
            }
            CTX_FAV_ADD -> viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                media.isFavorite = true
                withContext(Dispatchers.Main) { loadMedia() }
            }
            CTX_FAV_REMOVE -> viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                media.isFavorite = false
                withContext(Dispatchers.Main) { loadMedia() }
            }
            CTX_DELETE -> {
                AlertDialog.Builder(act)
                    .setTitle(R.string.delete)
                    .setMessage(getString(R.string.confirm_delete, media.title))
                    .setPositiveButton(R.string.delete) { _, _ ->
                        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                            try {
                                media.uri.path?.let { File(it).delete() }
                                Medialibrary.getInstance().reload()
                            } catch (_: Exception) {}
                            withContext(Dispatchers.Main) { loadMedia() }
                        }
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            else -> {}
        }
    }

    private fun formatDuration(millis: Long): String {
        if (millis <= 0L) return ""
        val totalSec = millis / 1000
        val sec = totalSec % 60
        val min = (totalSec / 60) % 60
        val hr = totalSec / 3600
        return if (hr > 0) String.format("%d:%02d:%02d", hr, min, sec) else String.format("%d:%02d", min, sec)
    }

    private fun buildResolutionBadge(media: MediaWrapper): String {
        val resClass = generateResolutionClass(media.width, media.height)
        return when {
            media.width > 0 && media.height > 0 && resClass != null -> "${media.width}×${media.height} · $resClass"
            media.width > 0 && media.height > 0 -> "${media.width}×${media.height}"
            else -> resClass ?: ""
        }
    }

    private inner class HomeAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private val data = ArrayList<HomeEntry>()

        fun submit(newItems: List<HomeEntry>) {
            data.clear()
            data.addAll(newItems)
            notifyDataSetChanged()
        }

        fun getMediaAt(position: Int): MediaWrapper? {
            if (position !in data.indices) return null
            return when (val e = data[position]) {
                is HomeEntry.VideoItem -> e.media
                is HomeEntry.AudioItem -> e.media
                else -> null
            }
        }

        override fun getItemCount() = data.size

        override fun getItemViewType(position: Int) = when (data[position]) {
            is HomeEntry.Header -> TYPE_HEADER
            is HomeEntry.VideoItem -> if (displayInCards) TYPE_VIDEO_GRID else TYPE_VIDEO_LIST
            is HomeEntry.AudioItem -> if (displayInCards) TYPE_AUDIO_GRID else TYPE_AUDIO_LIST
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inf = LayoutInflater.from(parent.context)
            return when (viewType) {
                TYPE_HEADER -> HeaderVH(inf.inflate(R.layout.home_section_header, parent, false))
                TYPE_VIDEO_GRID -> VideoGridVH(inf.inflate(R.layout.home_video_item, parent, false))
                TYPE_VIDEO_LIST -> VideoListVH(inf.inflate(R.layout.home_video_list_item, parent, false))
                TYPE_AUDIO_GRID -> AudioGridVH(inf.inflate(R.layout.home_audio_grid_item, parent, false))
                else -> AudioListVH(inf.inflate(R.layout.home_audio_item, parent, false))
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val entry = data[position]) {
                is HomeEntry.Header -> (holder as HeaderVH).title.text = entry.title
                is HomeEntry.VideoItem -> {
                    val media = entry.media
                    val resText = buildResolutionBadge(media)
                    val dur = formatDuration(media.length)
                    if (holder is VideoGridVH) {
                        holder.title.text = media.title
                        holder.resolution.text = resText
                        holder.resolution.visibility = if (resText.isEmpty()) View.GONE else View.VISIBLE
                        holder.seen.visibility = if (media.seen > 0L) View.VISIBLE else View.GONE
                        holder.sd.visibility = if (media.uri.isSD()) View.VISIBLE else View.GONE
                        holder.otg.visibility = if (media.uri.isOTG()) View.VISIBLE else View.GONE
                        holder.network.visibility = if (media.uri.scheme.isSchemeSMB()) View.VISIBLE else View.GONE
                        holder.fav.visibility = if (media.isFavorite) View.VISIBLE else View.GONE
                        holder.duration.text = dur
                        holder.duration.visibility = if (dur.isEmpty()) View.GONE else View.VISIBLE
                        holder.thumb.setImageDrawable(null)
                        loadImage(holder.thumb, media)
                        holder.itemView.setOnClickListener { MediaUtils.openMedia(requireContext(), media) }
                        holder.itemView.setOnLongClickListener {
                            openItemContext(holder.bindingAdapterPosition, media, true)
                            true
                        }
                        holder.more.setOnClickListener {
                            openItemContext(holder.bindingAdapterPosition, media, true)
                        }
                    } else if (holder is VideoListVH) {
                        holder.title.text = media.title
                        val metaParts = listOf(dur, resText).filter { it.isNotEmpty() }
                        holder.meta.text = metaParts.joinToString(" · ")
                        holder.sd.visibility = if (media.uri.isSD()) View.VISIBLE else View.GONE
                        holder.thumb.setImageDrawable(null)
                        loadImage(holder.thumb, media)
                        holder.itemView.setOnClickListener { MediaUtils.openMedia(requireContext(), media) }
                        holder.itemView.setOnLongClickListener {
                            openItemContext(holder.bindingAdapterPosition, media, true)
                            true
                        }
                        holder.more.setOnClickListener {
                            openItemContext(holder.bindingAdapterPosition, media, true)
                        }
                    }
                }
                is HomeEntry.AudioItem -> {
                    val media = entry.media
                    val sub = media.description?.takeIf { it.isNotBlank() } ?: ""
                    val dur = formatDuration(media.length)
                    if (holder is AudioGridVH) {
                        holder.title.text = media.title
                        holder.subtitle.text = sub
                        holder.subtitle.visibility = if (sub.isEmpty()) View.GONE else View.VISIBLE
                        holder.duration.text = dur
                        holder.duration.visibility = if (dur.isEmpty()) View.GONE else View.VISIBLE
                        holder.cover.setImageDrawable(null)
                        loadImage(holder.cover, media)
                        holder.itemView.setOnClickListener { MediaUtils.openMedia(requireContext(), media) }
                        holder.itemView.setOnLongClickListener {
                            openItemContext(holder.bindingAdapterPosition, media, false)
                            true
                        }
                        holder.more.setOnClickListener {
                            openItemContext(holder.bindingAdapterPosition, media, false)
                        }
                    } else if (holder is AudioListVH) {
                        holder.title.text = media.title
                        holder.subtitle.text = sub
                        holder.subtitle.visibility = if (sub.isEmpty()) View.GONE else View.VISIBLE
                        holder.duration.text = dur
                        holder.cover.setImageDrawable(null)
                        loadImage(holder.cover, media)
                        holder.itemView.setOnClickListener { MediaUtils.openMedia(requireContext(), media) }
                        holder.itemView.setOnLongClickListener {
                            openItemContext(holder.bindingAdapterPosition, media, false)
                            true
                        }
                        holder.more.setOnClickListener {
                            openItemContext(holder.bindingAdapterPosition, media, false)
                        }
                    }
                }
            }
        }
    }

    private class HeaderVH(v: View) : RecyclerView.ViewHolder(v) {
        val title: TextView = v.findViewById(R.id.home_header_title)
    }

    private class VideoGridVH(v: View) : RecyclerView.ViewHolder(v) {
        val thumb: ImageView = v.findViewById(R.id.home_video_thumb)
        val resolution: TextView = v.findViewById(R.id.home_video_resolution)
        val seen: ImageView = v.findViewById(R.id.home_video_seen)
        val more: ImageButton = v.findViewById(R.id.home_video_more)
        val sd: ImageView = v.findViewById(R.id.home_video_sd)
        val otg: ImageView = v.findViewById(R.id.home_video_otg)
        val network: ImageView = v.findViewById(R.id.home_video_network)
        val fav: ImageView = v.findViewById(R.id.home_video_fav)
        val duration: TextView = v.findViewById(R.id.home_video_duration)
        val title: TextView = v.findViewById(R.id.home_video_title)
    }

    private class VideoListVH(v: View) : RecyclerView.ViewHolder(v) {
        val thumb: ImageView = v.findViewById(R.id.home_vlist_thumb)
        val sd: ImageView = v.findViewById(R.id.home_vlist_sd)
        val title: TextView = v.findViewById(R.id.home_vlist_title)
        val meta: TextView = v.findViewById(R.id.home_vlist_meta)
        val more: ImageButton = v.findViewById(R.id.home_vlist_more)
    }

    private class AudioGridVH(v: View) : RecyclerView.ViewHolder(v) {
        val cover: ImageView = v.findViewById(R.id.home_agrid_cover)
        val more: ImageButton = v.findViewById(R.id.home_agrid_more)
        val duration: TextView = v.findViewById(R.id.home_agrid_duration)
        val title: TextView = v.findViewById(R.id.home_agrid_title)
        val subtitle: TextView = v.findViewById(R.id.home_agrid_subtitle)
    }

    private class AudioListVH(v: View) : RecyclerView.ViewHolder(v) {
        val cover: ImageView = v.findViewById(R.id.home_audio_cover)
        val title: TextView = v.findViewById(R.id.home_audio_title)
        val subtitle: TextView = v.findViewById(R.id.home_audio_subtitle)
        val duration: TextView = v.findViewById(R.id.home_audio_duration)
        val more: ImageButton = v.findViewById(R.id.home_audio_more)
    }

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_VIDEO_GRID = 1
        private const val TYPE_VIDEO_LIST = 2
        private const val TYPE_AUDIO_GRID = 3
        private const val TYPE_AUDIO_LIST = 4
        private const val KEY_HOME_CARDS = "mlp_home_in_cards"
        private const val KEY_HOME_SORT = "mlp_home_sort_mode"
        private const val KEY_HOME_FAVS = "mlp_home_only_favs"
    }
}
