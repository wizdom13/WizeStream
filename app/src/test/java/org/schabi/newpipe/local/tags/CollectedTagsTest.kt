/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.app.Application
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.core.view.descendants
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.room.Room
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.info_list.InfoListAdapter
import org.schabi.newpipe.info_list.holder.StreamCardInfoItemHolder
import org.schabi.newpipe.info_list.holder.StreamGridInfoItemHolder
import org.schabi.newpipe.info_list.holder.StreamInfoItemHolder
import org.schabi.newpipe.util.ServiceHelper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CollectedTagsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(app, TagIndexDatabase::class.java).allowMainThreadQueries().build()
    private val dao = db.observations()
    private val scope = TagScope("profile", 1, "soundcloud", "main")

    @After fun close() = db.close()

    private fun row(key: String, id: String, time: Long = 0L) = TagObservation(
        scope.profileId, scope.serviceKey, scope.instanceKey, key, id, key, "Title", "https://example.org/$id",
        null, null, null, null, null, null, time, time
    )

    @Test
    fun pinsAndPaginatesAcrossHundredTagBoundariesInEveryOrder() {
        val keys = (0..211).map { "topic$it" }
        dao.insert(keys.mapIndexed { i, key -> row(key, "item", i.toLong()) } + row("topic5", "other"))
        val saved = (keys.takeLast(109) + "missing").associateWith { it }
        for (sort in TagSort.entries) {
            val spec = TagBrowseSpec(sort = sort)
            val window = TagPageWindow(sort, 100, saved.keys)
            val loaded = mutableListOf<String>()
            while (!window.exhausted) {
                val index = window.nextPage
                val page = dao.filteredPage(TagQueries.page(scope, spec, window.after(index), 100, saved))
                assertTrue(window.accept(index, page))
                loaded.addAll(page.map { it.tagKey })
                if (!window.exhausted) assertEquals(index + 1, window.pageToLoad(loaded.size - 10, loaded.lastIndex))
            }
            assertEquals(213, loaded.size)
            assertEquals(saved.keys, loaded.take(saved.size).toSet())
            assertEquals(keys.toSet() + "missing", loaded.toSet())
        }
        val filtered = dao.filteredPage(TagQueries.page(scope, TagBrowseSpec(query = "TOPIC2"), null, 100, saved, true))
        assertEquals(saved.keys.filter { it.startsWith("topic2") }.sorted(), filtered.map { it.tagKey })
    }

    @Test
    fun favoritesSurviveReopeningWithoutLeakingToAnotherService() {
        val cloud = requireNotNull(TagScope.capture(app, ServiceList.SoundCloud.serviceId))
        val nico = requireNotNull(TagScope.capture(app, ServiceList.NicoNico.serviceId))
        assertTrue(TagSavedStore.toggle(app, cloud, "Music", true))
        val reopened = requireNotNull(TagScope.capture(app, ServiceList.SoundCloud.serviceId))
        assertEquals(listOf("music"), TagSavedStore.read(app, reopened).filter { it.favorite }.map { it.key })
        assertTrue(TagSavedStore.read(app, nico).isEmpty())
        assertTrue(TagSavedStore.toggle(app, reopened, "Music", true))
        assertTrue(TagSavedStore.read(app, cloud).isEmpty())
    }

    @Test
    fun matchesContinueAfterOneHundredAndCarryUncachedAudioMetadata() {
        dao.insert((0..100).map { row("jazz", it.toString()).copy(contentType = "AUDIO", durationSeconds = 42) })
        fun load(after: String?) = dao.contentPage(TagContentQueries.content(scope, TagBrowseSpec(), LocalTagSelection(setOf("jazz")), after))
        val page = load(null)
        assertEquals(100, page.size)
        val last = load(page.last().contentKey).single()
        assertTrue(page.none { it.contentKey == last.contentKey })
        assertEquals("AUDIO", last.contentType)
        assertEquals(42L, last.durationSeconds)
    }

    @Test
    fun relatedTagsMatchesAndRemovalRespectScope() {
        dao.insert(listOf(row("a", "1"), row("b", "1"), row("a", "2"), row("c", "2"), row("a", "1").copy(instanceKey = "other")))
        val related = TagQueries.page(scope, TagBrowseSpec(), null, relatedTrail = listOf("a"))
        assertEquals(listOf("b", "c"), dao.filteredPage(related).map { it.tagKey })
        val query = TagContentQueries.content(scope, TagBrowseSpec(), LocalTagSelection(setOf("a", "b")), null)
        assertEquals(listOf("1"), dao.contentPage(query).map { it.contentKey })
        dao.removeTag(scope.profileId, scope.serviceKey, scope.instanceKey, "a")
        assertTrue(dao.contentPage(query).isEmpty())
        assertEquals(3L, dao.observationCount(scope.profileId))
    }

    @Test
    fun matchingButtonBackNavigationAndScrollPagingWorkTogether() {
        val context = ContextThemeWrapper(app, R.style.DarkTheme)
        val scope = requireNotNull(TagScope.capture(context, ServiceHelper.getSelectedServiceId(context)))
        assertTrue(TagSavedStore.toggle(context, scope, "Jazz", true))
        runBlocking(Dispatchers.IO) {
            TagIndexDatabase.get(app).observations().insert(
                (1..204).map {
                    row("topic$it", "item").copy(profileId = scope.profileId, serviceKey = scope.serviceKey, instanceKey = scope.instanceKey)
                }
            )
        }
        val lifecycle = MainScope()
        val panel = CollectedTagsPanel(context, lifecycle, {}, { _, _ -> }, {})
        try {
            panel.start(scope)
            val view = panel.view
            fun layout() {
                view.measure(View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY))
                view.layout(0, 0, 480, 900)
            }
            fun chip() = view.descendants.filterIsInstance<Chip>().firstOrNull { it.text.toString() == "Jazz" }
            val matches = view.descendants.filterIsInstance<MaterialButton>().single { it.text == context.getString(R.string.tags_local_matches) }
            assertEquals(View.VISIBLE, matches.visibility)
            assertTrue(!matches.isEnabled)
            val list = view.descendants.filterIsInstance<RecyclerView>().single { it.adapter is CollectedTagChips }
            fun awaitPage(count: Int) {
                val deadline = System.nanoTime() + 5_000_000_000L
                do {
                    Thread.sleep(10)
                    shadowOf(Looper.getMainLooper()).idle()
                    layout()
                } while (list.adapter?.itemCount != count && System.nanoTime() < deadline)
                assertEquals(count, list.adapter?.itemCount)
            }
            awaitPage(100)
            requireNotNull(chip()).performClick()
            assertTrue(matches.isEnabled)
            matches.performClick()
            assertTrue(view.descendants.filterIsInstance<RecyclerView>().any { it.visibility == View.VISIBLE && it.adapter is InfoListAdapter })
            assertTrue(panel.goBack())
            layout()
            assertTrue(requireNotNull(chip()).isChecked)
            requireNotNull(chip()).performClick()
            assertTrue(!matches.isEnabled)
            list.scrollToPosition(99)
            awaitPage(200)
            list.scrollToPosition(199)
            awaitPage(205)
        } finally {
            panel.clear()
            lifecycle.cancel()
        }
    }

    private inner class SavedTagScreen {
        val context = ContextThemeWrapper(app, R.style.DarkTheme)
        val owner = requireNotNull(TagScope.capture(context, ServiceHelper.getSelectedServiceId(context)))
        val lifecycle = MainScope()
        val panel = CollectedTagsPanel(context, lifecycle, {}, { _, _ -> }, {})
        val list = panel.view.descendants.filterIsInstance<RecyclerView>().single { it.adapter is CollectedTagChips }
        val matches = panel.view.descendants.filterIsInstance<MaterialButton>().single { it.text == context.getString(R.string.tags_local_matches) }

        fun awaitLayout(width: Int = 480, height: Int = 900, ready: () -> Boolean) {
            val deadline = System.nanoTime() + 5_000_000_000L
            do {
                Thread.sleep(10)
                shadowOf(Looper.getMainLooper()).idle()
                list.requestLayout()
                panel.view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                panel.view.layout(0, 0, width, height)
            } while (!ready() && System.nanoTime() < deadline)
            assertTrue("Unexpected item count ${list.adapter?.itemCount}", ready())
        }
    }

    private fun withSavedTag(test: SavedTagScreen.() -> Unit) {
        val screen = SavedTagScreen()
        runBlocking(Dispatchers.IO) { TagIndexDatabase.forgetProfile(app, screen.owner.profileId) }
        try {
            assertTrue(TagSavedStore.toggle(app, screen.owner, "Jazz", true))
            screen.panel.start(screen.owner)
            screen.awaitLayout { screen.list.adapter?.itemCount == 1 }
            screen.test()
        } finally {
            screen.panel.clear()
            screen.lifecycle.cancel()
        }
    }

    @Test
    fun stoppedPanelRejectsStaleServiceAndCanStartWithTheNewOwner() = withSavedTag {
        panel.pause()
        ServiceHelper.setSelectedServiceId(context, ServiceList.SoundCloud.serviceId)
        panel.start(owner)
        assertEquals(0, list.adapter?.itemCount)
        assertEquals(View.GONE, panel.view.visibility)
        val next = requireNotNull(TagScope.capture(context, ServiceList.SoundCloud.serviceId))
        assertTrue(TagSavedStore.toggle(context, next, "Rock", true))
        panel.start(next)
        awaitLayout { list.adapter?.itemCount == 1 }
        assertEquals("Rock", list.descendants.filterIsInstance<Chip>().single().text.toString())
    }

    @Test
    fun matchingVideosFollowUniversalAndOrientationSpecificLayouts() = withSavedTag {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val universal = context.getString(R.string.list_view_mode_key)
        val portrait = context.getString(R.string.list_view_mode_portrait_key)
        val columns = context.getString(R.string.grid_columns_key)
        prefs.edit().putString(universal, context.getString(R.string.list_view_mode_card_key)).commit()
        list.descendants.filterIsInstance<Chip>().single().performClick()
        matches.performClick()
        val results = panel.view.descendants.filterIsInstance<RecyclerView>().single { it.adapter is InfoListAdapter }
        val videos = results.adapter as InfoListAdapter
        videos.addInfoItemList(listOf(StreamInfoItem(owner.serviceId, "https://example.org/watch", "Result", StreamType.VIDEO_STREAM)))
        fun holder() = videos.onCreateViewHolder(results, videos.getItemViewType(0)).javaClass
        assertEquals(StreamCardInfoItemHolder::class.java, holder())
        prefs.edit().putString(portrait, context.getString(R.string.list_view_mode_grid_key)).putString(columns, "3").commit()
        panel.refreshVideoLayout()
        assertEquals(StreamGridInfoItemHolder::class.java, holder())
        assertEquals(3, (results.layoutManager as GridLayoutManager).spanCount)
        prefs.edit().remove(portrait).putString(universal, context.getString(R.string.list_view_mode_list_key)).commit()
        panel.refreshVideoLayout()
        assertEquals(StreamInfoItemHolder::class.java, holder())
        assertTrue(results.layoutManager !is GridLayoutManager)
        assertTrue(panel.goBack())
    }

    @Test
    fun compactLandscapeKeepsBothTagsAndMatchingActionVisible() = withSavedTag {
        awaitLayout(640, 208) { list.adapter?.itemCount == 1 }
        assertTrue("List height ${list.height}, top ${list.top}", list.height >= 48)
        assertTrue(list.bottom <= panel.view.height)
        assertEquals(View.VISIBLE, matches.visibility)
        assertTrue(matches.height > 0)
    }

    @Test
    fun removingSavedOnlyFavoriteClearsTheSelection() = withSavedTag {
        val chip = list.descendants.filterIsInstance<Chip>().single()
        chip.performClick()
        assertTrue(matches.isEnabled)
        chip.performLongClick()
        val menu = (ShadowDialog.getLatestDialog() as AlertDialog).listView
        val index = (0 until menu.count).single { menu.getItemAtPosition(it) == context.getString(R.string.tags_remove_favorite) }
        menu.performItemClick(null, index, menu.getItemIdAtPosition(index))
        awaitLayout { TagSavedStore.read(context, owner).isEmpty() && list.adapter?.itemCount == 0 }
        assertTrue(!matches.isEnabled)
    }

    @Test
    fun chipsWrapWithSpacingAndSeparateStarSelectionAndLongPress() {
        val context = ContextThemeWrapper(app, R.style.DarkTheme)
        val tags = listOf("AI", "Music", "Science", "Very long label ".repeat(8)).map { CollectedTag(it, it, 1, 1, 1) }
        val selected = mutableSetOf<String>()
        var menu = ""
        val chips = CollectedTagChips(context, tags::getOrNull, { tags.size }, selected, { it == "AI" }, { selected.add(it.tagKey) }, { menu = it.tagKey })
        val list = RecyclerView(context).apply {
            layoutManager = chips.grid
            adapter = chips
            measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY))
            layout(0, 0, 320, 900)
        }
        fun holder(index: Int) = list.findViewHolderForAdapterPosition(index) as CollectedTagChips.Holder
        val first = holder(0)
        assertTrue(first.chip.isCloseIconVisible)
        assertTrue(first.box.left + first.chip.width < holder(1).box.left)
        assertTrue(holder(3).box.top > first.box.top)
        first.chip.performClick()
        assertTrue(first.chip.isChecked)
        first.chip.performLongClick()
        assertEquals("AI", menu)
        assertEquals(setOf("AI"), selected)
    }
}
