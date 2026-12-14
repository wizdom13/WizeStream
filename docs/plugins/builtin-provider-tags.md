# Built-in provider Tags qualification

The shared provider browser can resolve explicitly registered built-in adapters
without a plugin manifest. Native plugin admission remains unchanged. Built-in
registration uses the actual ServiceList singleton, not a matching numeric ID or
display name. Profile, service, instance, privacy, locale and content-blocking
checks remain in force.

## Current capability candidates

| Service | General catalog | Exact tag content | Related |
| --- | --- | --- | --- |
| Bandcamp | Published music/location tags page (bounded visible entries) | Not qualified | Not qualified |
| PeerTube | Not verified | Existing instance-specific ALL/ANY candidate | Not verified |
| YouTube | Explicit provider-confirmed hashtag lookup only; no general catalog | Single-hashtag initial native video page candidate | Not qualified |
| SoundCloud | Discover trending genre vocabulary candidate (primary tags) | Authorized tag filtering documented; anonymous access not qualified | Not qualified |
| BiliBili | Explicit standalone tag identity lookup candidate; no general catalog | Not qualified | Not qualified |
| NicoNico | Published public ranking-group trend tags candidate | Not qualified | Not qualified |
| Vimeo | Official exact tag lookup candidate with configured public-scope token | Official tag videos candidate | Not qualified |
| Odysee | Official frontend default/known tag snapshot | Native ANY claim search candidate | Not verified |
| BitChute | Public trending hashtag catalog candidate | Not qualified | Not qualified |
| Rumble | No verified provider-published tag catalog | No verified exact-tag route | Not qualified |
| MediaCCC | Explicit native global tag lookup only | Exact public tag page candidate | Not qualified |
| Podcasts/RSS | No central RSS tag catalog; directory categories are distinct | Existing directory search is keyword-only | Not qualified |

The Bandcamp adapter reads the published tag and location links at
https://bandcamp.com/tags. It keeps provider slugs, preserves unknown counts,
and paginates a bounded snapshot locally. It does not infer global completeness,
follow unverified tag URLs, bypass browser challenges, or scrape individual
albums. See https://get.bandcamp.help/en/articles/15263096-what-are-tags-and-how-do-i-use-them.

PeerTube documents exact matching at
https://docs.joinpeertube.org/api-rest-reference/api/operations/getvideos.html.
A content-only adapter is not a general catalog. The existing PeerTube instance
ownership PR must qualify before enabling any additional provider operation.

SoundCloud describes tag filtering at
https://help.soundcloud.com/hc/en-us/articles/115003568168-Search-on-SoundCloud.
YouTube's documented categories and topics are distinct from video tags:
https://developers.google.com/youtube/data/reference/rest/v3/videoCategories/list.
Do not substitute ordinary keyword search or categories for exact tag browsing,
derive tags from the user's subscriptions or What's New, or invent metadata.

## Acceptance

- Qualify parent Tags API and redesign PRs, then this exact commit.
- Verify Bandcamp's public response structure and managed downloader behavior
  with the current app. A challenged or changed page must fail explicitly.
- Verify music/location filtering, pagination, saved favorites and profile/locale
  retirement on devices. No native content or related-tag support is advertised
  by Bandcamp until its corresponding provider operations are verified.
- Remaining adapters and live/device acceptance are separate outstanding work.

## Odysee published tags

The Odysee adapter uses the provider's official frontend default/known tag
snapshot pinned to b092a747eee79dacd23001716da0aaebdf96b0a6. This is a
provider-published vocabulary, not a complete or live ranked catalog and not
the user's follows. The source and MIT notice are recorded in
OdyseePublishedTags.kt and docs/licenses/odysee-published-tags.txt.

Native Follow uses the existing managed Odysee RPC client with the provider's
documented tag-search semantics (any_tags, free public video claims only).
The host additionally verifies returned tag membership and claim identity,
excludes known restricted and paid-tagged claims, and uses bounded
request-owned pagination. No related tags or popularity counts are invented.

References:
- https://help.odysee.tv/category-contentdiscovery/search/
- https://github.com/OdyseeTeam/odysee-frontend/blob/b092a747eee79dacd23001716da0aaebdf96b0a6/ui/constants/tags.ts
- https://github.com/OdyseeTeam/odysee-frontend/blob/b092a747eee79dacd23001716da0aaebdf96b0a6/ui/util/search.ts

Live response, transport and Android navigation qualification are still needed.

## NicoNico published trend tags

NicoNico publishes provider-computed popular/trend tags separately from ranked
videos (https://dwango.co.jp/news/4681241107293516508/). The candidate reads only
the explicit ranking-group vocabulary and trend-tag arrays from the same public
ranking page family already used by NiconicoTrendExtractor. The response-shape
reference is https://github.com/kongyo2/niconicojs/blob/main/src/ranking.ts ; the
adapter is independently implemented in Kotlin. Live response verification is
still required; web retrieval of the ranking page was unavailable during review.

Only groups explicitly enabled for trend tags and marked non-immoral are read.
No video item tags, subscriptions, What's New, local observations, counts or
personalized ranking are used. Each page visits at most four group pages (plus
the root group index on a new request), returns at most 100 tags, deduplicates
provider labels across pages, and preserves short/empty-page continuations.
The searchable category facet uses provider group keys. A missing or changed
response schema fails explicitly. Exact-tag content and related tags are not
advertised until public transport, access and native tag matching are qualified.

Acceptance: verify current root and group response fields on the managed
Android downloader, exact redirect scope, cancellation, group visibility,
large-catalog paging and translated/accessibility UI before release.

## Remaining provider evidence

SoundCloud's official help confirms tag filtering and genre as a lead tag,
but does not establish a complete anonymous catalog or current supported
transport (https://help.soundcloud.com/hc/en-us/articles/115003568168-Search-on-SoundCloud).
Vimeo's documented tag API and video categories are distinct; a general anonymous
catalog has not been verified (https://developer.vimeo.com/api/reference/tags).
MediaCCC's public conferences are not video tags. Rumble's browse categories are
not verified tag IDs. These and the remaining built-in services stay unsupported
rather than silently falling back to keyword search or unrelated categories.

## BitChute trending hashtags

BitChute documents its provider-owned trending hashtag list and dedicated hashtag
pages at https://support.bitchute.com/content/searching-via-hashtags and
https://support.bitchute.com/creators/adding-hashtags-to-your-video.
The candidate transport and response field names are independently implemented
from the unauthenticated trending catalog references in
https://github.com/bumatic/bitchute-scraper/blob/main/bitchute/core.py and
https://github.com/bumatic/bitchute-scraper/blob/main/bitchute/utils.py.
The current public HTML did not provide readable catalog evidence; live response
and anonymous managed transport qualification remain outstanding.

Only the explicit hashtag list is read; never sample videos, subscriptions,
search results or user observations. Provider IDs are preserved; counts remain
unknown until their scope is verified. Pages are limited to 100 accepted entries,
with at most four 50-entry raw requests per page and 1,000 raw entries per catalog.
Deduplication and cursors are request-owned; an empty filtered page may still
have a continuation. Unexpected HTTP status, redirect or schema fails explicitly.
No credential acquisition, authentication fallback or access-control workaround
is introduced. Exact content and related browsing remain unavailable until
hashtag semantics, visibility and sensitivity handling are qualified.

## SoundCloud Discover genre tags

SoundCloud explicitly treats the primary genre as the first tag and recommends
its chart genres for tagging:
https://help.soundcloud.com/hc/en-us/articles/115003446007-Adding-a-genre-and-tags-when-uploading-a-playlist.
The provider's indexed public Discover page
(https://soundcloud.com/discover?lang=en) includes a Trending by genre section
with entries such as Trap, Hip Hop, Pop and Electronic. These are a limited
provider-published genre vocabulary, not all user-defined tags. The candidate
accepts only genre links in that explicit section and preserves their provider
slugs and labels; it excludes the All Genres aggregate. The chart-link structure
is a candidate derived from the published Discover URL family; the current
unrendered HTTP response returned a JavaScript shell, so the adapter's actual
HTML structure and Android transport are not yet qualified. Fixtures are
synthetic and are not captured live responses.

No chart track lists, subscriptions, search results or user observations are
read. No counts, global completeness, region, language or exact content
membership are inferred. Request-owned bounded snapshots support label search
and pages of at most 100 entries. Missing catalog structure is a failure,
not an empty success. The ordinary managed downloader uses no credentials or
workarounds to get past challenges or authentication. Official developer tag
filters require authorized API access (https://developers.soundcloud.com/docs/).
Do not send application secrets, use a third-party proxy, or substitute keyword
search or ranked chart tracks for exact tags. Exact content and related browsing
remain unavailable until a supported anonymous route is qualified.

## YouTube explicit hashtag lookup

YouTube documents clickable native hashtag pages at
https://support.google.com/youtube/answer/6390658 and
https://support.google.com/youtube/answer/10806146. No anonymous general catalog
has been verified. The query-only adapter opens a single native public hashtag
page and requires a matching provider-rendered hashtag header before producing
an ID. Empty queries do not send requests or seed guessed tags. Follow uses the
selected native video grid only, with no ordinary search, unrelated shelves,
private or membership-only playback fallback, background sampling, or inferred
counts. It accepts a conservative Unicode letters/marks/digits/underscore
subset. The catalog label explicitly distinguishes lookup from a global list.

The initial regular-video page is bounded and locally paginated; server-side
continuation, Shorts-specific renderers, other header layouts, combinations and
related tags are not qualified. One hashtag at a time is required for Follow.
The provider is unavailable while Invidious is selected, with checks before
and after fetching; the managed downloader also enforces that routing policy.
No extra client credentials or authentication workaround is introduced.

The public HTML was unavailable to this review; header and grid fixtures are
synthetic based on known native renderer families (see NewPipeExtractor issue
590 and yt-dlp's hashtagHeaderRenderer support). The current live response,
locale behavior, restriction handling, route changes and device navigation must
be qualified before release. The fixture does not establish live compatibility.

## Final five provider review (2026-12-14)

### BiliBili

The integrated service already exposes per-video tag metadata, which is not the
requested discovery source. Community documentation describes `/x/tag/info` and
partition popular tags, but live lookup could not be retrieved and the current
library source was unavailable. Hot search terms, partitions, and tags on
individual videos are not interchangeable. The explicit lookup candidate uses
only the documented tag-name query and requires a successful provider response
containing a positive numeric tag ID and matching label. Blank queries make no
request. No credentials, forged headers, redirect following, fallback search,
counts or matching-video support are added. Live managed transport, including
response schema, rate limits and region availability, must qualify before merge.
Fixtures are synthetic; no general catalog or content operation is claimed.
References:
https://notblog.vudrux.site/wiki/%E5%93%94%E5%93%A9%E5%93%94%E5%93%A9API%E8%AF%A6%E8%A7%A3
and https://deepwiki.com/Nemo2011/bilibili-api/3.2-channel-series-and-content-collections.

### Vimeo

Official Tags and Videos API references document tag lookup and public videos
with a specific tag: https://developer.vimeo.com/api/reference/tags and
https://developer.vimeo.com/api/reference/videos. Use the existing optional,
verified public-scope token transport with same-origin GET-only requests and
redirect rejection. The allowlist is extended only to conservative single-tag
paths and their video collections; no token acquisition or write operation is
added. Exact lookup is not a global catalog. Initially only ASCII letters,
digits, underscore and hyphen are supported. Public visibility and canonical
video identity are required, with request-owned bounded continuation and no
private, unlisted or ordinary keyword-search fallback. Live token and device
qualification remain outstanding; fixtures are synthetic.

### Rumble

The current extractor offers browsing, trending and keyword search. Rumble's
public help documents upload and browsing, but no qualified tag index or
exact-tag endpoint was found (https://rumble.support/help/how-to-upload-a-video).
Do not repurpose browse categories or tags on individual videos.

### MediaCCC

The provider's source (https://github.com/voc/voctoweb/blob/main/app/controllers/frontend/tags_controller.rb)
shows an exact tag membership query. The public page https://media.ccc.de/tags/27c3
was accessible and its matching event list confirmed; no global enumeration
route was verified. The adapter reads only that native listing, requires its
matching heading and event-preview link identities, bounds the response and
locally paginates. Empty native matches do not create a tag. The navigation-only
preview does not infer whether an event has audio or video. The host fetches
playback metadata only when a user opens an event. Synthetic fixtures follow
provider view templates; managed Android transport, page variations and device
navigation are pending. No individual event tags are collected.

### Podcasts/RSS

RSS defines optional feed/item categories, not a central tag directory
(https://www.rssboard.org/rss-specification). Apple Podcasts publishes categories
(https://podcasters.apple.com/support/1691-apple-podcasts-categories), not an
exact tag catalog for the existing Podcast Index search route. Existing
subscriptions, RSS metadata and keyword directory search must not substitute
for a global native Tags source. Keep the unsupported state explicit.

## Remaining unsupported topical discovery

Rumble's public Browse page (https://rumble.com/browse) enumerates categories,
not an exact topical tag catalog. Creator-uploaded tags and ordinary keyword
search do not establish native exact-match content semantics. The Tags Home
now reports this distinction explicitly.

Podcast Index's official `podcasts/bytag` API selects feed-format features
(`podcast:value` and `podcast:valueTimeSplit`), not subject keywords. Its
published Postman API documentation is available at
https://github.com/Podcastindex-org/docs-api/blob/master/Postman%20Docs/PodcastIndex.postman_collection.json.
These namespace elements, podcast directory categories and individual feed
metadata do not meet the topical Tags requirement. The RSS service remains
explicitly unsupported for topic discovery. No API credentials or background
catalog collection are introduced.
