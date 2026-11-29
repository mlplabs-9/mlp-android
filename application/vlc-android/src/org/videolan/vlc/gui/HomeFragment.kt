package org.videolan.vlc.gui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.floatingactionbutton.FloatingActionButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.videolan.medialibrary.interfaces.Medialibrary
import org.videolan.medialibrary.interfaces.media.MediaWrapper
import org.videolan.tools.Settings
import org.videolan.vlc.R
import org.videolan.vlc.gui.helpers.loadImage
import org.videolan.vlc.media.MediaUtils
import org.videolan.vlc.util.generateResolutionClass

class HomeFragment : Fragment() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var emptyView: View
    private val adapter = HomeAdapter()
    private var firstPlayable: MediaWrapper? = null

    sealed class HomeEntry {
        data class Header(val title: String) : HomeEntry()
        data class VideoItem(val media: MediaWrapper) : HomeEntry()
        data class AudioItem(val media: MediaWrapper) : HomeEntry()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_home, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        recyclerView = view.findViewById(R.id.home_recycler)
        swipeRefresh = view.findViewById(R.id.home_swipe_refresh)
        emptyView = view.findViewById(R.id.home_empty_view)

        val widthDp = resources.configuration.screenWidthDp
        val spanCount = when {
            widthDp >= 900 -> 3
            widthDp >= 520 -> 2
            else -> 2
        }
        val layoutManager = GridLayoutManager(requireContext(), spanCount)
        layoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                return when (adapter.getItemViewType(position)) {
                    TYPE_VIDEO -> 1
                    else -> spanCount
                }
            }
        }
        recyclerView.layoutManager = layoutManager
        recyclerView.adapter = adapter

        swipeRefresh.setOnRefreshListener { loadMedia() }
    }

    override fun onStart() {
        super.onStart()
        (activity as? ContentActivity)?.setTabLayoutVisibility(false)
        val fab = requireActivity().findViewById<FloatingActionButton?>(R.id.fab)
        fab?.let {
            it.setImageResource(R.drawable.ic_fab_play)
            it.visibility = View.VISIBLE
            it.show()
            it.setOnClickListener {
                firstPlayable?.let { media -> MediaUtils.openMedia(requireContext(), media) }
            }
        }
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

    private fun loadMedia() {
        viewLifecycleOwner.lifecycleScope.launch {
            val ml = Medialibrary.getInstance()
            val (videos, audios) = withContext(Dispatchers.IO) {
                if (ml.isInitiated) {
                    val v = ml.getVideos(Medialibrary.SORT_DEFAULT, false, Settings.includeMissing, false).toList()
                    val a = ml.getAudio(Medialibrary.SORT_DEFAULT, false, Settings.includeMissing, false).toList()
                    v to a
                } else {
                    emptyList<MediaWrapper>() to emptyList<MediaWrapper>()
                }
            }
            val items = ArrayList<HomeEntry>()
            if (videos.isNotEmpty()) {
                items.add(HomeEntry.Header("${getString(R.string.video)} (${videos.size})"))
                videos.forEach { items.add(HomeEntry.VideoItem(it)) }
            }
            if (audios.isNotEmpty()) {
                items.add(HomeEntry.Header("${getString(R.string.audio)} (${audios.size})"))
                audios.forEach { items.add(HomeEntry.AudioItem(it)) }
            }
            firstPlayable = videos.firstOrNull() ?: audios.firstOrNull()
            adapter.submit(items)
            emptyView.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            swipeRefresh.isRefreshing = false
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

    private inner class HomeAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private val data = ArrayList<HomeEntry>()

        fun submit(newItems: List<HomeEntry>) {
            data.clear()
            data.addAll(newItems)
            notifyDataSetChanged()
        }

        override fun getItemCount() = data.size

        override fun getItemViewType(position: Int) = when (data[position]) {
            is HomeEntry.Header -> TYPE_HEADER
            is HomeEntry.VideoItem -> TYPE_VIDEO
            is HomeEntry.AudioItem -> TYPE_AUDIO
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inf = LayoutInflater.from(parent.context)
            return when (viewType) {
                TYPE_HEADER -> HeaderVH(inf.inflate(R.layout.home_section_header, parent, false))
                TYPE_VIDEO -> VideoVH(inf.inflate(R.layout.home_video_item, parent, false))
                else -> AudioVH(inf.inflate(R.layout.home_audio_item, parent, false))
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val entry = data[position]) {
                is HomeEntry.Header -> (holder as HeaderVH).title.text = entry.title
                is HomeEntry.VideoItem -> {
                    val vh = holder as VideoVH
                    val media = entry.media
                    vh.title.text = media.title
                    val resClass = generateResolutionClass(media.width, media.height)
                    val resText = when {
                        media.width > 0 && media.height > 0 && resClass != null -> "${media.width}×${media.height} · $resClass"
                        media.width > 0 && media.height > 0 -> "${media.width}×${media.height}"
                        else -> resClass ?: ""
                    }
                    vh.resolution.text = resText
                    vh.resolution.visibility = if (resText.isEmpty()) View.GONE else View.VISIBLE
                    val dur = formatDuration(media.length)
                    vh.duration.text = dur
                    vh.duration.visibility = if (dur.isEmpty()) View.GONE else View.VISIBLE
                    vh.thumb.setImageDrawable(null)
                    loadImage(vh.thumb, media)
                    vh.itemView.setOnClickListener { MediaUtils.openMedia(requireContext(), media) }
                }
                is HomeEntry.AudioItem -> {
                    val vh = holder as AudioVH
                    val media = entry.media
                    vh.title.text = media.title
                    val sub = media.description?.takeIf { it.isNotBlank() } ?: ""
                    vh.subtitle.text = sub
                    vh.subtitle.visibility = if (sub.isEmpty()) View.GONE else View.VISIBLE
                    vh.duration.text = formatDuration(media.length)
                    vh.cover.setImageDrawable(null)
                    loadImage(vh.cover, media)
                    vh.itemView.setOnClickListener { MediaUtils.openMedia(requireContext(), media) }
                }
            }
        }
    }

    private class HeaderVH(v: View) : RecyclerView.ViewHolder(v) {
        val title: TextView = v.findViewById(R.id.home_header_title)
    }

    private class VideoVH(v: View) : RecyclerView.ViewHolder(v) {
        val thumb: ImageView = v.findViewById(R.id.home_video_thumb)
        val resolution: TextView = v.findViewById(R.id.home_video_resolution)
        val duration: TextView = v.findViewById(R.id.home_video_duration)
        val title: TextView = v.findViewById(R.id.home_video_title)
    }

    private class AudioVH(v: View) : RecyclerView.ViewHolder(v) {
        val cover: ImageView = v.findViewById(R.id.home_audio_cover)
        val title: TextView = v.findViewById(R.id.home_audio_title)
        val subtitle: TextView = v.findViewById(R.id.home_audio_subtitle)
        val duration: TextView = v.findViewById(R.id.home_audio_duration)
    }

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_VIDEO = 1
        private const val TYPE_AUDIO = 2
    }
}
