/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RadioArtworkFilesTest {
    private val root = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, UUID.randomUUID().toString())
    private val station = "https://radio.example/station"

    @After
    fun cleanup() {
        root.deleteRecursively()
    }

    @Test
    fun isolatesProfilesAndStationsAndReopensCanonicalIdentity() {
        val first = RadioArtworkFiles(root, "first")
        val second = RadioArtworkFiles(root, "../second")
        first.replace(station, png(Color.RED).inputStream())
        second.replace(station, png(Color.BLUE).inputStream())
        assertEquals(Color.RED, pixel(RadioArtworkFiles(root, "first").read("$station#ignored")!!))
        assertEquals(Color.BLUE, pixel(second.read(station)!!))
        assertNull(first.read("https://radio.example/another"))
        assertTrue(root.listFiles()!!.all { it.name.matches(Regex("[a-f0-9]{64}")) })
        first.remove(station)
        assertNull(first.read(station))
        assertEquals(Color.BLUE, pixel(second.read(station)!!))
    }

    @Test
    fun deletingProfileArtworkIsIdempotentAndPreservesOtherProfiles() {
        val first = RadioArtworkFiles(root, "first")
        val second = RadioArtworkFiles(root, "second")
        val another = "https://radio.example/another"
        first.replace(station, png(Color.RED).inputStream())
        first.replace(another, png(Color.GREEN).inputStream())
        second.replace(station, png(Color.BLUE).inputStream())

        first.delete()
        first.delete()

        assertNull(first.read(station))
        assertNull(first.read(another))
        assertEquals(Color.BLUE, pixel(second.read(station)!!))
        assertEquals(1, root.listFiles()!!.size)
    }

    @Test
    fun revokedArtworkWriteKeepsPreviousImageAndFileIdentity() {
        val store = RadioArtworkFiles(root, "profile")
        store.replace(station, png(Color.RED).inputStream())
        val original = store.read(station)
        val file = store.existingFile(station)
        assertTrue(file?.isFile == true)
        assertThrows(IOException::class.java) {
            store.replace(station, png(Color.BLUE).inputStream()) { false }
        }
        assertArrayEquals(original, store.read(station))
        assertEquals(file, store.existingFile(station))
        store.remove(station)
        assertNull(store.existingFile(station))
    }

    @Test
    fun invalidReplacementKeepsExistingImageAndValidReplacementUpdatesIt() {
        val store = RadioArtworkFiles(root, "profile")
        store.replace(station, png(Color.RED).inputStream())
        val original = store.read(station)
        assertThrows(IOException::class.java) { store.replace(station, "bad image".byteInputStream()) }
        assertArrayEquals(original, store.read(station))
        store.replace(station, png(Color.GREEN).inputStream())
        assertEquals(Color.GREEN, pixel(store.read(station)!!))
        store.remove(station)
        store.remove(station)
        assertNull(store.read(station))
    }

    @Test
    fun rejectsOversizedStoredFileInsteadOfReadingItUnbounded() {
        val store = RadioArtworkFiles(root, "profile")
        store.replace(station, png(Color.RED).inputStream())
        val stored = root.listFiles()!!.single().listFiles()!!.single()
        stored.writeBytes(ByteArray(RadioArtworkNormalizer.MAX_OUTPUT_BYTES + 1))
        assertThrows(IOException::class.java) { store.read(station) }
    }

    @Test
    fun fileCountLimitAllowsReplacementButRejectsNewArtworkUntilSpaceIsFreed() {
        val store = RadioArtworkFiles(root, "profile")
        val another = "https://radio.example/another"
        store.replace(station, png(Color.RED).inputStream())
        val directory = root.listFiles()!!.single()
        val fillers = (1..511).map { index ->
            File(directory, "%064x.png".format(index)).also { assertTrue(it.createNewFile()) }
        }
        assertThrows(IOException::class.java) {
            store.replace(another, png(Color.BLUE).inputStream())
        }
        assertNull(store.read(another))
        store.replace(station, png(Color.GREEN).inputStream())
        assertEquals(Color.GREEN, pixel(store.read(station)!!))
        assertTrue(fillers.first().delete())
        store.replace(another, png(Color.BLUE).inputStream())
        assertEquals(Color.BLUE, pixel(store.read(another)!!))
    }

    @Test
    fun byteQuotaRejectsReplacementWithoutDestroyingExistingArtwork() {
        val store = RadioArtworkFiles(root, "profile")
        store.replace(station, png(Color.RED).inputStream())
        val original = store.read(station)
        val directory = root.listFiles()!!.single()
        val filler = File(directory, "f".repeat(64) + ".png")
        RandomAccessFile(filler, "rw").use { it.setLength(32L * 1024 * 1024) }
        assertThrows(IOException::class.java) {
            store.replace(station, png(Color.GREEN).inputStream())
        }
        assertArrayEquals(original, store.read(station))
        val otherProfile = RadioArtworkFiles(root, "other-profile")
        otherProfile.replace(station, png(Color.BLUE).inputStream())
        assertEquals(Color.BLUE, pixel(otherProfile.read(station)!!))
        assertTrue(filler.delete())
        store.replace(station, png(Color.GREEN).inputStream())
        assertEquals(Color.GREEN, pixel(store.read(station)!!))
    }

    private fun png(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(color)
            return ByteArrayOutputStream().also {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    private fun pixel(bytes: ByteArray): Int {
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        return try {
            bitmap.getPixel(0, 0)
        } finally {
            bitmap.recycle()
        }
    }
}
