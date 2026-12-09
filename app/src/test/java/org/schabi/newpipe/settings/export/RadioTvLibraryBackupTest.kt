/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.export

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.preference.PreferenceManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.schabi.newpipe.local.radio.RadioArtworkFiles
import org.schabi.newpipe.local.radio.RadioStation
import org.schabi.newpipe.local.radio.RadioStationStore
import org.schabi.newpipe.local.tv.TvChannel
import org.schabi.newpipe.local.tv.TvLibrary
import org.schabi.newpipe.local.tv.TvPlaylist
import org.schabi.newpipe.local.tv.TvPlaylistStore
import org.schabi.newpipe.local.tv.TvStreamOrigin
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.streams.io.StoredFileHelper
import us.shandian.giga.io.FileStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RadioTvLibraryBackupTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val contexts = mutableListOf<LibraryContext>()
    private val profile = ProfileManager.DEFAULT_PROFILE_ID
    private val station = RadioStation(
        "Radio", "https://radio.example/play?station=1", "Saved description", true,
        "https://radio.example/logo.png", "station-id", "Lebanon", "Arabic", "jazz",
        "https://radio.example/", "AAC", 128, DirectStreamDescriptor.Source.RADIO_BROWSER
    )
    private val channel = TvChannel(
        "TV", "https://tv.example/stream", "News", "https://tv.example/logo.png", true,
        "channel-id", "LB", listOf("https://tv.example/alternative"),
        listOf(TvStreamOrigin("https://tv.example/alternative", DirectStreamDescriptor.Source.PLAYLIST, "Custom source", "https://tv.example/list.m3u", "original-id", "LB"))
    )
    private val library = TvLibrary(
        listOf(TvPlaylist("custom", "Saved channels", "https://tv.example/list.m3u", listOf(channel), 123L)),
        setOf(channel.alternatives.single(), channel.url)
    )

    @After
    fun cleanup() {
        contexts.forEach(LibraryContext::cleanup)
    }

    @Test
    fun freshRestorePreservesAllProfilesOrderAlternativesMetadataAndFavorites() {
        val source = context()
        save(source, profile, listOf(station, station.copy(name = "Second", url = "https://radio.example/second")), library)
        val study = requireNotNull(ProfileManager.createProfile(source, "Study")).id
        val studyStation = station.copy(name = "Study radio", url = "https://radio.example/study")
        val studyLibrary = library.copy(playlists = library.playlists.map { it.copy(name = "Study TV") }, favorites = emptySet())
        save(source, study, listOf(studyStation), studyLibrary)
        val backup = export(source)
        val target = context()

        RadioTvLibraryBackup.stage(target, backup).use { restore ->
            assertTrue(RadioStationStore(target, profile).read().isEmpty())
            assertFalse(TvPlaylistStore(target, profile).hasStoredLibrary())
            // Full restore imports the profile identities before applying profile-owned libraries.
            copyPreferences(source, target)
            restore.apply()
            restore.commit()
        }

        assertEquals(RadioStationStore(source, profile).read(), RadioStationStore(target, profile).read())
        assertEquals(listOf(studyStation), RadioStationStore(target, study).read())
        assertEquals(library, TvPlaylistStore(target, profile).read())
        assertEquals(studyLibrary, TvPlaylistStore(target, study).read())
        assertTrue(stagingDirectories(target).isEmpty())
    }

    @Test
    fun legacyZipWithoutOptionalEntriesPreservesExistingLibraries() {
        val target = context()
        save(target, profile, listOf(station), library)
        val backup = zip(target, "newpipe.db", "older backup")

        RadioTvLibraryBackup.stage(target, backup).use {
            it.apply()
            it.commit()
        }

        assertEquals(listOf(station), RadioStationStore(target, profile).read())
        assertEquals(library, TvPlaylistStore(target, profile).read())
    }

    @Test
    fun newEmptyLibrariesReplaceExistingContentsWithoutChangingOtherProfiles() {
        val source = context()
        ProfileManager.getProfiles(source)
        val target = context()
        save(target, profile, listOf(station), library)
        val other = requireNotNull(ProfileManager.createProfile(target, "Keep")).id
        save(target, other, listOf(station), library)

        RadioTvLibraryBackup.stage(target, export(source)).use {
            it.apply()
            it.commit()
        }

        assertTrue(RadioStationStore(target, profile).read().isEmpty())
        assertEquals(TvLibrary(), TvPlaylistStore(target, profile).read())
        assertEquals(listOf(station), RadioStationStore(target, other).read())
        assertEquals(library, TvPlaylistStore(target, other).read())
    }

    @Test
    fun libraryPayloadCannotCreateAnUnknownProfile() {
        val source = context()
        val unknown = requireNotNull(ProfileManager.createProfile(source, "Source only")).id
        save(source, unknown, listOf(station), library)
        val target = context()

        RadioTvLibraryBackup.stage(target, export(source)).use {
            it.apply()
            it.commit()
        }

        assertNull(ProfileManager.getProfile(target, unknown))
        assertFalse(RadioStationStore(target, unknown).hasStoredLibrary())
        assertFalse(TvPlaylistStore(target, unknown).hasStoredLibrary())
    }

    @Test
    fun cancellationAndALaterImportFailureRestoreExistingLibraries() {
        val source = context()
        save(source, profile, listOf(station.copy(name = "Imported")), library.copy(favorites = emptySet()))
        val target = context()
        save(target, profile, listOf(station), library)
        val backup = export(source)
        val cancelled = RadioTvLibraryBackup.stage(target, backup)
        cancelled.close()
        cancelled.close()
        assertThrows(IllegalStateException::class.java) { cancelled.apply() }
        assertThrows(IllegalStateException::class.java) { cancelled.commit() }
        assertEquals(listOf(station), RadioStationStore(target, profile).read())
        assertEquals(library, TvPlaylistStore(target, profile).read())
        assertTrue(stagingDirectories(target).isEmpty())

        RadioTvLibraryBackup.stage(target, backup).use { restore ->
            restore.apply()
            assertEquals("Imported", RadioStationStore(target, profile).read().single().name)
            // The enclosing importer invokes rollback if a later restore step fails.
            restore.rollback()
        }

        assertEquals(listOf(station), RadioStationStore(target, profile).read())
        assertEquals(library, TvPlaylistStore(target, profile).read())
        assertTrue(stagingDirectories(target).isEmpty())
    }

    @Test
    fun tvWriteFailureRollsBackAlreadyAppliedRadioAndKeepsAnAbsentTvStoreAbsent() {
        val source = context()
        save(source, profile, listOf(station.copy(name = "Imported")), library)
        val target = context()
        assertTrue(RadioStationStore(target, ProfileManager.getActiveProfileId(target)).setFavorite(station, true))
        File(target.filesDir, "live-tv").writeText("not a directory")

        RadioTvLibraryBackup.stage(target, export(source)).use { restore ->
            assertThrows(IOException::class.java) { restore.apply() }
            restore.rollback()
        }

        assertEquals(listOf(station), RadioStationStore(target, profile).read())
        assertFalse(TvPlaylistStore(target, profile).hasStoredLibrary())
        assertTrue(stagingDirectories(target).isEmpty())
    }

    @Test
    fun malformedUnsafeDuplicateAndUnsupportedRecordsFailBeforeAnyMutation() {
        val target = context()
        save(target, profile, listOf(station), library)
        val good = radioRecord(profile)
        val badRecords = listOf(
            "not JSON",
            radioRecord("../outside"),
            JSONObject(good).put("version", 2).toString(),
            JSONObject(good).put("library", JSONArray().put(station.copy(url = "https://user:secret@radio.example/live").json())).toString(),
            "$good\n$good"
        )
        badRecords.forEach { record ->
            assertThrows(IOException::class.java) {
                RadioTvLibraryBackup.stage(target, zip(target, BackupFileLocator.FILE_NAME_RADIO_LIBRARIES, record))
            }
            assertEquals(listOf(station), RadioStationStore(target, profile).read())
            assertEquals(library, TvPlaylistStore(target, profile).read())
            assertTrue(stagingDirectories(target).isEmpty())
        }
    }

    @Test
    fun byteProfileAndNativeLibraryLimitsAreEnforcedBeforeMutation() {
        val target = context()
        ProfileManager.getProfiles(target)
        val records = radioRecord(profile) + "\n" + radioRecord(UUID.randomUUID().toString())
        val backup = zip(target, BackupFileLocator.FILE_NAME_RADIO_LIBRARIES, records)
        listOf(
            RadioTvLibraryBackup.Limits(recordBytes = 32),
            RadioTvLibraryBackup.Limits(totalBytes = 32),
            RadioTvLibraryBackup.Limits(profiles = 1)
        ).forEach { limits -> assertThrows(IOException::class.java) { RadioTvLibraryBackup.stage(target, backup, limits) } }

        val tooMany = JSONObject().put("playlists", JSONArray().apply { repeat(TvPlaylistStore.MAX_PLAYLISTS + 1) { put(library.playlists.single().json()) } })
            .put("favorites", JSONArray())
        val tvRecord = JSONObject().put("version", 1).put("profileId", profile).put("library", tooMany).toString()
        assertThrows(IOException::class.java) { RadioTvLibraryBackup.stage(target, zip(target, BackupFileLocator.FILE_NAME_TV_LIBRARIES, tvRecord)) }
        assertFalse(RadioStationStore(target, profile).hasStoredLibrary())
        assertFalse(TvPlaylistStore(target, profile).hasStoredLibrary())
        assertTrue(stagingDirectories(target).isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun artworkRestoresAcrossDevicesAndRollsBackWithLibraries() {
        val source = context()
        val target = context()
        val custom = station.copy(source = DirectStreamDescriptor.Source.CUSTOM)
        save(source, profile, listOf(custom), library)
        save(target, profile, listOf(custom), library)
        RadioArtworkFiles(source, profile).replace(custom.url, png(Color.GREEN).inputStream())
        RadioArtworkFiles(target, profile).replace(custom.url, png(Color.RED).inputStream())
        val other = requireNotNull(ProfileManager.createProfile(target, "Keep artwork")).id
        save(target, other, listOf(custom), library)
        RadioArtworkFiles(target, other).replace(custom.url, png(Color.BLUE).inputStream())
        val archive = export(source)

        RadioTvLibraryBackup.stage(target, archive).use {
            it.apply()
            assertEquals(Color.GREEN, color(RadioArtworkFiles(target, profile).read(custom.url)))
            it.rollback()
        }
        assertEquals(Color.RED, color(RadioArtworkFiles(target, profile).read(custom.url)))
        RadioTvLibraryBackup.stage(target, archive).use {
            it.apply()
            it.commit()
        }
        assertEquals(Color.GREEN, color(RadioArtworkFiles(target, profile).read(custom.url)))
        assertEquals(Color.BLUE, color(RadioArtworkFiles(target, other).read(custom.url)))
        assertTrue(stagingDirectories(target).isEmpty())

        // A new explicit empty artwork record clears the destination; an older ZIP leaves it alone.
        RadioTvLibraryBackup.stage(target, zip(target, BackupFileLocator.FILE_NAME_RADIO_LIBRARIES, radioRecord(profile))).use {
            it.apply()
            it.commit()
        }
        assertEquals(Color.GREEN, color(RadioArtworkFiles(target, profile).read(custom.url)))
        RadioArtworkFiles(source, profile).remove(custom.url)
        RadioTvLibraryBackup.stage(target, export(source)).use {
            it.apply()
            it.commit()
        }
        assertNull(RadioArtworkFiles(target, profile).read(custom.url))
        assertEquals(Color.BLUE, color(RadioArtworkFiles(target, other).read(custom.url)))
    }

    @Test
    fun artworkProfileWithoutLibraryIsRejectedBeforeMutation() {
        val target = context()
        save(target, profile, listOf(station), library)
        val marker = JSONObject().put("version", 1).put("profileId", profile).toString()
        assertThrows(IOException::class.java) {
            RadioTvLibraryBackup.stage(target, zip(target, BackupFileLocator.FILE_NAME_RADIO_ARTWORK, marker))
        }
        assertEquals(listOf(station), RadioStationStore(target, profile).read())
        assertTrue(stagingDirectories(target).isEmpty())
    }

    private fun png(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        return try {
            ByteArrayOutputStream().also { check(bitmap.apply { eraseColor(color) }.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    private fun color(bytes: ByteArray?): Int {
        val png = requireNotNull(bytes)
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(png, 0, png.size))
        return try {
            bitmap.getPixel(0, 0)
        } finally {
            bitmap.recycle()
        }
    }

    private fun radioRecord(profile: String) = JSONObject().put("version", 1).put("profileId", profile)
        .put("library", JSONArray().put(station.json())).toString()

    private fun save(context: Context, profile: String, stations: List<RadioStation>, tv: TvLibrary) {
        assertTrue(ProfileManager.setActiveProfile(context, profile))
        stations.forEach { assertTrue(RadioStationStore(context, profile).setFavorite(it, true)) }
        TvPlaylistStore(context, profile).write(tv)
    }

    private fun export(context: Context): StoredFileHelper {
        val file = File.createTempFile("libraries-", ".zip", context.cacheDir)
        ZipOutputStream(file.outputStream()).use { RadioTvLibraryBackup.export(context, it) }
        return storedFile(file)
    }

    private fun zip(context: Context, entry: String, content: String): StoredFileHelper {
        val file = File.createTempFile("input-", ".zip", context.cacheDir)
        ZipOutputStream(file.outputStream()).use {
            it.putNextEntry(ZipEntry(entry))
            it.write(content.toByteArray(Charsets.UTF_8))
            it.closeEntry()
        }
        return storedFile(file)
    }

    private fun storedFile(file: File): StoredFileHelper = mock(StoredFileHelper::class.java).also {
        `when`(it.stream).thenAnswer { FileStream(file) }
    }

    private fun copyPreferences(source: Context, target: Context) {
        ImportExportManager(BackupFileLocator(target)).replacePreferences(
            PreferenceManager.getDefaultSharedPreferences(target),
            PreferenceManager.getDefaultSharedPreferences(source).all
        )
    }

    private fun stagingDirectories(context: Context) = context.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("radio-tv-import-") }
    private fun context() = LibraryContext(app).also(contexts::add)

    private class LibraryContext(base: Context) : ContextWrapper(base) {
        private val token = UUID.randomUUID().toString()
        private val folder = File(base.cacheDir, "radio-tv-test-$token").apply { mkdirs() }
        private val preferenceNames = hashSetOf<String>()
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = File(folder, "files").apply { mkdirs() }
        override fun getNoBackupFilesDir(): File = File(folder, "no-backup").apply { mkdirs() }
        override fun getCacheDir(): File = File(folder, "cache").apply { mkdirs() }
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val scoped = "$token-$name"
            preferenceNames.add(scoped)
            return baseContext.getSharedPreferences(scoped, mode)
        }
        fun cleanup() {
            preferenceNames.forEach { baseContext.getSharedPreferences(it, MODE_PRIVATE).edit().clear().commit() }
            folder.deleteRecursively()
        }
    }
}
