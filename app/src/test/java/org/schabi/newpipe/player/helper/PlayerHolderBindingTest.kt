// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player.helper

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.player.PlayerService

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class PlayerHolderBindingTest {
    @Test
    fun absentServiceNeverRegistersTheCallingScreen() {
        val owner = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            var attempts = 0
            var releases = 0
            var connection: ServiceConnection? = null

            override fun bindService(service: Intent, conn: ServiceConnection, flags: Int): Boolean {
                assertEquals(0, flags)
                assertEquals(PlayerService.BIND_PLAYER_HOLDER_ACTION, service.action)
                connection = conn
                attempts++
                return false
            }

            override fun unbindService(conn: ServiceConnection) {
                assertSame(connection, conn)
                releases++
            }
        }
        val holder = PlayerHolder.getInstance()
        repeat(2) {
            val screen = object : ContextWrapper(owner) {
                override fun getApplicationContext(): Context = owner

                override fun bindService(service: Intent, conn: ServiceConnection, flags: Int): Boolean = error("Service registration must not retain the screen")
            }
            holder.tryBindIfNeeded(screen)
            assertFalse(holder.isBound)
        }
        assertEquals(2, owner.attempts)
        assertEquals(2, owner.releases)
    }
}
