/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util.text

import android.app.Application
import android.content.ContextWrapper
import android.content.Intent
import android.text.Spannable
import android.text.style.URLSpan
import android.widget.TextView
import androidx.core.text.HtmlCompat
import io.reactivex.rxjava3.android.plugins.RxAndroidPlugins
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.util.KEY_URL

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DescriptionWebLinksTest {
    @Test
    fun descriptionOpensYoutubeVideoDetailsAndLeavesUnrelatedWebLinksExternal() {
        val intents = mutableListOf<Intent>()
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun startActivity(intent: Intent) {
                intents.add(intent)
            }
        }
        val view = TextView(context).apply { id = R.id.detail_description_view }
        val id = "abcdefghijk"
        for (link in listOf("https://youtube.com/live/$id", "https://www.youtube.com/live/$id?si=abc", "https://youtu.be/$id")) {
            UrlLongPressClickableSpan(context, link).onClick(view)
            val intent = intents.removeAt(0)
            assertEquals(MainActivity::class.java.name, intent.component?.className)
            assertEquals("https://www.youtube.com/watch?v=$id", intent.getStringExtra(KEY_URL))
        }
        for (link in listOf("https://youtube.com.example.org/live/$id", "https://youtube.com/live/bad", "https://youtube.com/@owner")) {
            UrlLongPressClickableSpan(context, link).onClick(view)
            assertEquals(link, intents.removeAt(0).dataString)
        }
    }

    @Test
    fun htmlKeepsExplicitAnchorAndMakesBareUrlClickable() {
        val linked = HtmlWebLinks.addMissingWebLinks(
            HtmlCompat.fromHtml(
                """<a href="https://example.org/actual">https://example.org/label</a> and https://example.net/path""",
                HtmlCompat.FROM_HTML_MODE_LEGACY
            )
        )
        val links = linked.getSpans(0, linked.length, URLSpan::class.java)
        assertEquals(setOf("https://example.org/actual", "https://example.net/path"), links.map { it.url }.toSet())
        assertEquals(2, links.size)
    }

    @Test
    fun descriptionWebLinkDispatchesToBrowserAndIsNotAutoLinkedAgain() {
        val intents = mutableListOf<Intent>()
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun startActivity(intent: Intent) {
                intents.add(Intent(intent))
            }
        }
        val disposables = CompositeDisposable()
        RxJavaPlugins.setComputationSchedulerHandler { Schedulers.trampoline() }
        RxAndroidPlugins.setMainThreadSchedulerHandler { Schedulers.trampoline() }
        try {
            val view = TextView(context).apply { id = R.id.detail_description_view }
            for (type in listOf(Description.HTML, Description.PLAIN_TEXT)) {
                TextLinkifier.fromDescription(
                    view,
                    Description("https://example.net/path", type),
                    HtmlCompat.FROM_HTML_MODE_LEGACY,
                    null,
                    null,
                    disposables,
                    TextLinkifier.SET_LINK_MOVEMENT_METHOD
                )
                val text = view.text as Spannable
                val link = text.getSpans(0, text.length, LongPressClickableSpan::class.java).single()
                assertEquals(0, text.getSpans(0, text.length, URLSpan::class.java).size)
                assertSame(LongPressLinkMovementMethod.getInstance(), view.movementMethod)
                link.onClick(view)
                val intent = intents.single()
                assertEquals(Intent.ACTION_VIEW, intent.action)
                assertEquals("https://example.net/path", intent.dataString)
                assertEquals("http://", checkNotNull(intent.selector).dataString)
                intents.clear()
            }
        } finally {
            disposables.dispose()
            RxJavaPlugins.reset()
            RxAndroidPlugins.reset()
        }
    }
}
