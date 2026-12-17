/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util.text

import android.content.ContextWrapper
import android.content.Intent
import android.os.SystemClock
import android.text.Spannable
import android.text.style.URLSpan
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.text.HtmlCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.reactivex.rxjava3.disposables.CompositeDisposable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.Description

@RunWith(AndroidJUnit4::class)
class DescriptionWebLinkTouchTest {
    @Test(timeout = 20_000)
    fun tapsOnHtmlAndPlainTextLinksDispatchOnlyOneBrowserIntent() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intents = mutableListOf<Intent>()
        val context = object : ContextWrapper(instrumentation.targetContext) {
            override fun startActivity(intent: Intent) {
                intents.add(Intent(intent))
            }
        }
        val disposables = CompositeDisposable()
        val views = mutableListOf<TextView>()
        val completed = CountDownLatch(2)
        try {
            instrumentation.runOnMainSync {
                for (type in listOf(Description.HTML, Description.PLAIN_TEXT)) {
                    val view = TextView(context).apply {
                        id = R.id.detail_description_view
                        // Selection changes make TextView inspect the layout parameters normally supplied by its parent.
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    }
                    views.add(view)
                    TextLinkifier.fromDescription(
                        view,
                        Description("https://example.net/path", type),
                        HtmlCompat.FROM_HTML_MODE_LEGACY,
                        null,
                        null,
                        disposables
                    ) {
                        TextLinkifier.SET_LINK_MOVEMENT_METHOD.accept(it)
                        completed.countDown()
                    }
                }
            }
            assertTrue("Description linkification did not complete", completed.await(10, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                for (view in views) {
                    val text = view.text as Spannable
                    assertEquals(1, text.getSpans(0, text.length, LongPressClickableSpan::class.java).size)
                    assertEquals(0, text.getSpans(0, text.length, URLSpan::class.java).size)
                    val movement = checkNotNull(view.movementMethod)
                    assertSame(LongPressLinkMovementMethod.getInstance(), movement)
                    view.measure(
                        View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                    )
                    view.layout(0, 0, view.measuredWidth, view.measuredHeight)
                    val layout = checkNotNull(view.layout)
                    val x = view.totalPaddingLeft + layout.getPrimaryHorizontal(2)
                    val y = view.totalPaddingTop + (layout.getLineTop(0) + layout.getLineBottom(0)) / 2f
                    val downTime = SystemClock.uptimeMillis()
                    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        val event = MotionEvent.obtain(downTime, downTime, action, x, y, 0)
                        try {
                            assertTrue(movement.onTouchEvent(view, text, event))
                        } finally {
                            event.recycle()
                        }
                    }
                    val intent = intents.single()
                    assertEquals(Intent.ACTION_VIEW, intent.action)
                    assertEquals("https://example.net/path", intent.dataString)
                    assertEquals("http://", checkNotNull(intent.selector).dataString)
                    intents.clear()
                }
            }
        } finally {
            instrumentation.runOnMainSync { disposables.dispose() }
        }
    }
}
