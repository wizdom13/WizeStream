/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.plugin

/** Shared ABI boundary for defaults missing from separately desugared plugin implementations. */
internal object PluginDefaultMethodCompat {
    /**
     * Permit the host fallback only if lookup finds no concrete class declaration.
     * An AbstractMethodError thrown inside implemented plugin code must propagate unchanged.
     */
    fun requireMissingDefault(
        receiver: Any,
        name: String,
        failure: AbstractMethodError,
        vararg parameterTypes: Class<*>
    ) {
        val declaration = try {
            receiver.javaClass.getMethod(name, *parameterTypes)
        } catch (_: NoSuchMethodException) {
            null
        }
        if (declaration != null && !declaration.declaringClass.isInterface) throw failure
    }
}
