package org.schabi.newpipe.local.tv

import android.content.Context
import androidx.annotation.StringRes
import androidx.core.os.ConfigurationCompat
import java.util.Locale
import org.schabi.newpipe.R

internal enum class TvDirectoryScope(val key: String) {
    COUNTRY("country"),
    REGION("region"),
    INTERNATIONAL("international")
}

internal sealed interface TvDirectoryArea {
    val scope: TvDirectoryScope
    val code: String
    val name: String
    val identityScope: String get() = "${scope.key}:$code"
    fun label(context: Context? = null): String
    fun supports(source: TvDirectorySource): Boolean
    fun address(source: TvDirectorySource): String
}

internal data class TvDirectoryCountry(
    override val code: String,
    override val name: String,
    val iptv: Boolean,
    val free: String
) : TvDirectoryArea {
    override val scope = TvDirectoryScope.COUNTRY
    override fun label(context: Context?): String = label(context?.let { ConfigurationCompat.getLocales(it.resources.configuration)[0] } ?: Locale.getDefault())
    fun label(locale: Locale): String = Locale.Builder().setRegion(code).build().getDisplayCountry(locale).takeIf { it != code } ?: name
    override fun supports(source: TvDirectorySource): Boolean = if (source == TvDirectorySource.IPTV_ORG) iptv else free.isNotEmpty()
    override fun address(source: TvDirectorySource): String {
        require(supports(source))
        return if (source == TvDirectorySource.IPTV_ORG) {
            "https://iptv-org.github.io/iptv/countries/${code.lowercase(Locale.ROOT)}.m3u"
        } else {
            "https://raw.githubusercontent.com/Free-TV/IPTV/master/playlists/playlist_$free.m3u8"
        }
    }
}

internal data class TvDirectoryRegion(
    override val code: String,
    override val name: String,
    @StringRes val labelResource: Int
) : TvDirectoryArea {
    override val scope = TvDirectoryScope.REGION
    override fun label(context: Context?): String = context?.getString(labelResource) ?: name
    override fun supports(source: TvDirectorySource): Boolean = source == TvDirectorySource.IPTV_ORG
    override fun address(source: TvDirectorySource): String {
        require(supports(source))
        return "https://iptv-org.github.io/iptv/regions/${code.lowercase(Locale.ROOT)}.m3u"
    }
}

internal data object TvDirectoryInternational : TvDirectoryArea {
    override val scope = TvDirectoryScope.INTERNATIONAL
    override val code = "INT"
    override val name = "International"
    override fun label(context: Context?): String = context?.getString(R.string.tv_directory_international) ?: name
    override fun supports(source: TvDirectorySource): Boolean = source == TvDirectorySource.IPTV_ORG
    override fun address(source: TvDirectorySource): String {
        require(supports(source))
        return "https://iptv-org.github.io/iptv/countries/int.m3u"
    }
}

// Upstream region codes and names: https://github.com/iptv-org/database/blob/master/data/regions.csv
// Keep these distinct from countries: even two-letter codes such as EU and WW are region scopes.
internal val tvDirectoryRegions = listOf(
    TvDirectoryRegion("AFR", "Africa", R.string.tv_region_afr),
    TvDirectoryRegion("AMER", "Americas", R.string.tv_region_amer),
    TvDirectoryRegion("APAC", "Asia-Pacific", R.string.tv_region_apac),
    TvDirectoryRegion("ARAB", "Arab world", R.string.tv_region_arab),
    TvDirectoryRegion("ASEAN", "Association of Southeast Asian Nations", R.string.tv_region_asean),
    TvDirectoryRegion("ASIA", "Asia", R.string.tv_region_asia),
    TvDirectoryRegion("BALKAN", "Balkan", R.string.tv_region_balkan),
    TvDirectoryRegion("BENELUX", "Benelux", R.string.tv_region_benelux),
    TvDirectoryRegion("CARIB", "Caribbean", R.string.tv_region_carib),
    TvDirectoryRegion("CAS", "Central Asia", R.string.tv_region_cas),
    TvDirectoryRegion("CEE", "Central and Eastern Europe", R.string.tv_region_cee),
    TvDirectoryRegion("CENAMER", "Central America", R.string.tv_region_cenamer),
    TvDirectoryRegion("CEU", "Central Europe", R.string.tv_region_ceu),
    TvDirectoryRegion("CIS", "Commonwealth of Independent States", R.string.tv_region_cis),
    TvDirectoryRegion("EAF", "East Africa", R.string.tv_region_eaf),
    TvDirectoryRegion("EAS", "East Asia", R.string.tv_region_eas),
    TvDirectoryRegion("EMEA", "Europe, the Middle East and Africa", R.string.tv_region_emea),
    TvDirectoryRegion("EU", "European Union", R.string.tv_region_eu),
    TvDirectoryRegion("EUR", "Europe", R.string.tv_region_eur),
    TvDirectoryRegion("GCC", "Gulf Cooperation Council", R.string.tv_region_gcc),
    TvDirectoryRegion("HISPAM", "Hispanic America", R.string.tv_region_hispam),
    TvDirectoryRegion("LAC", "Latin America and the Caribbean", R.string.tv_region_lac),
    TvDirectoryRegion("LATAM", "Latin America", R.string.tv_region_latam),
    TvDirectoryRegion("MAGHREB", "Maghreb", R.string.tv_region_maghreb),
    TvDirectoryRegion("MENA", "Middle East and North Africa", R.string.tv_region_mena),
    TvDirectoryRegion("MIDEAST", "Middle East", R.string.tv_region_mideast),
    TvDirectoryRegion("NAM", "Northern America", R.string.tv_region_nam),
    TvDirectoryRegion("NEU", "Northern Europe", R.string.tv_region_neu),
    TvDirectoryRegion("NORAM", "North America", R.string.tv_region_noram),
    TvDirectoryRegion("NORD", "Nordics", R.string.tv_region_nord),
    TvDirectoryRegion("OCE", "Oceania", R.string.tv_region_oce),
    TvDirectoryRegion("SAF", "Southern Africa", R.string.tv_region_saf),
    TvDirectoryRegion("SAS", "South Asia", R.string.tv_region_sas),
    TvDirectoryRegion("SEA", "Southeast Asia", R.string.tv_region_sea),
    TvDirectoryRegion("SER", "Southern Europe", R.string.tv_region_ser),
    TvDirectoryRegion("SOUTHAM", "South America", R.string.tv_region_southam),
    TvDirectoryRegion("SSA", "Sub-Saharan Africa", R.string.tv_region_ssa),
    TvDirectoryRegion("UN", "United Nations", R.string.tv_region_un),
    TvDirectoryRegion("WAF", "West Africa", R.string.tv_region_waf),
    TvDirectoryRegion("WAS", "West Asia", R.string.tv_region_was),
    TvDirectoryRegion("WER", "Western Europe", R.string.tv_region_wer),
    TvDirectoryRegion("WW", "Worldwide", R.string.tv_region_ww)
)
