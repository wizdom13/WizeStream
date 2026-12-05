/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.app.Activity
import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.text.Spanned
import android.widget.TextView
import io.reactivex.rxjava3.android.plugins.RxAndroidPlugins
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.util.KEY_SEARCH_STRING
import org.schabi.newpipe.util.KEY_SERVICE_ID
import org.schabi.newpipe.util.text.LongPressClickableSpan
import org.schabi.newpipe.util.text.TextLinkifier

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DownloadedDescriptionLinksTest {
    @Test
    fun downloadedHashtagSearchesOriginalServiceAndLongPressCopiesIt() {
        val service = DownloadedDescriptionLinks.sourceService("https://soundcloud.com/artist/track", ServiceList.SoundCloud.serviceId)
        assertSame(ServiceList.SoundCloud, service)
        RxJavaPlugins.setComputationSchedulerHandler { Schedulers.trampoline() }
        RxAndroidPlugins.setMainThreadSchedulerHandler { Schedulers.trampoline() }
        val disposables = CompositeDisposable()
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val context = controller.get()
            val view = TextView(context)
            TextLinkifier.fromPlainText(view, "Listen #Jazz at 1:25", service, null, disposables, TextLinkifier.SET_LINK_MOVEMENT_METHOD)
            val text = view.text as Spanned
            val spans = text.getSpans(0, text.length, LongPressClickableSpan::class.java)
            val hashtag = spans.single()
            assertEquals("#Jazz", text.subSequence(text.getSpanStart(hashtag), text.getSpanEnd(hashtag)).toString())
            hashtag.onLongClick(view)
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            assertEquals("#Jazz", clipboard.primaryClip!!.getItemAt(0).text.toString())
            hashtag.onClick(view)
            val intent: Intent = shadowOf(context).nextStartedActivity
            assertEquals(ServiceList.SoundCloud.serviceId, intent.getIntExtra(KEY_SERVICE_ID, -1))
            assertEquals("#Jazz", intent.getStringExtra(KEY_SEARCH_STRING))
        } finally {
            disposables.dispose()
            controller.pause().stop().destroy()
            RxAndroidPlugins.reset()
            RxJavaPlugins.reset()
        }
    }

    @Test
    fun missingAndConflictingSourcesDoNotGuessAnotherService() {
        assertNull(DownloadedDescriptionLinks.sourceService(null, 0))
        assertNull(DownloadedDescriptionLinks.sourceService("https://soundcloud.com/artist/track", ServiceList.YouTube.serviceId))
        assertNull(DownloadedDescriptionLinks.sourceService("file:///audio.mp3", ServiceList.SoundCloud.serviceId))
    }
}
