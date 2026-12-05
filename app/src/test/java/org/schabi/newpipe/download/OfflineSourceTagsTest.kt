/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download

import android.app.Application
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OfflineSourceTagsTest {
    @Test
    fun oldRecordsFallBackToMissionTagsButExplicitSnapshotsTakePrecedence() {
        val legacy = "Jazz\nJazz\n  Blues  "
        assertEquals(listOf("Jazz", "Blues"), OfflineSourceTags.resolve(JSONObject(), legacy))
        assertEquals(listOf("Arabic", "日本語"), OfflineSourceTags.resolve(JSONObject().put("tags", JSONArray(listOf("Arabic", "日本語", 12))), legacy))
        assertEquals(emptyList<String>(), OfflineSourceTags.resolve(JSONObject().put("tags", JSONArray()), legacy))
        assertEquals(emptyList<String>(), OfflineSourceTags.resolve(JSONObject().put("tags", "invalid"), legacy))
    }

    @Test
    fun tagsAreBoundedAndPreserveUnicodeWithoutSplittingSurrogatePairs() {
        val long = "😀".repeat(600)
        assertEquals(listOf("😀".repeat(256)), OfflineSourceTags.normalize(sequenceOf(long)))
        assertEquals(128, OfflineSourceTags.normalize((1..300).asSequence().map { "Tag $it" }).size)
        val values = OfflineSourceTags.normalize((1..300).asSequence().map { "$it" + long })
        assertTrue(values.sumOf { it.toByteArray().size } <= 32 * 1024)
        assertEquals(listOf("A B"), OfflineSourceTags.normalize(sequenceOf(" A\nB ", "A B", "")))
    }
}
