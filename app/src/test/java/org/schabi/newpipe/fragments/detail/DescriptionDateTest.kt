package org.schabi.newpipe.fragments.detail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DescriptionDateTest {
    @Test
    fun usesProviderTextOnlyWhenStructuredDateIsMissing() {
        assertEquals("18 Dec 2026", DescriptionDate.choose("18 Dec 2026", "2 days ago"))
        assertEquals("18 déc. 2026", DescriptionDate.choose(null, " 18 déc. 2026 "))
        assertEquals("منذ ٣ أيام", DescriptionDate.choose(null, "منذ ٣ أيام"))
        assertNull(DescriptionDate.choose(null, null))
        assertNull(DescriptionDate.choose(null, "unknown"))
        assertNull(DescriptionDate.choose(null, "2026\nmetadata"))
    }
}
