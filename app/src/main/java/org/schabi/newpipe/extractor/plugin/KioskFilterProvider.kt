/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.plugin

import java.io.IOException
import java.util.Collections
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.kiosk.KioskExtractor
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization

/**
 * Optional native discovery extension. Implement on the StreamingService, not on legacy entry
 * points. All methods run on extraction workers. The provider owns its supported combinations,
 * stable opaque IDs, URL construction, and access checks.
 */
interface KioskFilterProvider {
    @Throws(IOException::class, ExtractionException::class)
    fun describeKiosk(request: KioskBrowseRequest): List<KioskFilterGroup>

    /** Return options for the current selection, query and opaque metadata cursor. */
    @Throws(IOException::class, ExtractionException::class)
    fun searchKioskOptions(request: KioskBrowseRequest, groupId: String, query: String, cursor: String?): KioskFilterOptionsPage

    /** Validate all selections and construct an extractor for this exact request. */
    @Throws(IOException::class, ExtractionException::class)
    fun createFilteredKiosk(request: KioskBrowseRequest): KioskExtractor<*>
}

/** Scope is explicit; a filter never changes the stable registered kiosk identity. */
class KioskBrowseRequest(
    val kioskId: String,
    val localization: Localization,
    val contentCountry: ContentCountry,
    selections: Map<String, List<String>>
) {
    val selections: Map<String, List<String>>

    init {
        require(KioskFilterLimits.validId(kioskId))
        require(selections.size <= KioskFilterLimits.MAX_GROUPS)
        val snapshot = LinkedHashMap<String, List<String>>()
        for ((group, values) in selections) {
            require(KioskFilterLimits.validId(group))
            require(values.size <= KioskFilterLimits.MAX_SELECTIONS)
            require(values.all(KioskFilterLimits::validId) && values.distinct().size == values.size)
            if (values.isNotEmpty()) snapshot[group] = Collections.unmodifiableList(ArrayList(values))
        }
        this.selections = Collections.unmodifiableMap(snapshot)
    }
}

enum class KioskFilterKind {
    SORT,
    PERIOD,
    CATEGORY,
    TAG,
    OTHER
}

data class KioskFilterOption(val id: String, val label: String) {
    init {
        require(KioskFilterLimits.validId(id))
        require(KioskFilterLimits.validLabel(label))
    }
}

/**
 * A group is either a bounded inline list or a searchable, paged option catalog. A missing
 * selection means provider default, never an invented sort order or client-side text search.
 */
class KioskFilterGroup(
    val id: String,
    val label: String,
    val kind: KioskFilterKind,
    val maxSelections: Int,
    val searchable: Boolean,
    options: List<KioskFilterOption>
) {
    val options: List<KioskFilterOption> = KioskFilterLimits.copyOptions(options)

    init {
        require(KioskFilterLimits.validId(id) && KioskFilterLimits.validLabel(label))
        require(maxSelections in 1..KioskFilterLimits.MAX_SELECTIONS)
        require(searchable || this.options.isNotEmpty())
    }
}

class KioskFilterOptionsPage(options: List<KioskFilterOption>, val nextCursor: String?) {
    val options: List<KioskFilterOption> = KioskFilterLimits.copyOptions(options)

    init {
        require(nextCursor == null || nextCursor.isNotBlank() && nextCursor.length <= KioskFilterLimits.MAX_CURSOR_LENGTH)
    }
}

object KioskFilterLimits {
    const val MAX_GROUPS = 12
    const val MAX_OPTIONS = 100
    const val MAX_SELECTIONS = 8
    const val MAX_ID_LENGTH = 128
    const val MAX_LABEL_LENGTH = 160
    const val MAX_QUERY_LENGTH = 128
    const val MAX_CURSOR_LENGTH = 2048

    internal fun validId(value: String): Boolean = value.isNotBlank() && value.length <= MAX_ID_LENGTH && value.none(Char::isISOControl)

    internal fun validLabel(value: String): Boolean = value.isNotBlank() && value.length <= MAX_LABEL_LENGTH && value.none(Char::isISOControl)

    internal fun copyOptions(options: List<KioskFilterOption>): List<KioskFilterOption> {
        require(options.size <= MAX_OPTIONS)
        require(options.map { it.id }.distinct().size == options.size)
        return Collections.unmodifiableList(ArrayList(options))
    }
}
