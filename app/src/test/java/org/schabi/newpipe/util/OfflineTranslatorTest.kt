/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.app.Application
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import androidx.preference.PreferenceManager
import dev.davidv.translator.ITranslationCallback
import dev.davidv.translator.ITranslationService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OfflineTranslatorTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test
    fun manualConsentIsOffByDefaultAndDisabledInPrivateMode() {
        assertFalse(OfflineTranslator.enabled(app))
        OfflineTranslator.consent(app).edit().putBoolean(ProfileManager.getActiveProfileId(app), true).commit()
        assertTrue(OfflineTranslator.enabled(app))
        PreferenceManager.getDefaultSharedPreferences(app).edit().putBoolean(IncognitoMode.KEY, true).commit()
        assertFalse(OfflineTranslator.enabled(app))
    }

    @Test
    fun explicitBindingReleasesOnSuccessAndIgnoresLateResults() {
        for (cancel in listOf(true, false)) {
            val fake = LocalService()
            val observer = OfflineTranslator.request(fake, "Hello") { true }.test()
            assertTrue(fake.called.await(5, TimeUnit.SECONDS))
            assertEquals(listOf("Hello", "", ""), fake.parameters)
            if (cancel) observer.dispose()
            fake.callback.onTranslationResult("Bonjour")
            if (cancel) observer.assertEmpty() else observer.assertResult("Bonjour")
            assertEquals(1, fake.unbound)
        }
    }

    @Test
    fun invalidOrPrivateRequestsNeverBindAndMissingServiceFails() {
        val fake = LocalService()
        for (input in listOf("", " ", "a".repeat(16001))) {
            OfflineTranslator.request(fake, input) { true }.test().assertError(Exception::class.java)
        }
        OfflineTranslator.request(fake, "private") { false }.test().assertError(Exception::class.java)
        assertEquals(0, fake.bound)
        fake.installed = false
        OfflineTranslator.request(fake, "Hello") { true }.test().assertError(Exception::class.java)
        assertEquals(1, fake.unbound)
    }

    private class LocalService : ContextWrapper(RuntimeEnvironment.getApplication()) {
        var installed = true
        var bound = 0
        var unbound = 0
        val called = CountDownLatch(1)
        lateinit var callback: ITranslationCallback
        lateinit var parameters: List<String>

        override fun bindService(intent: Intent, connection: ServiceConnection, flags: Int): Boolean {
            bound++
            assertEquals(OfflineTranslator.component, intent.component)
            if (!installed) return false
            val binder = object : ITranslationService.Stub() {
                override fun translate(text: String, source: String, target: String, result: ITranslationCallback) {
                    parameters = listOf(text, source, target)
                    callback = result
                    called.countDown()
                }
            }
            connection.onServiceConnected(OfflineTranslator.component, binder)
            return true
        }

        override fun unbindService(connection: ServiceConnection) {
            unbound++
        }
    }
}
