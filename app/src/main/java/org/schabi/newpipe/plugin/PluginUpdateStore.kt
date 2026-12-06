/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.content.Context
import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import java.io.IOException
import java.util.UUID
import org.schabi.newpipe.extractor.plugin.PluginException
import org.schabi.newpipe.extractor.plugin.PluginRepository

internal data class PluginUpdateRecord(
    val automaticChecks: Boolean = false,
    val lastAttemptAt: Long = 0L,
    val lastCheckedAt: Long = 0L,
    val manualCheckId: String? = null,
    val failedCheckCount: Int = 0,
    val offers: List<PluginUpdateOffer> = emptyList(),
    val checkFailures: Map<String, String> = emptyMap(),
    val snoozedUntil: Map<String, Long> = emptyMap(),
    val batch: PluginUpdateBatch? = null
)

internal interface PluginUpdateStorage {
    fun read(): PluginUpdateRecord
    fun write(record: PluginUpdateRecord)
}

/** Device-wide state: never route consent, accepted work or scheduling through profile prefs. */
internal class PluginUpdateStore(context: Context) : PluginUpdateStorage {
    private val preferences = context.applicationContext.getSharedPreferences("plugin_updates", Context.MODE_PRIVATE)

    private var decoded: DecodedRecord? = null

    private data class DecodedRecord(val text: String?, val record: PluginUpdateRecord)

    // Launch initialization, recovery and the settings UI read the same persisted offers many
    // times. Reuse the immutable decoded snapshot, but always compare the actual stored value:
    // another store instance or a restore can replace it without going through this object.
    @Synchronized
    override fun read(): PluginUpdateRecord {
        val text = preferences.getString("state", null)
        decoded?.let { if (it.text == text) return it.record }
        decoded = null
        val record = text?.let(PluginUpdateCodec::decode) ?: PluginUpdateRecord()
        decoded = DecodedRecord(text, record)
        return record
    }

    @Synchronized
    override fun write(record: PluginUpdateRecord) {
        if (!preferences.edit().putString("state", PluginUpdateCodec.encode(record)).commit()) {
            throw IOException("Cannot save plugin update state")
        }
    }
}

/** Persist accepted entries themselves; a worker never replaces consent by fetching a new index. */
internal object PluginUpdateCodec {
    fun encode(record: PluginUpdateRecord): String = JsonWriter.string(
        JsonObject().apply {
            put("formatVersion", 1)
            put("automaticChecks", record.automaticChecks)
            put("lastAttemptAt", record.lastAttemptAt)
            put("lastCheckedAt", record.lastCheckedAt)
            put("manualCheckId", record.manualCheckId)
            put("failedCheckCount", record.failedCheckCount)
            put("offers", JsonArray(record.offers.map(::offer)))
            put("checkFailures", JsonObject().apply { putAll(record.checkFailures) })
            put("snoozedUntil", JsonObject().apply { putAll(record.snoozedUntil) })
            record.batch?.let { batch ->
                put(
                    "batch",
                    JsonObject().apply {
                        put("id", batch.id)
                        put("acceptedAt", batch.acceptedAt)
                        put("stopRequested", batch.stopRequested)
                        put(
                            "items",
                            JsonArray(
                                batch.items.map { result ->
                                    JsonObject().apply {
                                        put("offer", offer(result.offer))
                                        put("status", result.status.name)
                                        put("error", result.error)
                                    }
                                }
                            )
                        )
                    }
                )
            }
        }
    )

    fun decode(text: String): PluginUpdateRecord = try {
        val value = JsonParser.`object`().from(text)
        require(value.getInt("formatVersion") == 1)
        val batch = value.getObject("batch", null)?.let { stored ->
            PluginUpdateBatch(
                stored.getString("id"),
                stored.getLong("acceptedAt"),
                stored.getArray("items").map { item ->
                    val result = item as JsonObject
                    PluginUpdateResult(
                        readOffer(result.getObject("offer")),
                        PluginUpdateStatus.valueOf(result.getString("status")),
                        result.getString("error", null)
                    )
                },
                stored.getBoolean("stopRequested", false)
            ).also {
                require(it.id.isNotBlank() && it.items.isNotEmpty())
                require(it.items.map { item -> item.offer.installed.pluginId }.distinct().size == it.items.size)
            }
        }
        PluginUpdateRecord(
            value.getBoolean("automaticChecks", false),
            value.getLong("lastAttemptAt", 0L),
            value.getLong("lastCheckedAt", 0L),
            value.getString("manualCheckId", null)?.also { UUID.fromString(it) },
            value.getInt("failedCheckCount", 0).also { require(it >= 0) },
            value.getArray("offers").map { readOffer(it as JsonObject) },
            value.getObject("checkFailures").mapValues { it.value as String },
            value.getObject("snoozedUntil").mapValues { (it.value as Number).toLong() },
            batch
        )
    } catch (error: Exception) {
        // Never silently discard a malformed accepted batch or recover consent from a URL.
        throw PluginException("Cannot read plugin update state", error)
    }

    private fun offer(offer: PluginUpdateOffer) = JsonObject().apply {
        val installed = offer.installed
        put(
            "installed",
            JsonObject().apply {
                put("pluginId", installed.pluginId)
                put("name", installed.name)
                put("versionCode", installed.versionCode)
                put("versionName", installed.versionName)
                put("publicKey", installed.publicKey)
                put("repositoryUrl", installed.repositoryUrl)
                put("fileName", installed.fileName)
                put("author", installed.author)
                put("sha256", installed.sha256)
                put("signature", installed.signature)
                put("host", installed.host)
            }
        )
        put(
            "source",
            JsonObject().apply {
                put("pluginId", offer.source.pluginId)
                put("publicKey", offer.source.publicKey)
                put("catalogUrl", offer.source.source.catalogUrl)
                put("projectUrl", offer.source.source.projectUrl)
                put("revision", offer.source.revision)
                put("direct", offer.source.direct)
            }
        )
        put("repositoryUrl", offer.repositoryUrl)
        val entry = offer.entry
        put(
            "entry",
            JsonObject().apply {
                put("pluginId", entry.pluginId)
                put("name", entry.name)
                put("versionCode", entry.versionCode)
                put("versionName", entry.versionName)
                put("apiVersion", entry.apiVersion)
                put("host", entry.host)
                put("minHostVersionCode", entry.minHostVersionCode)
                put("minAndroidSdk", entry.minAndroidSdk)
                put("requiredCapabilities", JsonArray(entry.requiredCapabilities))
                put("author", entry.author)
                put("package", entry.packageUrl)
                put("sha256", entry.sha256)
                put("signature", entry.signature)
                put("publicKey", entry.publicKey)
                put("description", entry.description)
                put("nsfw", entry.isNsfw)
            }
        )
    }

    private fun readOffer(value: JsonObject): PluginUpdateOffer {
        val installed = value.getObject("installed")
        val source = value.getObject("source")
        val repositoryUrl = value.getString("repositoryUrl")
        val repository = JsonObject().apply {
            put("formatVersion", 1)
            put("plugins", JsonArray(listOf(value.getObject("entry"))))
        }
        return PluginUpdateOffer(
            PluginManager.InstalledPlugin(
                installed.getString("pluginId"), installed.getString("name"),
                installed.getInt("versionCode"), installed.getString("versionName"),
                installed.getString("publicKey"), installed.getString("repositoryUrl"),
                installed.getString("fileName"), installed.getString("author"),
                installed.getString("sha256"), installed.getString("signature"),
                installed.getString("host")
            ),
            ApprovedPluginUpdateSource(
                source.getString("pluginId"),
                source.getString("publicKey"),
                PluginUpdateSource(source.getString("catalogUrl"), source.getString("projectUrl", null)),
                source.getLong("revision"),
                source.getBoolean("direct")
            ),
            repositoryUrl,
            PluginRepository.parse(repositoryUrl, JsonWriter.string(repository)).plugins.single()
        )
    }
}
