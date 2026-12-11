/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LocalFileLikesStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun file() = LocalMediaItem(
        12,
        "content://media/external/audio/media/12",
        "Missing track",
        "Artist",
        "Album",
        "Music",
        "audio/mpeg",
        120,
        42,
        false
    )

    @Test
    fun savedMetadataSurvivesMissingFileAndCanBeRemovedWithoutOpeningIt() {
        val profile = ProfileManager.getActiveProfileId(context)
        val ticket = IncognitoMode.capturePublicSession(context)
        assertTrue(LocalFileLikesStore.set(context, profile, file(), true, ticket))
        val saved = LocalFileLikesStore.read(context, profile).single()
        assertEquals("Missing track", saved.title)
        assertEquals("Artist", saved.artist)
        assertTrue(saved.matches(file()))
        assertFalse(saved.matches(file().copy(addedAtSeconds = 43)))
        assertTrue(LocalFileLikesStore.remove(context, profile, saved.uri, ticket))
        assertTrue(LocalFileLikesStore.read(context, profile).isEmpty())
    }

    @Test
    fun stalePublicTicketAndOtherProfileCannotReadOrWriteLikes() {
        val first = ProfileManager.getActiveProfileId(context)
        val ticket = IncognitoMode.capturePublicSession(context)
        assertTrue(LocalFileLikesStore.set(context, first, file(), true, ticket))
        IncognitoMode.setEnabled(context, true)
        try {
            assertTrue(LocalFileLikesStore.read(context, first).isEmpty())
            assertFalse(LocalFileLikesStore.remove(context, first, file().contentUri, ticket))
        } finally {
            IncognitoMode.setEnabled(context, false)
        }
        assertFalse(LocalFileLikesStore.remove(context, first, file().contentUri, ticket))
        val second = checkNotNull(ProfileManager.createProfile(context, "Second")).id
        assertTrue(LocalFileLikesStore.read(context, first).isEmpty())
        assertTrue(LocalFileLikesStore.read(context, second).isEmpty())
        assertFalse(LocalFileLikesStore.set(context, first, file(), false, IncognitoMode.capturePublicSession(context)))
        assertTrue(ProfileManager.setActiveProfile(context, first))
        assertEquals(1, LocalFileLikesStore.read(context, first).size)
        LocalFileLikesStore.forgetProfile(context, first)
        assertTrue(LocalFileLikesStore.read(context, first).isEmpty())
    }
}
