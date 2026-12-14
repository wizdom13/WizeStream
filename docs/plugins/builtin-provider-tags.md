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
| YouTube | No verified anonymous general tag catalog | Investigate hashtag-specific discovery | Not verified |
| SoundCloud | Published genres and tag-filtering semantics; transport unverified | Investigate supported public filters | Not verified |
| BiliBili | Investigate | Investigate | Investigate |
| NicoNico | Investigate | Investigate | Investigate |
| Vimeo | Investigate | Investigate | Investigate |
| Odysee | Investigate | Investigate | Investigate |
| BitChute | Investigate | Investigate | Investigate |
| Rumble | Investigate | Investigate | Investigate |
| MediaCCC | Investigate conference topic/category semantics | Investigate | Investigate |
| Podcasts/RSS | Investigate general directory categories, not local subscriptions | Investigate | Investigate |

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
