Subscriptions are stored locally in WizeStream. Following a channel does not subscribe your Google account, notify the uploader or require a platform login. Your local feed depends on the channel information the selected service makes available.

## Follow channels and make groups

1. Open a supported channel and select Subscribe.
2. Open your subscriptions to organize the channel into a group.
3. Use groups to separate interests such as Music, Technology or Study.
4. Open **What’s New** to see the subscription feed for the chosen scope.

Subscriptions and feed groups are scoped to the active local profile. Grouping is useful within a profile; separate profiles also isolate library data such as history and playlists. See [profiles and synchronization](profiles-sync.html).

**Since 1.57.0**, use **Add podcast** for an RSS/Atom feed or **Import from → Podcasts** for an OPML subscription list. Podcast shows use the same profile and grouping controls. The [podcast instructions](services-discovery.html#add-rss-podcasts) also cover Podcast Index show search and related episodes, available since 1.58.0.

The Subscriptions heading has a compact count, pencil edit action, search and separate expand/collapse control. Since **1.59.0**, choose **Horizontal row**, **Grid** or **List** from the Groups header, independently of Classic or Floating actions. The existing layout stays in place until you make a choice. Optional floating New group and Search buttons can be enabled in Appearance; they hide while editing or while the keyboard is open.

Editing controls scroll with the channel list so the final row can remain above the mini-player, including in short landscape windows. Channel order and the visible channel anchor are preserved when switching between browsing and editing.

The channel header also filters subscriptions by service, including saved records from an unavailable plugin. Search and service filters work together in browse and edit modes. Hidden channels and selections survive edits. Since **1.58.0**, Subscriptions and the playlist overview follow the selected service by default, with an explicit **All services** choice. Local playlists appear under every provider they contain, preserving their complete contents and saved order. Group menus support bulk selection/moves, and Appearance can limit how many channel-group rows remain visible.

## Understand the feed scope

The What’s New toolbar can change the selected channel group and service scope, including **All** or **Ungrouped**. Switching groups uses cached feed data rather than automatically requesting every channel again. A publication-date cutoff and content/watch-state filters can further narrow the displayed results.

| Control | What to check when an item is missing |
| --- | --- |
| Group | Is the channel in the selected group? |
| Service | Are you showing its platform or all supported platforms? |
| Content type | Are Videos, Shorts, Live or other types hidden? |
| Watch state | Does an unwatched or partially watched filter exclude it? |
| Date cutoff | Is the upload older than the selected cutoff? |
| Blocking | Is a video, channel, keyword or membership rule hiding it? |

Content-type choices occupy the first filter row; watch status and the independent **Downloaded** filter share the second. **Upcoming** covers scheduled broadcasts still waiting to start. Saved visibility defaults and the publication-date cutoff are available through **Feed options**.

Use **Most viewed first** to order cached feed items by their available view counts. A service that omits counts or upload dates cannot provide the same sorting information as one that supplies them; undated subscribed-plugin items can still appear in the feed.

**Available since 1.57.0:** collapse or expand the filter rows without losing their choices, or temporarily turn quick filters off and restore them later. The presentation is remembered per profile and feed group. Visibility defaults, blocked-content rules and Kids Mode restrictions remain active.

Feeds are not unlimited historical archives. A refresh can improve freshness without guaranteeing that every older channel upload is collected.

## Fetch limits (since 1.60.0)

Content settings separates **Fetch channel tabs**, **What’s New fetch limit**, and **Keep older fetched items**. Choose a calendar range (today, today and yesterday, seven or 30 days) or the latest five, ten or 25 unique items per subscription across selected tabs. Live/upcoming and unknown-date items have special retention rules. The default retains the earlier feed range and cached entries.

Custom limits and cache replacement use full extraction, even when fast RSS refresh is selected. Turning off **Keep older fetched items** replaces eligible dated feed membership only after a complete successful refresh; existing History, Likes, playlists and protected live/unknown items remain. Partial results and cancelled refreshes cannot authorize replacement. See the [published feed policy](https://github.com/wizdom13/WizeStream/blob/v1.60.0/docs/feed-fetch-policy.md).

## Refresh and notifications

Pull down at the top of a feed to refresh, whether it is opened from Home or Subscriptions and whether its header is expanded or collapsed. If you enable floating refresh controls, the floating **Refresh/Cancel** button is the alternative to the pull gesture. Progressive refresh can show updates as they arrive instead of waiting for every channel to finish. **Refresh all now** bypasses the ordinary refresh threshold while still respecting muted channels.

Channel notification settings can control frequency, network conditions and title keywords. Android can delay scheduled background work, particularly when the app is battery-restricted or the device is offline. A permission or scheduling limit is different from unsubscribing.

## Muted channels and single-channel refresh

Mute a subscribed channel from its menu or use the bulk mute controls. Muting skips its requests during regular, forced, group, Ungrouped and background feed refreshes; it preserves subscriptions, cached uploads and existing alert choices. Arrange muted channels at the bottom when that helps organize a large library. Feed mute is local to this profile/device and is not transferred by Device Sync.

Choose **Refresh channel feed** to fetch one subscribed channel immediately, including a muted channel. The request uses that channel’s saved feed options in its original profile, and leaves its mute choice enabled for regular refreshes. The shared progress survives screen recreation and avoids duplicate requests.

## Retain alerts and inspect activity

Enable **Settings → Notifications → Keep new-video alerts until closed** for retained subscription alerts. They restore silently after app restarts, reboots or updates and remain separated by profile. Opening a video does not close its retained alert. Muting stops new alerts without deleting those already retained. The feature is off by default. **Close all retained alerts** clears the current profile’s retained alerts; turning the feature off clears retained alerts.

Channel activity shows weekly or monthly counts from retained local feed history. It identifies incomplete history; the graph is not an authoritative count of every upload on a remote platform. Use it to understand what your current local feed has collected.

## Playlists and organization

Local playlists belong to your WizeStream library. Remote bookmarks point to service-hosted playlists; those playlists can change independently. Categories, named separators and bulk actions help organize larger collections.

Use **Select items** for local-playlist multi-selection, including outside Edit mode. **Copy to playlist** keeps the source entries; **Move to playlist** transfers selected occurrences, including duplicates, while preserving hidden entries and saved order. **Reorder selected** is separate. Where enabled, swipe-to-remove in Edit mode offers Undo. Review the selected scope before a bulk move or unsubscribe action.

Content, watch-status and **Downloaded** filters combine with local-playlist search and sorting. Hidden entries, original saved order and duplicate occurrences remain intact during supported editing operations. Downloaded results update when local media availability changes.

When saving a finite remote playlist locally, WizeStream loads every page first, preserving original order and repeated items even if the visible screen is filtered or sorted. Cancel before saving or retry a failed page; a failed collection does not create a partial saved playlist.

## Smart playlists and saved searches

Smart playlists work with content already indexed from feeds, playlists and history. Rules can consider watched state, duration, title keywords, channels and Learning content. Refresh feeds to discover new uploads before expecting them to match a rule.

The current implementation allows up to 50 rule sets per profile and previews up to 1,000 newest matches. A smart playlist is not a server-side search over the entirety of YouTube or another platform.

Saved searches preserve reusable discovery criteria and cached results. They are useful alongside subscriptions when you want to revisit a topic rather than follow one channel.

## Content controls

Long-press a video to block the video or its channel. **Settings → Content → Blocked content** contains local rules and controls. Optional advanced regular expressions and comment filters provide more precise matching; these are local filters, not reports sent to a platform.

If a public upload is still missing after checking filters and refreshing, include its public video URL, channel URL, installed WizeStream version and feed scope in a bug report. Never attach a private backup database to a public issue without reviewing its contents.
