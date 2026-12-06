/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediabrowser

import android.app.Application
import android.net.Uri
import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.database.stream.StreamWithState
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CarSubscriptionFeedTest {
    private val now = OffsetDateTime.parse("2026-12-06T10:00:00Z")

    @Test
    fun browsingIsBoundedPreservesOrderAndSkipsUnplayableOrBlockedItems() {
        val rows = listOf(
            row(1, membership = true),
            row(2, upcoming = true),
            row(3, service = 99),
            row(4, source = StreamEntity.SOURCE_TYPE_LOCAL),
            row(5),
            row(6),
            row(6)
        ) + (7L..650L).map { row(it) }
        val visible = selectCarFeedRows(rows, setOf(0), now) { it.stream.uid != 5L }
        assertEquals(100, visible.size)
        assertEquals((6L..105L).toList(), visible.map { it.uid })
        assertEquals(emptyList<StreamEntity>(), selectCarFeedRows(rows, setOf(0), now) { it.stream.uid > 600 })
    }

    @Test
    fun playbackIdentityIsBoundToTheProfileAndNeverContainsAProviderUrl() {
        val uri = Uri.parse(CarSubscriptionFeed.mediaId("profile-a", 42L))
        assertEquals(42L, CarSubscriptionFeed.streamIdForProfile("profile-a", uri))
        assertNull(CarSubscriptionFeed.streamIdForProfile("profile-b", uri))
        assertNull(CarSubscriptionFeed.streamIdForProfile("profile-a", Uri.parse("$uri?url=https://example.invalid/")))
        assertNull(CarSubscriptionFeed.streamIdForProfile("profile-a", Uri.parse("//foreign/whats-new/profile-a/42")))
        assertNull(CarSubscriptionFeed.streamIdForProfile("profile-a", Uri.parse(CarSubscriptionFeed.mediaId("profile-a", -1))))
    }

    private fun row(
        id: Long,
        service: Int = 0,
        membership: Boolean = false,
        upcoming: Boolean = false,
        source: String = StreamEntity.SOURCE_TYPE_REMOTE
    ) = StreamWithState(
        StreamEntity(
            uid = id,
            serviceId = service,
            url = "https://example.invalid/$id",
            title = "Fixture $id",
            streamType = StreamType.VIDEO_STREAM,
            duration = 60,
            uploader = "Fixture",
            requiresMembership = membership,
            upcomingStatus = upcoming,
            sourceType = source
        ),
        null
    )
}
