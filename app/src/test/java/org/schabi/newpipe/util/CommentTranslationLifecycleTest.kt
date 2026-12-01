/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.app.Application
import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.reactivex.rxjava3.disposables.Disposable
import java.util.function.Supplier
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyString
import org.mockito.MockedStatic
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.framework
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.spy
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.CommentRepliesHeaderBinding
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.fragments.list.comments.CommentRepliesFragment
import org.schabi.newpipe.info_list.InfoItemBuilder
import org.schabi.newpipe.info_list.holder.CommentInfoItemHolder
import org.schabi.newpipe.util.CommentTranslationProvider.AvailabilityCallback
import org.schabi.newpipe.util.CommentTranslationProvider.Callback
import org.schabi.newpipe.util.image.ImageStrategy
import org.schabi.newpipe.util.image.PreferredImageQuality

/** Exercises the actual holder and replies-header owners without requiring an Android translator. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h800dp-port")
class CommentTranslationLifecycleTest {
    private lateinit var controller: ActivityController<AppCompatActivity>
    private lateinit var activity: AppCompatActivity
    private lateinit var parent: FrameLayout
    private lateinit var provider: MockedStatic<CommentTranslationProvider>
    private val availability = mutableListOf<Availability>()
    private val translations = mutableListOf<Translation>()
    private val imageQuality = ImageStrategy::class.java.getDeclaredField("preferredImageQuality").apply { isAccessible = true }
    private lateinit var previousImageQuality: PreferredImageQuality

    @Before
    fun setUp() {
        previousImageQuality = imageQuality.get(null) as PreferredImageQuality
        ImageStrategy.setPreferredImageQuality(PreferredImageQuality.NONE)
        controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        activity = controller.get().apply { setTheme(R.style.LightTheme) }
        controller.setup().visible()
        parent = FrameLayout(activity)
        activity.setContentView(parent)
        provider = mockStatic(CommentTranslationProvider::class.java)
        provider.`when`<Boolean> { CommentTranslationProvider.isAvailableOnPlatform() }.thenReturn(true)
        provider.`when`<Disposable> {
            CommentTranslationProvider.requestAvailability(any(Context::class.java), anyString(), any(AvailabilityCallback::class.java))
        }.thenAnswer { invocation ->
            Availability(invocation.getArgument(2)).also(availability::add).request
        }
        provider.`when`<Disposable> {
            CommentTranslationProvider.requestTranslation(any(Context::class.java), anyString(), any(Callback::class.java))
        }.thenAnswer { invocation ->
            Translation(invocation.getArgument(2)).also(translations::add).request
        }
    }

    @After
    fun tearDown() {
        try {
            controller.pause().stop().destroy()
        } finally {
            provider.close()
            availability.forEach { it.request.dispose() }
            translations.forEach { it.request.dispose() }
            ImageStrategy.setPreferredImageQuality(previousImageQuality)
            framework().clearInlineMocks()
        }
    }

    @Test
    fun holderRebindingAndRecyclingCancelTheirOwnRequestsAndIgnoreOldCallbacks() {
        val holder = CommentInfoItemHolder(InfoItemBuilder(activity), parent)
        val button = holder.itemView.findViewById<Button>(R.id.translate_button)
        holder.updateFromItem(comment("First"), null)
        assertTrue("Prefetched holders must wait for attachment before starting work", availability.isEmpty())
        parent.addView(holder.itemView)
        val old = availability.single()

        holder.updateFromItem(comment("Second"), null)
        val current = availability.last()
        assertTrue(old.request.isDisposed)
        assertFalse(current.request.isDisposed)
        old.callback.onResult(true)
        assertEquals(View.GONE, button.visibility)

        current.callback.onResult(true)
        assertEquals(View.VISIBLE, button.visibility)
        assertTrue(button.performClick())
        val translating = translations.single()
        assertTrue(current.request.isDisposed)
        assertFalse(translating.request.isDisposed)

        holder.recycle()
        assertTrue(translating.request.isDisposed)
        translating.callback.onSuccess("Retired translation")
        assertEquals(View.GONE, button.visibility)
        assertNull(field(holder, "boundComment"))
        assertNull(field(holder, "originalCommentText"))
        assertNull(field(holder, "translatedCommentText"))
    }

    @Test
    fun detachedUnrecycledHolderCancelsAndReattachesWithoutLosingACompletedTranslation() {
        val holder = CommentInfoItemHolder(InfoItemBuilder(activity), parent)
        parent.addView(holder.itemView)
        assertTrue(holder.itemView.isAttachedToWindow)
        holder.updateFromItem(comment("Original"), null)
        val button = holder.itemView.findViewById<Button>(R.id.translate_button)
        availability.single().callback.onResult(true)
        button.performClick()
        val retired = translations.single()

        parent.removeView(holder.itemView)
        assertFalse(holder.itemView.isAttachedToWindow)
        assertTrue(retired.request.isDisposed)
        retired.callback.onSuccess("Too late")
        assertNull(field(holder, "translatedCommentText"))
        assertEquals(View.GONE, button.visibility)

        parent.addView(holder.itemView)
        assertEquals(2, availability.size)
        availability.last().callback.onResult(true)
        button.performClick()
        translations.last().callback.onSuccess("Current translation")
        assertEquals("Current translation", field(holder, "translatedCommentText"))

        parent.removeView(holder.itemView)
        parent.addView(holder.itemView)
        assertEquals("Completed translations do not start another availability check", 2, availability.size)
        assertEquals(activity.getString(R.string.comment_show_original), button.text.toString())
        assertTrue(button.performClick())
        assertEquals(activity.getString(R.string.comment_show_translation), button.text.toString())
        holder.recycle()
    }

    @Test
    fun repliesHeaderReplacementAndViewDestructionCancelSeparateTranslationRequests() {
        val fragment = replies()
        val first = header(fragment)
        val old = availability.single()
        val second = header(fragment)
        val current = availability.last()
        assertTrue(old.request.isDisposed)
        old.callback.onResult(true)
        assertEquals(View.GONE, first.translateButton.visibility)
        assertFalse(current.request.isDisposed)

        current.callback.onResult(true)
        second.translateButton.performClick()
        val translating = translations.single()
        assertTrue(current.request.isDisposed)
        translating.callback.onSuccess("Translated header")
        assertFalse("Rendering text must not cancel the translation through linkification disposables", translating.request.isDisposed)
        assertEquals("Translated header", field(fragment, "translatedHeaderComment"))

        fragment.onDestroyView()
        assertTrue(translating.request.isDisposed)
        assertNull(field(fragment, "headerBinding"))
        assertNull(field(fragment, "translatedHeaderComment"))
        translating.callback.onSuccess("After destruction")
        assertNull(field(fragment, "translatedHeaderComment"))
    }

    @Test
    fun repliesViewDestructionAlsoCancelsAnAvailabilityCheckBeforeItCompletes() {
        val fragment = replies()
        val binding = header(fragment)
        val pending = availability.single()

        fragment.onDestroyView()

        assertTrue(pending.request.isDisposed)
        pending.callback.onResult(true)
        assertEquals(View.GONE, binding.translateButton.visibility)
        assertFalse(binding.translateButton.hasOnClickListeners())
    }

    private fun replies(): CommentRepliesFragment = spy(CommentRepliesFragment(comment("Header"))).also {
        doReturn(activity).`when`(it).requireContext()
        doReturn(activity).`when`(it).requireActivity()
        doReturn(activity).`when`(it).context
        setField(it, "activity", activity)
        setField(
            it,
            "itemsList",
            RecyclerView(activity).apply {
                // The real header supplier asks its RecyclerView parent for layout parameters.
                layoutManager = LinearLayoutManager(activity)
            }
        )
    }

    private fun header(fragment: CommentRepliesFragment): CommentRepliesHeaderBinding {
        @Suppress("UNCHECKED_CAST")
        val supplier = CommentRepliesFragment::class.java.getDeclaredMethod("getListHeaderSupplier").apply { isAccessible = true }
            .invoke(fragment) as Supplier<View>
        return CommentRepliesHeaderBinding.bind(supplier.get())
    }

    private fun comment(text: String) = CommentsInfoItem(0, "https://example.invalid/watch", text).apply {
        setCommentText(text)
        uploaderName = "Author"
        uploaderAvatarUrl = ""
        textualUploadDate = "Today"
    }

    private fun field(target: Any, name: String): Any? = declaredField(target, name).get(target)

    private fun setField(target: Any, name: String, value: Any?) = declaredField(target, name).set(target, value)

    private fun declaredField(target: Any, name: String): java.lang.reflect.Field {
        var type: Class<*>? = target.javaClass
        while (type != null) {
            try {
                return type.getDeclaredField(name).apply { isAccessible = true }
            } catch (_: NoSuchFieldException) {
                type = type.superclass
            }
        }
        error("Missing field: $name")
    }

    private data class Availability(val callback: AvailabilityCallback, val request: Disposable = Disposable.empty())
    private data class Translation(val callback: Callback, val request: Disposable = Disposable.empty())
}
