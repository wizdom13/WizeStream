/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.plugin

import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class PluginDefaultMethodCompatTest {
    open class Concrete {
        fun read(): String = "value"
        fun callback(error: Exception): String = error.message.orEmpty()
    }

    private class Inherited : Concrete()

    @Test
    fun concreteAndInheritedImplementationsPreserveTheOriginalLinkageFailure() {
        val failure = AbstractMethodError("internal dependency failure")
        val receiver = Inherited()
        val readFailure = assertThrows(AbstractMethodError::class.java) {
            PluginDefaultMethodCompat.requireMissingDefault(receiver, "read", failure)
        }
        val callbackFailure = assertThrows(AbstractMethodError::class.java) {
            PluginDefaultMethodCompat.requireMissingDefault(receiver, "callback", failure, Exception::class.java)
        }
        assertSame(failure, readFailure)
        assertSame(failure, callbackFailure)
    }

    @Test
    fun absentDeclarationAndWrongOverloadAllowTheHostFallback() {
        val failure = AbstractMethodError("missing default")
        val receiver = Concrete()
        PluginDefaultMethodCompat.requireMissingDefault(receiver, "absent", failure)
        PluginDefaultMethodCompat.requireMissingDefault(receiver, "callback", failure)
    }
}
