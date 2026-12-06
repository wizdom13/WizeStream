/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.example.wizestream.demo

import java.util.Locale
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization

/**
 * Example for an anonymous provider's kiosk. Capture once after host overrides are applied.
 * Send the hint only where a provider supports it; it does not change IP-based restrictions.
 */
internal class ExampleKioskLocale private constructor(private val language: String, private val region: String) {
    val acceptLanguage: String get() = "$language-$region,$language;q=0.8"
    val scopeKey: String get() = "locale-v1:$language-$region"

    // For a URL-based listing only. If a provider already uses Page.id for its cursor,
    // bind locale in a provider-specific token instead of replacing the existing cursor.
    fun nextPage(validatedUrl: String): Page = Page(validatedUrl, scopeKey)

    fun requireMatching(page: Page) {
        if (page.id != scopeKey) throw ParsingException("Kiosk locale changed; refresh the listing")
    }

    companion object {
        fun capture(localization: Localization, country: ContentCountry): ExampleKioskLocale {
            val language = localization.languageCode.lowercase(Locale.ROOT).takeIf { it in Locale.getISOLanguages() } ?: "en"
            val region = country.countryCode.uppercase(Locale.ROOT).takeIf { it in Locale.getISOCountries() } ?: "GB"
            return ExampleKioskLocale(language, region)
        }
    }
}
