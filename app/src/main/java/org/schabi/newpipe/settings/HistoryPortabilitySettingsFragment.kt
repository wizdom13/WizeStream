/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.SwitchPreferenceCompat
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.settings.export.HistoryArchiveWorker
import org.schabi.newpipe.settings.export.HistoryImportPreviewDialog
import org.schabi.newpipe.settings.export.HistoryImportStaging
import org.schabi.newpipe.settings.export.HistoryTransferFilter

class HistoryPortabilitySettingsFragment : BasePreferenceFragment() {
    private var selectedProfile: String? = null
    private var selectedFilter: String? = null
    private var filter = HistoryTransferFilter()
    private var workId: UUID? = null
    private var picking = false
    private var processing = false
    private var handledPreview: String? = null
    private var previewData: Data? = null
    private val jsonExport = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> enqueue(uri, "json") }
    private val csvExport = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri -> enqueue(uri, "csv") }
    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> enqueue(uri, "preview") }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        selectedProfile = savedInstanceState?.getString("profile")
        selectedFilter = savedInstanceState?.getString("selectedFilter")
        filter = savedInstanceState?.getString("filter")?.let(HistoryTransferFilter::decode) ?: HistoryTransferFilter()
        workId = savedInstanceState?.getString("work")?.let(UUID::fromString)
        picking = savedInstanceState?.getBoolean("picking") ?: false
        handledPreview = savedInstanceState?.getString("handledPreview")
        processing = workId != null
        addPreferencesFromResourceRegistry()
        addFilters()
        findPreference<Preference>("history_export_json")!!.setOnPreferenceClickListener {
            captureSelection()
            jsonExport.launch("WizeStream-history.json")
            true
        }
        findPreference<Preference>("history_export_csv")!!.setOnPreferenceClickListener {
            captureSelection()
            csvExport.launch("WizeStream-history.csv")
            true
        }
        findPreference<Preference>("history_import_json")!!.setOnPreferenceClickListener {
            captureSelection()
            importFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            true
        }
        findPreference<Preference>("history_transfer_cancel")!!.setOnPreferenceClickListener {
            workId?.let { WorkManager.getInstance(requireContext()).cancelWorkById(it) }
            true
        }
        childFragmentManager.setFragmentResultListener(HistoryImportPreviewDialog.RESULT, this) { _, result ->
            val token = result.getString("preview") ?: return@setFragmentResultListener
            handledPreview = token
            previewData = null
            workId = null
            if (result.getBoolean("confirmed")) {
                launchWork(
                    workDataOf(
                        "action" to "import",
                        "preview" to token,
                        "profile" to result.getString("profile"),
                        "omitConflicts" to result.getBoolean("omitConflicts")
                    )
                )
            } else {
                val staging = HistoryImportStaging(requireContext())
                lifecycleScope.launch(Dispatchers.IO) { runCatching { staging.delete(token) } }
                processing = false
                findPreference<Preference>("history_transfer_status")?.setSummary(R.string.history_transfer_cancelled)
                updateEnabled()
            }
        }
        updateEnabled()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        observeWork()
    }

    override fun onResume() {
        super.onResume()
        showPreview()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("profile", selectedProfile)
        outState.putString("selectedFilter", selectedFilter)
        outState.putString("filter", filter.encode())
        outState.putString("work", workId?.toString())
        outState.putBoolean("picking", picking)
        outState.putString("handledPreview", handledPreview)
    }

    private fun captureSelection() {
        selectedProfile = ProfileManager.getActiveProfileId(requireContext())
        selectedFilter = filter.encode()
        picking = true
        updateEnabled()
    }

    private fun enqueue(uri: Uri?, action: String) {
        picking = false
        if (uri == null) {
            updateEnabled()
            return
        }
        val profile = selectedProfile ?: return
        val flags = if (action == "preview") Intent.FLAG_GRANT_READ_URI_PERMISSION else Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            requireContext().contentResolver.takePersistableUriPermission(uri, flags)
        } catch (_: SecurityException) {
            // Preview stages the input privately; a provider may grant only temporary access.
        }
        launchWork(workDataOf("uri" to uri.toString(), "profile" to profile, "filter" to selectedFilter, "action" to action))
    }

    private fun launchWork(data: Data) {
        val request = OneTimeWorkRequestBuilder<HistoryArchiveWorker>().setInputData(data).build()
        workId = request.id
        processing = true
        updateEnabled()
        WorkManager.getInstance(requireContext()).enqueue(request)
        if (view != null) observeWork()
    }

    private fun observeWork() {
        val id = workId ?: return
        WorkManager.getInstance(requireContext()).getWorkInfoByIdLiveData(id).observe(viewLifecycleOwner) { work ->
            if (work == null || id != workId) return@observe
            processing = !work.state.isFinished
            val token = work.outputData.getString("preview")
            if (work.state == WorkInfo.State.SUCCEEDED && token != null && token != handledPreview) {
                previewData = work.outputData
                findPreference<Preference>("history_transfer_status")?.setSummary(R.string.history_import_review_ready)
                showPreview()
            } else {
                findPreference<Preference>("history_transfer_status")?.summary = when {
                    !work.state.isFinished -> getString(R.string.history_transfer_running)
                    work.state == WorkInfo.State.SUCCEEDED -> getString(R.string.history_transfer_complete, work.outputData.getInt("count", 0))
                    work.state == WorkInfo.State.CANCELLED -> getString(R.string.history_transfer_cancelled)
                    else -> getString(R.string.history_transfer_failed, work.outputData.getString("error").orEmpty())
                }
            }
            updateEnabled()
        }
    }

    private fun showPreview() {
        val data = previewData ?: return
        if (!isResumed || childFragmentManager.isStateSaved || childFragmentManager.findFragmentByTag(HistoryImportPreviewDialog.TAG) != null) return
        HistoryImportPreviewDialog.create(data).showNow(childFragmentManager, HistoryImportPreviewDialog.TAG)
    }

    private fun updateEnabled() {
        val available = !processing && !picking && previewData == null
        listOf("history_export_json", "history_export_csv", "history_import_json", "history_transfer_filters").forEach {
            findPreference<Preference>(it)?.isEnabled = available
        }
        findPreference<Preference>("history_transfer_cancel")?.isVisible = processing
    }

    private fun addFilters() {
        val context = requireContext()
        val category = findPreference<PreferenceCategory>("history_transfer_filters")!!
        fun toggle(keyName: String, label: Int, initial: Boolean, update: (Boolean) -> HistoryTransferFilter) {
            category.addPreference(
                SwitchPreferenceCompat(context).apply {
                    key = keyName
                    isPersistent = false
                    setTitle(label)
                    isChecked = initial
                    setOnPreferenceChangeListener { _, value -> changeFilter(update(value as Boolean)) }
                }
            )
        }
        toggle("history_filter_watches", R.string.enable_watch_history_title, filter.watches) { filter.copy(watches = it) }
        toggle("history_filter_searches", R.string.enable_search_history_title, filter.searches) { filter.copy(searches = it) }
        fun datePreference(keyName: String, label: Int, end: Boolean) {
            category.addPreference(
                EditTextPreference(context).apply {
                    key = keyName
                    isPersistent = false
                    setTitle(label)
                    setDialogMessage(R.string.history_filter_date_help)
                    text = (if (end) filter.untilEpochMillis?.minus(1) else filter.fromEpochMillis)?.let {
                        Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate().toString()
                    }.orEmpty()
                    summaryProvider = EditTextPreference.SimpleSummaryProvider.getInstance()
                    setOnBindEditTextListener { it.inputType = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE }
                    setOnPreferenceChangeListener { _, value ->
                        runCatching {
                            val date = HistoryTransferFilter.dateBoundary(value as String, inclusiveEnd = end)
                            if (end) filter.copy(untilEpochMillis = date) else filter.copy(fromEpochMillis = date)
                        }.fold(::changeFilter) {
                            Toast.makeText(context, R.string.history_filter_invalid_date, Toast.LENGTH_LONG).show()
                            false
                        }
                    }
                }
            )
        }
        datePreference("history_filter_from", R.string.history_filter_from, false)
        datePreference("history_filter_until", R.string.history_filter_until, true)
        val services = listOf(
            "*" to getString(R.string.subscription_service_all),
            "-1" to getString(R.string.local_media),
            "-2" to getString(R.string.live_radio),
            "-3" to getString(R.string.live_tv)
        ) + ServiceList.all().map { it.serviceId.toString() to it.serviceInfo.name }
        category.addPreference(
            ListPreference(context).apply {
                key = "history_filter_service"
                isPersistent = false
                setTitle(R.string.history_filter_service)
                entries = services.map { it.second }.toTypedArray()
                entryValues = services.map { it.first }.toTypedArray()
                value = filter.serviceId?.toString() ?: "*"
                summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                setOnPreferenceChangeListener { _, value -> changeFilter(filter.copy(serviceId = (value as String).takeUnless { it == "*" }?.toInt())) }
            }
        )
        fun multiSelect(keyName: String, label: Int, choices: List<Pair<String, Int>>, current: Set<String>, update: (Set<String>) -> HistoryTransferFilter) {
            category.addPreference(
                MultiSelectListPreference(context).apply {
                    key = keyName
                    isPersistent = false
                    setTitle(label)
                    entries = choices.map { getString(it.second) }.toTypedArray()
                    entryValues = choices.map { it.first }.toTypedArray()
                    values = current
                    fun describe(selected: Set<String>) = choices.filter { it.first in selected }.joinToString(", ") { getString(it.second) }.ifEmpty { getString(R.string.none) }
                    summary = describe(current)
                    setOnPreferenceChangeListener { _, value ->
                        @Suppress("UNCHECKED_CAST")
                        val selected = value as Set<String>
                        changeFilter(update(selected)).also { accepted -> if (accepted) summary = describe(selected) }
                    }
                }
            )
        }
        multiSelect(
            "history_filter_sources",
            R.string.history_filter_sources,
            listOf("REMOTE" to R.string.history_filter_remote, "LOCAL" to R.string.local_media, "RADIO" to R.string.live_radio, "LIVE_TV" to R.string.live_tv),
            filter.sourceTypes
        ) { filter.copy(sourceTypes = it) }
        multiSelect(
            "history_filter_categories",
            R.string.history_filter_categories,
            listOf("TRACKS" to R.string.channel_tab_tracks, "PODCASTS" to R.string.channel_tab_podcasts, "COURSES" to R.string.channel_tab_courses),
            filter.categories
        ) { filter.copy(categories = it) }
        toggle("history_filter_unknown", R.string.history_filter_unknown, filter.includeUnknownCategory) { filter.copy(includeUnknownCategory = it) }
    }

    private fun changeFilter(next: HistoryTransferFilter): Boolean = runCatching { next.validate() }.fold(
        onSuccess = {
            filter = next
            true
        },
        onFailure = {
            Toast.makeText(requireContext(), R.string.history_filter_invalid, Toast.LENGTH_LONG).show()
            false
        }
    )
}
