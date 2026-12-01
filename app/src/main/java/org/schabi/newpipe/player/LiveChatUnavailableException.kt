/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

/** A readable provider response offered no chat; this differs from a request or parsing failure. */
class LiveChatUnavailableException : IllegalStateException("Chat is unavailable for this video")
