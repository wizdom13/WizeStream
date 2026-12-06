/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.plugin.PluginException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PluginUpdateStoreCacheTest {
    @Test
    fun repeatedReadsReuseTheCurrentSnapshotAndExternalWritesInvalidateIt() {
        val context = RuntimeEnvironment.getApplication()
        val preferences = context.getSharedPreferences("plugin_updates", Context.MODE_PRIVATE)
        assertTrue(preferences.edit().clear().commit())
        try {
            val first = PluginUpdateStore(context)
            val second = PluginUpdateStore(context)
            val initial = first.read()
            assertSame(initial, first.read())
            second.write(PluginUpdateRecord(automaticChecks = true, lastAttemptAt = 100))
            val updated = first.read()
            assertNotSame(initial, updated)
            assertEquals(100L, updated.lastAttemptAt)
            assertTrue(updated.automaticChecks)
            assertSame(updated, first.read())
            assertTrue(preferences.edit().remove("state").commit())
            assertEquals(PluginUpdateRecord(), first.read())
        } finally {
            preferences.edit().clear().commit()
        }
    }

    @Test
    fun malformedReplacementIsNotHiddenByThePreviouslyDecodedSnapshot() {
        val context = RuntimeEnvironment.getApplication()
        val preferences = context.getSharedPreferences("plugin_updates", Context.MODE_PRIVATE)
        assertTrue(preferences.edit().clear().commit())
        try {
            val store = PluginUpdateStore(context)
            store.write(PluginUpdateRecord(lastAttemptAt = 42))
            val previous = store.read()
            assertTrue(preferences.edit().putString("state", "{broken").commit())
            assertThrows(PluginException::class.java) { store.read() }
            assertEquals("{broken", preferences.getString("state", null))
            assertTrue(preferences.edit().putString("state", PluginUpdateCodec.encode(previous)).commit())
            val recovered = store.read()
            assertEquals(previous, recovered)
            assertNotSame(previous, recovered)
            assertSame(recovered, store.read())
        } finally {
            preferences.edit().clear().commit()
        }
    }
}
