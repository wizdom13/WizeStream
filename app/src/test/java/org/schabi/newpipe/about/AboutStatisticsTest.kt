/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.about

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.about.AboutStatistics.Result
import org.schabi.newpipe.about.AboutStatistics.Source
import org.schabi.newpipe.databinding.FragmentAboutBinding
import org.schabi.newpipe.local.history.IncognitoMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AboutStatisticsTest {
    @Test
    @Config(qualifiers = "en-rUS")
    fun badgesRenderDistinctCountsAndRoundReviewsLikeTheReadme() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.LightTheme)
        val binding = FragmentAboutBinding.inflate(LayoutInflater.from(context))
        val fragment = AboutActivity.AboutFragment()
        assertEquals(View.GONE, binding.aboutReviewsBadge.root.visibility)
        fragment.display(binding, Source.REVIEWS, Result(136, 4.74))
        fragment.display(binding, Source.DOWNLOADS, Result(359342))
        assertEquals(View.VISIBLE, binding.aboutReviewsBadge.root.visibility)
        assertEquals(View.VISIBLE, binding.aboutDownloadsBadge.root.visibility)
        assertEquals("4.7/5 · 136 reviews", binding.aboutReviewsBadge.badgeValue.text.toString())
        assertEquals("359,342", binding.aboutDownloadsBadge.badgeValue.text.toString())
        fragment.display(binding, Source.REVIEWS, Result(1, 5.0))
        assertEquals("5.0/5 · 1 review", binding.aboutReviewsBadge.badgeValue.text.toString())
        fragment.display(binding, Source.REVIEWS, Result(0))
        assertEquals("0 reviews", binding.aboutReviewsBadge.badgeValue.text.toString())
    }

    @Test
    fun consentAndDailyCacheGuardRequestsAndFailuresKeepTheOldCount() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        var calls = 0
        fun load(now: Long) = AboutStatistics.refresh(app, Source.STARS, now) {
            calls++
            if (calls == 1) """{"stargazers_count":1000}""" else """{}"""
        }
        assertNull(load(0))
        prefs.edit().putBoolean(app.getString(R.string.update_check_consent_key), true)
            .putBoolean(app.getString(R.string.update_app_key), false).commit()
        assertNull(load(0))
        prefs.edit().putBoolean(app.getString(R.string.update_app_key), true).putBoolean(IncognitoMode.KEY, true).commit()
        assertNull(load(0))
        assertEquals(0, calls)
        prefs.edit().putBoolean(IncognitoMode.KEY, false).commit()
        assertEquals(Result(1000), load(0))
        assertEquals(Result(1000), load(1))
        assertEquals(1, calls)
        assertNull(load(86_400_000))
        assertEquals(Result(1000), AboutStatistics.cached(app, Source.STARS))
        assertEquals(2, calls)
    }

    @Test
    fun publishedReviewAndDownloadSummariesUseTheAggregateValues() {
        assertEquals(Result(136, 4.74), AboutStatistics.parse(Source.REVIEWS, """{"count":136,"average":4.74,"distribution":[0,1,5,23,107]}"""))
        assertEquals(Result(0), AboutStatistics.parse(Source.REVIEWS, """{"count":0,"average":null}"""))
        assertNull(AboutStatistics.parse(Source.REVIEWS, """{"count":4,"average":6}"""))
        assertNull(AboutStatistics.parse(Source.REVIEWS, """{"count":4}"""))
        assertEquals(Result(359342), AboutStatistics.parse(Source.DOWNLOADS, """{"izzy":266449,"github":92196,"website":697,"total":359342}"""))
        assertNull(AboutStatistics.parse(Source.DOWNLOADS, """{"total":-1}"""))
        assertNull(AboutStatistics.parse(Source.DOWNLOADS, """{"github":20}"""))
    }

    @Test
    fun failuresAndThrottlingAreIndependentAndPreserveTheLastReviewAverage() {
        val app = RuntimeEnvironment.getApplication()
        PreferenceManager.getDefaultSharedPreferences(app).edit()
            .putBoolean(app.getString(R.string.update_check_consent_key), true).commit()
        val result = Result(42, 4.75)
        assertEquals(result, AboutStatistics.refresh(app, Source.REVIEWS, 0) { """{"count":42,"average":4.75}""" })
        assertEquals(Result(71000), AboutStatistics.refresh(app, Source.DOWNLOADS, 0) { """{"total":71000}""" })
        assertNull(AboutStatistics.refresh(app, Source.REVIEWS, 86_400_000) { "offline" })
        assertEquals(result, AboutStatistics.cached(app, Source.REVIEWS))
        assertEquals(Result(71000), AboutStatistics.cached(app, Source.DOWNLOADS))
    }
}
