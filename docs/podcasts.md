# RSS podcasts

Podcasts are available as a built-in service. This implementation reads public RSS 2.0 and
Atom feeds with audio or video enclosures. It does not require a separate plugin installation.

## Add and subscribe

1. Open **Subscriptions**, open its menu, and choose **Add podcast**.
2. Paste the podcast's HTTP or HTTPS feed URL and choose **Open**.
3. Review the show's channel page and choose **Subscribe**. Use the same button to unsubscribe.

Podcast subscriptions use the current profile and can be placed in the existing subscription
groups. Refresh **What's New** to fetch recent episodes alongside other subscriptions. The
**Podcasts** channel tab lists the episodes in the publisher's feed order, including audio and video.
Playback uses WizeStream's normal player, queue, history and supported download controls.

The entered URL must be the actual feed. A show's website or an Apple Podcasts catalog page is
not a substitute for its RSS URL.

## Find a show

Select **Podcasts** and choose **Search** to find shows through [Podcast Index](https://podcastindex.org/).
When the search button is set to filter the current tab, the field still searches your local
library; choose **Search Podcasts** to submit that query to the directory. Open a result to review
the publisher's RSS feed and choose **Subscribe**. Pasting a feed URL opens the normal feed-entry
dialog instead of sending that URL as a directory search.

Search uses Podcast Index's [documented keyless endpoint](https://podcastindex-org.github.io/docs-api/).
No account, developer key, or WizeStream
server is required. Only submitted searches are sent; there are no remote search suggestions or
automatic feed requests for every result. Podcast Index receives the query and connection IP
address; see its [privacy policy](https://github.com/Podcastindex-org/legal/blob/main/PrivacyPolicy.md).
Incognito continues to suppress local search-history recording, but does not hide a submitted
query from the directory.

Results are shows in the directory's relevance order, with no additional pages or episode-search
filters. Refine the query if the desired show is missing. Search errors and request limits do not
affect direct feed entry or OPML import. Directory results are not saved as a local podcast catalog;
opening a show loads its normal RSS metadata before subscribing.

## Import and export OPML

In **Subscriptions**, tap the pencil beside the channel list, open the overflow menu,
choose **Import from → Podcasts (OPML)** and select an OPML file.
In **Backup & Restore**, choose the subscription import or export action, then select
**Podcasts (OPML)** for another podcast app or **WizeStream subscriptions (JSON)** for
all services. The import shortcut in the groups row offers the same two formats.
Import preserves existing subscriptions and ignores duplicate feed URLs. It reads the selected
file locally; refresh **What's New** afterward to download episode metadata.

Choose **Export to → Podcasts (OPML)** to export this profile's podcast subscriptions for another
podcast app. The existing JSON export continues to include subscriptions from every service.
OPML carries show names and feed URLs; it does not contain episode media, playback history or
WizeStream's subscription groups.

The destination profile is captured when the file action starts. The confirmation names that
profile, and a deleted destination is rejected.

## Library service filters

Subscriptions and the playlist overview follow the service selected in the navigation drawer
by default. Choose **All services** in their service filter to browse the complete current-profile
library. An empty Podcasts library stays empty until a show is added; it does not switch to another
provider automatically. Subscription search, counts, editing and bulk actions use the same scope.

A local playlist appears under every provider it contains. **Mixed services** identifies playlists
with several providers; opening or playing one retains its complete saved contents. Empty playlists
remain available under **All services**. Reordering the overview is available in the unfiltered
All services view so a visible subset cannot replace the order of hidden playlists.
Playlist scope uses the saved provider identity; YouTube and YouTube Music share that identity.

**What's New** also follows the selected service unless **Show feeds from all platforms** is enabled
in Content settings. OPML import preserves podcast service identities and does not change this option.

## Episode identity and saved metadata

An episode's identity combines its feed URL and the publisher's RSS GUID or Atom ID. A change to
the enclosure URL therefore updates playback information without creating another history entry.
When an episode has no GUID or Atom ID, its enclosure URL is the available identity; changing that
URL can make it appear as a new episode.

Each profile keeps the last known episode metadata and enclosure separately. This lets saved
episodes resolve after they disappear from the current feed, including after an app restart.
Playback still requires the publisher's media URL to remain available, or an existing downloaded
copy. These snapshots contain metadata, not media files. Full WizeStream backups include them;
OPML and subscription-only JSON exports do not. Deleting a profile removes its snapshots.

External sharing, copying and browser actions use the episode's public page or media URL, with
the feed URL as the fallback. WizeStream's internal identity is retained in its own queues,
bookmarks and history.

## Related episodes

An episode's **Related items** tab shows other episodes from the same show's current feed,
in the publisher's feed order. The current episode and repeated episode IDs are excluded.
This uses the feed already fetched for playback; it does not contact a recommendation service.

The normal optional autoplay setting can continue with these episodes. Feed order is not
necessarily chronological, so this does not promise the next episode in a numbered series.
If an older saved episode has disappeared from the feed, it can still show the show's current
episodes. If the feed is unavailable and playback uses saved metadata, the related list is empty.

## Supported feeds and limits

Supported progressive enclosure containers include MP3, M4A/M4B, Ogg, Opus, WebM, MP4 and 3GP.
The MIME type is preferred; a known file extension is used when the type is missing or generic.
Adaptive manifests, DRM, authenticated feeds and cross-show episode search are not part of this
implementation.

Feed requests have bounded streaming reads and timeouts. Relative URLs resolve against the
redirected response URL and XML base declarations. DTDs and external XML entities are rejected.
RSS items and Atom entries are parsed individually. The feed limit is 20 MiB after decompression.
XML complexity remains bounded and a feed may contain up to 5,000 unique playable episodes.
During subscription refresh, podcasts load one at a time on heaps below 384 MiB and up to two at a time on larger heaps.
Repeated IDs and entries without playable enclosures do not consume the episode limit.
The channel and Podcasts tab browse 250 episodes per page in publisher order; if a saved
continuation anchor disappears, refresh the list. Subscription extraction still sees the complete
accepted feed. OPML remains limited to 2 MiB and 1,000 feeds.
An oversized document reports an error rather than silently importing or presenting a partial list.
