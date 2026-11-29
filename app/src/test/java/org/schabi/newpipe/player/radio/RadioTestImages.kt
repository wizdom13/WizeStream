/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.radio

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Random
import javax.imageio.ImageIO

/** Generates an actual encoded image so artwork validation exercises decoder bounds. */
internal object RadioTestImages {
    fun png(width: Int = 2, height: Int = 2): ByteArray = ByteArrayOutputStream().use { output ->
        check(ImageIO.write(BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB), "png", output))
        output.toByteArray()
    }

    fun jpeg(width: Int = 2, height: Int = 2, noise: Boolean = false): ByteArray = ByteArrayOutputStream().use { output ->
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        if (noise) {
            val random = Random(0)
            for (y in 0 until height) for (x in 0 until width) image.setRGB(x, y, random.nextInt(0x1000000))
        }
        check(ImageIO.write(image, "jpeg", output))
        output.toByteArray()
    }

    fun corruptPngPixels(data: ByteArray): ByteArray {
        val corrupted = data.copyOf()
        var offset = 8
        while (offset + 12 <= data.size) {
            val length = ByteBuffer.wrap(data, offset, 4).int
            if (String(data, offset + 4, 4, Charsets.US_ASCII) == "IDAT") {
                corrupted.fill(0, offset + 8, offset + 8 + length)
                return corrupted
            }
            offset += length + 12
        }
        error("The generated PNG has no IDAT chunk")
    }
}
