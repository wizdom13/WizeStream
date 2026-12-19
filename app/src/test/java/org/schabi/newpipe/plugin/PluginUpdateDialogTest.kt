/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceManager
import androidx.work.impl.WorkManagerImpl
import com.google.android.material.checkbox.MaterialCheckBox
import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Optional
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.bouncycastle.util.encoders.Base64
import org.bouncycastle.util.encoders.Hex
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.plugin.PluginRepository
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.helper.PlayerHolder
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

/** Real reviewed state and dialog actions, with only background work scheduling intercepted. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@SuppressLint("RestrictedApi") // WorkManager's test delegate prevents real workers from starting.
class PluginUpdateDialogTest {
    private lateinit var context: Context
    private lateinit var controller: ActivityController<TestActivity>
    private lateinit var previousPreferences: Map<SharedPreferences, Map<String, *>>
    private lateinit var previousPackages: Set<String>
    private lateinit var workManager: WorkManagerImpl
    private var previousWorkManager: WorkManagerImpl? = null
    private var workDelegateInstalled = false
    private lateinit var offers: List<PluginUpdateOffer>
    private lateinit var packages: Map<String, SignedPackage>
    private val activity get() = controller.get()
    private val store get() = PluginUpdateStore(context)

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        previousPreferences = listOf(
            PreferenceManager.getDefaultSharedPreferences(context),
            context.getSharedPreferences("plugins", Context.MODE_PRIVATE),
            context.getSharedPreferences("plugin_updates", Context.MODE_PRIVATE),
            context.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE)
        ).associateWith { it.all.toMap() }
        previousPackages = File(context.filesDir, "plugins").listFiles().orEmpty().mapTo(mutableSetOf()) { it.name }
        previousPreferences.keys.forEach { it.edit().clear().commit() }
        KidsMode.lock()
        PluginManager.setEnabled(context, true)
        PluginManager.addRepository(context, CATALOG)
        workManager = Mockito.mock(WorkManagerImpl::class.java)
        previousWorkManager = WorkManagerImpl.getInstance()
        WorkManagerImpl.setDelegate(workManager)
        workDelegateInstalled = true
        PluginUpdateCoordinator.setNotificationHook { _, _ -> }

        val identities = listOf("org.example.review.first" to "First plugin", "org.example.review.second" to "Second plugin")
        for ((id, name) in identities) {
            val original = signedPackage(id, name, 1)
            PluginManager.installDownloaded(context, CATALOG, original.entry, original.bytes)
        }
        packages = identities.associate { (id, name) -> id to signedPackage(id, name, 2) }
        offers = PluginManager.getInstalled(context).map { installed ->
            val source = PluginManager.getApprovedUpdateSources(context, installed).single { it.source.catalogUrl == CATALOG }
            PluginUpdateOffer(installed, source, CATALOG, packages.getValue(installed.pluginId).entry)
        }
        store.write(PluginUpdateRecord(automaticChecks = true, offers = offers))
        controller = Robolectric.buildActivity(TestActivity::class.java).setup().visible()
    }

    @After
    fun tearDown() {
        try {
            if (::controller.isInitialized) controller.pause().stop().destroy()
            PluginUpdateCoordinator.setNotificationHook(null)
            KidsMode.lock()
            File(context.filesDir, "plugins").listFiles().orEmpty().filter { it.name !in previousPackages }.forEach { it.delete() }
            previousPreferences.forEach { (preferences, values) -> restorePreferences(preferences, values) }
        } finally {
            if (workDelegateInstalled) WorkManagerImpl.setDelegate(previousWorkManager)
        }
    }

    @Test
    fun reviewAcceptsOnlyCheckedOffersAndDoesNotInstallBeforeTheAcceptedWorkerRuns() {
        val dialog = showReview()
        val checkboxes = checkboxes(dialog)
        val status = requireNotNull(dialog.findViewById<TextView>(R.id.plugin_update_status))
        assertTrue(status.text.contains(context.getString(R.string.plugin_updates_prompt)))
        assertTrue(status.text.contains("F-Droid"))
        assertTrue(dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled)
        assertEquals(2, checkboxes.size)
        assertTrue(checkboxes.all { it.isChecked })
        assertTrue(checkboxes.first().text.contains("First plugin"))
        assertTrue(checkboxes.first().text.contains(context.getString(R.string.plugin_updates_versions, "1.0", "2.0")))
        assertTrue(checkboxes.first().text.contains(CATALOG))
        checkboxes.forEach { it.performClick() }
        assertFalse(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled)
        checkboxes.last().performClick()
        assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled)
        assertNull(store.read().batch)
        Mockito.verifyNoInteractions(workManager)

        click(dialog, AlertDialog.BUTTON_POSITIVE)
        val batch = requireNotNull(store.read().batch)
        assertEquals(listOf(offers.last().id), batch.items.map { it.offer.id })
        assertEquals(listOf(PluginUpdateStatus.PENDING), batch.items.map { it.status })
        assertEquals(listOf(1, 1), PluginManager.getInstalled(context).map { it.versionCode })
        assertEquals(1, Mockito.mockingDetails(workManager).invocations.count { it.method.name == "enqueueUniqueWork" })
        assertTrue(dialog.isShowing)
    }

    @Test
    fun existingPluginOfferCanBeReviewedAndAcceptedWithoutAnotherCheck() {
        val dialog = showReview(pluginId = offers.first().installed.pluginId)
        assertEquals(1, checkboxes(dialog).size)
        assertTrue(checkboxes(dialog).single().isChecked)
        assertNull(store.read().manualCheckId)
        Mockito.verifyNoInteractions(workManager)

        click(dialog, AlertDialog.BUTTON_POSITIVE)
        assertEquals(listOf(offers.first().id), requireNotNull(store.read().batch).items.map { it.offer.id })
        assertNull(store.read().manualCheckId)
        assertEquals(1, Mockito.mockingDetails(workManager).invocations.count { it.method.name == "enqueueUniqueWork" })
    }

    @Test
    fun refreshedOffersAreSelectedWithoutOverridingAnUnchangedDeselection() {
        store.write(store.read().copy(offers = listOf(offers.first())))
        val dialog = showReview()
        checkboxes(dialog).single().performClick()
        assertFalse(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled)
        store.write(store.read().copy(offers = offers))
        PluginUpdateCoordinator.refresh(context)
        assertEquals(listOf(false, true), checkboxes(dialog).map { it.isChecked })
        assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled)
        assertNull(store.read().batch)
        Mockito.verifyNoInteractions(workManager)
    }

    @Test
    fun emptyReviewProvidesAnEnabledManualCheckInsteadOfAnUnusableUpdateAction() {
        store.write(store.read().copy(offers = emptyList(), automaticChecks = false))
        val dialog = showReview()
        val action = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        assertEquals(context.getString(R.string.plugin_updates_check_now), action.text.toString())
        assertTrue(action.isEnabled)
        assertTrue(checkboxes(dialog).isEmpty())
        assertNull(store.read().batch)
        Mockito.verifyNoInteractions(workManager)
    }

    @Test
    fun recreationPreservesAnUncheckedOfferWithoutAcceptingOrSchedulingUpdates() {
        val original = showReview()
        checkboxes(original).first().performClick()
        assertFalse(checkboxes(original).first().isChecked)
        assertTrue(checkboxes(original).last().isChecked)

        controller.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        val restored = activity.supportFragmentManager.findFragmentByTag(PluginUpdateDialogFragment.TAG) as PluginUpdateDialogFragment
        val dialog = restored.requireDialog() as AlertDialog
        assertTrue(dialog.isShowing)
        assertEquals(listOf(false, true), checkboxes(dialog).map { it.isChecked })
        assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled)
        assertNull(store.read().batch)
        assertEquals(listOf(1, 1), PluginManager.getInstalled(context).map { it.versionCode })
        Mockito.verifyNoInteractions(workManager)
    }

    @Test
    fun foregroundPromptOpensNormallyButDefersForPreparingPlaybackFullscreenAndExternalIntents() {
        val now = System.currentTimeMillis()
        store.write(store.read().copy(lastAttemptAt = now, lastCheckedAt = now))
        activity.intent = Intent(Intent.ACTION_MAIN)
        controller.windowFocusChanged(true)
        assertTrue(activity.hasWindowFocus())
        val holder = Mockito.mock(PlayerHolder::class.java)
        Mockito.`when`(holder.player).thenReturn(Optional.empty())
        Mockito.mockStatic(PlayerHolder::class.java).use { playerClass ->
            playerClass.`when`<PlayerHolder> { PlayerHolder.getInstance() }.thenReturn(holder)
            val prompt = PluginUpdatePromptController(activity)
            prompt.maybeShow()
            activity.supportFragmentManager.executePendingTransactions()
            shadowOf(Looper.getMainLooper()).idle()
            val normal = activity.supportFragmentManager.findFragmentByTag(PluginUpdateDialogFragment.TAG) as PluginUpdateDialogFragment
            assertTrue(normal.requireDialog().isShowing)
            normal.dismiss()
            activity.supportFragmentManager.executePendingTransactions()
            shadowOf(Looper.getMainLooper()).idle()
            controller.windowFocusChanged(true)
            assertEquals(2, PluginUpdateCoordinator.state(context).promptOffers.size)

            fun assertDeferred() {
                assertTrue(activity.hasWindowFocus())
                assertEquals(2, PluginUpdateCoordinator.state(context).promptOffers.size)
                prompt.maybeShow()
                activity.supportFragmentManager.executePendingTransactions()
                assertNull(activity.supportFragmentManager.findFragmentByTag(PluginUpdateDialogFragment.TAG))
            }

            Mockito.`when`(holder.isMainPlayerFullscreen).thenReturn(true)
            assertDeferred()
            Mockito.`when`(holder.isMainPlayerFullscreen).thenReturn(false)
            val player = Mockito.mock(Player::class.java)
            Mockito.`when`(holder.player).thenReturn(Optional.of(player))
            for (state in listOf(Player.STATE_PREFLIGHT, Player.STATE_BLOCKED, Player.STATE_BUFFERING, Player.STATE_PAUSED_SEEK)) {
                Mockito.`when`(player.currentState).thenReturn(state)
                assertDeferred()
            }
            Mockito.`when`(holder.player).thenReturn(Optional.empty())
            prompt.onNewIntent(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org/video")))
            assertDeferred()

            prompt.onNewIntent(Intent(Intent.ACTION_MAIN))
            prompt.maybeShow()
            activity.supportFragmentManager.executePendingTransactions()
            val normalAgain = activity.supportFragmentManager.findFragmentByTag(PluginUpdateDialogFragment.TAG) as PluginUpdateDialogFragment
            assertTrue(normalAgain.requireDialog().isShowing)
            assertNull(store.read().batch)
            assertEquals(0, Mockito.mockingDetails(workManager).invocations.count { it.method.name == "enqueueUniqueWork" })
        }
    }

    @Test
    fun laterSnoozesTheReviewedOffersWithoutCreatingOrSchedulingAnInstallation() {
        val dialog = showReview(automatic = true)
        click(dialog, AlertDialog.BUTTON_NEGATIVE)
        assertFalse(dialog.isShowing)
        assertNull(store.read().batch)
        assertEquals(offers.map { it.id }.toSet(), store.read().snoozedUntil.keys)
        assertTrue(PluginUpdateCoordinator.state(context).promptOffers.isEmpty())
        assertEquals(2, PluginUpdateCoordinator.state(context).offers.size)
        assertEquals(listOf(1, 1), PluginManager.getInstalled(context).map { it.versionCode })
        Mockito.verifyNoInteractions(workManager)
    }

    @Test
    fun aSourceRemovedAfterReviewCannotBeAcceptedByTheOpenDialog() {
        val dialog = showReview()
        PluginManager.removeRepository(context, CATALOG)
        click(dialog, AlertDialog.BUTTON_POSITIVE)
        assertNull(store.read().batch)
        assertEquals(context.getString(R.string.plugin_updates_check_now), dialog.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
        assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled)
        assertTrue(PluginUpdateCoordinator.state(context).offers.isEmpty())
        assertEquals(listOf(1, 1), PluginManager.getInstalled(context).map { it.versionCode })
        Mockito.verifyNoInteractions(workManager)
    }

    @Test
    fun parentLockAfterReviewPreventsAcceptingTheSelectedBatch() {
        val dialog = showReview()
        assertTrue(KidsMode.setPin(context, "1234"))
        KidsMode.grantParentAccess()
        assertTrue(KidsMode.setEnabled(context, ProfileManager.getActiveProfileId(context), true))
        KidsMode.lock()
        click(dialog, AlertDialog.BUTTON_POSITIVE)
        assertNull(store.read().batch)
        assertEquals(listOf(1, 1), PluginManager.getInstalled(context).map { it.versionCode })
        Mockito.verifyNoInteractions(workManager)
    }

    @Test
    fun partialResultsOfferAnExplicitRestartAndLaterDoesNotRestartTheActivity() {
        val successful = packages.getValue(offers.first().installed.pluginId)
        PluginManager.installDownloaded(context, CATALOG, successful.entry, successful.bytes)
        store.write(
            store.read().copy(
                batch = PluginUpdateBatch(
                    "reviewed-batch",
                    System.currentTimeMillis(),
                    listOf(
                        PluginUpdateResult(offers.first(), PluginUpdateStatus.UPDATED),
                        PluginUpdateResult(offers.last(), PluginUpdateStatus.FAILED, "Fixture download failed")
                    )
                )
            )
        )
        val dialog = showReview()
        val positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        assertEquals(View.VISIBLE, positive.visibility)
        assertEquals(context.getString(R.string.plugin_updates_restart_now), positive.text.toString())
        assertTrue(dialog.findViewById<TextView>(R.id.plugin_update_status)!!.text.contains(context.getString(R.string.plugin_updates_restart_message)))
        val rows = dialog.findViewById<LinearLayout>(R.id.plugin_update_items)!!
        assertTrue(((rows.getChildAt(0) as LinearLayout).getChildAt(1) as TextView).text.contains(context.getString(R.string.plugin_updates_installed)))
        assertTrue(((rows.getChildAt(1) as LinearLayout).getChildAt(1) as TextView).text.contains("Fixture download failed"))
        assertFalse(activity.isFinishing)

        click(dialog, AlertDialog.BUTTON_NEGATIVE)
        assertNull(store.read().batch)
        assertFalse(activity.isFinishing)
        assertEquals(listOf(1, 2), PluginManager.getInstalled(context).map { it.versionCode }.sorted())
        Mockito.verifyNoInteractions(workManager)
    }

    private fun showReview(automatic: Boolean = false, pluginId: String? = null): AlertDialog {
        PluginUpdateDialogFragment.show(activity.supportFragmentManager, automatic = automatic, pluginId = pluginId)
        activity.supportFragmentManager.executePendingTransactions()
        shadowOf(Looper.getMainLooper()).idle()
        val fragment = activity.supportFragmentManager.findFragmentByTag(PluginUpdateDialogFragment.TAG) as PluginUpdateDialogFragment
        return (fragment.requireDialog() as AlertDialog).also { assertTrue(it.isShowing) }
    }

    private fun checkboxes(dialog: AlertDialog): List<MaterialCheckBox> {
        val items = dialog.findViewById<LinearLayout>(R.id.plugin_update_items)!!
        return (0 until items.childCount).map { (items.getChildAt(it) as LinearLayout).getChildAt(1) as MaterialCheckBox }
    }

    private fun click(dialog: AlertDialog, button: Int) {
        dialog.getButton(button).performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Suppress("UNCHECKED_CAST")
    private fun restorePreferences(preferences: SharedPreferences, values: Map<String, *>) {
        preferences.edit().apply {
            clear()
            values.forEach { (key, value) ->
                when (value) {
                    is String -> putString(key, value)
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is Long -> putLong(key, value)
                    is Float -> putFloat(key, value)
                    is Set<*> -> putStringSet(key, value as Set<String>)
                }
            }
        }.commit()
    }

    class TestActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.LightTheme)
            super.onCreate(savedInstanceState)
            setContentView(FrameLayout(this))
        }
    }

    private data class SignedPackage(val bytes: ByteArray, val entry: PluginRepository.Entry)

    private fun signedPackage(id: String, name: String, version: Int): SignedPackage {
        val manifest = JsonObject().apply {
            put("pluginId", id)
            put("name", name)
            put("versionCode", version)
            put("versionName", "$version.0")
            put("host", "wizestream")
            put("apiVersion", "2.0")
            put("author", "Fixture author")
            put("entryClass", "org.example.review.MustNotBeLoaded")
        }
        val bytes = ByteArrayOutputStream().use { buffer ->
            ZipOutputStream(buffer).use { zip ->
                for ((path, content) in mapOf("plugin.json" to JsonWriter.string(manifest).toByteArray(), "classes.dex" to byteArrayOf(1, 2, 3))) {
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(content)
                    zip.closeEntry()
                }
            }
            buffer.toByteArray()
        }
        val key = Ed25519PrivateKeyParameters(ByteArray(32) { it.toByte() }, 0)
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val signature = Ed25519Signer().run {
            init(true, key)
            update(digest, 0, digest.size)
            Base64.toBase64String(generateSignature())
        }
        val entry = JsonObject(manifest).apply {
            remove("entryClass")
            put("package", "$id-$version.ppp")
            put("sha256", Hex.toHexString(digest))
            put("signature", signature)
            put("publicKey", Base64.toBase64String(key.generatePublicKey().encoded))
        }
        val catalog = JsonWriter.string(
            JsonObject().apply {
                put("formatVersion", 1)
                put("name", "Review fixture catalog")
                put("plugins", JsonArray(listOf(entry)))
            }
        )
        return SignedPackage(bytes, PluginRepository.parse(CATALOG, catalog).plugins.single())
    }

    companion object {
        private const val CATALOG = "https://updates.example/index.json"
    }
}
