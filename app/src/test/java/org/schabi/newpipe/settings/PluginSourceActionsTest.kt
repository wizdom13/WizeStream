/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.settings

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.graphics.RectF
import android.graphics.drawable.InsetDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager
import androidx.preference.SwitchPreferenceCompat
import androidx.work.impl.WorkManagerImpl
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.shape.MaterialShapeDrawable
import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import io.reactivex.rxjava3.android.plugins.RxAndroidPlugins
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.schedulers.TestScheduler
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.bouncycastle.util.encoders.Base64
import org.bouncycastle.util.encoders.Hex
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.plugin.PluginRepository
import org.schabi.newpipe.plugin.PluginManager
import org.schabi.newpipe.plugin.PluginNsfwPreferences
import org.schabi.newpipe.plugin.PluginUpdateCoordinator
import org.schabi.newpipe.plugin.PluginUpdateDialogFragment
import org.schabi.newpipe.plugin.PluginUpdateSource
import org.schabi.newpipe.plugin.ResolvedPluginSource
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

/** Tests consent and document routing; installer verification remains a separate integration gate. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PluginSourceActionsTest {
    private lateinit var context: Context
    private lateinit var controller: ActivityController<TestActivity>
    private lateinit var io: TestScheduler
    private lateinit var fixture: Session
    private lateinit var previousPreferences: Map<SharedPreferences, Map<String, *>>
    private lateinit var previousFiles: Map<File, Set<String>>
    private var applicationFlags = 0
    private val activity get() = controller.get()
    private val fragment get() = activity.supportFragmentManager.findFragmentByTag(SOURCE_TAG) as SourceFragment
    private val actions get() = fragment.actions
    private val preferences get() = PreferenceManager.getDefaultSharedPreferences(context)

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        applicationFlags = context.applicationInfo.flags
        context.applicationInfo.flags = applicationFlags or ApplicationInfo.FLAG_SUPPORTS_RTL
        previousPreferences = listOf(
            preferences,
            context.getSharedPreferences("plugins", Context.MODE_PRIVATE),
            context.getSharedPreferences("plugin_updates", Context.MODE_PRIVATE),
            context.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE)
        ).associateWith { it.all.toMap() }
        previousFiles = listOf(
            File(context.filesDir, "plugins"),
            File(context.filesDir, "plugin-repositories"),
            File(context.cacheDir, "plugin-imports")
        ).associateWith { directory -> directory.listFiles().orEmpty().mapTo(mutableSetOf()) { it.name } }
        previousPreferences.keys.forEach { it.edit().clear().commit() }
        preferences.edit().putBoolean(context.getString(R.string.plugins_enabled_key), true).commit()
        KidsMode.lock()
        io = TestScheduler()
        RxJavaPlugins.setIoSchedulerHandler { io }
        RxAndroidPlugins.setMainThreadSchedulerHandler { Schedulers.trampoline() }
        fixture = Session(signedFixture())
        if (PluginManager.isPlatformSupported()) {
            fixture.signed.bytes.inputStream().use { input ->
                PluginManager.prepareLocalPackage(context, input).use { prepared ->
                    val entry = fixture.signed.repository().plugins.single()
                    assertEquals(PLUGIN_ID, prepared.manifest.pluginId)
                    assertTrue("Signed fixture must match its catalog before exercising the UI", prepared.matches(entry))
                }
            }
        }
        currentSession = fixture
        controller = Robolectric.buildActivity(TestActivity::class.java).setup().visible()
        mount(SourceFragment(), SOURCE_TAG)
    }

    @After
    fun tearDown() {
        try {
            if (::controller.isInitialized) controller.pause().stop().destroy()
            KidsMode.lock()
            previousFiles.forEach { (directory, before) ->
                directory.listFiles().orEmpty().filter { it.name !in before }.forEach { it.delete() }
            }
            previousPreferences.forEach { (preferences, values) -> restorePreferences(preferences, values) }
        } finally {
            currentSession = null
            RxJavaPlugins.reset()
            RxAndroidPlugins.reset()
            context.applicationInfo.flags = applicationFlags
        }
    }

    @Test
    fun unofficialRepositoriesAndCommunityShortcutRequireTheirOwnConsent() {
        for (url in listOf(CATALOG_URL, PluginManager.AWESOME_REPOSITORY)) {
            val before = PluginManager.getRepositories(context)
            actions.addRepository(url)
            drain()
            val warning = latestDialog()
            assertEquals(
                context.getString(R.string.plugins_unofficial_repository_warning, CATALOG_NAME, url),
                message(warning)
            )
            assertEquals(before, PluginManager.getRepositories(context))
            click(warning, AlertDialog.BUTTON_NEGATIVE)
            assertEquals(before, PluginManager.getRepositories(context))

            actions.addRepository(url)
            drain()
            click(latestDialog(), AlertDialog.BUTTON_POSITIVE)
            drain()
            assertEquals(before + url, PluginManager.getRepositories(context))
        }
        assertEquals(2, fixture.changed)
        assertTrue(fixture.remoteInstalls.isEmpty())
        assertTrue(fixture.localInstalls.isEmpty())
    }

    @Test
    fun directProjectInstallRequiresSourceWarningWithoutAddingItsRepository() {
        fixture.resolve = { listOf(ResolvedPluginSource(fixture.signed.repository())) }
        val before = PluginManager.getRepositories(context)
        openProject()
        val warning = latestDialog()
        assertEquals(
            context.getString(
                R.string.plugins_direct_install_warning,
                "Fixture plugin 1.0\n" + PLUGIN_ID,
                CATALOG_URL + "\n" + PACKAGE_URL
            ),
            message(warning)
        )
        click(warning, AlertDialog.BUTTON_NEGATIVE)
        assertTrue(fixture.remoteInstalls.isEmpty())
        assertEquals(before, PluginManager.getRepositories(context))

        openProject()
        click(latestDialog(), AlertDialog.BUTTON_POSITIVE)
        assertEquals(1, fixture.remoteInstalls.size)
        assertEquals(CATALOG_URL, fixture.remoteInstalls.single().source)
        assertEquals(PLUGIN_ID, fixture.remoteInstalls.single().entry.pluginId)
        assertEquals(before, PluginManager.getRepositories(context))
    }

    @Test
    @Config(qualifiers = "w320dp-h360dp-land")
    fun projectInputAndLongConfirmationKeepActionButtonsOutsideScrollableContent() {
        val source = PluginUpdateSource(CATALOG_URL, PROJECT_URL)
        fixture.resolve = { listOf(ResolvedPluginSource(fixture.signed.repository(), updateSource = source)) }
        actions.showInstallFromProject()
        shadowOf(Looper.getMainLooper()).idle()
        val input = latestDialog()
        val field = requireNotNull(input.findViewById<EditText>(R.id.dialogEditText))
        assertIndependentActionPanel(input, field)
        field.setText(PROJECT_URL)
        field.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_GO)
        drain()
        val warning = latestDialog()
        val checkbox = requireNotNull(warning.findViewById<MaterialCheckBox>(R.id.plugin_update_source_follow))
        assertIndependentActionPanel(warning, checkbox)
        assertEquals(context.getString(R.string.install), warning.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
        assertTrue(warning.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled)
        assertTrue(fixture.remoteUpdates.isEmpty())
        click(warning, AlertDialog.BUTTON_POSITIVE)
        assertEquals(source, fixture.remoteUpdates.single().updateSource)
    }

    private fun assertIndependentActionPanel(dialog: AlertDialog, content: View) {
        val bodyScroll = generateSequence(content.parent) { it.parent }
            .filterIsInstance<ScrollView>().first()
        val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        val buttonAncestors = generateSequence(button.parent) { it.parent }.toList()
        // Material 3's own buttonPanel is a ScrollView on 1.11.0. It must be
        // independent of the custom scrolling body, not necessarily non-scrollable.
        assertTrue("Action is outside the custom content scroll", bodyScroll !in buttonAncestors)
        val actionScroll = buttonAncestors.filterIsInstance<ScrollView>().firstOrNull()
        if (actionScroll != null) {
            assertTrue("The action panel must not contain the input or warning", generateSequence(content.parent) { it.parent }.none { it === actionScroll })
        }
        assertTrue(button.isEnabled)

        val decor = requireNotNull(dialog.window).decorView
        val density = decor.resources.displayMetrics.density
        decor.measure(
            View.MeasureSpec.makeMeasureSpec((320 * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((360 * density).toInt(), View.MeasureSpec.AT_MOST)
        )
        decor.layout(0, 0, decor.measuredWidth, decor.measuredHeight)
        assertTrue("The compact dialog must allocate space to the content", bodyScroll.height > 0)
        assertTrue("The positive action must have a usable size", button.width > 0 && button.height > 0)
        if (actionScroll != null) {
            val bounds = android.graphics.Rect(0, 0, button.width, button.height)
            actionScroll.offsetDescendantRectToMyCoords(button, bounds)
            actionScroll.scrollTo(0, (bounds.bottom - actionScroll.height).coerceAtLeast(0))
            assertTrue("The independent action viewport must reveal the positive button", actionScroll.height > 0 && bounds.bottom <= actionScroll.scrollY + actionScroll.height)
        }
    }

    @Test
    fun projectNsfwChoicesRequireAdultConfirmationEvenWithALegacyEnabledPreference() {
        val adult = signedFixture(nsfw = true)
        fixture.resolve = { listOf(ResolvedPluginSource(adult.repository())) }
        preferences.edit().putBoolean(context.getString(R.string.plugins_show_nsfw_key), true).commit()

        openProject()
        val hidden = latestDialog()
        assertTrue(message(hidden).startsWith(context.getString(R.string.plugins_source_no_plugins)))
        assertTrue(fixture.remoteInstalls.isEmpty())
        click(hidden, AlertDialog.BUTTON_POSITIVE)

        assertTrue(PluginNsfwPreferences.confirmAdult(context, ProfileManager.getActiveProfileId(context)))
        openProject()
        val warning = latestDialog()
        assertEquals(context.getString(R.string.install), warning.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
        click(warning, AlertDialog.BUTTON_POSITIVE)
        assertEquals(1, fixture.remoteInstalls.size)
        assertTrue(fixture.remoteInstalls.single().entry.isNsfw)

        PluginNsfwPreferences.hide(context)
        openProject()
        assertTrue(message(latestDialog()).startsWith(context.getString(R.string.plugins_source_no_plugins)))
        assertEquals(1, fixture.remoteInstalls.size)
    }

    @Test
    fun parentUnlockedKidsModeHidesAdultProjectChoicesButKeepsOrdinaryChoices() {
        assertTrue(PluginNsfwPreferences.confirmAdult(context, ProfileManager.getActiveProfileId(context)))
        lockParentAccess()
        KidsMode.grantParentAccess()
        assertTrue(KidsMode.isEnabled(context))
        assertTrue(PluginManager.canManage(context))
        assertTrue(preferences.getBoolean(context.getString(R.string.plugins_show_nsfw_key), false))

        val adult = signedFixture(nsfw = true)
        fixture.resolve = { listOf(ResolvedPluginSource(adult.repository())) }
        openProject()
        val hidden = latestDialog()
        assertTrue(message(hidden).startsWith(context.getString(R.string.plugins_source_no_plugins)))
        assertTrue(fixture.remoteInstalls.isEmpty())
        click(hidden, AlertDialog.BUTTON_POSITIVE)

        fixture.resolve = { listOf(ResolvedPluginSource(fixture.signed.repository())) }
        openProject()
        click(latestDialog(), AlertDialog.BUTTON_POSITIVE)
        assertEquals(1, fixture.remoteInstalls.size)
        assertFalse(fixture.remoteInstalls.single().entry.isNsfw)
    }

    @Test
    fun pendingAdultInstallConfirmationsRecheckKidsModeEvenAfterParentUnlock() {
        val adult = signedFixture(nsfw = true)
        val profile = ProfileManager.getActiveProfileId(context)
        for (source in listOf(null, PluginUpdateSource(CATALOG_URL, PROJECT_URL))) {
            assertTrue(PluginNsfwPreferences.confirmAdult(context, profile))
            fixture.resolve = { listOf(ResolvedPluginSource(adult.repository(), updateSource = source)) }
            openProject()
            val warning = latestDialog()
            assertEquals(context.getString(R.string.install), warning.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())

            lockParentAccess()
            KidsMode.grantParentAccess()
            assertTrue(PluginManager.canManage(context))
            click(warning, AlertDialog.BUTTON_POSITIVE)
            assertTrue(fixture.remoteInstalls.isEmpty())
            assertTrue(fixture.remoteUpdates.isEmpty())
            assertTrue(KidsMode.setEnabled(context, profile, false))
        }
    }

    @Test
    fun directInstallCheckboxForwardsApprovedProvenanceOnlyAfterInstallConfirmation() {
        val provenance = PluginUpdateSource(CATALOG_URL, PROJECT_URL)
        fixture.resolve = { listOf(ResolvedPluginSource(fixture.signed.repository(), updateSource = provenance)) }
        val repositories = PluginManager.getRepositories(context)
        openProject()
        val canceled = latestDialog()
        assertTrue(canceled.findViewById<MaterialCheckBox>(R.id.plugin_update_source_follow)!!.isChecked)
        click(canceled, AlertDialog.BUTTON_NEGATIVE)
        assertTrue(fixture.remoteUpdates.isEmpty())
        assertTrue(fixture.remoteInstalls.isEmpty())
        assertTrue(PluginManager.getDirectUpdateSources(context).isEmpty())

        openProject()
        click(latestDialog(), AlertDialog.BUTTON_POSITIVE)
        val accepted = fixture.remoteUpdates.single()
        assertEquals(CATALOG_URL, accepted.source)
        assertEquals(PLUGIN_ID, accepted.entry.pluginId)
        assertEquals(provenance, accepted.updateSource)
        assertTrue(fixture.remoteInstalls.isEmpty())
        assertEquals(repositories, PluginManager.getRepositories(context))
        // Source consent belongs to the successful installer transaction, not this dialog.
        assertTrue(PluginManager.getDirectUpdateSources(context).isEmpty())
    }

    @Test
    fun uncheckedDirectInstallForwardsNoNewConsentAndPreservesAnExistingSourceGrant() {
        val installed = installFixture()
        val previous = PluginUpdateSource("https://legacy.example/plugins/index.json")
        PluginManager.approveUpdateSource(context, installed, previous)
        val originalApproval = PluginManager.getDirectUpdateSources(context).single()
        val newer = signedFixture(versionCode = 2, versionName = "2.0")
        fixture.resolve = { listOf(ResolvedPluginSource(newer.repository(), updateSource = PluginUpdateSource(CATALOG_URL, PROJECT_URL))) }

        openProject()
        val warning = latestDialog()
        val checkbox = warning.findViewById<MaterialCheckBox>(R.id.plugin_update_source_follow)!!
        checkbox.performClick()
        assertFalse(checkbox.isChecked)
        click(warning, AlertDialog.BUTTON_POSITIVE)
        val accepted = fixture.remoteUpdates.single()
        assertNull(accepted.updateSource)
        assertEquals(originalApproval, PluginManager.getDirectUpdateSources(context).single())
        PluginManager.installDownloaded(context, accepted.source, accepted.entry, newer.bytes, accepted.updateSource)
        assertEquals(2, PluginManager.getInstalled(context).single().versionCode)
        assertEquals(originalApproval, PluginManager.getDirectUpdateSources(context).single())
    }

    @Test
    fun legacyRemoteOriginIsOnlyAPrefilledSuggestionUntilItsSourceIsExplicitlyApproved() {
        val installed = installFixture()
        val repositories = PluginManager.getRepositories(context)
        assertTrue(PluginManager.getDirectUpdateSources(context).isEmpty())
        val input = openUpdateSourceInput(installed)
        assertEquals(CATALOG_URL, input.findViewById<EditText>(R.id.dialogEditText)!!.text.toString())
        assertTrue(fixture.resolved.isEmpty())
        assertTrue(PluginManager.getDirectUpdateSources(context).isEmpty())
        click(input, AlertDialog.BUTTON_POSITIVE)
        drain()
        val approval = latestDialog()
        assertTrue(message(approval).contains(CATALOG_URL))
        assertTrue(PluginManager.getDirectUpdateSources(context).isEmpty())
        click(approval, AlertDialog.BUTTON_NEGATIVE)
        assertTrue(PluginManager.getDirectUpdateSources(context).isEmpty())
        assertEquals(0, fixture.changed)

        click(openUpdateSourceInput(installed), AlertDialog.BUTTON_POSITIVE)
        drain()
        click(latestDialog(), AlertDialog.BUTTON_POSITIVE)
        assertEquals(PluginUpdateSource(CATALOG_URL), PluginManager.getDirectUpdateSources(context).single().source)
        assertEquals(repositories, PluginManager.getRepositories(context))
        assertEquals(1, fixture.changed)
    }

    @Test
    fun localInstallationNeedsAnExplicitRemoteUrlBeforeAnUpdateSourceCanBeApproved() {
        val catalog = fixture.signed.catalog.byteInputStream().use { PluginManager.prepareLocalCatalog(it) }
        fixture.signed.bytes.inputStream().use { PluginManager.installLocalPackage(context, catalog.source, catalog.entries.single(), it) }
        val installed = PluginManager.getInstalled(context).single()
        val input = openUpdateSourceInput(installed)
        val url = input.findViewById<EditText>(R.id.dialogEditText)!!
        assertEquals("", url.text.toString())
        click(input, AlertDialog.BUTTON_POSITIVE)
        assertNotNull(url.error)
        assertTrue(input.isShowing)
        assertTrue(fixture.resolved.isEmpty())
        assertTrue(PluginManager.getDirectUpdateSources(context).isEmpty())

        url.setText(CATALOG_URL)
        click(input, AlertDialog.BUTTON_POSITIVE)
        drain()
        assertEquals(listOf(CATALOG_URL), fixture.resolved)
        assertTrue(PluginManager.getDirectUpdateSources(context).isEmpty())
        click(latestDialog(), AlertDialog.BUTTON_POSITIVE)
        assertEquals(PluginUpdateSource(CATALOG_URL), PluginManager.getDirectUpdateSources(context).single().source)
        assertEquals(catalog.source, PluginManager.getInstalled(context).single().repositoryUrl)
    }

    @Test
    fun updateSourceApprovalRejectsAnotherPublisherAndAnInvalidDigestSignature() {
        val installed = installFixture()
        val invalid = JsonParser.`object`().from(fixture.signed.catalog).apply {
            getArray("plugins").getObject(0)["signature"] = Base64.toBase64String(ByteArray(64))
        }
        for (candidate in listOf(signedFixture(publisherSeed = 1), fixture.signed.copy(catalog = JsonWriter.string(invalid)))) {
            fixture.resolve = { listOf(ResolvedPluginSource(candidate.repository(), updateSource = PluginUpdateSource(CATALOG_URL, PROJECT_URL))) }
            click(openUpdateSourceInput(installed), AlertDialog.BUTTON_POSITIVE)
            drain()
            val error = latestDialog()
            assertTrue(message(error).contains(context.getString(R.string.plugin_updates_source_missing)))
            assertTrue(PluginManager.getDirectUpdateSources(context).isEmpty())
            assertEquals(0, fixture.changed)
            click(error, AlertDialog.BUTTON_POSITIVE)
        }
    }

    @Test
    fun removingAnApprovedSourceRequiresConfirmationAndInvalidatesItsOfferSnapshot() {
        val installed = installFixture()
        PluginManager.approveUpdateSource(context, installed, PluginUpdateSource(CATALOG_URL, PROJECT_URL))
        val approved = PluginManager.getDirectUpdateSources(context).single()
        val repositories = PluginManager.getRepositories(context)
        actions.showUpdateSources(installed)
        assertTrue(message(latestDialog()).contains(PROJECT_URL))
        click(latestDialog(), AlertDialog.BUTTON_NEUTRAL)
        click(latestDialog(), AlertDialog.BUTTON_NEGATIVE)
        assertEquals(approved, PluginManager.getDirectUpdateSources(context).single())

        actions.showUpdateSources(installed)
        click(latestDialog(), AlertDialog.BUTTON_NEUTRAL)
        click(latestDialog(), AlertDialog.BUTTON_POSITIVE)
        assertTrue(PluginManager.getDirectUpdateSources(context).isEmpty())
        assertFalse(PluginManager.isUpdateSourceApproved(context, installed, approved))
        assertEquals(repositories, PluginManager.getRepositories(context))
        assertEquals(1, fixture.changed)
    }

    @Test
    fun parentLockBeforeDirectInstallConfirmationPreventsBothInstallCallbacks() {
        fixture.resolve = { listOf(ResolvedPluginSource(fixture.signed.repository(), updateSource = PluginUpdateSource(CATALOG_URL, PROJECT_URL))) }
        openProject()
        val warning = latestDialog()
        lockParentAccess()
        click(warning, AlertDialog.BUTTON_POSITIVE)
        assertTrue(fixture.remoteUpdates.isEmpty())
        assertTrue(fixture.remoteInstalls.isEmpty())
        assertTrue(PluginManager.getInstalled(context).isEmpty())
    }

    @Test
    fun parentLockBeforeSourceApprovalPreventsGrantingUpdatePermission() {
        val installed = installFixture()
        click(openUpdateSourceInput(installed), AlertDialog.BUTTON_POSITIVE)
        drain()
        val confirmation = latestDialog()
        lockParentAccess()
        click(confirmation, AlertDialog.BUTTON_POSITIVE)
        KidsMode.grantParentAccess()
        assertTrue(PluginManager.getDirectUpdateSources(context).isEmpty())
        assertEquals(0, fixture.changed)
    }

    @Test
    fun parentLockBeforeSourceRemovalPreventsRevokingItsGrant() {
        val installed = installFixture()
        PluginManager.approveUpdateSource(context, installed, PluginUpdateSource(CATALOG_URL))
        val approved = PluginManager.getDirectUpdateSources(context).single()
        actions.showUpdateSources(installed)
        click(latestDialog(), AlertDialog.BUTTON_NEUTRAL)
        val confirmation = latestDialog()
        lockParentAccess()
        click(confirmation, AlertDialog.BUTTON_POSITIVE)
        KidsMode.grantParentAccess()
        assertEquals(approved, PluginManager.getDirectUpdateSources(context).single())
        assertEquals(0, fixture.changed)
    }

    @Test
    fun localRepositoryPickerAndWarningCanBeCanceledBeforeSavingASnapshot() {
        val before = PluginManager.getRepositories(context)
        openRepositoryPicker()
        returnDocument(nextPicker(), null, Activity.RESULT_CANCELED)
        assertFalse(actions.isBusy)
        assertTrue(fixture.opened.isEmpty())
        assertEquals(before, PluginManager.getRepositories(context))

        openRepositoryPicker()
        returnDocument(nextPicker(), CATALOG_URI)
        drain()
        val warning = latestDialog()
        assertEquals(
            context.getString(
                R.string.plugins_unofficial_repository_warning,
                CATALOG_NAME,
                context.getString(R.string.plugins_local_repository_source, CATALOG_NAME)
            ),
            message(warning)
        )
        click(warning, AlertDialog.BUTTON_NEGATIVE)
        assertEquals(before, PluginManager.getRepositories(context))

        openRepositoryPicker()
        returnDocument(nextPicker(), CATALOG_URI)
        drain()
        click(latestDialog(), AlertDialog.BUTTON_POSITIVE)
        drain()
        val source = (PluginManager.getRepositories(context) - before.toSet()).single()
        assertTrue(PluginManager.isLocalRepository(source))
        assertEquals(CATALOG_NAME, PluginManager.fetchRepository(context, source).name)
        assertEquals(1, fixture.changed)
        assertTrue(fixture.localInstalls.isEmpty())
    }

    @Test
    fun localPackageMatchesConfiguredMetadataButStillRequiresDirectInstallConsent() {
        val repository = fixture.signed.repository()
        PluginManager.addRepository(context, CATALOG_URL)
        fixture.repositories = mapOf(CATALOG_URL to Result.success(repository))
        val before = PluginManager.getRepositories(context)
        actions.chooseLocalPackage()
        returnDocument(nextPicker(), PACKAGE_URI)
        drain()
        val warning = latestDialog()
        assertTrue(message(warning).contains(context.getString(R.string.plugins_local_file_source, CATALOG_URL + "\nfixture.ppp")))
        assertFalse(File(context.cacheDir, "plugin-imports").listFiles().orEmpty().any())
        click(warning, AlertDialog.BUTTON_NEGATIVE)
        assertTrue(fixture.localInstalls.isEmpty())

        actions.chooseLocalPackage()
        returnDocument(nextPicker(), PACKAGE_URI)
        drain()
        click(latestDialog(), AlertDialog.BUTTON_POSITIVE)
        val install = fixture.localInstalls.single()
        assertEquals(CATALOG_URL, install.source)
        assertEquals(PLUGIN_ID, install.entry.pluginId)
        assertEquals(PACKAGE_URI, install.uri)
        assertEquals(before, PluginManager.getRepositories(context))
    }

    @Test
    fun companionPickerRestoresThePackageReferenceAfterActivityRecreation() {
        val before = PluginManager.getRepositories(context)
        val oldFragment = fragment
        actions.chooseLocalPackage()
        returnDocument(nextPicker(), PACKAGE_URI)
        drain()
        assertEquals(context.getString(R.string.plugins_choose_companion_message), message(latestDialog()))
        click(latestDialog(), AlertDialog.BUTTON_POSITIVE)
        val request = nextPicker()
        controller.recreate()
        assertNotSame(oldFragment, fragment)
        assertTrue(actions.isBusy)
        returnDocument(request, CATALOG_URI)
        drain()
        val warning = latestDialog()
        assertTrue(message(warning).contains(CATALOG_NAME))
        assertTrue(message(warning).contains("fixture.ppp"))
        assertFalse(message(warning).contains("local-import.invalid"))
        assertTrue(fixture.localInstalls.isEmpty())
        click(warning, AlertDialog.BUTTON_POSITIVE)
        val install = fixture.localInstalls.single()
        assertEquals(fragment, install.owner)
        assertEquals(PACKAGE_URI, install.uri)
        assertTrue(PluginManager.isLocalRepository(install.source))
        assertEquals(before, PluginManager.getRepositories(context))
    }

    @Test
    fun aSelectedLocalCatalogEntryKeepsItsSourceAndIdentityAcrossRecreation() {
        val catalog = fixture.signed.catalog.byteInputStream().use { PluginManager.prepareLocalCatalog(it) }
        val source = PluginManager.addLocalRepository(context, catalog)
        val entry = catalog.entries.single()
        actions.chooseLocalPackage(source, entry)
        val request = nextPicker()
        controller.recreate()
        returnDocument(request, PACKAGE_URI)
        drain()
        click(latestDialog(), AlertDialog.BUTTON_POSITIVE)
        val install = fixture.localInstalls.single()
        assertEquals(source, install.source)
        assertEquals(entry.pluginId, install.entry.pluginId)
        assertEquals(entry.sha256, install.entry.sha256)
        assertEquals(PACKAGE_URI, install.uri)
        assertTrue(fixture.resolved.isEmpty())
    }

    @Test
    fun canceledMissingAndUnreadableDocumentsLeaveTheFlowReadyToRetry() {
        for (result in listOf(Activity.RESULT_CANCELED, Activity.RESULT_OK)) {
            actions.chooseLocalPackage()
            returnDocument(nextPicker(), null, result)
            assertFalse(actions.isBusy)
        }
        assertTrue(fixture.opened.isEmpty())
        fixture.openFailure = SecurityException("Document permission expired")
        actions.chooseLocalPackage()
        returnDocument(nextPicker(), PACKAGE_URI)
        drain()
        assertFalse(actions.isBusy)
        val error = latestDialog()
        assertTrue(message(error).contains("Document permission expired"))
        assertTrue(fixture.localInstalls.isEmpty())
        assertEquals(listOf(PluginManager.BUILTIN_REPOSITORY), PluginManager.getRepositories(context))
        click(error, AlertDialog.BUTTON_POSITIVE)
        assertFalse(error.isShowing)

        fixture.openFailure = null
        actions.chooseLocalPackage()
        returnDocument(nextPicker(), PACKAGE_URI)
        drain()
        assertEquals(context.getString(R.string.plugins_choose_companion_message), message(latestDialog()))
        click(latestDialog(), AlertDialog.BUTTON_NEGATIVE)
        assertFalse(actions.isBusy)

        activity.launchFailure = ActivityNotFoundException("No document picker")
        actions.chooseLocalPackage()
        assertFalse(actions.isBusy)
        assertTrue(message(latestDialog()).contains("No document picker"))
    }

    @Test
    fun aFileFailureShowsCompleteSelectableDetailsAndCopiesThemWithoutDismissing() {
        val detail = (1..24).joinToString("\n") { "Import detail $it: the selected document could not be opened." } +
            "\nComplete final line"
        fixture.openFailure = IllegalStateException(detail)
        actions.chooseLocalPackage()
        returnDocument(nextPicker(), PACKAGE_URI)
        drain()

        val error = latestDialog()
        val expected = context.getString(R.string.plugins_source_failed, detail) + "\n\n" +
            context.getString(
                R.string.plugins_error_environment,
                BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE,
                Build.VERSION.SDK_INT
            )
        assertEquals(expected, message(error))
        assertTrue(error.findViewById<TextView>(android.R.id.message)!!.isTextSelectable)
        assertEquals(context.getString(R.string.plugins_error_copy), error.getButton(AlertDialog.BUTTON_NEUTRAL).text.toString())
        click(error, AlertDialog.BUTTON_NEUTRAL)

        val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals(expected, clipboard.primaryClip!!.getItemAt(0).text.toString())
        assertTrue(error.isShowing)
        assertFalse(actions.isBusy)
        assertTrue(fixture.localInstalls.isEmpty())
        click(error, AlertDialog.BUTTON_POSITIVE)
        assertFalse(error.isShowing)
    }

    @Test
    fun destroyingTheViewDismissesAnImportError() {
        fixture.openFailure = SecurityException("Document permission expired")
        actions.chooseLocalPackage()
        returnDocument(nextPicker(), PACKAGE_URI)
        drain()
        val error = latestDialog()
        val owner = fragment

        activity.supportFragmentManager.beginTransaction().detach(owner).commitNow()

        assertFalse(error.isShowing)
        assertFalse(owner.actions.isBusy)
        assertTrue(fixture.localInstalls.isEmpty())
    }

    @Test
    fun mismatchedCompanionReportsActualAndExpectedVersionsAndChecksums() {
        val newer = signedFixture(versionCode = 2, versionName = "1.1")
        fixture.documents[PACKAGE_URI] = newer.bytes
        val actual = newer.repository().plugins.single()
        val expected = fixture.signed.repository().plugins.single()
        actions.chooseLocalPackage()
        returnDocument(nextPicker(), PACKAGE_URI)
        drain()
        click(latestDialog(), AlertDialog.BUTTON_POSITIVE)
        returnDocument(nextPicker(), CATALOG_URI)
        drain()

        val report = message(latestDialog())
        val catalogLabel = context.getString(R.string.plugins_error_catalog, "index.json")
        assertTrue(report.contains(context.getString(R.string.plugins_local_catalog_mismatch)))
        assertTrue(report.contains(context.getString(R.string.plugins_error_package, "fixture.ppp")))
        assertTrue(report.contains(catalogLabel))
        val packageDetails = report.substringBefore(catalogLabel)
        val catalogDetails = report.substringAfter(catalogLabel)
        assertTrue(packageDetails.contains(context.getString(R.string.plugins_error_identity, PLUGIN_ID, "1.1", 2)))
        assertTrue(packageDetails.contains(context.getString(R.string.plugins_error_checksum, actual.sha256)))
        assertTrue(catalogDetails.contains(context.getString(R.string.plugins_error_identity, PLUGIN_ID, "1.0", 1)))
        assertTrue(catalogDetails.contains(context.getString(R.string.plugins_error_checksum, expected.sha256)))
        assertTrue(catalogDetails.contains(context.getString(R.string.plugins_error_checksum_differs)))
        assertTrue(catalogDetails.contains("versionCode"))
        assertTrue(catalogDetails.contains("versionName"))
        assertFalse(report.contains(context.getString(R.string.plugins_error_package_changed, actual.sha256)))
        assertFalse(report.contains(PACKAGE_URI.toString()))
        assertFalse(report.contains(CATALOG_URI.toString()))
        assertTrue(fixture.localInstalls.isEmpty())
        assertFalse(actions.isBusy)
    }

    @Test
    fun changedPackageReportsItsInitialChecksumAfterCompanionPickerRecreation() {
        val initialSha256 = fixture.signed.repository().plugins.single().sha256
        actions.chooseLocalPackage()
        returnDocument(nextPicker(), PACKAGE_URI)
        drain()
        click(latestDialog(), AlertDialog.BUTTON_POSITIVE)
        val request = nextPicker()
        val oldFragment = fragment
        controller.recreate()
        assertNotSame(oldFragment, fragment)
        assertTrue(actions.isBusy)

        val changed = signedFixture(versionCode = 2, versionName = "1.1")
        fixture.documents[PACKAGE_URI] = changed.bytes
        returnDocument(request, CATALOG_URI)
        drain()

        val report = message(latestDialog())
        val changedSha256 = changed.repository().plugins.single().sha256
        assertTrue(report.contains(context.getString(R.string.plugins_error_package_changed, initialSha256)))
        assertTrue(report.contains(context.getString(R.string.plugins_error_checksum, changedSha256)))
        assertTrue(report.contains(context.getString(R.string.plugins_error_identity, PLUGIN_ID, "1.1", 2)))
        assertTrue(report.contains(context.getString(R.string.plugins_error_identity, PLUGIN_ID, "1.0", 1)))
        assertEquals(2, fixture.opened.count { it == PACKAGE_URI })
        assertEquals(1, fixture.opened.count { it == CATALOG_URI })
        assertTrue(fixture.localInstalls.isEmpty())
        assertFalse(actions.isBusy)
    }

    @Test
    fun hiddenCompanionEntriesShowAnErrorBeforeConfirmation() {
        val hidden = signedFixture(nsfw = true)
        fixture.documents[PACKAGE_URI] = hidden.bytes
        fixture.documents[CATALOG_URI] = hidden.catalog.toByteArray()
        preferences.edit().putBoolean(context.getString(R.string.plugins_show_nsfw_key), false).commit()
        actions.chooseLocalPackage()
        returnDocument(nextPicker(), PACKAGE_URI)
        drain()
        click(latestDialog(), AlertDialog.BUTTON_POSITIVE)
        returnDocument(nextPicker(), CATALOG_URI)
        drain()

        val error = latestDialog()
        assertTrue(message(error).startsWith(context.getString(R.string.plugins_source_no_plugins)))
        assertEquals(context.getString(R.string.plugins_error_copy), error.getButton(AlertDialog.BUTTON_NEUTRAL).text.toString())
        assertTrue(fixture.localInstalls.isEmpty())
        assertFalse(actions.isBusy)
        click(error, AlertDialog.BUTTON_POSITIVE)
        assertFalse(error.isShowing)
    }

    @Test
    fun localCompanionNsfwChoicesRequireTheSameAdultConfirmationAsProjectChoices() {
        val adult = signedFixture(nsfw = true)
        fixture.documents[PACKAGE_URI] = adult.bytes
        fixture.documents[CATALOG_URI] = adult.catalog.toByteArray()
        preferences.edit().putBoolean(context.getString(R.string.plugins_show_nsfw_key), true).commit()

        fun selectPackageAndCompanion() {
            actions.chooseLocalPackage()
            returnDocument(nextPicker(), PACKAGE_URI)
            drain()
            click(latestDialog(), AlertDialog.BUTTON_POSITIVE)
            returnDocument(nextPicker(), CATALOG_URI)
            drain()
        }

        selectPackageAndCompanion()
        val hidden = latestDialog()
        assertTrue(message(hidden).startsWith(context.getString(R.string.plugins_source_no_plugins)))
        assertTrue(fixture.localInstalls.isEmpty())
        click(hidden, AlertDialog.BUTTON_POSITIVE)

        assertTrue(PluginNsfwPreferences.confirmAdult(context, ProfileManager.getActiveProfileId(context)))
        selectPackageAndCompanion()
        val warning = latestDialog()
        assertEquals(context.getString(R.string.install), warning.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
        click(warning, AlertDialog.BUTTON_POSITIVE)
        assertEquals(1, fixture.localInstalls.size)
        assertTrue(fixture.localInstalls.single().entry.isNsfw)
        assertEquals(PACKAGE_URI, fixture.localInstalls.single().uri)
    }

    @Test
    fun confirmationAndPickerResultsRecheckEnabledAndParentAccess() {
        actions.addRepository(CATALOG_URL)
        drain()
        val warning = latestDialog()
        preferences.edit().putBoolean(context.getString(R.string.plugins_enabled_key), false).commit()
        click(warning, AlertDialog.BUTTON_POSITIVE)
        drain()
        assertEquals(listOf(PluginManager.BUILTIN_REPOSITORY), PluginManager.getRepositories(context))

        preferences.edit().putBoolean(context.getString(R.string.plugins_enabled_key), true).commit()
        actions.chooseLocalPackage()
        val request = nextPicker()
        lockParentAccess()
        returnDocument(request, PACKAGE_URI)
        drain()
        assertFalse(actions.isBusy)
        assertTrue(fixture.opened.isEmpty())
        assertTrue(fixture.localInstalls.isEmpty())
        assertEquals(context.getString(R.string.plugins_parent_access), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun destroyingTheViewCancelsLookupAndAnUnacceptedWarning() {
        actions.addRepository(CATALOG_URL)
        assertTrue(actions.isBusy)
        val owner = fragment
        activity.supportFragmentManager.beginTransaction().detach(owner).commitNow()
        drain()
        assertTrue(fixture.resolved.isEmpty())
        assertFalse(owner.actions.isBusy)
        activity.supportFragmentManager.beginTransaction().attach(owner).commitNow()
        actions.addRepository(CATALOG_URL)
        drain()
        val warning = latestDialog()
        activity.supportFragmentManager.beginTransaction().detach(owner).commitNow()
        assertFalse(warning.isShowing)
        click(warning, AlertDialog.BUTTON_POSITIVE)
        drain()
        assertEquals(listOf(PluginManager.BUILTIN_REPOSITORY), PluginManager.getRepositories(context))
        assertEquals(0, fixture.changed)
    }

    @Test
    fun aPendingDocumentWaitsForTheReattachedViewBeforeShowingConsent() {
        fixture.repositories = mapOf(CATALOG_URL to Result.success(fixture.signed.repository()))
        actions.chooseLocalPackage()
        val request = nextPicker()
        val owner = fragment
        activity.supportFragmentManager.beginTransaction().detach(owner).commitNow()
        returnDocument(request, PACKAGE_URI)
        drain()
        assertTrue(fixture.opened.isEmpty())
        activity.supportFragmentManager.beginTransaction().attach(owner).commitNow()
        drain()
        assertTrue(latestDialog().isShowing)
        assertTrue(fixture.localInstalls.isEmpty())
        click(latestDialog(), AlertDialog.BUTTON_POSITIVE)
        assertEquals(1, fixture.localInstalls.size)
    }

    @Test
    fun realPreferenceActionsAreFirstGatedAndDisableWhileThePickerIsOpen() {
        val screen = PluginSettingsFragment()
        mount(screen, "settings")
        val firstSource = requireNotNull(screen.findPreference<Preference>(SOURCE_KEYS.first()))
        assertEquals(screen.preferenceScreen.getPreference(2), firstSource.parent)
        SOURCE_KEYS.forEach { assertTrue(requireNotNull(screen.findPreference<Preference>(it)).isEnabled) }
        val file = requireNotNull(screen.findPreference<Preference>("plugins_install_file"))
        file.onPreferenceClickListener!!.onPreferenceClick(file)
        val request = nextPicker()
        SOURCE_KEYS.forEach { assertFalse(requireNotNull(screen.findPreference<Preference>(it)).isEnabled) }
        returnDocument(request, null, Activity.RESULT_CANCELED)
        SOURCE_KEYS.forEach { assertTrue(requireNotNull(screen.findPreference<Preference>(it)).isEnabled) }

        val before = PluginManager.getRepositories(context)
        val shortcut = requireNotNull(screen.findPreference<Preference>("plugins_add_awesome_repository"))
        shortcut.onPreferenceClickListener!!.onPreferenceClick(shortcut)
        // The lookup is queued, so the old immediate-add shortcut would fail this assertion.
        assertEquals(before, PluginManager.getRepositories(context))
        assertFalse(requireNotNull(screen.findPreference<Preference>("plugins_add_awesome_repository")).isEnabled)
        activity.supportFragmentManager.beginTransaction().detach(screen).commitNow()
        preferences.edit().putBoolean(context.getString(R.string.plugins_enabled_key), false).commit()
        activity.supportFragmentManager.beginTransaction().attach(screen).commitNow()
        SOURCE_KEYS.forEach { assertNull(screen.findPreference<Preference>(it)) }

        activity.supportFragmentManager.beginTransaction().detach(screen).commitNow()
        preferences.edit().putBoolean(context.getString(R.string.plugins_enabled_key), true).commit()
        lockParentAccess()
        activity.supportFragmentManager.beginTransaction().attach(screen).commitNow()
        SOURCE_KEYS.forEach { assertNull(screen.findPreference<Preference>(it)) }
        assertNull(screen.findPreference<Preference>("plugins_add_awesome_repository"))
        assertFalse(requireNotNull(screen.findPreference<SwitchPreferenceCompat>(context.getString(R.string.plugins_enabled_key))).isEnabled)
    }

    @Test
    @SuppressLint("RestrictedApi") // Use the same isolated WorkManager delegate as other UI tests.
    fun installedPluginUpdateFromANewerLocalCatalogStillOpensThePackageDocumentPicker() {
        val installed = installFixture()
        val newer = signedFixture(versionCode = 2, versionName = "2.0")
        val catalog = newer.catalog.byteInputStream().use { PluginManager.prepareLocalCatalog(it) }
        val localSource = PluginManager.addLocalRepository(context, catalog)
        val client = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun callStart(call: Call) {
                // PluginManager clears interceptors; this retained callback stops before network.
                throw IllegalStateException("Offline catalog fixture")
            }
        }).build()
        val downloader = Mockito.mock(DownloaderImpl::class.java)
        Mockito.`when`(downloader.client).thenReturn(client)
        val workManager = Mockito.mock(WorkManagerImpl::class.java)
        val previousWorkManager = WorkManagerImpl.getInstance()
        WorkManagerImpl.setDelegate(workManager)
        try {
            Mockito.mockStatic(DownloaderImpl::class.java).use { downloadClass ->
                downloadClass.`when`<DownloaderImpl> { DownloaderImpl.getInstance() }.thenReturn(downloader)
                val screen = PluginSettingsFragment()
                mount(screen, "settings")
                drain()
                assertTrue(requireNotNull(screen.findPreference<Preference>("plugins_check_installed_updates")).isEnabled)
                val installedCategory = (0 until screen.preferenceScreen.preferenceCount)
                    .map { screen.preferenceScreen.getPreference(it) }
                    .filterIsInstance<PreferenceGroup>()
                    .single { it.title.toString() == context.getString(R.string.plugins_installed) }
                val row = (0 until installedCategory.preferenceCount).map { installedCategory.getPreference(it) }
                    .single { it.title.toString() == installed.name }
                assertTrue(row.summary.toString().contains(context.getString(R.string.plugin_update) + " 2.0"))
                row.onPreferenceClickListener!!.onPreferenceClick(row)
                val menu = latestDialog().listView
                assertTrue((0 until menu.adapter.count).any { menu.adapter.getItem(it).toString() == context.getString(R.string.plugin_updates_check_now) })
                val update = (0 until menu.adapter.count).single { menu.adapter.getItem(it).toString() == context.getString(R.string.plugin_update) }
                menu.performItemClick(menu.adapter.getView(update, null, menu), update, menu.adapter.getItemId(update))
                shadowOf(Looper.getMainLooper()).idle()
                val request = nextPicker()
                assertNull(activity.supportFragmentManager.findFragmentByTag(PluginUpdateDialogFragment.TAG))
                assertFalse(PluginUpdateCoordinator.state(context).checking)
                assertEquals(listOf(installed), PluginManager.getInstalled(context))
                assertTrue(localSource in PluginManager.getRepositories(context))
                Mockito.verifyNoInteractions(workManager)
                returnDocument(request, null, Activity.RESULT_CANCELED)
            }
        } finally {
            WorkManagerImpl.setDelegate(previousWorkManager)
        }
    }

    @Test
    @SuppressLint("RestrictedApi") // Keep periodic work isolated while exercising real consent.
    fun automaticUpdateConsentUsesRoundedMaterialAndRequiresConfirmation() {
        val workManager = Mockito.mock(WorkManagerImpl::class.java, Mockito.RETURNS_MOCKS)
        val previousWorkManager = WorkManagerImpl.getInstance()
        WorkManagerImpl.setDelegate(workManager)
        try {
            val screen = PluginSettingsFragment()
            mount(screen, "settings")
            fun requestConsent() {
                val toggle = requireNotNull(screen.findPreference<SwitchPreferenceCompat>("plugins_automatic_updates"))
                assertFalse(toggle.onPreferenceChangeListener!!.onPreferenceChange(toggle, true))
                shadowOf(Looper.getMainLooper()).idle()
            }

            assertFalse(PluginUpdateCoordinator.isAutomaticChecksEnabled(context))
            requestConsent()
            val canceled = latestDialog()
            assertRoundedMaterialDialog(canceled)
            assertEquals(context.getString(R.string.plugin_updates_automatic_consent), message(canceled))
            click(canceled, AlertDialog.BUTTON_NEGATIVE)
            assertFalse(PluginUpdateCoordinator.isAutomaticChecksEnabled(context))

            requestConsent()
            val accepted = latestDialog()
            assertRoundedMaterialDialog(accepted)
            assertFalse(PluginUpdateCoordinator.isAutomaticChecksEnabled(context))
            click(accepted, AlertDialog.BUTTON_POSITIVE)
            assertTrue(PluginUpdateCoordinator.isAutomaticChecksEnabled(context))
            assertFalse("Accepting update checks should not open an error dialog", ShadowDialog.getLatestDialog().isShowing)
        } finally {
            WorkManagerImpl.setDelegate(previousWorkManager)
        }
    }

    @Test
    @Config(qualifiers = "ar-ldrtl-w320dp-h640dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun availablePluginInstallUsesRoundedMaterialAndWrapsTheCompleteUrlInRtl() {
        val catalogUrl = "https://example.org/" + "long-plugin-project-name/".repeat(6) + "index.json"
        PluginManager.addRepository(context, catalogUrl)
        withRepositoryTransport(catalogUrl) {
            val screen = PluginSettingsFragment()
            mount(screen, "settings")
            drain()
            val refresh = (0 until screen.preferenceScreen.preferenceCount)
                .map { screen.preferenceScreen.getPreference(it) }
                .filterIsInstance<PreferenceGroup>()
                .flatMap { group -> (0 until group.preferenceCount).map { group.getPreference(it) } }
                .single { it.title.toString() == context.getString(R.string.plugins_refresh) }
            assertTrue(refresh.isEnabled)
            assertTrue(refresh.onPreferenceClickListener!!.onPreferenceClick(refresh))
            drain()
            val available = (0 until screen.preferenceScreen.preferenceCount)
                .map { screen.preferenceScreen.getPreference(it) }
                .filterIsInstance<PreferenceGroup>()
                .single { it.title.toString() == context.getString(R.string.plugins_available) }
            val row = (0 until available.preferenceCount).map { available.getPreference(it) }
                .single { it.title.toString().startsWith("Fixture plugin") }
            assertTrue(row.isEnabled)
            val installedBefore = PluginManager.getInstalled(context)
            row.onPreferenceClickListener!!.onPreferenceClick(row)
            shadowOf(Looper.getMainLooper()).idle()
            val dialog = latestDialog()
            assertRoundedMaterialDialog(dialog)
            val warning = message(dialog)
            assertEquals(context.getString(R.string.plugins_direct_install_warning, "Fixture plugin", catalogUrl), warning)
            assertTrue(warning.contains("F-Droid"))
            assertTrue(warning.contains(catalogUrl))
            assertEquals(View.LAYOUT_DIRECTION_RTL, dialog.context.resources.configuration.layoutDirection)

            val decor = requireNotNull(dialog.window).decorView
            decor.layoutDirection = View.LAYOUT_DIRECTION_RTL
            val width = (320 * decor.resources.displayMetrics.density).toInt()
            decor.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            decor.layout(0, 0, decor.measuredWidth, decor.measuredHeight)
            val messageView = requireNotNull(dialog.findViewById<TextView>(android.R.id.message))
            assertEquals(View.LAYOUT_DIRECTION_RTL, messageView.layoutDirection)
            val layout = requireNotNull(messageView.layout)
            assertTrue("The complete repository URL should wrap within the dialog", layout.lineCount > 1)
            assertEquals(messageView.text.length, layout.getLineEnd(layout.lineCount - 1))
            for (line in 0 until layout.lineCount) {
                assertEquals("Repository text must not be ellipsized", 0, layout.getEllipsisCount(line))
                assertTrue("Repository text must fit its left edge", layout.getLineLeft(line) >= -1f)
                assertTrue("Repository text must fit its right edge", layout.getLineRight(line) <= layout.width + 1f)
            }
            click(dialog, AlertDialog.BUTTON_NEGATIVE)
            assertEquals(installedBefore, PluginManager.getInstalled(context))
        }
    }

    @Test
    @Config(sdk = [23])
    fun restoredEnablePreferenceCannotExposeSourceActionsOnAndroidSix() {
        actions.showAddRepository()
        actions.showInstallFromProject()
        actions.chooseLocalPackage()
        assertFalse(actions.isBusy)
        assertTrue(fixture.resolved.isEmpty())
        assertNull(shadowOf(activity).nextStartedActivityForResult)
        val screen = PluginSettingsFragment()
        mount(screen, "settings")
        SOURCE_KEYS.forEach { assertNull(screen.findPreference<Preference>(it)) }
        assertFalse(requireNotNull(screen.findPreference<SwitchPreferenceCompat>(context.getString(R.string.plugins_enabled_key))).isEnabled)
    }

    private fun assertRoundedMaterialDialog(dialog: AlertDialog) {
        val background = requireNotNull(dialog.window).decorView.background
        assertTrue(background is InsetDrawable)
        val surface = (background as InsetDrawable).drawable
        assertTrue(surface is MaterialShapeDrawable)
        val shape = (surface as MaterialShapeDrawable).shapeAppearanceModel
        val density = dialog.context.resources.displayMetrics.density
        val bounds = RectF(0f, 0f, 320f * density, 640f * density)
        listOf(
            shape.topLeftCornerSize,
            shape.topRightCornerSize,
            shape.bottomLeftCornerSize,
            shape.bottomRightCornerSize
        ).forEach { corner ->
            assertEquals(28f * density, corner.getCornerSize(bounds), 0.01f)
        }
    }

    private fun withRepositoryTransport(catalogUrl: String, action: () -> Unit) {
        val client = Mockito.mock(OkHttpClient::class.java)
        val builder = Mockito.mock(OkHttpClient.Builder::class.java, Mockito.RETURNS_SELF)
        Mockito.`when`(client.newBuilder()).thenReturn(builder)
        Mockito.`when`(builder.interceptors()).thenReturn(mutableListOf())
        Mockito.`when`(builder.networkInterceptors()).thenReturn(mutableListOf())
        Mockito.`when`(builder.build()).thenReturn(client)
        val placeholder = Request.Builder().url(catalogUrl).build()
        Mockito.`when`(client.newCall(Mockito.any(Request::class.java) ?: placeholder)).thenAnswer { invocation ->
            val request = invocation.getArgument<Request>(0)
            assertEquals("no-cache", request.header("Cache-Control"))
            val catalog = if (request.url.toString() == catalogUrl) {
                fixture.signed.catalog
            } else {
                """{"formatVersion":1,"name":"Empty fixture","plugins":[]}"""
            }
            val response = Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(catalog.toResponseBody())
                .build()
            Mockito.mock(Call::class.java).also { call ->
                Mockito.`when`(call.execute()).thenReturn(response)
            }
        }
        val downloader = Mockito.mock(DownloaderImpl::class.java)
        Mockito.`when`(downloader.client).thenReturn(client)
        Mockito.mockStatic(DownloaderImpl::class.java).use { downloadClass ->
            downloadClass.`when`<DownloaderImpl> { DownloaderImpl.getInstance() }.thenReturn(downloader)
            action()
        }
    }

    private fun openProject() {
        actions.showInstallFromProject()
        // OnShow installs the validated positive-button listener on the next main-loop turn.
        shadowOf(Looper.getMainLooper()).idle()
        val input = latestDialog()
        input.findViewById<EditText>(R.id.dialogEditText)!!.setText(PROJECT_URL)
        click(input, AlertDialog.BUTTON_POSITIVE)
        drain()
    }

    private fun installFixture(): PluginManager.InstalledPlugin {
        PluginManager.installDownloaded(context, CATALOG_URL, fixture.signed.repository().plugins.single(), fixture.signed.bytes)
        return PluginManager.getInstalled(context).single()
    }

    private fun openUpdateSourceInput(installed: PluginManager.InstalledPlugin): AlertDialog {
        actions.showUpdateSources(installed)
        click(latestDialog(), AlertDialog.BUTTON_POSITIVE)
        return latestDialog()
    }

    private fun openRepositoryPicker() {
        actions.showAddRepository()
        click(latestDialog(), AlertDialog.BUTTON_NEUTRAL)
    }

    private fun nextPicker(): Int {
        val request = shadowOf(activity).nextStartedActivityForResult
        assertNotNull(request)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, request.intent.action)
        return request.requestCode
    }

    private fun returnDocument(request: Int, uri: Uri?, result: Int = Activity.RESULT_OK) {
        activity.activityResultRegistry.dispatchResult(request, result, uri?.let { Intent().setData(it) })
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun drain() {
        io.triggerActions()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun mount(value: Fragment, tag: String) {
        activity.supportFragmentManager.beginTransaction().replace(R.id.settings_fragment_holder, value, tag).commitNow()
    }

    private fun latestDialog(): AlertDialog {
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue(
            "Expected a visible consent or input dialog; last toast=${ShadowToast.getTextOfLatestToast()}, " +
                "resolved=${fixture.resolved}, opened=${fixture.opened}",
            dialog is AlertDialog && dialog.isShowing
        )
        return dialog as AlertDialog
    }

    private fun message(dialog: AlertDialog) = dialog.findViewById<TextView>(android.R.id.message)!!.text.toString()

    private fun click(dialog: AlertDialog, button: Int) {
        dialog.getButton(button).performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun lockParentAccess() {
        assertTrue(KidsMode.setPin(context, "1234"))
        KidsMode.grantParentAccess()
        assertTrue(KidsMode.setEnabled(context, ProfileManager.getActiveProfileId(context), true))
        KidsMode.lock()
        assertFalse(PluginManager.canManage(context))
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
        var launchFailure: RuntimeException? = null

        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.LightTheme)
            super.onCreate(savedInstanceState)
            setContentView(FrameLayout(this).apply { id = R.id.settings_fragment_holder })
        }

        override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
            launchFailure?.let { throw it }
            super.startActivityForResult(intent, requestCode, options)
        }
    }

    class SourceFragment : Fragment() {
        private val session get() = requireNotNull(currentSession)
        internal val actions = PluginSourceActions(
            fragment = this,
            knownRepositories = { session.repositories },
            onChanged = { session.changed++ },
            onBusyChanged = {},
            installRemote = { source, entry -> session.remoteInstalls += Install(this, source, entry) },
            installLocal = { source, entry, uri -> session.localInstalls += Install(this, source, entry, uri) },
            resolve = { source ->
                session.resolved += source
                session.resolve(source)
            },
            openInput = { uri ->
                session.opened += uri
                session.openFailure?.let { throw it }
                requireNotNull(session.documents[uri]).inputStream()
            },
            installRemoteWithUpdates = { source, entry, updateSource ->
                session.remoteUpdates += UpdateInstall(source, entry, updateSource)
            }
        )

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            actions.restoreState(savedInstanceState)
        }

        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View = FrameLayout(requireContext())

        override fun onSaveInstanceState(outState: Bundle) {
            super.onSaveInstanceState(outState)
            actions.saveState(outState)
        }

        override fun onDestroyView() {
            actions.onDestroyView()
            super.onDestroyView()
        }
    }

    private data class Install(val owner: SourceFragment, val source: String, val entry: PluginRepository.Entry, val uri: Uri? = null)

    private data class UpdateInstall(val source: String, val entry: PluginRepository.Entry, val updateSource: PluginUpdateSource?)

    private class Session(val signed: SignedFixture) {
        var changed = 0
        var openFailure: RuntimeException? = null
        val opened = mutableListOf<Uri>()
        val resolved = mutableListOf<String>()
        val remoteInstalls = mutableListOf<Install>()
        val remoteUpdates = mutableListOf<UpdateInstall>()
        val localInstalls = mutableListOf<Install>()
        var repositories: Map<String, Result<PluginRepository>> = emptyMap()
        var resolve: (String) -> List<ResolvedPluginSource> = { listOf(ResolvedPluginSource(signed.repository(it))) }
        val documents = mutableMapOf(CATALOG_URI to signed.catalog.toByteArray(), PACKAGE_URI to signed.bytes)
    }

    private data class SignedFixture(val bytes: ByteArray, val catalog: String) {
        fun repository(url: String = CATALOG_URL): PluginRepository = PluginRepository.parse(url, catalog)
    }

    /** Authentic digest/signature metadata; this fixture's placeholder DEX is never executed. */
    private fun signedFixture(versionCode: Int = 1, versionName: String = "1.0", nsfw: Boolean = false, publisherSeed: Int = 0): SignedFixture {
        val manifest = JsonObject().apply {
            put("pluginId", PLUGIN_ID)
            put("name", "Fixture plugin")
            put("author", CATALOG_NAME)
            put("versionCode", versionCode)
            put("versionName", versionName)
            put("apiVersion", "1.0")
            put("entryClass", "org.example.FixturePlugin")
        }
        val bytes = ByteArrayOutputStream().use { buffer ->
            ZipOutputStream(buffer).use { output ->
                for ((name, content) in mapOf("plugin.json" to JsonWriter.string(manifest).toByteArray(), "classes.dex" to byteArrayOf(1, 2, 3))) {
                    output.putNextEntry(ZipEntry(name))
                    output.write(content)
                    output.closeEntry()
                }
            }
            buffer.toByteArray()
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val key = Ed25519PrivateKeyParameters(ByteArray(32) { (it + publisherSeed).toByte() }, 0)
        val signature = Ed25519Signer().run {
            init(true, key)
            update(digest, 0, digest.size)
            Base64.toBase64String(generateSignature())
        }
        val entry = JsonObject().apply {
            putAll(manifest)
            put("package", PACKAGE_URL)
            put("sha256", Hex.toHexString(digest))
            put("signature", signature)
            put("publicKey", Base64.toBase64String(key.generatePublicKey().encoded))
            put("nsfw", nsfw)
        }
        val catalog = JsonWriter.string(
            JsonObject().apply {
                put("formatVersion", 1)
                put("name", CATALOG_NAME)
                put("plugins", JsonArray(listOf(entry)))
            }
        )
        return SignedFixture(bytes, catalog)
    }

    private companion object {
        const val SOURCE_TAG = "source"
        const val CATALOG_NAME = "Fixture publisher"
        const val PLUGIN_ID = "org.example.source.fixture"
        const val CATALOG_URL = "https://example.org/plugins/index.json"
        const val PACKAGE_URL = "https://example.org/plugins/fixture.ppp"
        const val PROJECT_URL = "https://github.com/example/plugins"
        val CATALOG_URI: Uri = Uri.parse("content://plugin-test/index.json")
        val PACKAGE_URI: Uri = Uri.parse("content://plugin-test/fixture.ppp")
        val SOURCE_KEYS = listOf("plugins_add_repository", "plugins_install_project", "plugins_install_file")
        var currentSession: Session? = null
    }
}
