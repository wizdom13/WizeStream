/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonWriter
import java.security.MessageDigest
import org.bouncycastle.util.encoders.Hex
import org.schabi.newpipe.extractor.plugin.PluginException
import org.schabi.newpipe.extractor.plugin.PluginPackage
import org.schabi.newpipe.extractor.plugin.PluginRepository

/** The complete offer reviewed by the user, including the installation and source it replaces. */
data class PluginUpdateOffer(
    val installed: PluginManager.InstalledPlugin,
    val source: ApprovedPluginUpdateSource,
    val repositoryUrl: String,
    val entry: PluginRepository.Entry
) {
    val id: String = PluginUpdatePolicy.fingerprint(this)
}

enum class PluginUpdateStatus { PENDING, INSTALLING, UPDATED, FAILED, SKIPPED }

data class PluginUpdateResult(
    val offer: PluginUpdateOffer,
    val status: PluginUpdateStatus = PluginUpdateStatus.PENDING,
    val error: String? = null
)

data class PluginUpdateBatch(
    val id: String,
    val acceptedAt: Long,
    val items: List<PluginUpdateResult>,
    val stopRequested: Boolean = false,
    val restartRequired: Boolean = false
) {
    val finished: Boolean get() = items.none { it.status == PluginUpdateStatus.PENDING || it.status == PluginUpdateStatus.INSTALLING }
    val successCount: Int get() = items.count { it.status == PluginUpdateStatus.UPDATED }
}

data class PluginUpdateState(
    val offers: List<PluginUpdateOffer> = emptyList(),
    val promptOffers: List<PluginUpdateOffer> = emptyList(),
    val lastCheckedAt: Long = 0L,
    val checking: Boolean = false,
    val checkFailures: Map<String, String> = emptyMap(),
    val batch: PluginUpdateBatch? = null
)

/** Metadata checks are only a preflight; the installer still verifies the downloaded package. */
internal object PluginUpdatePolicy {
    fun requireEligible(offer: PluginUpdateOffer, hostVersionCode: Int, androidSdk: Int) {
        val (installed, source, repositoryUrl, entry) = offer
        if (entry.pluginId != installed.pluginId || source.pluginId != installed.pluginId ||
            entry.publicKey != installed.publicKey || source.publicKey != installed.publicKey
        ) {
            throw PluginException("The update does not match the installed plugin and publisher")
        }
        if (entry.versionCode <= installed.versionCode) throw PluginException("The plugin update is not newer than the installed version")
        PluginLocalSources.requireRemoteUrl(repositoryUrl)
        PluginLocalSources.requireRemoteUrl(entry.packageUrl)
        PluginInstallPolicy.requireCompatible(entry, hostVersionCode, androidSdk)
        if (!PluginPackage.verifySignature(Hex.decode(entry.sha256), entry.signature, entry.publicKey)) {
            throw PluginException("Invalid plugin update signature")
        }
    }

    fun matchesBaseline(current: PluginManager.InstalledPlugin?, baseline: PluginManager.InstalledPlugin): Boolean = current != null &&
        current.pluginId == baseline.pluginId && current.publicKey == baseline.publicKey &&
        current.versionCode == baseline.versionCode && current.sha256.equals(baseline.sha256, ignoreCase = true)

    /** A process can stop after the verified installation commits but before its result is saved. */
    fun isAlreadyInstalled(current: PluginManager.InstalledPlugin?, offer: PluginUpdateOffer): Boolean = current != null &&
        current.pluginId == offer.entry.pluginId && current.publicKey == offer.entry.publicKey &&
        current.versionCode == offer.entry.versionCode && current.sha256.equals(offer.entry.sha256, ignoreCase = true)

    fun fingerprint(offer: PluginUpdateOffer): String {
        val installed = offer.installed
        val source = offer.source
        val entry = offer.entry
        // An ordered JSON array is unambiguous even when publisher-supplied strings contain
        // separators. Include the exact metadata, not merely the plugin/version pair.
        val values = JsonArray(
            listOf(
                installed.pluginId, installed.name, installed.versionCode, installed.versionName,
                installed.publicKey, installed.repositoryUrl, installed.fileName, installed.author,
                installed.sha256, installed.signature, installed.host,
                source.pluginId, source.publicKey, source.source.catalogUrl, source.source.projectUrl,
                source.revision, source.direct, offer.repositoryUrl,
                entry.pluginId, entry.name, entry.versionCode, entry.versionName, entry.apiVersion,
                entry.host, entry.minHostVersionCode, entry.minAndroidSdk,
                JsonArray(entry.requiredCapabilities), entry.author, entry.packageUrl, entry.sha256,
                entry.signature, entry.publicKey, entry.description, entry.isNsfw
            )
        )
        return Hex.toHexString(MessageDigest.getInstance("SHA-256").digest(JsonWriter.string(values).toByteArray(Charsets.UTF_8)))
    }
}
