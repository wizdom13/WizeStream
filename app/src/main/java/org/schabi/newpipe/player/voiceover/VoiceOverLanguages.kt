/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.voiceover

/** Language capabilities from vot.js 990c9c1, packages/shared/src/data/consts.ts. */
object VoiceOverLanguages {
    const val AUTO = "auto"

    val sourceLanguages: List<String> = listOf(AUTO, "ru", "en", "zh", "ko", "ar", "fr", "it", "es", "de", "ja")
    val targetLanguages: List<String> = listOf("ru", "en", "kk")
}
