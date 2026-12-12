package com.lagradost.cloudstream3.ui.download

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.format.Formatter
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.RecyclerView
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.ui.download.queue.DownloadAdapterQueue
import com.lagradost.cloudstream3.utils.AppContextUtils.getNameFull
import com.lagradost.cloudstream3.utils.downloader.DownloadObjects.DownloadQueueWrapper
import com.lagradost.cloudstream3.utils.downloader.VideoDownloadManager

/** Live queue rows displayed before the saved downloads on the same screen. */
class ActiveDownloadsAdapter : RecyclerView.Adapter<ActiveDownloadsAdapter.Holder>() {
    private data class Progress(val bytes: Long, val total: Long, val time: Long, val speed: Long)
    private val progress = mutableMapOf<Int, Progress>()
    private var items: List<DownloadQueueWrapper> = emptyList()
    private val main = Handler(Looper.getMainLooper())
    private var attached = false
    private val onProgress: (Triple<Int, Long, Long>) -> Unit = { (id, bytes, total) ->
        main.post {
            if (attached) {
                val now = SystemClock.elapsedRealtime()
                val old = progress[id]
                val elapsed = if (old == null) 0 else now - old.time
                val speed = if (old != null && elapsed > 0 && bytes >= old.bytes)
                    (bytes - old.bytes) * 1000 / elapsed else 0
                progress[id] = Progress(bytes, total, now, speed)
                val index = items.indexOfFirst { it.id == id }
                if (index >= 0) notifyItemChanged(index)
            }
        }
    }
    private val onStatus: (Pair<Int, VideoDownloadManager.DownloadType>) -> Unit = { (id, _) ->
        main.post {
            if (attached) {
                val index = items.indexOfFirst { it.id == id }
                if (index >= 0) notifyItemChanged(index)
            }
        }
    }

    fun submitQueue(queue: DownloadAdapterQueue) {
        items = (queue.currentDownloads + queue.queue).distinctBy { it.id }
        progress.keys.retainAll(items.map { it.id }.toSet())
        notifyDataSetChanged()
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        attached = true
        VideoDownloadManager.downloadProgressEvent += onProgress
        VideoDownloadManager.downloadStatusEvent += onStatus
    }
    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        attached = false
        VideoDownloadManager.downloadProgressEvent -= onProgress
        VideoDownloadManager.downloadStatusEvent -= onStatus
        super.onDetachedFromRecyclerView(recyclerView)
    }

    class Holder(val row: LinearLayout, val title: TextView, val detail: TextView,
                 val bar: ProgressBar, val toggle: ImageButton, val cancel: ImageButton) : RecyclerView.ViewHolder(row)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val context = parent.context
        val dp = context.resources.displayMetrics.density
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt())
            isFocusable = true
        }
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        row.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val title = TextView(context).apply { textSize = 16f; setTextColor(context.obtainStyledAttributes(intArrayOf(R.attr.textColor)).let { a -> try { a.getColor(0, -1) } finally { a.recycle() } }) }
        val detail = TextView(context).apply { textSize = 12f; setTextColor(title.currentTextColor) }
        val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        column.addView(title); column.addView(detail); column.addView(bar, LinearLayout.LayoutParams(-1, (5 * dp).toInt()))
        fun button(): ImageButton = ImageButton(context).apply {
            setBackgroundResource(android.R.color.transparent)
            setColorFilter(title.currentTextColor)
            layoutParams = LinearLayout.LayoutParams((48 * dp).toInt(), (48 * dp).toInt())
            isFocusable = true
        }
        val toggle = button(); val cancel = button()
        row.addView(toggle); row.addView(cancel)
        return Holder(row, title, detail, bar, toggle, cancel)
    }

    override fun getItemCount() = items.size
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        val context = holder.row.context
        val ep = item.downloadItem?.episode
        val saved = item.resumePackage?.item?.ep
        val showName = item.downloadItem?.resultName ?: saved?.mainName.orEmpty()
        val episodeName = ep?.name ?: saved?.name
        val episode = ep?.episode ?: saved?.episode
        val season = ep?.season ?: saved?.season
        val episodeText = context.getNameFull(episodeName, episode, season)
        holder.title.text = if (item.id == item.parentId || episodeText.isBlank()) showName else "$showName · $episodeText"
        val status = VideoDownloadManager.downloadStatus[item.id]
        val isActive = item.isCurrentlyDownloading()
        val isPaused = status == VideoDownloadManager.DownloadType.IsPaused
        val p = progress[item.id]
        val pct = if (p != null && p.total > 0) (p.bytes.toDouble() * 100 / p.total).toInt().coerceIn(0, 100) else 0
        holder.bar.isIndeterminate = p == null || p.total <= 0
        if (!holder.bar.isIndeterminate) holder.bar.progress = pct
        val state = when { !isActive -> context.getString(R.string.download_waiting); isPaused -> context.getString(R.string.download_paused); else -> context.getString(R.string.download_in_progress) }
        val speed = if (p != null && !isPaused && isActive) " · ${Formatter.formatShortFileSize(context, p.speed)}/s" else ""
        holder.detail.text = if (p != null && p.total > 0) "$state · $pct%$speed" else state
        holder.toggle.isEnabled = isActive
        holder.toggle.setImageResource(if (isPaused) R.drawable.ic_baseline_play_arrow_24 else android.R.drawable.ic_media_pause)
        holder.toggle.contentDescription = context.getString(if (isPaused) R.string.popup_resume_download else R.string.popup_pause_download)
        holder.toggle.setOnClickListener {
            val action = if (isPaused) VideoDownloadManager.DownloadActionType.Resume else VideoDownloadManager.DownloadActionType.Pause
            VideoDownloadManager.downloadEvent.invoke(item.id to action)
        }
        holder.cancel.setImageResource(R.drawable.ic_baseline_close_24)
        holder.cancel.contentDescription = context.getString(R.string.cancel)
        holder.cancel.setOnClickListener {
            AlertDialog.Builder(context).setMessage(R.string.cancel_download_keep_file)
                .setPositiveButton(R.string.yes) { _, _ -> VideoDownloadManager.cancelKeepingPartial(context, item.id) }
                .setNegativeButton(R.string.no, null).show()
        }
    }
}
