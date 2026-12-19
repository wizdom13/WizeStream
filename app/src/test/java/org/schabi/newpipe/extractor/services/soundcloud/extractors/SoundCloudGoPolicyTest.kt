package org.schabi.newpipe.extractor.services.soundcloud.extractors

import com.grack.nanojson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SoundCloudGoPolicyTest {
    @Test
    fun onlyExplicitPreviewPolicyMarksGoPlus() {
        for (policy in listOf("SNIP", "ALLOW", "MONETIZE", "BLOCK", "", null)) {
            val track = JsonObject()
            if (policy != null) track["policy"] = policy
            val extractor = SoundcloudStreamInfoItemExtractor(track)
            assertEquals(policy == "SNIP", extractor.isSoundCloudGoPlus)
            assertFalse(extractor.requiresMembership())
        }
    }
}
