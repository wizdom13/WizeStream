/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import org.schabi.newpipe.extractor.exceptions.ParsingException

/** Chat capability is separate from the media's live/finite playback type. */
object YoutubeLiveChatParser {
    data class Initial(val continuation: String?, val live: Boolean)
    data class Message(val data: JsonObject, val offsetMillis: Long, val paid: Boolean)
    data class Page(val continuation: String?, val seekContinuation: String?, val messages: List<Message>)

    @JvmStatic
    fun isReplayCandidate(player: JsonObject?, next: JsonObject?): Boolean {
        if (renderer(next)?.getBoolean("isReplay", false) == true) return true
        val details = player?.getObject("videoDetails") ?: return false
        val broadcast = player.getObject("microformat").getObject("playerMicroformatRenderer")
            .getObject("liveBroadcastDetails")
        // These flags only justify offering the chat tab. A continuation still has to be
        // obtained before claiming that a particular video's chat is available.
        return details.getBoolean("isPostLiveDvr", false) ||
            broadcast.getString("endTimestamp", "").isNotBlank() ||
            (
                details.getBoolean("isLiveContent", false) && !details.getBoolean("isLive", false) &&
                    !broadcast.getBoolean("isLiveNow", false)
                )
    }

    @Throws(ParsingException::class)
    fun initial(html: String): Initial {
        val data = assignedObject(html, "ytInitialData")
            ?: throw ParsingException("Could not read YouTube chat metadata")
        if (data.getObject("contents")["twoColumnWatchNextResults"] !is JsonObject) {
            throw ParsingException("YouTube did not return watch-page chat metadata")
        }
        val chat = renderer(data) ?: return Initial(null, true)
        val replay = chat.getBoolean("isReplay", false)
        val token = continuation(chat.getArray("continuations"), replay)
            ?: throw ParsingException("YouTube chat metadata has no continuation")
        return Initial(token, !replay)
    }

    @Throws(ParsingException::class)
    fun page(response: JsonObject, live: Boolean): Page {
        val chat = response.getObject("continuationContents")["liveChatContinuation"] as? JsonObject
            ?: throw ParsingException("YouTube did not return a chat continuation")
        val continuations = chat.getArray("continuations")
        val token = continuation(continuations, !live)
        if (token == null && (live || continuations.isNotEmpty() || !chat.has("actions"))) {
            throw ParsingException("YouTube returned an unsupported chat continuation")
        }
        val seek = tokenFor(continuations, "playerSeekContinuationData")
        val messages = buildList {
            chat.getArray("actions").filterIsInstance<JsonObject>().forEach { action ->
                if (live) {
                    message(action, -1)?.let(::add)
                } else {
                    val replay = action["replayChatItemAction"] as? JsonObject ?: return@forEach
                    val offset = replay.getString("videoOffsetTimeMsec")?.toLongOrNull()
                        ?: throw ParsingException("YouTube chat replay has no valid message offset")
                    replay.getArray("actions").filterIsInstance<JsonObject>().forEach { item ->
                        message(item, offset.coerceAtLeast(0))?.let(::add)
                    }
                }
            }
        }
        return Page(token, seek, messages)
    }

    private fun renderer(data: JsonObject?): JsonObject? = data?.getObject("contents")
        ?.getObject("twoColumnWatchNextResults")?.getObject("conversationBar")
        ?.get("liveChatRenderer") as? JsonObject

    private fun message(action: JsonObject, offset: Long): Message? {
        val item = action.getObject("addChatItemAction").getObject("item")
        (item["liveChatTextMessageRenderer"] as? JsonObject)?.let { return Message(it, offset, false) }
        (item["liveChatPaidMessageRenderer"] as? JsonObject)?.let { return Message(it, offset, true) }
        return null
    }

    private fun continuation(values: JsonArray, replay: Boolean): String? {
        val keys = if (replay) {
            listOf("playerSeekContinuationData", "liveChatReplayContinuationData", "reloadContinuationData")
        } else {
            listOf("timedContinuationData", "invalidationContinuationData", "reloadContinuationData")
        }
        return keys.firstNotNullOfOrNull { tokenFor(values, it) }
    }

    private fun tokenFor(values: JsonArray, key: String): String? = values.filterIsInstance<JsonObject>()
        .firstNotNullOfOrNull { it.getObject(key).getString("continuation")?.takeIf(String::isNotBlank) }

    /** Match assignments, then balance JSON braces without treating text inside strings as code. */
    private fun assignedObject(html: String, name: String): JsonObject? {
        val marker = Regex("(?:\\b(?:var\\s+)?$name|window\\s*\\[\\s*[\"']$name[\"']\\s*])\\s*=\\s*")
        for (match in marker.findAll(html)) {
            val start = match.range.last + 1
            if (start >= html.length || html[start] != '{') continue
            var depth = 0
            var quoted = false
            var escaped = false
            for (index in start until html.length) {
                val char = html[index]
                if (quoted) {
                    when {
                        escaped -> escaped = false
                        char == '\\' -> escaped = true
                        char == '"' -> quoted = false
                    }
                } else {
                    when (char) {
                        '"' -> quoted = true

                        '{' -> depth++

                        '}' -> {
                            depth--
                            if (depth == 0) {
                                return try {
                                    JsonParser.`object`().from(html.substring(start, index + 1))
                                } catch (error: Exception) {
                                    throw ParsingException("Could not parse YouTube chat metadata", error)
                                }
                            }
                        }
                    }
                }
            }
        }
        return null
    }
}
