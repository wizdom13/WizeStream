/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.extractor.plugin.PluginException
import org.schabi.newpipe.extractor.plugin.PluginRepository

internal interface PluginUpdateBackend {
    val hostVersionCode: Int
    val androidSdk: Int
    fun canManage(): Boolean
    fun pluginsEnabled(): Boolean
    fun installed(): List<PluginManager.InstalledPlugin>
    fun sources(installed: PluginManager.InstalledPlugin): List<ApprovedPluginUpdateSource>
    fun approved(installed: PluginManager.InstalledPlugin, source: ApprovedPluginUpdateSource): Boolean
    fun resolve(source: ApprovedPluginUpdateSource, beforeRequest: () -> Unit): List<PluginRepository>
    fun install(offer: PluginUpdateOffer)
    fun restartRequired(): Boolean
}

/** Shared state machine for foreground UI, launch checks and both durable worker operations. */
internal class PluginUpdateSession(
    private val storage: PluginUpdateStorage,
    private val backend: PluginUpdateBackend,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onChanged: () -> Unit = {}
) {
    private val lock = Any()
    private var checking = false
    private var installingBatch: String? = null

    fun automaticChecksEnabled(): Boolean = synchronized(lock) { storage.read().automaticChecks }

    fun setAutomaticChecks(enabled: Boolean) {
        synchronized(lock) {
            if (!backend.canManage()) throw PluginException("Plugin management requires parent access")
            if (enabled && !backend.pluginsEnabled()) throw PluginException("Plugins are disabled")
            storage.write(storage.read().copy(automaticChecks = enabled))
        }
        onChanged()
    }

    fun state(): PluginUpdateState = synchronized(lock) {
        val record = storage.read()
        val allowed = canUpdate()
        val offers = if (allowed) validOffers(record.offers) else emptyList()
        val batch = record.batch?.takeIf { backend.canManage() }?.let {
            it.copy(restartRequired = it.successCount > 0 && backend.restartRequired())
        }
        val accepted = batch?.items?.map { it.offer.id }?.toSet().orEmpty()
        PluginUpdateState(
            offers = offers,
            promptOffers = if (record.automaticChecks && allowed) {
                offers.filter { it.id !in accepted && (record.snoozedUntil[it.id] ?: 0L) <= clock() }
            } else {
                emptyList()
            },
            lastCheckedAt = record.lastCheckedAt,
            checking = checking || record.manualCheckId != null,
            checkFailures = if (backend.canManage()) record.checkFailures else emptyMap(),
            batch = batch
        )
    }

    fun due(): Boolean = synchronized(lock) {
        val record = storage.read()
        record.automaticChecks && canUpdate() && !checking && record.manualCheckId == null && isDue(record.lastAttemptAt, clock(), record.failedCheckCount)
    }

    fun pendingManualCheck(): String? = synchronized(lock) { storage.read().manualCheckId }

    fun requestManualCheck(): UUID {
        val id = synchronized(lock) {
            if (!canUpdate()) throw PluginException("Plugin updates are not available")
            val record = storage.read()
            record.manualCheckId?.let { return@synchronized UUID.fromString(it) }
            UUID.randomUUID().also { storage.write(record.copy(manualCheckId = it.toString())) }
        }
        onChanged()
        return id
    }

    fun completeManualCheck(id: String, error: Exception? = null) {
        synchronized(lock) {
            val record = storage.read()
            if (record.manualCheckId != id) return
            storage.write(
                record.copy(
                    manualCheckId = null,
                    checkFailures = if (error == null) record.checkFailures else record.checkFailures + ("check" to describe(error))
                )
            )
        }
        onChanged()
    }

    fun checkFailed(): Boolean = synchronized(lock) { storage.read().failedCheckCount > 0 }

    fun shouldRetryCheck(): Boolean = synchronized(lock) { storage.read().failedCheckCount in 1 until MAX_FAILED_CHECKS }

    /** Network requests are metadata-only. Each source is fetched once for the whole check. */
    fun check(manual: Boolean, stopped: () -> Boolean = { false }): Boolean {
        synchronized(lock) {
            val record = storage.read()
            if (!canUpdate() || checking || !manual &&
                (!record.automaticChecks || record.manualCheckId != null || !isDue(record.lastAttemptAt, clock(), record.failedCheckCount))
            ) {
                return false
            }
            storage.write(record.copy(lastAttemptAt = clock()))
            checking = true
        }
        onChanged()
        try {
            val cache = mutableMapOf<PluginUpdateSource, Result<List<PluginRepository>>>()
            val offers = mutableListOf<PluginUpdateOffer>()
            val failures = linkedMapOf<String, String>()
            for (installed in backend.installed()) {
                checkActive(manual, stopped)
                var preferred: PluginUpdateOffer? = null
                val sources = try {
                    backend.sources(installed)
                } catch (error: Exception) {
                    failures[installed.pluginId] = describe(error)
                    continue
                }
                for (source in sources) {
                    checkActive(manual, stopped)
                    if (!backend.approved(installed, source)) continue
                    try {
                        val repositories = cache.getOrPut(source.source) {
                            try {
                                Result.success(backend.resolve(source) { checkActive(manual, stopped) })
                            } catch (error: Exception) {
                                Result.failure(error)
                            }
                        }.getOrThrow()
                        checkActive(manual, stopped)
                        // A shared catalog does not share one plugin's authorization with another.
                        if (!backend.approved(installed, source)) continue
                        for (repository in repositories) {
                            for (entry in repository.plugins) {
                                if (entry.pluginId != installed.pluginId || entry.versionCode <= installed.versionCode) continue
                                val offer = PluginUpdateOffer(installed, source, repository.url, entry)
                                try {
                                    PluginUpdatePolicy.requireEligible(offer, backend.hostVersionCode, backend.androidSdk)
                                    if (preferred == null || entry.versionCode > preferred.entry.versionCode) preferred = offer
                                } catch (error: Exception) {
                                    failures[installed.pluginId] = describe(error)
                                }
                            }
                        }
                    } catch (error: Exception) {
                        checkActive(manual, stopped)
                        failures[installed.pluginId] = describe(error)
                    }
                }
                preferred?.let(offers::add)
            }
            checkActive(manual, stopped)
            synchronized(lock) {
                // Merge into the latest state: a user can snooze or accept while a check runs.
                val current = storage.read()
                storage.write(
                    current.copy(
                        lastCheckedAt = clock(),
                        failedCheckCount = if ((cache.isNotEmpty() || failures.isNotEmpty()) && cache.values.none { it.isSuccess }) {
                            (current.failedCheckCount + 1).coerceAtMost(MAX_FAILED_CHECKS)
                        } else {
                            0
                        },
                        offers = validOffers(offers),
                        checkFailures = failures,
                        snoozedUntil = current.snoozedUntil.filterValues { it > clock() }
                    )
                )
            }
            return true
        } finally {
            synchronized(lock) { checking = false }
            onChanged()
        }
    }

    fun accept(offers: List<PluginUpdateOffer>): String {
        val id = synchronized(lock) {
            if (!canUpdate()) throw PluginException("Plugin updates are not available")
            val current = storage.read()
            if (current.batch?.finished == false) throw PluginException("A plugin update batch is already running")
            if (offers.isEmpty() || offers.map { it.installed.pluginId }.distinct().size != offers.size) {
                throw PluginException("Select each plugin update only once")
            }
            val available = validOffers(current.offers).associateBy { it.id }
            val reviewed = offers.map { available[it.id] ?: throw PluginException("The update offer changed; check for updates again") }
            reviewed.forEach { PluginUpdatePolicy.requireEligible(it, backend.hostVersionCode, backend.androidSdk) }
            val batch = PluginUpdateBatch(UUID.randomUUID().toString(), clock(), reviewed.map(::PluginUpdateResult))
            val accepted = reviewed.map { it.id }.toSet()
            storage.write(
                current.copy(
                    offers = current.offers.filter { it.id !in accepted },
                    snoozedUntil = current.snoozedUntil + accepted.associateWith { clock() + CHECK_INTERVAL_MILLIS },
                    batch = batch
                )
            )
            batch.id
        }
        onChanged()
        return id
    }

    fun remindLater(offers: List<PluginUpdateOffer>) {
        synchronized(lock) {
            if (!backend.canManage()) return
            val record = storage.read()
            val known = record.offers.map { it.id }.toSet()
            val snoozed = offers.filter { it.id in known }.associate { it.id to clock() + CHECK_INTERVAL_MILLIS }
            storage.write(record.copy(snoozedUntil = record.snoozedUntil.filterValues { it > clock() } + snoozed))
        }
        onChanged()
    }

    fun stopRemaining(batchId: String) {
        synchronized(lock) {
            if (!backend.canManage()) throw PluginException("Plugin management requires parent access")
            val record = storage.read()
            val batch = record.batch?.takeIf { it.id == batchId && !it.finished } ?: return
            storage.write(
                record.copy(
                    batch = batch.copy(
                        stopRequested = true,
                        items = batch.items.map {
                            if (it.status == PluginUpdateStatus.PENDING) it.copy(status = PluginUpdateStatus.SKIPPED, error = "Stopped by the user") else it
                        }
                    )
                )
            )
        }
        onChanged()
    }

    fun dismissBatch(batchId: String) {
        synchronized(lock) {
            if (!backend.canManage()) return
            val record = storage.read()
            if (record.batch?.id != batchId || !record.batch.finished) return
            storage.write(record.copy(batch = null))
        }
        onChanged()
    }

    /** Returns false only when the durable batch needs to be resumed by WorkManager. */
    fun runBatch(batchId: String, stopped: () -> Boolean = { false }, onProgress: (PluginUpdateState) -> Unit = {}): Boolean {
        synchronized(lock) {
            val batch = storage.read().batch
            if (batch == null || batch.id != batchId || batch.finished) return true
            if (installingBatch != null) return false
            installingBatch = batchId
        }
        try {
            while (true) {
                if (stopped() || Thread.currentThread().isInterrupted) return false
                val item = synchronized(lock) {
                    storage.read().batch?.takeIf { it.id == batchId }?.items?.firstOrNull {
                        it.status == PluginUpdateStatus.PENDING || it.status == PluginUpdateStatus.INSTALLING
                    }
                } ?: return true
                val offer = item.offer
                val current = backend.installed().firstOrNull { it.pluginId == offer.installed.pluginId }
                if (PluginUpdatePolicy.isAlreadyInstalled(current, offer)) {
                    finishItem(batchId, item, PluginUpdateStatus.UPDATED)
                    onProgress(state())
                    continue
                }
                val blocked = synchronized(lock) {
                    when {
                        storage.read().batch?.stopRequested == true -> "Stopped by the user"
                        !canUpdate() -> "Plugin updates are no longer allowed"
                        !PluginUpdatePolicy.matchesBaseline(current, offer.installed) -> "The installed plugin changed; check for updates again"
                        !backend.approved(offer.installed, offer.source) -> "The plugin update source is no longer approved"
                        else -> null
                    }
                }
                if (blocked != null) {
                    finishItem(batchId, item, PluginUpdateStatus.SKIPPED, blocked)
                    onProgress(state())
                    continue
                }
                val failure = try {
                    PluginUpdatePolicy.requireEligible(offer, backend.hostVersionCode, backend.androidSdk)
                    synchronized(lock) {
                        // A stop requested between selecting an item and starting it wins.
                        if (storage.read().batch?.stopRequested == true) return@synchronized
                        updateItem(batchId, item.copy(status = PluginUpdateStatus.INSTALLING, error = null))
                    }
                    if (synchronized(lock) { storage.read().batch?.items?.firstOrNull { it.offer.id == offer.id }?.status != PluginUpdateStatus.INSTALLING }) continue
                    onChanged()
                    onProgress(state())
                    if (stopped() || Thread.currentThread().isInterrupted) return false
                    // The manager repeats access/source/baseline guards before networking and
                    // under its installation lock. No catalog is re-fetched after acceptance.
                    backend.install(offer)
                    null
                } catch (error: Exception) {
                    if (stopped() || Thread.currentThread().isInterrupted || error is InterruptedException) return false
                    describe(error)
                }
                // A failure writing the receipt must leave INSTALLING durable. On the next
                // attempt the installed hash recovers a completed commit without downloading.
                finishItem(batchId, item, if (failure == null) PluginUpdateStatus.UPDATED else PluginUpdateStatus.FAILED, failure)
                onProgress(state())
            }
        } finally {
            synchronized(lock) { installingBatch = null }
            onChanged()
        }
    }

    private fun finishItem(batchId: String, item: PluginUpdateResult, status: PluginUpdateStatus, error: String? = null) {
        synchronized(lock) { updateItem(batchId, item.copy(status = status, error = error)) }
        onChanged()
    }

    private fun updateItem(batchId: String, item: PluginUpdateResult) {
        val record = storage.read()
        val batch = record.batch?.takeIf { it.id == batchId } ?: return
        storage.write(record.copy(batch = batch.copy(items = batch.items.map { if (it.offer.id == item.offer.id) item else it })))
    }

    private fun validOffers(offers: List<PluginUpdateOffer>): List<PluginUpdateOffer> {
        val installed = backend.installed().associateBy { it.pluginId }
        return offers.filter { PluginUpdatePolicy.matchesBaseline(installed[it.installed.pluginId], it.installed) && backend.approved(it.installed, it.source) }
    }

    private fun canUpdate(): Boolean = backend.pluginsEnabled() && backend.canManage()

    private fun checkActive(manual: Boolean, stopped: () -> Boolean) {
        if (stopped() || Thread.currentThread().isInterrupted || !canUpdate() || !manual && !automaticChecksEnabled()) {
            throw CancellationException("Plugin update check stopped")
        }
    }

    companion object {
        val CHECK_INTERVAL_MILLIS: Long = TimeUnit.HOURS.toMillis(24)
        val RETRY_INTERVAL_MILLIS: Long = TimeUnit.MINUTES.toMillis(15)
        private const val MAX_FAILED_CHECKS = 3
        internal fun isDue(lastAttemptAt: Long, now: Long, failedCheckCount: Int = 0): Boolean = lastAttemptAt <= 0L || now < lastAttemptAt ||
            now - lastAttemptAt >= if (failedCheckCount in 1 until MAX_FAILED_CHECKS) RETRY_INTERVAL_MILLIS else CHECK_INTERVAL_MILLIS
        internal fun describe(error: Exception): String = (error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName).take(500)
    }
}
