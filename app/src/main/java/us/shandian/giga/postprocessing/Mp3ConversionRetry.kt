/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.postprocessing

import java.io.IOException

/** Only encoder failures can restart the complete temporary conversion. */
internal object Mp3ConversionRetry {
    fun interface Conversion {
        @Throws(IOException::class)
        fun run(allowNative: Boolean)
    }

    fun interface CancellationCheck {
        @Throws(IOException::class)
        fun run()
    }

    @JvmStatic
    @Throws(IOException::class)
    fun run(conversion: Conversion, checkCancellation: CancellationCheck, onFallback: Runnable) {
        try {
            conversion.run(true)
        } catch (_: NativeMp3EncodingException) {
            checkCancellation.run()
            onFallback.run()
            conversion.run(false)
        }
    }
}
