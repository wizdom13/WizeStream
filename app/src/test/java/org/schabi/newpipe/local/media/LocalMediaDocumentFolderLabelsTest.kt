/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LocalMediaDocumentFolderLabelsTest {
    @Test
    fun sameNamedSavedFoldersShowTheirDifferentParentPaths() {
        val movies = root("content://com.android.externalstorage.documents/tree/primary%3AMovies%2FFamily")
        val downloads = root("content://com.android.externalstorage.documents/tree/primary%3ADownloads%2FFamily")
        val unique = root("content://com.android.externalstorage.documents/tree/primary%3APictures", "Pictures")
        val entries = listOf(movies, downloads, unique)
        val labels = LocalMediaDocumentFolderLabels.labels(entries, true)
        assertEquals("Family (primary:Movies)", labels[movies.contentUri])
        assertEquals("Family (primary:Downloads)", labels[downloads.contentUri])
        assertTrue(unique.contentUri !in labels)
        assertTrue(LocalMediaDocumentFolderLabels.labels(entries, false).isEmpty())
        assertEquals("Family", movies.name)
        assertEquals(movies.contentUri, movies.location.rootUri)
    }

    @Test
    fun identicalPathsOnDifferentVolumesRemainDistinct() {
        val roots = listOf(
            root("content://com.android.externalstorage.documents/tree/primary%3AMovies%2FFamily"),
            root("content://com.android.externalstorage.documents/tree/1234-5678%3AMovies%2FFamily")
        )
        val labels = LocalMediaDocumentFolderLabels.labels(roots, true)
        assertEquals(2, labels.values.toSet().size)
        assertTrue(labels.values.any { it.contains("1234-5678:Movies") })
    }

    @Test
    fun opaqueProviderRootsAreDistinguishedWithoutDisplayingDocumentIds() {
        val roots = listOf(
            root("content://example.provider/tree/secret-id-2"),
            root("content://example.provider/tree/secret-id-1")
        )
        val labels = LocalMediaDocumentFolderLabels.labels(roots, true)
        assertEquals(2, labels.values.toSet().size)
        assertTrue(labels.values.none { it.contains("secret-id") })
        assertEquals(labels, LocalMediaDocumentFolderLabels.labels(roots.reversed(), true))
    }

    private fun root(uri: String, name: String = "Family") = LocalMediaDocumentEntry(
        location = LocalMediaDocumentLocation(uri),
        contentUri = uri,
        name = name,
        mimeType = "vnd.android.document/directory",
        isDirectory = true,
        isRoot = true
    )
}
