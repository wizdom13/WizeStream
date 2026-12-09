/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.app.Activity
import android.app.Application
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.preference.PreferenceManager
import java.util.WeakHashMap

/** Activity windows remain protected in Recents until incognito is explicitly disabled. */
internal class IncognitoActivityPrivacy(private val app: Application) : Application.ActivityLifecycleCallbacks {
    private val preferences = PreferenceManager.getDefaultSharedPreferences(app)
    private val activities = mutableMapOf<Activity, Protection>()
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == IncognitoMode.KEY) {
            activities.values.toList().forEach { it.update(IncognitoMode.isEnabled(preferences)) }
        }
    }

    init {
        app.registerActivityLifecycleCallbacks(this)
        preferences.registerOnSharedPreferenceChangeListener(listener)
    }

    private fun update(activity: Activity) {
        activities.getOrPut(activity) { Protection(activity) }.update(IncognitoMode.isEnabled(preferences))
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = update(activity)
    override fun onActivityStarted(activity: Activity) = update(activity)
    override fun onActivityResumed(activity: Activity) = update(activity)
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) {
        activities.remove(activity)?.close()
    }

    internal fun close() {
        app.unregisterActivityLifecycleCallbacks(this)
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
        activities.values.forEach(Protection::close)
        activities.clear()
    }

    private class Protection(private val activity: Activity) {
        private val window = activity.window
        private val observer = window.decorView.viewTreeObserver
        private var secureOwned = false
        private var enabled = false
        private var previousAutofillMode: Int? = null
        private val protectedFields = WeakHashMap<EditText, Unit>()
        private val focusListener = ViewTreeObserver.OnGlobalFocusChangeListener { _, newFocus ->
            if (enabled && newFocus is EditText) protectField(newFocus)
        }

        init {
            observer.addOnGlobalFocusChangeListener(focusListener)
        }

        fun update(value: Boolean) {
            enabled = value
            if (value) {
                if (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE == 0) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    secureOwned = true
                }
                protectAutofill()
                (window.decorView.findFocus() as? EditText)?.let(::protectField)
            } else {
                if (secureOwned) {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    secureOwned = false
                }
                restoreAutofill()
                restoreFields()
            }
        }

        private fun protectAutofill() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val root = window.decorView
            if (previousAutofillMode == null &&
                root.importantForAutofill != View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            ) {
                previousAutofillMode = root.importantForAutofill
                root.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            }
        }

        private fun restoreAutofill() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            previousAutofillMode?.let {
                val root = window.decorView
                if (root.importantForAutofill == View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS) {
                    root.importantForAutofill = it
                }
            }
            previousAutofillMode = null
        }

        private fun protectField(field: EditText) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val flag = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            if (field.imeOptions and flag != 0) return
            protectedFields[field] = Unit
            field.imeOptions = field.imeOptions or flag
            restartInput(field)
        }

        private fun restoreFields() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val flag = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            protectedFields.keys.toList().forEach { field ->
                field.imeOptions = field.imeOptions and flag.inv()
                restartInput(field)
            }
            protectedFields.clear()
        }

        private fun restartInput(field: EditText) {
            if (field.isFocused && field.isAttachedToWindow) {
                activity.getSystemService(InputMethodManager::class.java)?.restartInput(field)
            }
        }

        fun close() {
            update(false)
            val currentObserver = if (observer.isAlive) observer else window.decorView.viewTreeObserver
            if (currentObserver.isAlive) currentObserver.removeOnGlobalFocusChangeListener(focusListener)
        }
    }
}
