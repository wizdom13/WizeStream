/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.about

import android.content.Context
import androidx.preference.PreferenceManager
import com.grack.nanojson.JsonParser
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.support.CommunityReviews

/** The README badges use the same two public aggregates. Keep only numbers on device. */
internal object AboutStatistics {
    const val DOWNLOADS_PAGE = "https://wizestream.org/downloads.html"
    private const val REVIEWS_PAGE = "https://wizestream.org/reviews/"
    private const val CACHE = "github_public_repository"

    enum class Source(val url: String) {
        STARS("https://api.github.com/repos/wizdom13/WizeStream"),
        DOWNLOADS("https://wizestream.org/badges/summary.php"),
        REVIEWS("${REVIEWS_PAGE}api.php?action=summary")
    }

    data class Result(val count: Long, val average: Double? = null)

    fun cached(context: Context, source: Source): Result? {
        if (source == Source.REVIEWS && CommunityReviews.destination(context) != REVIEWS_PAGE) return null
        val cache = context.getSharedPreferences(CACHE, Context.MODE_PRIVATE)
        val count = cache.getLong(source.name, -1L)
        if (count < 0) return null
        val average = if (source == Source.REVIEWS && count > 0) cache.getString("average", null)?.toDoubleOrNull() else null
        return Result(count, average)
    }

    @Synchronized
    fun refresh(
        context: Context,
        source: Source,
        now: Long = System.currentTimeMillis(),
        fetch: (String) -> String = { DownloaderImpl.getInstance().get(it).responseBody() }
    ): Result? {
        if (source == Source.REVIEWS && CommunityReviews.destination(context) != REVIEWS_PAGE) return null
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        if (!prefs.getBoolean(context.getString(R.string.update_check_consent_key), false) ||
            !prefs.getBoolean(context.getString(R.string.update_app_key), true) || IncognitoMode.isEnabled(prefs)
        ) {
            return null
        }
        val cache = context.getSharedPreferences(CACHE, Context.MODE_PRIVATE)
        val attempt = "attempt_${source.name}"
        if (cache.contains(attempt) && now - cache.getLong(attempt, 0) in 0L until TimeUnit.DAYS.toMillis(1)) {
            return cached(context, source)
        }
        cache.edit().putLong(attempt, now).apply()
        val result = try {
            parse(source, fetch(source.url))
        } catch (_: Exception) {
            null
        } ?: return null
        val edit = cache.edit().putLong(source.name, result.count)
        if (source == Source.REVIEWS) edit.putString("average", result.average?.toString())
        edit.apply()
        return result
    }

    internal fun parse(source: Source, body: String): Result? {
        val data = JsonParser.`object`().from(body)
        val key = when (source) {
            Source.STARS -> "stargazers_count"
            Source.DOWNLOADS -> "total"
            Source.REVIEWS -> "count"
        }
        val count = (data[key] as? Number)?.toString()?.toLongOrNull()?.takeIf { it >= 0 } ?: return null
        if (source != Source.REVIEWS || count == 0L) return Result(count)
        val average = (data["average"] as? Number)?.toDouble()?.takeIf { it in 1.0..5.0 } ?: return null
        return Result(count, average)
    }
}
