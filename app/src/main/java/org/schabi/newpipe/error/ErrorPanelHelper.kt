package org.schabi.newpipe.error

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import com.jakewharton.rxbinding4.view.clicks
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.disposables.Disposable
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.ktx.animate
import org.schabi.newpipe.util.external_communication.ShareUtils
import org.schabi.newpipe.util.text.setTextWithLinks

class ErrorPanelHelper(
    private val fragment: Fragment,
    private val rootView: View,
    onRetry: Runnable?
) {
    private val context: Context = rootView.context!!

    private val errorPanelRoot: View = rootView.findViewById(R.id.error_panel)
    private val itemsList: View? = rootView.findViewById(R.id.items_list)
    private val listWasFocusable: Boolean = itemsList?.isFocusable ?: false

    // the only element that is visible by default
    private val errorTextView: TextView =
        errorPanelRoot.findViewById(R.id.error_message_view)
    private val errorServiceInfoTextView: TextView =
        errorPanelRoot.findViewById(R.id.error_message_service_info_view)
    private val errorServiceExplanationTextView: TextView =
        errorPanelRoot.findViewById(R.id.error_message_service_explanation_view)
    private val errorActionButton: Button =
        errorPanelRoot.findViewById(R.id.error_action_button)
    private val errorRetryButton: Button =
        errorPanelRoot.findViewById(R.id.error_retry_button)
    private val errorOpenInBrowserButton: Button =
        errorPanelRoot.findViewById(R.id.error_open_in_browser)

    private var errorDisposable: Disposable? = null
    private var retryShouldBeShown: Boolean = (onRetry != null)

    init {
        if (onRetry != null) {
            errorDisposable = errorRetryButton.clicks()
                .debounce(300, TimeUnit.MILLISECONDS)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe { onRetry.run() }
        }
    }

    private fun ensureDefaultVisibility() {
        errorPanelRoot.findViewById<View>(R.id.error_direct_retry).isVisible = false
        errorTextView.isVisible = true

        errorServiceInfoTextView.isVisible = false
        errorServiceExplanationTextView.isVisible = false
        errorActionButton.isVisible = false
        errorRetryButton.isVisible = false
        errorOpenInBrowserButton.isVisible = false
    }

    fun showError(errorInfo: ErrorInfo) {
        ensureDefaultVisibility()
        errorTextView.setTextWithLinks(errorInfo.getMessage(context))

        if (errorInfo.recaptchaUrl != null) {
            showAndSetErrorButtonAction(R.string.recaptcha_solve) {
                // Starting ReCaptcha Challenge Activity
                val intent = Intent(context, ReCaptchaActivity::class.java)
                intent.putExtra(ReCaptchaActivity.RECAPTCHA_URL_EXTRA, errorInfo.recaptchaUrl)
                fragment.startActivityForResult(intent, ReCaptchaActivity.RECAPTCHA_REQUEST)
                errorActionButton.setOnClickListener(null)
            }
        } else if (errorInfo.isReportable) {
            showAndSetErrorButtonAction(R.string.error_snackbar_action) {
                ErrorUtil.openActivity(context, errorInfo)
            }
        }

        errorInfo.youtubeWatchUrl()?.let { url ->
            showAndSetErrorButtonAction(R.string.watch_on_youtube) {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage("com.google.android.youtube")
                try {
                    fragment.startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    ShareUtils.openUrlInBrowser(context, url)
                } catch (_: SecurityException) {
                    ShareUtils.openUrlInBrowser(context, url)
                }
            }
        }

        if (errorInfo.isRetryable) {
            errorRetryButton.isVisible = retryShouldBeShown
        }

        if (errorInfo.openInBrowserUrl != null) {
            errorOpenInBrowserButton.isVisible = true
            errorOpenInBrowserButton.setOnClickListener {
                ShareUtils.openUrlInBrowser(context, errorInfo.openInBrowserUrl)
            }
        }

        val directRetry = errorPanelRoot.findViewById<Button>(R.id.error_direct_retry)
        val serviceId = errorInfo.serviceId ?: -1
        val videoUrl = errorInfo.openInBrowserUrl ?: errorInfo.request
        if (errorInfo.userAction == UserAction.REQUESTED_STREAM && InvidiousDirectRetry.isAvailable(serviceId, videoUrl)) {
            directRetry.isVisible = true
            directRetry.setOnClickListener {
                fragment.activity?.let { InvidiousDirectRetry.confirm(it, serviceId, videoUrl, null) }
            }
        }

        setRootVisible()
    }

    /**
     * Shows the errorButtonAction, sets a text into it and sets the click listener.
     */
    private fun showAndSetErrorButtonAction(
        @StringRes resid: Int,
        listener: View.OnClickListener
    ) {
        errorActionButton.isVisible = true
        errorActionButton.setText(resid)
        errorActionButton.setOnClickListener(listener)
    }

    fun showTextError(errorString: String) {
        ensureDefaultVisibility()

        errorTextView.setTextWithLinks(errorString)

        setRootVisible()
    }

    private fun setRootVisible() {
        val button = firstVisibleErrorButton()
        if (button != null) {
            itemsList?.isFocusable = false
        }
        errorPanelRoot.animate(true, 300)
        if (fragment.isResumed) {
            button?.requestFocus()
        }
    }

    private fun firstVisibleErrorButton(): Button? = when {
        errorActionButton.isVisible -> errorActionButton
        errorRetryButton.isVisible -> errorRetryButton
        errorOpenInBrowserButton.isVisible -> errorOpenInBrowserButton
        else -> null
    }

    fun hide() {
        errorActionButton.setOnClickListener(null)
        itemsList?.isFocusable = listWasFocusable
        errorPanelRoot.animate(false, 150)
    }

    fun isVisible(): Boolean {
        return errorPanelRoot.isVisible
    }

    fun dispose() {
        errorActionButton.setOnClickListener(null)
        errorRetryButton.setOnClickListener(null)
        errorOpenInBrowserButton.setOnClickListener(null)
        errorPanelRoot.findViewById<Button>(R.id.error_direct_retry).setOnClickListener(null)
        itemsList?.isFocusable = listWasFocusable
        errorDisposable?.dispose()
        errorDisposable = null
    }

    companion object {
        val TAG: String = ErrorPanelHelper::class.simpleName!!
        val DEBUG: Boolean = MainActivity.DEBUG
    }
}
