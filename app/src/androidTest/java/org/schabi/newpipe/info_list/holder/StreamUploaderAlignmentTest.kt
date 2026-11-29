/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.info_list.holder

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.os.ParcelFileDescriptor
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.color.MaterialColors
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.R
import org.schabi.newpipe.about.AboutActivity
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.info_list.StreamUploaderBinding
import org.schabi.newpipe.info_list.StreamUploaderTouchDelegate

@RunWith(AndroidJUnit4::class)
class StreamUploaderAlignmentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private lateinit var savedMediaPreferences: Map<String, Any?>

    @Before
    fun useDefaultMediaTextSizes() {
        val keys = listOf(
            R.string.video_title_text_size_key,
            R.string.channel_name_text_size_key,
            R.string.video_metadata_text_size_key,
            R.string.bold_media_text_key
        ).map(context::getString)
        savedMediaPreferences = keys.associateWith { preferences.all[it] }
        setMediaSizes()
        preferences.edit().putBoolean(context.getString(R.string.bold_media_text_key), false).commit()
    }

    @After
    fun restoreMediaTextSizes() {
        val editor = preferences.edit()
        savedMediaPreferences.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                null -> editor.remove(key)
            }
        }
        editor.commit()
    }

    @Test
    fun shortChannelNamesStayBesideAvatarsInPhoneAndWideLayouts() {
        instrumentation.runOnMainSync {
            cases().forEach { case ->
                val fixture = createRow(case)
                bindLabels(fixture, "Channel", "12K views")
                assertAlignment(fixture)
                assertContained(fixture)
                assertTextStartAligned(fixture)
                val availableWidth = fixture.uploaderRoot.width - fixture.avatar.width - fixture.gap
                assertTrue("${case.name}: blank row space must remain outside the channel-name target", fixture.name.width < availableWidth)
                if (case.name in listOf("list-phone", "list-narrow-large-font", "grid-phone", "related-phone", "portrait-card-phone", "landscape-card-wide-rtl")) {
                    savePreview(fixture)
                }
            }
        }
    }

    @After
    fun preservePreviews() {
        val folder = File(context.getExternalFilesDir(null), "player-layout-previews")
        val files = folder.listFiles().orEmpty().filter { it.name.startsWith("stream-uploader-alignment-") }
        if (files.isEmpty()) return
        val destination = "/sdcard/Download/wizestream-player-layout-previews"
        val commands = listOf("mkdir -p $destination") + files.map { "cp ${it.absolutePath} $destination/" }
        val automation = instrumentation.uiAutomation
        commands.forEach { command ->
            ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }
        }
    }

    @Test
    fun longLabelsStayBoundedAndRebindingShortLabelsRestoresCompactTargets() {
        instrumentation.runOnMainSync {
            val cases = cases() + Case("portrait-card-large-rtl", R.layout.list_stream_card_item, 360, rtl = true, fontScale = 1.8f)
            cases.forEach { case ->
                val fixture = createRow(case)
                bindLabels(fixture, "Channel", "12K views")
                val shortNameWidth = fixture.name.width

                bindLabels(
                    fixture,
                    "A channel with an unusually long display name ".repeat(8),
                    "999,999 views • Streamed a very long time ago ".repeat(8)
                )
                assertAlignment(fixture)
                assertContained(fixture)

                bindLabels(fixture, "Channel", "12K views")
                assertAlignment(fixture)
                assertContained(fixture)
                assertEquals("${case.name}: a recycled row must release its long-label width", shortNameWidth, fixture.name.width)
                assertTextStartAligned(fixture)
            }
        }
    }

    @Test
    fun neighboringShortAndTwoLineTitlesKeepEvenThumbnailGaps() {
        instrumentation.runOnMainSync {
            neighboringCases().forEach { case ->
                val fixtures = listOf("Short title", "First line\nSecond line", "Short title").map { title ->
                    createRow(case, title).also { bindLabels(it, "Channel", "12K views") }
                }
                assertEquals("${case.name}: the fixture exercises a one-line title", 1, fixtures.first().title.lineCount)
                assertEquals("${case.name}: the fixture exercises a two-line title", 2, fixtures[1].title.lineCount)
                val column = LinearLayout(fixtures.first().root.context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutDirection = fixtures.first().root.layoutDirection
                    fixtures.forEach { addView(it.root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
                }
                measureAndLayout(column, fixtures.first().width)
                val intrinsicOverflows = fixtures.map { fixture ->
                    assertAlignment(fixture)
                    assertContained(fixture)
                    assertIntrinsicCompactHeight(fixture)
                }
                fixtures.zipWithNext().forEachIndexed { index, (first, next) ->
                    val firstThumbnail = descendantBounds(column, first.root.findViewById(R.id.itemThumbnailContainer))
                    val nextThumbnail = descendantBounds(column, next.root.findViewById(R.id.itemThumbnailContainer))
                    assertEquals(
                        "${case.name}: adjacent thumbnail gaps allow only padding and intrinsic font overflow",
                        first.root.paddingBottom + next.root.paddingTop + intrinsicOverflows[index],
                        nextThumbnail.top - firstThumbnail.bottom
                    )
                }
                savePreview(column, "adjacent-${case.name}")
            }
        }
    }

    @Test
    fun enlargedSystemFontsAndIndependentMediaSizesRemainCompactAndContained() {
        instrumentation.runOnMainSync {
            val cases = listOf(
                Case("list-sized-text", R.layout.list_stream_item, 360),
                Case("playlist-sized-text-rtl", R.layout.list_stream_playlist_item, 360, rtl = true)
            )
            cases.forEach { case ->
                setMediaSizes()
                val baseline = createRow(case, "First line\nSecond line").also { bindLabels(it, "Channel", "12K views") }
                val originalSizes = listOf(baseline.title.textSize, baseline.name.textSize, baseline.details.textSize)
                val choices = listOf(
                    Triple("150", "100", "100"),
                    Triple("100", "150", "100"),
                    Triple("100", "100", "150")
                )
                choices.forEachIndexed { changedRole, sizes ->
                    setMediaSizes(sizes.first, sizes.second, sizes.third)
                    val fixture = createRow(case, "First line\nSecond line").also { bindLabels(it, "Channel", "12K views") }
                    val actualSizes = listOf(fixture.title.textSize, fixture.name.textSize, fixture.details.textSize)
                    actualSizes.forEachIndexed { role, size ->
                        if (role == changedRole) {
                            assertTrue("${case.name}: the selected text-size preference must take effect", size > originalSizes[role])
                        } else {
                            assertEquals("${case.name}: each text role keeps its independent size", originalSizes[role], size, 0.1f)
                        }
                    }
                    assertAlignment(fixture)
                    assertContained(fixture)
                    assertTextStartAligned(fixture)
                    if (changedRole == 0) {
                        assertTrue("${case.name}: larger two-line titles must grow the row instead of clipping", fixture.root.height > baseline.root.height)
                    }
                }
                setMediaSizes()
                val largeFont = createRow(case.copy(name = "${case.name}-large-font", fontScale = 1.8f), "First line\nSecond line")
                bindLabels(largeFont, "Channel", "12K views")
                assertAlignment(largeFont)
                assertContained(largeFont)
                assertTextStartAligned(largeFont)
                assertTrue("${case.name}: large system fonts must grow the row instead of clipping", largeFont.root.height > baseline.root.height)
                savePreview(largeFont)

                setMediaSizes(channel = "50", metadata = "150")
                val noAvatar = createRow(case.copy(name = "${case.name}-large-metadata-no-avatar", fontScale = 1.8f), "First line\nSecond line")
                bindLabels(noAvatar, "A", "12K views", withAvatar = false)
                assertEquals(View.GONE, noAvatar.avatar.visibility)
                assertAlignment(noAvatar)
                assertContained(noAvatar)
                assertTextStartAligned(noAvatar)
                savePreview(noAvatar)
            }
        }
    }

    @Test
    fun accessibilityAdvertisesTheProtectedRegionAndOneNamedChannelAction() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val fixture = createRow(Case("accessible-list", R.layout.list_stream_item, 360))
                // Android only populates accessibility node details for an attached view.
                activity.setContentView(fixture.root)
                var selected = 0
                bindLabels(fixture, "Channel", "12K views") { selected++ }
                assertTrue("Accessibility must inspect a row in a live window", fixture.root.isAttachedToWindow)
                val node = fixture.root.createAccessibilityNodeInfo()
                val delegated = requireNotNull(node.touchDelegateInfo)
                assertEquals(1, delegated.regionCount)
                assertEquals(touchRegion(fixture), delegated.getRegionAt(0))
                val target = fixture.root.findViewById<View>(R.id.itemUploaderLink)
                val targetNode = target.createAccessibilityNodeInfo()
                assertEquals(fixture.root.context.getString(R.string.open_channel, "Channel"), targetNode.contentDescription)
                assertTrue(targetNode.isClickable)
                assertEquals(1, targetNode.actionList.count { it.id == AccessibilityNodeInfo.ACTION_CLICK })
                assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, fixture.avatar.importantForAccessibility)
                assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, fixture.name.importantForAccessibility)
                assertTrue(target.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
                assertEquals(1, selected)
            }
        }
    }

    private fun cases(): List<Case> = listOf(
        Case("list-phone", R.layout.list_stream_item, 360),
        Case("list-wide-rtl", R.layout.list_stream_item, 960, rtl = true),
        Case("related-phone", R.layout.list_stream_related_wide_item, 360),
        Case("related-wide-rtl", R.layout.list_stream_related_wide_item, 960, rtl = true),
        Case("list-narrow-large-font", R.layout.list_stream_item, 280, fontScale = 1.8f),
        Case("grid-phone", R.layout.list_stream_grid_item, 180),
        Case("grid-wide-rtl", R.layout.list_stream_grid_item, 960, rtl = true),
        Case("portrait-card-phone", R.layout.list_stream_card_item, 360),
        Case("portrait-card-wide-rtl", R.layout.list_stream_card_item, 960, rtl = true),
        Case("landscape-card-phone", R.layout.list_stream_card_item, 640, landscape = true),
        Case("landscape-card-wide-rtl", R.layout.list_stream_card_item, 960, landscape = true, rtl = true),
        Case("playlist-list-phone", R.layout.list_stream_playlist_item, 360),
        Case("playlist-list-wide-rtl", R.layout.list_stream_playlist_item, 960, rtl = true),
        Case("playlist-list-narrow-large-font", R.layout.list_stream_playlist_item, 280, fontScale = 1.8f),
        Case("playlist-landscape-card-phone", R.layout.list_stream_playlist_card_item, 640, landscape = true),
        Case("playlist-landscape-card-wide-rtl", R.layout.list_stream_playlist_card_item, 960, landscape = true, rtl = true)
    )

    private fun neighboringCases() = listOf(
        Case("list-phone", R.layout.list_stream_item, 360),
        Case("playlist-list-phone", R.layout.list_stream_playlist_item, 360),
        Case("landscape-card-phone", R.layout.list_stream_card_item, 640, landscape = true),
        Case("playlist-landscape-card-phone", R.layout.list_stream_playlist_card_item, 640, landscape = true)
    ).flatMap { listOf(it, it.copy(name = "${it.name}-rtl", rtl = true)) }

    private fun setMediaSizes(title: String = "100", channel: String = "100", metadata: String = "100") {
        preferences.edit()
            .putString(context.getString(R.string.video_title_text_size_key), title)
            .putString(context.getString(R.string.channel_name_text_size_key), channel)
            .putString(context.getString(R.string.video_metadata_text_size_key), metadata)
            .commit()
    }

    private fun createRow(case: Case, title: String = "A sample video"): Fixture {
        val configuration = Configuration(context.resources.configuration).apply {
            val locale = Locale.forLanguageTag(if (case.rtl) "ar" else "en")
            setLocale(locale)
            setLayoutDirection(locale)
            fontScale = case.fontScale
            orientation = if (case.landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
            screenWidthDp = case.widthDp
            screenHeightDp = if (case.landscape) 360 else 1200
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
        }
        val configuredContext = context.createConfigurationContext(configuration)
        val themed = object : ContextThemeWrapper(configuredContext, R.style.LightTheme) {
            override fun getApplicationInfo(): ApplicationInfo = ApplicationInfo(super.getApplicationInfo()).apply {
                // Exercise relative constraints without mutating the application's RTL setting.
                flags = flags or ApplicationInfo.FLAG_SUPPORTS_RTL
            }
        }
        val root = LayoutInflater.from(themed).inflate(case.layout, FrameLayout(themed), false) as ViewGroup
        val uploaderRoot = root.findViewById<ViewGroup>(R.id.itemUploaderRoot)
        root.layoutDirection = configuration.layoutDirection
        uploaderRoot.layoutDirection = configuration.layoutDirection
        root.findViewById<TextView>(R.id.itemVideoTitleView).text = title
        val avatar = root.findViewById<View>(R.id.itemUploaderAvatarView).apply { visibility = View.VISIBLE }
        return Fixture(
            case,
            root,
            uploaderRoot,
            avatar,
            root.findViewById(R.id.itemVideoTitleView),
            root.findViewById(R.id.itemUploaderView),
            root.findViewById(R.id.itemAdditionalDetails),
            (case.widthDp * themed.resources.displayMetrics.density).roundToInt(),
            themed.resources.getDimensionPixelSize(R.dimen.margin_small)
        )
    }

    private fun bindLabels(fixture: Fixture, channel: String, details: String, withAvatar: Boolean = true, onSelected: () -> Unit = {}) {
        val avatar = Image(
            "android.resource://${context.packageName}/${R.drawable.placeholder_person}",
            Image.HEIGHT_UNKNOWN,
            Image.WIDTH_UNKNOWN,
            Image.ResolutionLevel.UNKNOWN
        )
        StreamUploaderBinding.bind(
            fixture.root,
            ChannelInfoItem(0, "https://example.invalid/channel", channel),
            channel,
            if (withAvatar) listOf(avatar) else emptyList()
        ) { onSelected() }
        fixture.details.text = details
        measureAndLayout(fixture.root, fixture.width)
    }

    private fun measureAndLayout(view: View, width: Int) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        view.layout(0, 0, width, view.measuredHeight)
    }

    private fun assertAlignment(fixture: Fixture) {
        val case = fixture.case
        val avatar = bounds(fixture, fixture.avatar)
        val name = bounds(fixture, fixture.name)
        val details = bounds(fixture, fixture.details)
        if (fixture.avatar.visibility == View.VISIBLE) {
            val avatarGap = if (case.rtl) avatar.left - name.right else name.left - avatar.right
            assertEquals("${case.name}: the channel name must start next to the avatar", fixture.gap.toDouble(), avatarGap.toDouble(), 1.0)
        } else {
            val metadata = bounds(fixture, fixture.uploaderRoot)
            assertEquals("${case.name}: a missing avatar must not leave an empty indent", if (case.rtl) metadata.right else metadata.left, if (case.rtl) name.right else name.left)
        }
        if (case.layout == R.layout.list_stream_card_item && !case.landscape) {
            val metadataGap = if (case.rtl) name.left - details.right else details.left - name.right
            assertEquals("${case.name}: inline metadata must follow the name with a small gap", fixture.gap.toDouble(), metadataGap.toDouble(), 1.0)
        } else {
            val nameStart = if (case.rtl) name.right else name.left
            val detailsStart = if (case.rtl) details.right else details.left
            assertEquals("${case.name}: stacked metadata must align with the channel name", nameStart, detailsStart)
            assertTrue("${case.name}: stacked labels must not overlap", name.bottom <= details.top)
            assertTrue("${case.name}: stacked labels must stay adjacent instead of reserving an empty touch-target row", details.top - name.bottom <= 1)
            val title = bounds(fixture, fixture.title)
            assertTrue("${case.name}: the title and uploader must stay visually close", name.top - title.bottom <= fixture.gap)
        }
        assertTrue("${case.name}: name and metadata must not overlap", !Rect.intersects(name, details))
        val region = touchRegion(fixture)
        val target = region.bounds
        val minimum = fixture.root.resources.getDimensionPixelSize(R.dimen.stream_item_uploader_touch_target)
        assertTrue("${case.name}: the effective channel target must retain a 48dp extent", target.width() >= minimum && target.height() >= minimum)
        listOf(avatar, name).forEach { content ->
            assertTrue("${case.name}: the complete avatar and channel name must remain actionable", Region(content).apply { op(region, Region.Op.DIFFERENCE) }.isEmpty)
        }
        listOfNotNull(
            fixture.details,
            fixture.title,
            fixture.root.findViewById<View>(R.id.itemThumbnailContainer),
            fixture.root.findViewById<View>(R.id.itemHandle)
        ).forEach { protectedView ->
            val overlap = Region(region).apply { op(bounds(fixture, protectedView), Region.Op.INTERSECT) }
            assertTrue("${case.name}: ${protectedView.resources.getResourceEntryName(protectedView.id)} must stay outside the channel touch region", overlap.isEmpty)
        }
    }

    private fun assertContained(fixture: Fixture) {
        val row = Rect(0, 0, fixture.root.width, fixture.root.height)
        val metadata = bounds(fixture, fixture.uploaderRoot)
        listOf(fixture.avatar, fixture.name, fixture.details, fixture.root.findViewById<View>(R.id.itemUploaderLink)).filter { it.visibility == View.VISIBLE }.forEach { view ->
            val bounds = bounds(fixture, view)
            val label = view.resources.getResourceEntryName(view.id)
            assertTrue("${fixture.case.name}: $label must retain visible space", bounds.width() > 0 && bounds.height() > 0)
            assertTrue("${fixture.case.name}: $label must fit inside the metadata row: $bounds in $metadata", metadata.contains(bounds))
        }
        listOf(fixture.title, fixture.root.findViewById<View>(R.id.itemThumbnailContainer), fixture.uploaderRoot).forEach { view ->
            val bounds = bounds(fixture, view)
            assertTrue("${fixture.case.name}: the complete row must contain ${view.resources.getResourceEntryName(view.id)}: $bounds in $row", row.contains(bounds))
        }
        assertTrue("${fixture.case.name}: delegated touch space must remain inside its row", row.contains(touchRegion(fixture).bounds))
    }

    private fun assertIntrinsicCompactHeight(fixture: Fixture): Int {
        val root = fixture.root
        val thumbnail = root.findViewById<View>(R.id.itemThumbnailContainer)
        val touchMinimum = root.resources.getDimensionPixelSize(R.dimen.stream_item_uploader_touch_target)
        val titleHeight = intrinsicTextHeight(fixture.title)
        val metadataHeight = maxOf(
            fixture.avatar.height,
            intrinsicTextHeight(fixture.name) + intrinsicTextHeight(fixture.details),
            touchMinimum - root.paddingBottom
        )
        // Device densities and font rasterization may differ from the mdpi reference. Permit
        // exactly the overflow required by the measured text, not a blanket margin tolerance.
        // Derive metadata from its labels/avatar and touch extent, never its container height.
        val overflow = (titleHeight + metadataHeight - thumbnail.height).coerceAtLeast(0)
        val geometry = "${fixture.case.name}: title=$titleHeight, lineHeight=${fixture.title.lineHeight}, font=${fixture.title.paint.fontMetricsInt}, metadata=$metadataHeight, thumbnail=${thumbnail.height}"
        assertEquals("$geometry: title retains only its intrinsic text and font padding", titleHeight, fixture.title.height)
        assertEquals("$geometry: metadata cannot reserve a separate empty link row", metadataHeight, fixture.uploaderRoot.height)
        assertEquals("$geometry: no spacer separates the title and metadata", bounds(fixture, fixture.title).bottom, bounds(fixture, fixture.uploaderRoot).top)
        assertEquals("$geometry: row growth must be explained exactly by its content", thumbnail.height + overflow + root.paddingTop + root.paddingBottom, root.height)
        return overflow
    }

    private fun intrinsicTextHeight(view: TextView): Int = requireNotNull(view.layout).height + view.compoundPaddingTop + view.compoundPaddingBottom

    private fun assertTextStartAligned(fixture: Fixture) {
        listOf(fixture.name, fixture.details).forEach { view ->
            val textLayout = requireNotNull(view.layout)
            val actualStart = if (fixture.case.rtl) textLayout.getLineRight(0) else textLayout.getLineLeft(0)
            val expectedStart = if (fixture.case.rtl) view.width - view.compoundPaddingLeft - view.compoundPaddingRight else 0
            assertEquals("${fixture.case.name}: text must align with the start of its view", expectedStart.toDouble(), actualStart.toDouble(), 1.0)
        }
    }

    private fun bounds(fixture: Fixture, view: View): Rect = descendantBounds(fixture.root, view)

    private fun descendantBounds(parent: ViewGroup, view: View): Rect = Rect(0, 0, view.width, view.height).apply {
        parent.offsetDescendantRectToMyCoords(view, this)
    }

    private fun touchRegion(fixture: Fixture): Region = (fixture.root.touchDelegate as? StreamUploaderTouchDelegate)?.touchRegion
        ?: Region(bounds(fixture, fixture.root.findViewById(R.id.itemUploaderLink)))

    private fun savePreview(fixture: Fixture) = savePreview(fixture.root, fixture.case.name)

    private fun savePreview(row: View, name: String) {
        val bitmap = Bitmap.createBitmap(row.width, row.height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(MaterialColors.getColor(row, com.google.android.material.R.attr.colorSurface, Color.WHITE))
            row.draw(canvas)
            val folder = File(context.getExternalFilesDir(null), "player-layout-previews").apply { mkdirs() }
            File(folder, "stream-uploader-alignment-$name.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally {
            bitmap.recycle()
        }
    }

    private data class Case(
        val name: String,
        val layout: Int,
        val widthDp: Int,
        val landscape: Boolean = false,
        val rtl: Boolean = false,
        val fontScale: Float = 1f
    )

    private data class Fixture(
        val case: Case,
        val root: ViewGroup,
        val uploaderRoot: ViewGroup,
        val avatar: View,
        val title: TextView,
        val name: TextView,
        val details: TextView,
        val width: Int,
        val gap: Int
    )
}
