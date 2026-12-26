package org.schabi.newpipe.local.subscription

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.local.subscription.SubscriptionFragment.Companion.JSON_MIME_TYPE
import org.schabi.newpipe.local.subscription.workers.SubscriptionExportWorker
import org.schabi.newpipe.local.subscription.workers.SubscriptionImportInput
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.streams.io.NoFileManagerSafeGuard
import org.schabi.newpipe.streams.io.StoredFileHelper

/**
 * This class has to be created in onAttach() or onCreate().
 *
 * It contains registerForActivityResult calls and those
 * calls are only allowed before a fragment/activity is created.
 */
class SubscriptionsImportExportHelper(
    val fragment: Fragment
) {
    val context: Context = fragment.requireContext()
    private var importProfileId: String? = null
    private var exportProfileId: String? = null
    private var exportFormat = SubscriptionExportWorker.Format.JSON

    init {
        fragment.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                fragment.savedStateRegistry.consumeRestoredStateForKey(STATE)?.let {
                    importProfileId = it.getString(IMPORT_PROFILE)
                    exportProfileId = it.getString(EXPORT_PROFILE)
                    exportFormat = SubscriptionExportWorker.Format.entries.firstOrNull { format -> format.name == it.getString(EXPORT_FORMAT) }
                        ?: SubscriptionExportWorker.Format.JSON
                }
                fragment.savedStateRegistry.registerSavedStateProvider(STATE) {
                    Bundle().apply {
                        putString(IMPORT_PROFILE, importProfileId)
                        putString(EXPORT_PROFILE, exportProfileId)
                        putString(EXPORT_FORMAT, exportFormat.name)
                    }
                }
            }
        })
    }

    companion object {
        private const val STATE = "subscription_transfer"
        private const val IMPORT_PROFILE = "import_profile"
        private const val EXPORT_PROFILE = "export_profile"
        private const val EXPORT_FORMAT = "export_format"
        val TAG: String =
            SubscriptionsImportExportHelper::class.java.simpleName + "@" + Integer.toHexString(
                hashCode()
            )
    }

    private val requestExportLauncher =
        fragment.registerForActivityResult(StartActivityForResult(), this::requestExportResult)
    private val requestImportLauncher =
        fragment.registerForActivityResult(StartActivityForResult()) { requestImportResult(it, podcasts = false) }
    private val requestPodcastLauncher =
        fragment.registerForActivityResult(StartActivityForResult()) { requestImportResult(it, podcasts = true) }

    private fun requestExportResult(result: ActivityResult) {
        val data = result.data?.data
        val profileId = exportProfileId
        exportProfileId = null
        if (data != null && result.resultCode == Activity.RESULT_OK) {
            SubscriptionImportScheduling.retainPermission(context, result.data)
            if (profileId == null || !SubscriptionExportWorker.schedule(context, data, exportFormat, profileId)) profileUnavailable()
        }
    }

    private fun requestImportResult(result: ActivityResult, podcasts: Boolean) {
        val data = result.data?.dataString
        val profileId = importProfileId
        importProfileId = null
        if (data != null && result.resultCode == Activity.RESULT_OK) {
            if (profileId == null || ProfileManager.getProfile(context, profileId) == null) {
                profileUnavailable()
                return
            }
            SubscriptionImportScheduling.retainPermission(context, result.data)
            val input = if (podcasts) {
                SubscriptionImportInput.InputStreamMode(ServiceList.Podcasts.serviceId, data)
            } else {
                SubscriptionImportInput.PreviousExportMode(data)
            }
            ImportConfirmationDialog.show(fragment, input, profileId)
        }
    }

    fun onExportSelected() {
        export(SubscriptionExportWorker.Format.JSON)
    }

    fun onExportPodcastsSelected() {
        export(SubscriptionExportWorker.Format.OPML)
    }

    private fun export(format: SubscriptionExportWorker.Format) {
        exportProfileId = ProfileManager.getActiveProfileId(context)
        exportFormat = format
        val date = SimpleDateFormat("yyyyMMddHHmm", Locale.ENGLISH).format(Date())
        val podcasts = format == SubscriptionExportWorker.Format.OPML
        val exportName = if (podcasts) "wizestream_podcasts_$date.opml" else "wizestream_subscriptions_$date.json"

        NoFileManagerSafeGuard.launchSafe(
            requestExportLauncher,
            StoredFileHelper.getNewSystemPicker(
                context,
                exportName,
                if (podcasts) "text/x-opml" else JSON_MIME_TYPE,
                null
            ),
            TAG,
            context
        )
    }

    fun showImportFormats() = chooseFormat(R.string.import_from, ::onImportPreviousSelected, ::onImportPodcastsSelected)

    fun showExportFormats() = chooseFormat(R.string.export_to, ::onExportSelected, ::onExportPodcastsSelected)

    private fun chooseFormat(title: Int, json: () -> Unit, opml: () -> Unit) = MaterialAlertDialogBuilder(context)
        .setTitle(title)
        .setItems(arrayOf(context.getString(R.string.subscriptions_json), context.getString(R.string.podcast_opml))) { _, which ->
            if (which == 0) json() else opml()
        }
        .setNegativeButton(R.string.cancel, null)
        .show()

    fun onImportPodcastsSelected() {
        importProfileId = ProfileManager.getActiveProfileId(context)
        // Android providers disagree on the MIME type for .opml. Validate the XML in the import worker.
        NoFileManagerSafeGuard.launchSafe(
            requestPodcastLauncher,
            StoredFileHelper.getSystemPicker(context, "*/*", null),
            TAG,
            context
        )
    }

    fun onImportPreviousSelected() {
        importProfileId = ProfileManager.getActiveProfileId(context)
        NoFileManagerSafeGuard.launchSafe(
            requestImportLauncher,
            StoredFileHelper.getSystemPicker(context, JSON_MIME_TYPE, null),
            TAG,
            context
        )
    }

    private fun profileUnavailable() {
        Toast.makeText(context, R.string.subscription_transfer_profile_unavailable, Toast.LENGTH_LONG).show()
    }
}
