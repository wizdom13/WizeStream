/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.widget.Toast
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.davidv.translator.ErrorType
import dev.davidv.translator.ITranslationCallback
import dev.davidv.translator.ITranslationService
import dev.davidv.translator.TranslationError
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.CommentTranslationProvider.Callback
import org.schabi.newpipe.util.CommentTranslationProvider.Failure

/** Opt-in, manual translations only. Never bind or disclose text while rendering a list. */
object OfflineTranslator {
    private const val PACKAGE = "dev.davidv.translator"
    internal val component = ComponentName(PACKAGE, "$PACKAGE.AidlTranslationService")
    private fun intent() = Intent("$PACKAGE.ITranslationService").setComponent(component)

    internal fun consent(context: Context) = context.getSharedPreferences("offline_translation_consent", Context.MODE_PRIVATE)

    @JvmStatic
    fun enabled(context: Context): Boolean {
        val settings = consent(context)
        return settings.all.isNotEmpty() && settings.getBoolean(ProfileManager.getActiveProfileId(context), false) &&
            !IncognitoMode.isEnabled(context)
    }

    @JvmStatic
    fun accepts(text: String): Boolean = text.isNotBlank() && text.length <= 16_000

    @JvmStatic
    fun bind(fragment: PreferenceFragmentCompat) {
        val key = fragment.getString(R.string.external_translator_key)
        val row = fragment.findPreference<SwitchPreferenceCompat>(key) ?: return
        val context = row.context
        val profile = ProfileManager.getActiveProfileId(context)
        row.isChecked = consent(context).getBoolean(profile, false)
        row.setOnPreferenceChangeListener { _, value ->
            if (value != true) {
                consent(context).edit().remove(profile).apply()
                true
            } else {
                val service = context.packageManager.resolveService(intent(), 0)?.serviceInfo
                if (service?.exported == true && service.enabled && service.packageName == PACKAGE) {
                    MaterialAlertDialogBuilder(context)
                        .setTitle(R.string.external_translator_title)
                        .setMessage(R.string.external_translator_consent)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(android.R.string.ok) { _, _ ->
                            if (fragment.isAdded && profile == ProfileManager.getActiveProfileId(context)) {
                                consent(context).edit().putBoolean(profile, true).apply()
                                row.isChecked = true
                            }
                        }.show()
                } else {
                    Toast.makeText(context, R.string.external_translator_missing, Toast.LENGTH_LONG).show()
                }
                false
            }
        }
    }

    private class Failed(val reason: Failure) : Exception()

    @JvmStatic
    fun translate(context: Context, text: String, callback: Callback): Disposable {
        val app = context.applicationContext
        val profile = ProfileManager.getActiveProfileId(app)
        val ticket = IncognitoMode.capturePublicSession(app)
        fun current() = IncognitoMode.isPublicSessionCurrent(app, ticket) &&
            profile == ProfileManager.getActiveProfileId(app) && enabled(app)
        return request(app, text, ::current)
            .timeout(30, TimeUnit.SECONDS)
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ result ->
                if (current()) callback.onSuccess(result) else callback.onFailure(Failure.ON_DEVICE_UNAVAILABLE)
            }, { error ->
                callback.onFailure((error as? Failed)?.reason ?: Failure.TRANSLATION_FAILED)
            })
    }

    internal fun request(app: Context, text: String, current: () -> Boolean): Single<String> = Single.create { emitter ->
        fun fail(reason: Failure = Failure.ON_DEVICE_UNAVAILABLE) {
            emitter.tryOnError(Failed(reason))
        }
        if (!accepts(text) || !current()) {
            fail()
            return@create
        }
        val result = object : ITranslationCallback.Stub() {
            override fun onTranslationResult(translated: String?) {
                if (translated.isNullOrBlank() || translated.length > 64_000) {
                    fail(Failure.TRANSLATION_FAILED)
                } else {
                    emitter.onSuccess(translated)
                }
            }

            override fun onTranslationError(error: TranslationError?) {
                when (error?.type) {
                    ErrorType.COULD_NOT_DETECT_LANGUAGE -> fail(Failure.LANGUAGE_UNDETECTED)
                    ErrorType.DETECTED_BUT_UNAVAILABLE -> fail()
                    else -> fail(Failure.TRANSLATION_FAILED)
                }
            }
        }
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                Schedulers.io().scheduleDirect {
                    if (emitter.isDisposed) return@scheduleDirect
                    if (name != component || !current()) {
                        fail()
                        return@scheduleDirect
                    }
                    try {
                        // Empty codes request detection and the provider's configured target.
                        ITranslationService.Stub.asInterface(binder).translate(text, "", "", result)
                    } catch (_: Exception) {
                        fail()
                    }
                }
            }

            override fun onServiceDisconnected(name: ComponentName) = fail()
            override fun onNullBinding(name: ComponentName) = fail()
            override fun onBindingDied(name: ComponentName) = fail()
        }
        try {
            val bound = app.bindService(intent(), connection, Context.BIND_AUTO_CREATE)
            // The service has no per-request cancellation method. Release the connection
            // on completion, timeout or disposal and suppress any late callback.
            emitter.setCancellable { runCatching { app.unbindService(connection) } }
            if (!bound) fail()
        } catch (_: SecurityException) {
            fail()
        }
    }
}
