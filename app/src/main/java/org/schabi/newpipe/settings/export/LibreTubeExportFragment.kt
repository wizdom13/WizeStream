package org.schabi.newpipe.settings.export

import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.textview.MaterialTextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

class LibreTubeExportFragment : Fragment() {
    private var pendingProfile: String? = null
    private var ticket = -1L
    private var includeHistory = false
    private var includeNotifications = false
    private var includePositions = false
    private val picker = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val profile = pendingProfile
        pendingProfile = null
        if (uri != null && profile != null) write(uri, profile, ticket)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("profile", pendingProfile)
        outState.putLong("session", ticket)
        outState.putBoolean("history", includeHistory)
        outState.putBoolean("notifications", includeNotifications)
        outState.putBoolean("positions", includePositions)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingProfile = savedInstanceState?.getString("profile")
        includeHistory = savedInstanceState?.getBoolean("history") == true
        includeNotifications = savedInstanceState?.getBoolean("notifications") == true
        includePositions = savedInstanceState?.getBoolean("positions") == true
        ticket = savedInstanceState?.getLong("session", -1L) ?: -1L
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val padding = (20 * resources.displayMetrics.density).toInt()
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }
        val profile = ProfileManager.getActiveProfile(context)
        val summary = MaterialTextView(context).apply { setText(R.string.libretube_export_summary) }
        val notice = MaterialTextView(context).apply {
            setText(R.string.libretube_export_notice)
            setPadding(0, padding, 0, padding)
        }
        val status = MaterialTextView(context).apply {
            id = R.id.libretube_export_status
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val history = MaterialCheckBox(context).apply {
            id = R.id.libretube_history_option
            setText(R.string.libretube_export_history)
        }
        val positions = MaterialCheckBox(context).apply {
            id = R.id.libretube_positions_option
            setText(R.string.libretube_export_positions)
        }
        val notifications = MaterialCheckBox(context).apply {
            setText(R.string.libretube_export_notifications)
        }
        val button = MaterialButton(context).apply {
            id = R.id.libretube_export_button
            text = getString(R.string.libretube_export_profile, profile.name)
            setOnClickListener {
                ticket = IncognitoMode.capturePublicSession(context)
                if (ticket < 0) {
                    status.setText(R.string.libretube_export_blocked)
                } else if (profile.id != ProfileManager.getActiveProfileId(context)) {
                    status.setText(R.string.libretube_export_failed)
                } else {
                    status.text = ""
                    includeHistory = history.isChecked
                    includePositions = positions.isChecked
                    includeNotifications = notifications.isChecked
                    pendingProfile = profile.id
                    picker.launch("WizeStream-LibreTube.json")
                }
            }
        }
        body.addView(summary)
        body.addView(history)
        body.addView(positions)
        body.addView(notifications)
        body.addView(notice)
        body.addView(button)
        body.addView(status)
        return ScrollView(context).apply { addView(body) }
    }

    private fun write(uri: Uri, profile: String, session: Long) {
        val context = requireContext().applicationContext
        val status = requireView().findViewById<MaterialTextView>(R.id.libretube_export_status)
        val button = requireView().findViewById<MaterialButton>(R.id.libretube_export_button)
        button.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val job = coroutineContext
                    fun checkSession() {
                        job.ensureActive()
                        check(IncognitoMode.isPublicSessionCurrent(context, session))
                        check(ProfileManager.getActiveProfileId(context) == profile)
                    }
                    checkSession()
                    val exporter = LibreTubeExporter(NewPipeDatabase.getInstance(context), profile, ::checkSession)
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use {
                        exporter.write(it, includeHistory, includePositions, includeNotifications)
                    }
                }
                status.setText(R.string.libretube_export_saved)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status.setText(R.string.libretube_export_failed)
            } finally {
                button.isEnabled = true
            }
        }
    }
}
