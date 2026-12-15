/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import java.io.File
import java.io.IOException
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StateCacheFileTest {
    @get:Rule
    val directory = TemporaryFolder()

    @Test
    fun publishesReadableLegacyStateWithoutLeavingTemporaryFiles() {
        val target = File(directory.root, "state.cache")
        val state = arrayListOf("fixture", 42)

        StateCacheFile.write(target, state)

        assertEquals(state, read(target))
        assertEquals(setOf(target.name), directory.root.list()?.toSet())
    }

    @Test
    fun failedSerializationDoesNotPublishPartialState() {
        val target = File(directory.root, "state.cache")

        assertThrows(IOException::class.java) {
            StateCacheFile.write(target, FailingState())
        }

        assertFalse(target.exists())
        assertEquals(emptySet<String>(), directory.root.list()?.toSet())
    }

    @Test
    fun failedReplacementPreservesExistingState() {
        val target = File(directory.root, "state.cache")
        val state = arrayListOf("previous", 7)
        StateCacheFile.write(target, state)

        assertThrows(IOException::class.java) {
            StateCacheFile.write(target, FailingState())
        }

        assertEquals(state, read(target))
        assertEquals(setOf(target.name), directory.root.list()?.toSet())
    }

    private fun read(file: File): Any? = ObjectInputStream(file.inputStream()).use { it.readObject() }

    private class FailingState : Serializable {
        @Suppress("unused")
        private fun writeObject(output: ObjectOutputStream) {
            output.writeInt(42)
            throw IOException("Fixture")
        }
    }
}
