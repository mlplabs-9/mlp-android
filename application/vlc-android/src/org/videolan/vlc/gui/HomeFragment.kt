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
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.ActionMode
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.flowWithLifecycle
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
import org.videolan.tools.putSingle
import org.videolan.tools.retrieveParent
import org.videolan.vlc.R
import org.videolan.vlc.gui.audio.AudioBrowserFragment
import org.videolan.vlc.gui.dialogs.CURRENT_SORT
import org.videolan.vlc.gui.dialogs.CtxActionReceiver
import org.videolan.vlc.gui.dialogs.DEFAULT_ACTIONS
import org.videolan.vlc.gui.dialogs.DISPLAY_IN_CARDS
import org.videolan.vlc.gui.dialogs.DisplaySettingsDialog
import org.videolan.vlc.gui.dialogs.ONLY_FAVS
import org.videolan.vlc.gui.dialogs.SavePlaylistDialog
import org.videolan.vlc.gui.dialogs.showContext
import org.videolan.vlc.gui.helpers.AudioUtil.setRingtone
import org.videolan.vlc.gui.helpers.DefaultPlaybackAction
import org.videolan.vlc.gui.helpers.DefaultPlaybackActionMediaType
import org.videolan.vlc.gui.helpers.UiTools.addToGroup
import org.videolan.vlc.gui.helpers.UiTools.addToPlaylist
import org.videolan.vlc.gui.helpers.UiTools.createShortcut
import org.videolan.vlc.gui.helpers.loadImage
import org.videolan.vlc.interfaces.Filterable
import org.videolan.vlc.media.MediaUtils
import org.videolan.vlc.util.ContextOption
import org.videolan.vlc.util.ContextOption.CTX_ADD_GROUP
import org.videolan.vlc.util.ContextOption.CTX_ADD_SHORTCUT
import org.videolan.vlc.util.ContextOption.CTX_ADD_TO_PLAYLIST
import org.videolan.vlc.util.ContextOption.CTX_APPEND
import org.videolan.vlc.util.ContextOption.CTX_DELETE
import org.videolan.vlc.util.ContextOption.CTX_DOWNLOAD_SUBTITLES
import org.videolan.vlc.util.ContextOption.CTX_FAV_ADD
import org.videolan.vlc.util.ContextOption.CTX_FAV_REMOVE
import org.videolan.vlc.util.ContextOption.CTX_GO_TO_ALBUM
import org.videolan.vlc.util.ContextOption.CTX_GO_TO_ARTIST
import org.videolan.vlc.util.ContextOption.CTX_GO_TO_FOLDER
import org.videolan.vlc.util.ContextOption.CTX_INFORMATION
import org.videolan.vlc.util.ContextOption.CTX_MARK_AS_PLAYED
import org.videolan.vlc.util.ContextOption.CTX_MARK_AS_UNPLAYED
import org.videolan.vlc.util.ContextOption.CTX_PLAY
import org.videolan.vlc.util.ContextOption.CTX_PLAY_ALL
import org.videolan.vlc.util.ContextOption.CTX_PLAY_AS_AUDIO
import org.videolan.vlc.util.ContextOption.CTX_PLAY_FROM_START
import org.videolan.vlc.util.ContextOption.CTX_PLAY_NEXT
import org.videolan.vlc.util.ContextOption.CTX_SET_RINGTONE
import org.videolan.vlc.util.ContextOption.CTX_SHARE
import org.videolan.vlc.util.ContextOption.Companion.createCtxTrackFlags
import org.videolan.vlc.util.ContextOption.Companion.createCtxVideoFlags
import org.videolan.vlc.util.generateResolutionClass
import org.videolan.vlc.util.isOTG
import org.videolan.vlc.util.isSD
import org.videolan.vlc.util.isSchemeSMB
import org.videolan.vlc.util.share
import org.videolan.vlc.util.showParentFolder
import org.videolan.vlc.viewmodels.DisplaySettingsViewModel
import java.io.File

class HomeFragment : BaseFragment(), Filterable, CtxActionReceiver, TabLayout.OnTabSelectedListener {

    override val hasTabs = true

    private val displaySettingsViewModel: DisplaySettingsViewModel by activityViewModels()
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
    private var currentSort = Medialibrary.SORT_ALPHA
    private var currentSortDesc = false
    private var onlyFavorites = false
    private var videoThumbPx = 480
    private var audioThumbPx = 320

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
        currentSort = prefs.getInt(KEY_HOME_SORT, Medialibrary.SORT_ALPHA)
        currentSortDesc = prefs.getBoolean(KEY_HOME_SORT_DESC, false)
        onlyFavorites = prefs.getBoolean(KEY_HOME_FAVS, false)

        recyclerView = view.findViewById(R.id.home_recycler)
        emptyView = view.findViewById(R.id.home_empty_view)

        val density = resources.displayMetrics.density
        swipeRefreshLayout.setProgressViewOffset(false, (-64 * density).toInt(), (48 * density).toInt())
        swipeRefreshLayout.setOnRefreshListener { loadMedia() }

        val initW = resources.displayMetrics.widthPixels
        val initialSpans = computeTotalSpans(initW)
        updateThumbWidths(initW, initialSpans)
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
                updateThumbWidths(newW, newSpans)
                if (gridLayoutManager.spanCount != newSpans) {
                    gridLayoutManager.spanCount = newSpans
                    v.post { recyclerView.requestLayout() }
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            displaySettingsViewModel.settingChangeFlow
                .flowWithLifecycle(viewLifecycleOwner.lifecycle, Lifecycle.State.STARTED)
                .collect {
                    if (isResumed && it.key != "init") {
                        onHomeDisplaySettingChanged(it.key, it.value)
                        displaySettingsViewModel.consume()
                    }
                }
        }
    }

    private fun computeTotalSpans(widthPx: Int): Int {
        val thumbW = resources.getDimensionPixelSize(R.dimen.grid_card_thumb_width).coerceAtLeast(1)
        val videoCols = (widthPx / thumbW).coerceIn(2, 3)
        return videoCols * 2
    }

    private fun updateThumbWidths(widthPx: Int, totalSpans: Int) {
        val videoCols = (totalSpans / 2).coerceAtLeast(2)
        videoThumbPx = (widthPx / videoCols).coerceAtLeast(480)
        audioThumbPx = (widthPx / totalSpans.coerceAtLeast(4)).coerceAtLeast(320)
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
        tabLayout?.removeOnTabSelectedListener(this)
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
                val settings = Settings.getInstance(requireContext())
                val sorts = arrayListOf(
                    Medialibrary.SORT_ALPHA,
                    Medialibrary.SORT_FILENAME,
                    Medialibrary.SORT_DURATION,
                    Medialibrary.SORT_RELEASEDATE,
                    Medialibrary.SORT_LASTMODIFICATIONDATE,
                    Medialibrary.SORT_FILESIZE,
                    Medialibrary.SORT_INSERTIONDATE
                )
                DisplaySettingsDialog.newInstance(
                    displayInCards = displayInCards,
                    onlyFavs = onlyFavorites,
                    sorts = sorts,
                    currentSort = currentSort,
                    currentSortDesc = currentSortDesc,
                    videoGroup = null,
                    defaultPlaybackActions = DefaultPlaybackActionMediaType.VIDEO.getDefaultPlaybackActions(settings),
                    defaultActionType = getString(DefaultPlaybackActionMediaType.VIDEO.title)
                ).show(requireActivity().supportFragmentManager, "DisplaySettingsDialog")
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun onHomeDisplaySettingChanged(key: String, value: Any) {
        val settings = Settings.getInstance(requireContext())
        when (key) {
            DISPLAY_IN_CARDS -> {
                displayInCards = value as Boolean
                settings.putSingle(KEY_HOME_CARDS, displayInCards)
                rebuildVisibleList()
            }
            ONLY_FAVS -> {
                onlyFavorites = value as Boolean
                settings.putSingle(KEY_HOME_FAVS, onlyFavorites)
                loadMedia()
            }
            CURRENT_SORT -> {
                @Suppress("UNCHECKED_CAST")
                val sort = value as Pair<Int, Boolean>
                currentSort = sort.first
                currentSortDesc = sort.second
                settings.putSingle(KEY_HOME_SORT, currentSort)
                settings.putSingle(KEY_HOME_SORT_DESC, currentSortDesc)
                loadMedia()
            }
            DEFAULT_ACTIONS -> {
                settings.putSingle(DefaultPlaybackActionMediaType.VIDEO.defaultActionKey, (value as DefaultPlaybackAction).name)
            }
        }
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

    private fun isActuallyAudio(media: MediaWrapper): Boolean {
        if (media.type == MediaWrapper.TYPE_AUDIO) return true
        val rawName = (media.fileName ?: media.uri?.lastPathSegment ?: media.title ?: "").lowercase()
        val ext = rawName.substringAfterLast('.', "")
        return ext in AUDIO_EXTENSIONS
    }

    private fun loadMedia() {
        viewLifecycleOwner.lifecycleScope.launch {
            val ml = Medialibrary.getInstance()
            val (videos, audios) = withContext(Dispatchers.IO) {
                if (ml.isInitiated) {
                    val rawV = ml.getVideos(currentSort, currentSortDesc, Settings.includeMissing, onlyFavorites).toList()
                    val rawA = ml.getAudio(currentSort, currentSortDesc, Settings.includeMissing, onlyFavorites).toList()
                    val misplacedAudios = rawV.filter { isActuallyAudio(it) }
                    val cleanVideos = rawV.filterNot { isActuallyAudio(it) }
                    val seenUris = rawA.mapTo(HashSet()) { it.uri.toString() }
                    val mergedAudios = ArrayList(rawA)
                    misplacedAudios.forEach { if (seenUris.add(it.uri.toString())) mergedAudios.add(it) }
                    cleanVideos to mergedAudios
                } else {
                    emptyList<MediaWrapper>() to emptyList<MediaWrapper>()
                }
            }
            allVideos = videos
            allAudios = audios
            rebuildVisibleList()
            swipeRefreshLayout.isRefreshing = false
            displaySettingsViewModel.lockSorts(false)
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
        val flags = if (isVideo) {
            createCtxVideoFlags().apply {
                add(if (media.isFavorite) CTX_FAV_REMOVE else CTX_FAV_ADD)
                add(if (media.seen > 0) CTX_MARK_AS_UNPLAYED else CTX_MARK_AS_PLAYED)
                if (media.time != 0L) add(CTX_PLAY_FROM_START)
                add(CTX_ADD_GROUP)
                if (media.uri.retrieveParent() != null) add(CTX_GO_TO_FOLDER)
            }
        } else {
            createCtxTrackFlags().apply {
                remove(CTX_GO_TO_ALBUM)
                remove(CTX_GO_TO_ARTIST)
                add(CTX_PLAY)
                add(if (media.isFavorite) CTX_FAV_REMOVE else CTX_FAV_ADD)
                if (media.uri.retrieveParent() == null) remove(CTX_GO_TO_FOLDER)
            }
        }
        showContext(requireActivity(), this, position, media, flags)
    }

    override fun onCtxAction(position: Int, option: ContextOption) {
        val media = adapter.getMediaAt(position) ?: return
        val act = activity ?: return
        when (option) {
            CTX_PLAY -> MediaUtils.openMedia(act, media)
            CTX_PLAY_FROM_START -> { media.addFlags(MediaWrapper.MEDIA_FROM_START); MediaUtils.openMedia(act, media) }
            CTX_PLAY_ALL -> {
                val list = if (adapter.isVideoAt(position)) allVideos else allAudios
                val idx = list.indexOfFirst { it.id == media.id }.coerceAtLeast(0)
                if (list.isNotEmpty()) MediaUtils.openList(act, list, idx)
            }
            CTX_PLAY_AS_AUDIO -> {
                media.addFlags(MediaWrapper.MEDIA_FORCE_AUDIO)
                MediaUtils.openMedia(act, media)
            }
            CTX_APPEND -> MediaUtils.appendMedia(act, media)
            CTX_PLAY_NEXT -> MediaUtils.insertNext(act, media.tracks)
            CTX_ADD_TO_PLAYLIST -> act.addToPlaylist(media.tracks, SavePlaylistDialog.KEY_NEW_TRACKS)
            CTX_DOWNLOAD_SUBTITLES -> MediaUtils.getSubs(act, media)
            CTX_SET_RINGTONE -> act.setRingtone(media)
            CTX_SHARE -> viewLifecycleOwner.lifecycleScope.launch { (act as AppCompatActivity).share(media) }
            CTX_ADD_SHORTCUT -> viewLifecycleOwner.lifecycleScope.launch { act.createShortcut(media) }
            CTX_ADD_GROUP -> act.addToGroup(listOf(media), true)
            CTX_GO_TO_FOLDER -> showParentFolder(media)
            CTX_MARK_AS_PLAYED -> viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                media.markAsPlayed()
                withContext(Dispatchers.Main) { loadMedia() }
            }
            CTX_MARK_AS_UNPLAYED -> viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                media.setPlayCount(0L)
                withContext(Dispatchers.Main) { loadMedia() }
            }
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

        fun isVideoAt(position: Int): Boolean = position in data.indices && data[position] is HomeEntry.VideoItem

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
                        loadImage(holder.thumb, media, imageWidth = videoThumbPx, card = true)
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
                        loadImage(holder.thumb, media, imageWidth = 320, card = true)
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
                        loadImage(holder.cover, media, imageWidth = audioThumbPx, card = true)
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
                        loadImage(holder.cover, media, imageWidth = 192, card = false)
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
        private const val KEY_HOME_SORT = "mlp_home_sort_mode_ml"
        private const val KEY_HOME_SORT_DESC = "mlp_home_sort_desc"
        private const val KEY_HOME_FAVS = "mlp_home_only_favs"
        private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "wma", "amr", "mid", "midi")
    }
}
