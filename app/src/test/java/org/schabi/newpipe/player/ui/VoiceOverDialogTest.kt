/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.app.Application
import android.graphics.RectF
import android.graphics.drawable.InsetDrawable
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import org.schabi.newpipe.R
import org.schabi.newpipe.player.voiceover.VoiceOverLanguages
import org.schabi.newpipe.player.voiceover.VoiceOverPhase
import org.schabi.newpipe.player.voiceover.VoiceOverState

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class VoiceOverDialogTest {
    @Test
    fun materialConsentUsesTheAttachedPlayerTokenAndCancelDoesNotStartARequest() {
        VoiceOverUiFixture().use { fixture ->
            VoiceOverDialog.showConfiguration(fixture.anchor, fixture.player)
            fixture.idle()
            val dialog = latest()
            assertTrue(dialog.isShowing)
            assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG, dialog.window!!.attributes.type)
            assertSame(fixture.anchor.windowToken, dialog.window!!.attributes.token)
            val surface = (dialog.window!!.decorView.background as InsetDrawable).drawable as MaterialShapeDrawable
            assertTrue(surface.shapeAppearanceModel.topLeftCornerSize.getCornerSize(RectF(0f, 0f, 400f, 400f)) > 0f)
            assertEquals(
                fixture.context.getString(R.string.voice_over_disclosure),
                dialog.findViewById<TextView>(R.id.voice_over_disclosure)!!.text.toString()
            )
            assertEquals(
                "https://www.youtube.com/watch?v=${fixture.target.video.id}",
                dialog.findViewById<TextView>(R.id.voice_over_video_url)!!.text.toString()
            )
            val sources = dialog.findViewById<MaterialAutoCompleteTextView>(R.id.voice_over_source_language)!!
            val targets = dialog.findViewById<MaterialAutoCompleteTextView>(R.id.voice_over_target_language)!!
            assertEquals(VoiceOverLanguages.sourceLanguages.size, sources.adapter.count)
            assertEquals(3, targets.adapter.count)
            assertEquals(fixture.context.getString(R.string.voice_over_detect_language), sources.text.toString())
            assertEquals(VoiceOverMenu.languageName("en"), targets.text.toString())
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            fixture.idle()
            assertFalse(dialog.isShowing)
            fixture.assertNoRequest()
        }
    }

    @Test
    fun confirmationStartsOnlyTheCapturedVideoAndSelectedLanguagesThenShowsStatus() {
        VoiceOverUiFixture().use { fixture ->
            doAnswer {
                fixture.states.value = VoiceOverState(
                    VoiceOverPhase.STARTING,
                    fixture.request.copy(sourceLanguage = "de", targetLanguage = "kk")
                )
                true
            }.`when`(fixture.voiceOver).start(fixture.target, "de", "kk")
            VoiceOverDialog.showConfiguration(fixture.anchor, fixture.player)
            fixture.idle()
            val configuration = latest()
            select(configuration, R.id.voice_over_source_language, VoiceOverLanguages.sourceLanguages.indexOf("de"))
            select(configuration, R.id.voice_over_target_language, VoiceOverLanguages.targetLanguages.indexOf("kk"))
            fixture.assertNoRequest()
            configuration.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            fixture.idle()
            verify(fixture.voiceOver).start(fixture.target, "de", "kk")
            val status = latest()
            assertNotSame(configuration, status)
            assertTrue(status.isShowing)
            assertTrue(message(status).contains(fixture.context.getString(R.string.voice_over_starting)))
            assertTrue(message(status).contains(VoiceOverMenu.languageName("kk")))
        }
    }

    @Test
    fun rejectedStaleConfirmationShowsChangedVideoMessageWithoutOpeningStatus() {
        VoiceOverUiFixture().use { fixture ->
            `when`(fixture.voiceOver.start(fixture.target, "auto", "en")).thenReturn(false)
            VoiceOverDialog.showConfiguration(fixture.anchor, fixture.player)
            fixture.idle()
            val configuration = latest()
            fixture.eligibleTarget = null
            configuration.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            fixture.idle()
            verify(fixture.voiceOver).start(fixture.target, "auto", "en")
            assertSame(configuration, latest())
            assertFalse(configuration.isShowing)
            assertEquals(fixture.context.getString(R.string.voice_over_video_changed), ShadowToast.getTextOfLatestToast())
            assertEquals(0, fixture.states.subscriptionCount.value)
        }
    }

    @Test
    fun waitingStatusUpdatesAndCancelStopsTheRequestAndReleasesItsObserver() {
        VoiceOverUiFixture().use { fixture ->
            fixture.states.value = VoiceOverState(VoiceOverPhase.STARTING, fixture.request)
            VoiceOverDialog.showStatus(fixture.anchor, fixture.player)
            fixture.idle()
            val dialog = latest()
            assertEquals(1, fixture.states.subscriptionCount.value)
            fixture.states.value = VoiceOverState(VoiceOverPhase.QUEUED, fixture.request, 60)
            fixture.idle()
            assertTrue(message(dialog).contains(fixture.context.getString(R.string.voice_over_queued)))
            assertTrue(message(dialog).contains("1:00"))
            assertEquals(fixture.context.getString(R.string.cancel), dialog.getButton(AlertDialog.BUTTON_NEGATIVE).text.toString())
            assertEquals(View.GONE, dialog.getButton(AlertDialog.BUTTON_POSITIVE).visibility)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            fixture.idle()
            verify(fixture.voiceOver).stop()
            assertFalse(dialog.isShowing)
            assertEquals(0, fixture.states.subscriptionCount.value)
        }
    }

    @Test
    fun closingStatusKeepsTranslationWhileReopeningCanStopPlayback() {
        VoiceOverUiFixture().use { fixture ->
            fixture.playbackActive = true
            fixture.states.value = VoiceOverState(VoiceOverPhase.PLAYING, fixture.request)
            VoiceOverDialog.showStatus(fixture.anchor, fixture.player)
            fixture.idle()
            val first = latest()
            first.getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
            fixture.idle()
            verify(fixture.voiceOver, never()).stop()
            assertTrue(fixture.states.value.hasSession)
            assertEquals(0, fixture.states.subscriptionCount.value)
            fixture.states.value = fixture.states.value.copy(phase = VoiceOverPhase.PAUSED)
            VoiceOverDialog.showStatus(fixture.anchor, fixture.player)
            fixture.idle()
            val reopened = latest()
            assertTrue(message(reopened).contains(fixture.context.getString(R.string.voice_over_paused)))
            assertEquals(fixture.context.getString(R.string.voice_over_stop), reopened.getButton(AlertDialog.BUTTON_NEGATIVE).text.toString())
            reopened.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            fixture.idle()
            verify(fixture.voiceOver).stop()
            assertEquals(0, fixture.states.subscriptionCount.value)
        }
    }

    @Test
    fun terminalStatesUseLocalMessagesAndRetryRequiresFreshConsent() {
        VoiceOverUiFixture().use { fixture ->
            fixture.states.value = VoiceOverState(VoiceOverPhase.NEEDS_AUDIO_UPLOAD, fixture.request)
            VoiceOverDialog.showStatus(fixture.anchor, fixture.player)
            fixture.idle()
            val status = latest()
            assertTrue(message(status).contains(fixture.context.getString(R.string.voice_over_needs_upload)))
            assertEquals(View.GONE, status.getButton(AlertDialog.BUTTON_NEGATIVE).visibility)
            assertEquals(View.VISIBLE, status.getButton(AlertDialog.BUTTON_POSITIVE).visibility)
            fixture.states.value = fixture.states.value.copy(phase = VoiceOverPhase.NEEDS_LOGIN)
            fixture.idle()
            assertTrue(message(status).contains(fixture.context.getString(R.string.voice_over_needs_login)))
            fixture.states.value = fixture.states.value.copy(phase = VoiceOverPhase.FAILED, failure = "secret-service-detail")
            fixture.idle()
            assertTrue(message(status).contains(fixture.context.getString(R.string.voice_over_provider_error)))
            assertFalse(message(status).contains("secret-service-detail"))
            status.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            fixture.idle()
            assertNotSame(status, latest())
            assertTrue(latest().isShowing)
            assertEquals(0, fixture.states.subscriptionCount.value)
            fixture.assertNoRequest()
        }
    }

    @Test
    fun detachingTheAnchorClosesStatusAndReleasesObservationWithoutStoppingTheSession() {
        VoiceOverUiFixture().use { fixture ->
            fixture.states.value = VoiceOverState(VoiceOverPhase.TRANSLATING, fixture.request)
            VoiceOverDialog.showStatus(fixture.anchor, fixture.player)
            fixture.idle()
            val dialog = latest()
            fixture.activity.get().setContentView(Button(fixture.activity.get()))
            fixture.idle()
            assertFalse(dialog.isShowing)
            assertEquals(0, fixture.states.subscriptionCount.value)
            verify(fixture.voiceOver, never()).stop()
            VoiceOverDialog.showStatus(fixture.anchor, fixture.player)
            VoiceOverDialog.showConfiguration(fixture.anchor, fixture.player)
            fixture.idle()
            assertSame(dialog, latest())
            fixture.assertNoRequest()
        }
    }

    private fun latest(): AlertDialog = ShadowDialog.getLatestDialog() as AlertDialog

    private fun message(dialog: AlertDialog): String = dialog.findViewById<TextView>(android.R.id.message)!!.text.toString()

    private fun select(dialog: AlertDialog, id: Int, position: Int) {
        val input = dialog.findViewById<MaterialAutoCompleteTextView>(id)!!
        input.setText(input.adapter.getItem(position).toString(), false)
        input.onItemClickListener!!.onItemClick(null, null, position, position.toLong())
    }
}
