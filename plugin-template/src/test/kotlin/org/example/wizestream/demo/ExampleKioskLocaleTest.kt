/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.example.wizestream.demo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization

class ExampleKioskLocaleTest {
    @Test
    fun languageAndContentCountryAreIndependentAndValidated() {
        val locale = ExampleKioskLocale.capture(Localization("fr", "FR"), ContentCountry("ca"))
        assertEquals("fr-CA,fr;q=0.8", locale.acceptLanguage)
        val fallback = ExampleKioskLocale.capture(Localization("bad\r\nheader"), ContentCountry("invalid"))
        assertEquals("en-GB,en;q=0.8", fallback.acceptLanguage)
    }

    @Test
    fun continuationRequiresItsOriginalLocaleAndPreservesTheProviderUrl() {
        val locale = ExampleKioskLocale.capture(Localization("en"), ContentCountry("CA"))
        val url = "https://example.invalid/list?page=2"
        val page = locale.nextPage(url)
        assertEquals(url, page.url)
        locale.requireMatching(page)
        assertThrows(ParsingException::class.java) {
            ExampleKioskLocale.capture(Localization("en"), ContentCountry("GB")).requireMatching(page)
        }
        assertThrows(ParsingException::class.java) {
            ExampleKioskLocale.capture(Localization("fr"), ContentCountry("CA")).requireMatching(page)
        }
        assertThrows(ParsingException::class.java) { locale.requireMatching(Page(url)) }
    }
}
