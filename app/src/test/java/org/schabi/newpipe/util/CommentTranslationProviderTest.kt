/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.util.CommentTranslationProvider.Callback
import org.schabi.newpipe.util.CommentTranslationProvider.Failure

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23], application = Application::class)
class CommentTranslationProviderTest {
    @Test
    fun legacyVoidMethodsRemainSafeBeforeIcuAndTranslationApisExist() {
        val context = RuntimeEnvironment.getApplication()
        val availability = mutableListOf<Boolean>()
        val callback = Results()

        assertFalse(CommentTranslationProvider.isAvailableOnPlatform())
        CommentTranslationProvider.checkAvailability(context, "A comment", availability::add)
        CommentTranslationProvider.translate(context, "A comment", callback)

        assertEquals(listOf(false), availability)
        assertEquals(listOf(Failure.ON_DEVICE_UNAVAILABLE), callback.failures)
        assertTrue(callback.translations.isEmpty())
    }

    @Test
    fun unsupportedPlatformReturnsCompletedCancellableRequests() {
        val context = RuntimeEnvironment.getApplication()
        val availability = mutableListOf<Boolean>()
        val callback = Results()

        val check = CommentTranslationProvider.requestAvailability(context, "A comment", availability::add)
        val translation = CommentTranslationProvider.requestTranslation(context, "A comment", callback)

        assertTrue(check.isDisposed)
        assertTrue(translation.isDisposed)
        check.dispose()
        translation.dispose()
        assertEquals(listOf(false), availability)
        assertEquals(listOf(Failure.ON_DEVICE_UNAVAILABLE), callback.failures)
    }

    @Test
    @Config(sdk = [35])
    fun emptyTextDoesNotStartPlatformWorkOnSupportedDevices() {
        val context = RuntimeEnvironment.getApplication()
        val availability = mutableListOf<Boolean>()
        val callback = Results()

        assertTrue(CommentTranslationProvider.isAvailableOnPlatform())
        val check = CommentTranslationProvider.requestAvailability(context, " \n ", availability::add)
        val translation = CommentTranslationProvider.requestTranslation(context, " \n ", callback)

        assertTrue(check.isDisposed)
        assertTrue(translation.isDisposed)
        assertEquals(listOf(false), availability)
        assertEquals(listOf(Failure.LANGUAGE_UNDETECTED), callback.failures)
        assertTrue(callback.translations.isEmpty())
    }

    private class Results : Callback {
        val failures = mutableListOf<Failure>()
        val translations = mutableListOf<String>()

        override fun onSuccess(translatedText: String) {
            translations += translatedText
        }

        override fun onFailure(failure: Failure) {
            failures += failure
        }
    }
}
