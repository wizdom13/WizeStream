/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.os.Build
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import org.schabi.newpipe.R
import org.schabi.newpipe.network.ActiveProxyDiagnostics
import org.schabi.newpipe.network.AppProxySelector
import org.schabi.newpipe.network.SavedProxyActivation
import org.schabi.newpipe.network.SavedProxyEndpoint
import org.schabi.newpipe.network.SavedProxyEndpointStore
import org.schabi.newpipe.network.SavedProxyLatency
import org.schabi.newpipe.network.SocksConnectionProbe

internal object SavedProxyManagement {
    @JvmStatic
    fun attach(fragment: PreferenceFragmentCompat) {
        val entry = Preference(fragment.requireContext()).apply {
            key = "manage_saved_proxies"
            setTitle(R.string.saved_proxy_manage)
            setSummary(R.string.saved_proxy_manage_summary)
            isPersistent = false
            setOnPreferenceClickListener {
                show(fragment)
                true
            }
        }
        fragment.preferenceScreen.addPreference(entry)
        val diagnostic = Preference(fragment.requireContext()).apply {
            key = "test_active_proxy"
            setTitle(R.string.active_proxy_test_title)
            setSummary(R.string.active_proxy_test_summary)
            isPersistent = false
            setOnPreferenceClickListener {
                testActive(fragment)
                true
            }
        }
        fragment.preferenceScreen.addPreference(diagnostic)
    }

    private fun testActive(fragment: PreferenceFragmentCompat) {
        val context = fragment.requireContext()
        val app = context.applicationContext
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.active_proxy_test_title)
            .setMessage(R.string.active_proxy_test_summary)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                var result: ActiveProxyDiagnostics.Result = ActiveProxyDiagnostics.Result.NotConfigured
                work(fragment, { result = ActiveProxyDiagnostics.measure(app) }) {
                    val message = when (val measured = result) {
                        ActiveProxyDiagnostics.Result.NotConfigured -> context.getString(R.string.active_proxy_not_configured)
                        ActiveProxyDiagnostics.Result.SocksIncompatibleWithRequiredVpn -> context.getString(R.string.active_proxy_socks_require_vpn)
                        is ActiveProxyDiagnostics.Result.Measured -> latencyLabel(context, measured.latency)
                    }
                    MaterialAlertDialogBuilder(context)
                        .setTitle(R.string.active_proxy_test_title)
                        .setMessage(message)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            }.show()
    }

    private fun work(fragment: PreferenceFragmentCompat, action: () -> Unit, done: () -> Unit) {
        val activity = fragment.requireActivity()
        Thread {
            val result = runCatching(action)
            activity.runOnUiThread {
                if (!fragment.isAdded || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (result.isSuccess) done() else Toast.makeText(activity, R.string.saved_proxy_error, Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun show(fragment: PreferenceFragmentCompat, latency: Pair<String, SavedProxyLatency.Result>? = null) {
        val context = fragment.requireContext()
        val app = context.applicationContext
        val store = SavedProxyEndpointStore(app)
        var endpoints = emptyList<SavedProxyEndpoint>()
        var selected: String? = null
        work(fragment, {
            endpoints = store.read()
            selected = SavedProxyActivation.selectedId(app)
        }) {
            val labels = listOf(context.getString(R.string.saved_proxy_legacy)) + endpoints.map {
                val baseLabel = "${it.name} · ${it.protocol.name} · ${it.host}:${it.port}"
                val label = latency?.takeIf { result -> result.first == it.id }?.let { result ->
                    "$baseLabel · ${latencyLabel(context, result.second)}"
                } ?: baseLabel
                if (selected == it.id) "✓ $label" else label
            }
            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.saved_proxy_manage)
                .setItems(labels.toTypedArray()) { _, position ->
                    if (position == 0) {
                        MaterialAlertDialogBuilder(context).setMessage(R.string.saved_proxy_legacy_warning)
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(android.R.string.ok) { _, _ ->
                                work(fragment, { check(SavedProxyActivation.select(app, null)) }) { show(fragment) }
                            }.show()
                    } else {
                        actions(fragment, endpoints[position - 1], selected)
                    }
                }
                .setNeutralButton(R.string.saved_proxy_failover) { _, _ ->
                    MaterialAlertDialogBuilder(context)
                        .setTitle(R.string.saved_proxy_failover)
                        .setMessage(R.string.saved_proxy_failover_explanation)
                        .setNegativeButton(R.string.saved_proxy_failover_off) { _, _ ->
                            work(fragment, { check(SavedProxyActivation.setFailover(app, false)) }) { show(fragment) }
                        }
                        .setPositiveButton(R.string.saved_proxy_failover_on) { _, _ ->
                            work(fragment, { check(SavedProxyActivation.setFailover(app, true)) }) { show(fragment) }
                        }.show()
                }
                .setPositiveButton(R.string.saved_proxy_add) { _, _ -> add(fragment) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun actions(fragment: PreferenceFragmentCompat, endpoint: SavedProxyEndpoint, selected: String?) {
        val context = fragment.requireContext()
        val app = context.applicationContext
        val store = SavedProxyEndpointStore(app)
        val labels = mutableListOf(R.string.saved_proxy_activate, R.string.saved_proxy_test_latency, R.string.saved_proxy_rename, R.string.saved_proxy_password)
        if (selected != endpoint.id) {
            labels.add(R.string.saved_proxy_edit)
            labels.add(R.string.saved_proxy_remove)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(endpoint.name)
            .setItems(labels.map { context.getString(it) }.toTypedArray()) { _, position ->
                when (labels[position]) {
                    R.string.saved_proxy_activate -> work(fragment, { check(SavedProxyActivation.select(app, endpoint.id)) }) { show(fragment) }

                    R.string.saved_proxy_test_latency -> MaterialAlertDialogBuilder(context)
                        .setTitle(R.string.saved_proxy_test_latency)
                        .setMessage(R.string.saved_proxy_latency_explanation)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(android.R.string.ok) { _, _ ->
                            var result: SavedProxyLatency.Result = SavedProxyLatency.Result.Unavailable
                            work(fragment, {
                                check(store.read().any { it.id == endpoint.id })
                                result = SavedProxyLatency.measure(endpoint)
                                check(store.read().any { it.id == endpoint.id })
                            }) { show(fragment, endpoint.id to result) }
                        }.show()

                    R.string.saved_proxy_rename -> input(fragment, R.string.saved_proxy_rename, endpoint.name, false) { value ->
                        work(fragment, { check(store.rename(endpoint.id, value)) }) { show(fragment) }
                    }

                    R.string.saved_proxy_password -> input(fragment, R.string.saved_proxy_password, "", true) { value ->
                        work(fragment, {
                            check(SavedProxyActivation.updatePassword(app, endpoint.id, value))
                        }) { show(fragment) }
                    }

                    R.string.saved_proxy_edit -> edit(fragment, endpoint)

                    R.string.saved_proxy_remove -> MaterialAlertDialogBuilder(context)
                        .setMessage(R.string.saved_proxy_remove_confirm)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(android.R.string.ok) { _, _ ->
                            work(fragment, {
                                check(SavedProxyActivation.removeInactive(app, endpoint.id))
                            }) { show(fragment) }
                        }.show()
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun latencyLabel(context: android.content.Context, result: SavedProxyLatency.Result): String = when (result) {
        is SavedProxyLatency.Result.Connected -> context.getString(R.string.saved_proxy_latency_ms, result.millis)

        is SavedProxyLatency.Result.Socks -> when (result.outcome) {
            SocksConnectionProbe.Outcome.CONNECTED -> context.getString(R.string.active_socks_connected, result.millis)
            SocksConnectionProbe.Outcome.AUTH_REQUIRED -> context.getString(R.string.active_socks_auth)
            SocksConnectionProbe.Outcome.REJECTED -> context.getString(R.string.active_socks_rejected)
            SocksConnectionProbe.Outcome.INVALID_REPLY -> context.getString(R.string.active_socks_invalid)
        }

        SavedProxyLatency.Result.Unavailable -> context.getString(R.string.saved_proxy_latency_unavailable)
    }

    private fun field(container: LinearLayout, label: Int, type: Int, initial: String = ""): TextInputEditText {
        val layout = TextInputLayout(container.context).apply { hint = context.getString(label) }
        val edit = TextInputEditText(layout.context).apply {
            inputType = type
            setSingleLine(true)
            setText(initial)
            isSaveEnabled = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            }
        }
        layout.addView(edit)
        container.addView(layout)
        return edit
    }

    private fun form(fragment: PreferenceFragmentCompat): Pair<ScrollView, LinearLayout> {
        val context = fragment.requireContext()
        val padding = (24 * context.resources.displayMetrics.density).toInt()
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
        }
        return ScrollView(context).apply { addView(content) } to content
    }

    private fun input(fragment: PreferenceFragmentCompat, title: Int, initial: String, secret: Boolean, submit: (String) -> Unit) {
        val (scroll, content) = form(fragment)
        val edit = field(content, title, if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT, initial)
        MaterialAlertDialogBuilder(fragment.requireContext()).setTitle(title).setView(scroll)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ -> submit(edit.text.toString()) }.show()
    }

    private fun edit(fragment: PreferenceFragmentCompat, endpoint: SavedProxyEndpoint) {
        val context = fragment.requireContext()
        val app = context.applicationContext
        val protocols = SavedProxyEndpoint.Protocol.entries
        MaterialAlertDialogBuilder(context).setTitle(R.string.saved_proxy_protocol)
            .setItems(protocols.map { it.name }.toTypedArray()) { _, position ->
                val (scroll, content) = form(fragment)
                val host = field(content, R.string.saved_proxy_host, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, endpoint.host)
                val port = field(content, R.string.saved_proxy_port, InputType.TYPE_CLASS_NUMBER, endpoint.port.toString())
                val username = field(content, R.string.saved_proxy_username, InputType.TYPE_CLASS_TEXT, endpoint.username)
                MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.saved_proxy_edit)
                    .setMessage(R.string.saved_proxy_edit_warning)
                    .setView(scroll)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        val values = listOf(host, port, username).map { it.text.toString() }
                        work(fragment, {
                            check(SavedProxyActivation.editInactive(app, endpoint.id, protocols[position], values[0], values[1].toInt(), values[2]))
                        }) { show(fragment) }
                    }.show()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun add(fragment: PreferenceFragmentCompat) {
        val context = fragment.requireContext()
        val app = context.applicationContext
        val protocols = SavedProxyEndpoint.Protocol.entries
        MaterialAlertDialogBuilder(context).setTitle(R.string.saved_proxy_protocol)
            .setItems(protocols.map { it.name }.toTypedArray()) { _, position ->
                val (scroll, content) = form(fragment)
                val name = field(content, R.string.saved_proxy_name, InputType.TYPE_CLASS_TEXT)
                val host = field(content, R.string.saved_proxy_host, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
                val port = field(content, R.string.saved_proxy_port, InputType.TYPE_CLASS_NUMBER, if (position == 0) "8080" else "1080")
                val username = field(content, R.string.saved_proxy_username, InputType.TYPE_CLASS_TEXT)
                MaterialAlertDialogBuilder(context).setTitle(R.string.saved_proxy_add).setView(scroll)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        val values = listOf(name, host, port, username).map { it.text.toString() }
                        work(fragment, {
                            SavedProxyEndpointStore(app).add(values[0], protocols[position], values[1], values[2].toInt(), values[3])
                            AppProxySelector.refreshInstalled()
                        }) { show(fragment) }
                    }.show()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }
}
