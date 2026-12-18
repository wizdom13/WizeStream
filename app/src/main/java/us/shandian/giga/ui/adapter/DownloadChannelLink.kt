package us.shandian.giga.ui.adapter

import android.content.Context
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.util.ExtractorHelper
import org.schabi.newpipe.util.NavigationHelper
import us.shandian.giga.get.DownloadMission
import us.shandian.giga.get.FinishedMission
import us.shandian.giga.get.Mission

/** The uploader has its own touch target. Binding never loads network metadata. */
internal class DownloadChannelLink(private val label: TextView) {
    private var cancel: (() -> Unit)? = null

    fun clear() {
        cancel?.invoke()
        cancel = null
        label.setOnClickListener(null)
        label.isClickable = false
        label.isFocusable = false
        label.isEnabled = true
        label.contentDescription = null
        label.text = null
        label.isVisible = false
    }

    fun bind(mission: Mission, owner: CompositeDisposable) {
        clear()
        val name = when (mission) {
            is DownloadMission -> mission.uploader
            is FinishedMission -> mission.uploader
            else -> null
        }.orEmpty().trim()
        val source = mission.source.orEmpty().trim()
        val canResolve = source.startsWith("https://", true) || source.startsWith("http://", true) ||
            !mission.channelUrl.isNullOrBlank()
        if (!canResolve && name.isEmpty()) return
        val context = label.context
        label.text = name.ifEmpty { context.getString(R.string.player_open_channel) }
        label.isVisible = true
        if (!canResolve) return
        label.isFocusable = true
        label.contentDescription = if (name.isEmpty()) {
            context.getString(R.string.player_open_channel)
        } else {
            context.getString(R.string.download_open_uploader, name)
        }
        label.setOnClickListener {
            if (owner.isDisposed || !label.isEnabled) return@setOnClickListener
            cancel?.invoke()
            label.isEnabled = false
            val task = resolve(context.applicationContext, mission, source, name)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ target ->
                    label.isEnabled = true
                    if (label.isShown) {
                        NavigationHelper.openChannelFragmentUsingIntent(context, target.service, target.url, target.name)
                    }
                }, {
                    label.isEnabled = true
                    if (label.isShown) Toast.makeText(context, R.string.download_channel_unavailable, Toast.LENGTH_SHORT).show()
                })
            owner.add(task)
            cancel = { owner.remove(task) }
        }
    }

    private data class Target(val service: Int, val url: String, val name: String)

    private fun resolve(context: Context, mission: Mission, source: String, name: String): Single<Target> = Single.defer {
        val service = mission.channelServiceId?.takeIf { it >= 0 }?.let { NewPipe.getService(it) }
            ?: NewPipe.getServiceByUrl(source)
        val id = service.serviceId
        fun channel(url: String?): String? = url?.trim()?.takeIf {
            it.isNotBlank() && runCatching { service.getLinkTypeByUrl(it) == StreamingService.LinkType.CHANNEL }.getOrDefault(false)
        }
        val saved = channel(mission.channelUrl)
        if (saved != null) return@defer Single.just(Target(id, saved, name))
        require(service.getLinkTypeByUrl(source) == StreamingService.LinkType.STREAM)
        val cached = NewPipeDatabase.getInstance(context).streamDAO().getStreamDirect(id, source)
        val local = channel(cached?.uploaderUrl)
        if (local != null) return@defer Single.just(Target(id, local, name.ifEmpty { cached?.uploader.orEmpty() }))
        ExtractorHelper.getStreamInfo(id, source, false).map { info ->
            Target(id, requireNotNull(channel(info.uploaderUrl)), info.uploaderName.orEmpty().ifBlank { name })
        }
    }
}
