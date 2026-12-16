/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.view.WindowManager
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

/** An explicit capture is kept in memory only; no preview is written to app cache or saved state. */
class VideoScreenshotDialog : DialogFragment() {
    private var image: Bitmap? = null
    private var options: VideoScreenshotOptions? = null
    private var profile = ""
    private var ticket = -1L
    private var imageView: ImageView? = null
    private var started = false
    private var busy = false
    private var shareAfterSave = false
    private var prefs: SharedPreferences? = null
    private val privacyListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        context?.let { if (!current(it)) dismissAllowingStateLoss() }
    }
    private val picker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK || result.data?.data == null) {
            finishUnsuccessful()
        } else {
            save(result.data?.data)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Direct actions need the fragment for its result registry and export lifecycle,
        // not a dialog window. A recreated capture never displays a blank preview.
        setShowsDialog(image != null && options?.action == "preview")
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val preview = ImageView(requireContext()).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            maxHeight = resources.displayMetrics.heightPixels / 2
            setImageBitmap(image)
        }
        imageView = preview
        return MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.video_screenshot_title)
            .setView(preview)
            .setPositiveButton(R.string.video_screenshot_save, null)
            .setNeutralButton(R.string.video_screenshot_save_share, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }

    override fun onStart() {
        super.onStart()
        val context = requireContext()
        if (image == null || options == null || !current(context)) {
            dismissAllowingStateLoss()
            return
        }
        dialog?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        (dialog as? AlertDialog)?.let { alert ->
            alert.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { begin(false) }
            alert.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { begin(true) }
        }
        prefs = PreferenceManager.getDefaultSharedPreferences(context).also {
            it.registerOnSharedPreferenceChangeListener(privacyListener)
        }
        if (!started) {
            started = true
            when (options?.action) {
                "save" -> begin(false)
                "share" -> begin(true)
            }
        }
    }

    override fun onStop() {
        prefs?.unregisterOnSharedPreferenceChangeListener(privacyListener)
        prefs = null
        super.onStop()
    }

    override fun onDestroyView() {
        imageView?.setImageDrawable(null)
        imageView = null
        image = null
        super.onDestroyView()
    }

    override fun onDestroy() {
        // A headless fragment has no preview view to release.
        image = null
        super.onDestroy()
    }

    private fun finishUnsuccessful() {
        setBusy(false)
        if (!getShowsDialog()) dismissAllowingStateLoss()
    }

    private fun current(context: Context): Boolean = IncognitoMode.isPublicSessionCurrent(context, ticket) &&
        ProfileManager.getActiveProfileId(context) == profile

    private fun setBusy(value: Boolean) {
        busy = value
        isCancelable = !value
        (dialog as? AlertDialog)?.let {
            it.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = !value
            it.getButton(AlertDialog.BUTTON_NEUTRAL)?.isEnabled = !value
            it.getButton(AlertDialog.BUTTON_NEGATIVE)?.isEnabled = !value
        }
    }

    private fun begin(share: Boolean) {
        val config = options ?: return
        if (busy) return
        if (!current(requireContext())) {
            dismissAllowingStateLoss()
            return
        }
        shareAfterSave = share
        setBusy(true)
        if (config.ask || Build.VERSION.SDK_INT < 29) {
            try {
                picker.launch(
                    Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = config.mime
                        putExtra(Intent.EXTRA_TITLE, name(config))
                    }
                )
            } catch (_: android.content.ActivityNotFoundException) {
                message(R.string.video_screenshot_save_failed)
                finishUnsuccessful()
            }
        } else {
            save(null)
        }
    }

    private fun save(document: Uri?) {
        val bitmap = image ?: return
        val config = options ?: return
        val context = requireContext().applicationContext
        val share = shareAfterSave
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                write(context, bitmap, config, document)
            }
            if (!isAdded || !current(context)) {
                dismissAllowingStateLoss()
                return@launch
            }
            setBusy(false)
            if (result == null) {
                message(R.string.video_screenshot_save_failed)
                finishUnsuccessful()
            } else {
                message(R.string.video_screenshot_saved)
                if (share) {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = config.mime
                        putExtra(Intent.EXTRA_STREAM, result)
                        clipData = ClipData.newRawUri(null, result)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try {
                        startActivity(Intent.createChooser(intent, getString(R.string.video_screenshot_title)))
                    } catch (_: android.content.ActivityNotFoundException) {
                        // The explicit save succeeded even if no share target is installed.
                    }
                }
                dismissAllowingStateLoss()
            }
        }
    }

    private fun write(context: Context, bitmap: Bitmap, config: VideoScreenshotOptions, document: Uri?): Uri? {
        val resolver = context.contentResolver
        var destination = document
        var complete = false
        try {
            if (!current(context)) return null
            if (destination == null && Build.VERSION.SDK_INT >= 29) destination = insertPicture(context, config)
            val uri = destination ?: return null
            if (!current(context)) return null
            resolver.openOutputStream(uri, "w")?.use { output ->
                if (!bitmap.compress(config.format, 95, output)) throw IOException("Image encoding failed")
            } ?: throw IOException("No output stream")
            if (!current(context)) return null
            if (document == null && Build.VERSION.SDK_INT >= 29) publishPicture(context, uri)
            complete = current(context)
            return uri.takeIf { complete }
        } catch (_: Exception) {
            return null
        } finally {
            if (!complete) {
                destination?.let { uri ->
                    runCatching {
                        if (document == null) resolver.delete(uri, null, null) else DocumentsContract.deleteDocument(resolver, uri)
                    }
                }
            }
        }
    }

    @RequiresApi(29)
    private fun insertPicture(context: Context, config: VideoScreenshotOptions): Uri? = context.contentResolver.insert(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name(config))
            put(MediaStore.Images.Media.MIME_TYPE, config.mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/WizeStream")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
    )

    @RequiresApi(29)
    private fun publishPicture(context: Context, uri: Uri) {
        check(
            context.contentResolver.update(
                uri,
                ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                },
                null,
                null
            ) == 1
        )
    }

    private fun name(config: VideoScreenshotOptions): String = "WizeStream-" + UUID.randomUUID() + "." + config.extension

    private fun message(resource: Int) {
        context?.let { Toast.makeText(it, resource, Toast.LENGTH_SHORT).show() }
    }

    companion object {
        private const val TAG = "video-screenshot-preview"

        internal fun show(manager: FragmentManager, bitmap: Bitmap, options: VideoScreenshotOptions, ticket: Long, profile: String) {
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) {
                bitmap.recycle()
                return
            }
            VideoScreenshotDialog().apply {
                image = bitmap
                this.options = options
                this.ticket = ticket
                this.profile = profile
            }.showNow(manager, TAG)
        }
    }
}
