# WizeStream changelogs

Release history is listed newest first. The number beside each release is its Android version code.

## Unreleased

- Long-press a local playlist entry to play only its audio. Other occurrences keep their own playback mode.

## WizeStream 1.73.0 (`1073000`)

### Home and feeds
- Add **Recent Actions** to Home to revisit actions from the current profile.
- Select videos in What’s New and choose **Hide from All**. Restore hidden videos later without changing which channels you exclude.
- Autoplay waits for three seconds of playback before a video starts influencing recommendations.
- Scheduled video cards include the year when calendar dates are enabled. Long group names and tablet sort labels have more space.
- Bilibili search and channel pages stop retrying when the service explicitly requests verification.

### Comments and transcripts
- Sort loaded comments by likes or show the oldest first. Jump to the first comment or return to the provider’s order.
- Translate visible transcript lines on device where supported.

### Playback
- Open a local video with matching SRT, WebVTT or TTML subtitle files in the same accessible folder.
- Pull down in live chat to reveal the collapsed player. Mouse clicks on expanded player controls reach the selected action.
- Fullscreen orientation checks the video dimensions again when the first frame appears.
- Full live accounts for playback speed when calculating how much buffered time remains to recover from a 403 error.

### Playback diagnostics
- Record a local 90-second playback report with codec, speed, live window, transfer ranges and error codes. It omits video titles and URLs.
- New tests compare rewound live streams at different speeds, check 720p playback past one minute, track brief title fades on Android 10 and compare source failures in Normal live and Full live.

## WizeStream 1.72.0 (`1072000`)

### Home, search and discovery
- Home can open with a saved group icon from an older release, even if the icon is no longer available.
- Choose **Show both search actions** to search the current Home tab or the selected service. Narrow toolbars leave more room for the query.
- Moving the cursor away from a word being composed keeps subsequent typing at the new position. Pasted queries use plain text.
- Browsing a channel no longer fills For You with its entire catalog. Trained feeds also limit repeated suggestions from unfamiliar channels.
- YouTube channel cards can recover missing premiere times when the service supplies a schedule.
- Filter loaded SoundCloud tracks by genre and tag. View possible comment replies grouped from the available track and comment details.

### Playback and navigation
- The play queue keeps row order and selection together during automatic additions and rapid edits.
- Video and playlist actions use smaller icons while keeping their touch targets. Extra video actions scroll when space is tight.
- Quick filters in What’s New and History share a row when space allows. History keeps sorting and date navigation near the filters.
- The Monochrome navigation drawer header uses a black background with white text and icons.

### Android TV
- Channel headers make room for the stream list as focus moves down. Selected streams stay visible during multi-select.
- Move past the last column of a stream row to reach the mini-player Close button. Press Up to return to the row.

## WizeStream 1.71.0 (`1071000`)

### Playback and video details
- Turn on **Play alongside other apps** in **Settings → Video and audio** to keep listening when another app plays sound. This option is off by default. It stops WizeStream from requesting audio focus, so playback may continue during calls. Turn it off to restore normal audio focus and your saved resume setting.
- Prefer AV1 when your device supports it at the same quality and frame rate. Manual quality choices still take priority.
- Play queue controls use the available width more evenly and keep the play button centered.
- Filter loaded comments by the video creator in both the regular and fullscreen views. Edited comments show a label when the provider confirms an edit.
- Open recognized YouTube video, live and replay links from descriptions in WizeStream. The text selection button is easier to tap on small screens and with large fonts.
- Sharing shortcuts keep the selected app’s original icon colors.
- NicoNico reports live access denials separately from missing replay audio. When a replay lists an unusable audio entry, WizeStream looks for a valid one.

### Subscriptions, channels and search
- Pull down to refresh the selected subscription group, including Ungrouped, even after a recent refresh. Background refresh limits stay in place.
- Open saved search feeds from the subscription menu while browsing or editing subscriptions.
- When upcoming videos are hidden, a feed refresh checks channels with cached YouTube broadcasts so completed streams can appear as replays.
- Upcoming stream dates have room to wrap in channel and feed cards. Channel tabs adjust to the visible header so you can reach the last row.
- Subscription avatars fit narrow grid cells. Subscriber labels wrap on cards and in grids when you enlarge the text.
- On narrow phones, the search field has more space. Find mute, voice search and provider filters in the overflow menu while searching.
- Recent Actions uses the same five-minute undo window for group and individual watch actions.

### Settings, profiles and services
- Search for settings to pin to the main settings screen. Each profile keeps its own shortcuts.
- Preview profile icons in the picker and see the active profile’s icon on the quick switch button.
- Open the PeerTube directory and instance addresses in a browser. The instance selector appears only when there are at least two choices.
- About shows GitHub stars, community ratings and review counts, plus total downloads across GitHub, IzzyOnDroid and direct downloads when the figures are available.

### Testing and diagnostics
- Extended playback benchmarks can record frame timing and optional cache measurements during live and long sessions. The ARM MP3 benchmark can measure a full track and record individual trial results.
- Added regression tests for repeated live audio failures, DASH stream changes and Incognito transitions across app restarts.

## WizeStream 1.70.0 (`1070000`)

### Playback and the popup player
- Mute WizeStream with the speaker button beside Search. Playback continues, your device volume stays the same and the app remembers the setting.
- Tap the headset in the popup to continue in the background with the same queue and position. Paused playback stays paused.
- The popup follows your saved player action order. Choose a custom hold speed for a long press and edit the steps for speed and pitch in Video & Audio settings.
- The play queue has a larger play button and clearer repeat and shuffle controls in portrait and landscape.
- Use the expanded controls with a mouse in Samsung DeX or desktop windows. The mini-player ignores canceled fullscreen swipes and stays collapsed when you minimize the app.
- YouTube playback can resume a stalled transfer from the first unread byte and refresh a stream after repeated segment failures.

### Subscriptions, groups and notifications
- Open **Subscription activity** to sort by latest known post, filter by days without a post and review matching channels before unsubscribing. Missing dates and failed refreshes are listed separately.
- Search All subscriptions from its standalone screen. Use **Needs attention** to review failed feed refreshes and retry affected channels.
- Pinned group tabs show their names. Groups offer a first refresh for bookmarked playlists and explain when a platform filter hides them.
- More compact subscription buttons leave more room for channel details.
- When a channel belongs to both YouTube and YouTube Music, choose which subscription to remove or unsubscribe from both.
- Distinct bell icons show which channels send notifications. Invert the visible selection, confirm changes to multiple channels, or pause and resume notifications.
- What’s New recognizes more upcoming YouTube broadcasts and offers more filters for audio, past broadcasts, podcasts and courses. Filter loaded search results by type.

### Podcasts, files and playlists
- Open podcast feeds up to 20 MiB. BBC podcast playback, downloads and artwork use HTTPS.
- Choose Podcasts (OPML) or WizeStream subscriptions (JSON) in Backup & Restore and the Subscriptions editor. The groups import shortcut also offers both formats.
- Import existing audio and video files into Downloads. Preview the selected folder and add files without moving them. Removing an imported entry leaves the file in place.
- Read previously saved comments offline when playing a verified download or opening its details.
- Add to playlist shows the available playlists and duplicate counts while service badges finish loading.

### Discovery, recommendations and services
- Tags follows your preferred video layout and collects local tags from more plugins. Find Tags after provider kiosks in the sidebar. Plugin kiosks remain available when pinned on Home.
- For You uses recent YouTube watch time and locally collected tags. Marking a video unwatched or undoing a group action reverses the corresponding manual recommendation signal.
- Open pasted Vimeo links without first configuring Vimeo search.
- Browse Bandcamp releases in pages and see track or album artwork without loading every track page.
- Optionally use the installed Offline Translator app for manual translations. Each profile chooses whether to share the requested text.

### Testing and contributions
- Added checks for popup titles and artwork and for returning to large History lists during playback. Contributor guides cover Device Sync and Google TV, and automated builds now verify public mirror updates.

## WizeStream 1.69.0 (`1069000`)

### Layouts, imports and History

- Choose separate layouts for playlists and For You under Settings → Appearance. Both follow your existing layout preferences until you change them.
- Restore bookmarked playlists and YouTube mixes from NewPipe backups. Reimport a backup to recover missing bookmarks without duplicating unchanged local playlists.
- Keep your place in History when feed updates leave the order and dates unchanged. Skip unnecessary redraws and row fades during scrolling.
- Separate notes with dividers that match your theme.

### Premieres and playback

- Include scheduled YouTube premieres when refreshing What’s New. Channel and feed cards show a countdown before the local start time and update every second.
- Resume playback near the end of a video when the remaining time is shorter than the usual buffering target.
- Retry an interrupted YouTube media request once from the first missing byte when the requested range and response length match.
- Keep usable YouTube streams when another response has incomplete tracks. Skip malformed formats, match download headers to playback and show a clearer message for SABR-only videos.

## WizeStream 1.68.0 (`1068000`)

### Tags, subscriptions and sharing

- Filter and sort collected tags across providers. Long-press a tag to remove it or pin it as a favorite. Scroll to load more tags and select one or more to see matching videos.
- Manage notifications from a channel header or change them for several selected subscriptions at once. When importing a LibreTube backup, you can also update existing channels while keeping keyword-only rules.
- Add a shortcut beside Share in the player and video details for the last app you used to share a link.
- See playback time by service and channel in Your Taste. Totals stay on your device, exclude incognito playback and can be reset without clearing watch history.

### Player and live chat

- Hide the recording and menu buttons in the landscape live chat overlay. Adjust the background from transparent to fully opaque without fading messages. Both choices are saved.
- Match fullscreen startup to video dimensions available before the player appears. Keep the player out of fullscreen when you exit with Back or the fullscreen button during startup or rotation.
- Open playback speed controls fully expanded in landscape. Reduce mouse hover highlights on player buttons and keep the video free of hover tint.

### Playback and reliability

- Recover matching YouTube media during temporary reload failures and avoid delayed retries for rejected video ranges.
- Apply the selected thumbnail frame to YouTube feed entries with no duration. Restore PeerTube thumbnails and previews.
- Prevent a navigation crash in the Monochrome theme. Clear imported notification cutoffs when deleting a profile and exclude them from device backups and transfers.

## WizeStream 1.67.1 (`1067001`)

### Home and library

- Pull down to refresh For You using your local recommendations. The spinner stops when the refresh finishes or you leave the screen.
- Keep unchanged Home navigation items in place when you return. Keep matching History pages visible and Quick filters available while subscriptions refresh.
- Find bookmarked playlists separately from playlists you created. Bookmark a remote playlist or copy it into your library.
- Transfer channel notification preferences with compatible LibreTube backups.

### Playback and stability

- Start a new selection from Android Auto even when the player is already open. Use the application context for player service checks so they do not retain a closed screen.
- Keep expanded controls visible during touch and minimize the video with a downward swipe when no other gesture handles it.
- Refresh rejected live audio segments earlier in Full mode and preserve query parameters in fallback YouTube URLs.
- Identify SoundCloud Go+ tracks before playback and recognize more scheduled YouTube broadcasts in Russian.

## WizeStream 1.67.0 (`1067000`)

### Home, subscriptions and appearance

- Set the startup tab directly from any row in the Home sections editor. The selection follows the tab when you reorder the list.
- Add a monochrome AMOLED theme and matching launcher icon. Keep compact feed sorting beside Quick filters, distinguish muted subscriptions from active RSS badges, and restore channel search without reopening the keyboard.

### YouTube and playback

- Preserve upcoming broadcasts when merging feed results and show the local scheduled time and countdown on stream cards when a start time is available. The original reporter’s channel and device case remains unverified.
- Improve YouTube channel-handle recovery after resolver errors and check whether fallback responses contain usable media URLs before selecting them.
- Customize the main player layout from the expanded controls, adjust playback speed from a simpler sheet, and access SponsorBlock segment creation from the player and video details.

### Downloads and library transfer

- Open an uploader’s channel from Downloads. Older downloads can resolve the channel when you tap the uploader.
- Export YouTube subscriptions, groups, local playlists and bookmarked playlists to LibreTube. Watch history and playback positions are separate opt-in options.

### Testing

- Add an opt-in Android instrumentation leak audit for list views and playback lifecycles.

## WizeStream 1.66.3 (`1066003`)

### Browsing and appearance

- Give the four Tags actions equal space. Search for exact tags directly on YouTube and other lookup-only providers. When a native catalog is unavailable, use a separate service keyword search.
- Apply the selected accent color to the last navigation tab and align list sort icons and labels together.
- Add an optional Appearance setting to expand loaded YouTube comments automatically. Restore the preferred language for related video titles independently of playback.

### Playback, History and privacy

- Skip the preview window when saving a screenshot directly and confirm successful saves with a brief message.
- Restore the original selection and position for unmodified History queues of up to 100,000 entries. Limit the decoded metadata retained as more pages load.
- Stop reading the public media cache when switching to private playback and keep private playback choices out of saved preferences.

### Plugins and connectivity

- Add a bounded transfer mechanism for isolated plugins. Integration with the main player, download manager and Cast remains pending.
- Test the active proxy endpoint and display TCP latency. Explain when SOCKS5 conflicts with Require VPN. The test does not verify authentication or streaming.

## WizeStream 1.66.2 (`1066002`)

### Playback and downloads

- Complete the autoplay controls with mode and duration settings, a dismissible recommendation preview, and music recommendations focused on related tracks. Use local interests within the active privacy session.
- Improve buffering recovery for repeated ranges and restart the loading deadline after a same-item live DVR seek. Preserve the last confirmed position when the player timeline detaches and refresh screenshot availability as video tracks become ready.
- Preserve the YouTube retry after a metadata-only reload response, improve Related video dates, and use published video stills in lists. Live YouTube playback and downloads on the reported Android 10 device still need verification.
- Support manual downloads from completed, unencrypted SoundCloud HLS playlists and retain usable BiliBili DASH tracks when audio metadata is incomplete. Show per-item status and byte-weighted progress in grouped download notifications.
- Reject empty or incomplete decoded audio before replacing an MP3 download. Java LAME remains the default encoder. The native MP3 and HTTP/3 candidates gained checks for decoded channel output and QUIC range responses.

### History, privacy and Device Sync

- Reduce History queue memory by bounding decoded metadata and avoiding item creation during queue comparisons, edits and scrolling. Add large-queue disk measurements in Android CI.
- Keep private lists and pending playlist selections out of disk state and retire obsolete thumbnail, translation and Quick Settings playback work across privacy transitions.
- Keep private playback status and commands out of paired-device controls (#2560). Retire interrupted History exchanges across privacy changes and support valid private hotspot addresses in pairing invitations.
- Offer an opt-in isolated plugin browser on Android 11 and later for approved installed plugins. The preview supports browsing and playback inside that screen.

### Discovery and interface

- Expand native Tags browsing across supported providers, including eligible plugins. Preserve provider pages and selections when navigating between screens.
- Preserve subscription group membership when remote playlist pages fail and show membership counts during group transfers. Keep upcoming stream cards free of feed retention timestamps.
- Improve Radio and TV station selection and fragmented playlist checks, recognize forced and default local subtitle sidecars, and prevent stale local metadata from resurfacing after refresh.
- Restore Home page opacity when motion is disabled, restore original Liquid Glass surfaces when changing styles, improve localized settings search, and ignore blocked-keyword rules that contain only formatting.

## WizeStream 1.66.1 (`1066001`)

### Downloads and playback

- Allow download notifications to start without a launcher bitmap, including adaptive-icon devices; retain the normal download icon, actions and progress details when available (#2404).
- Recognize wrapped transient YouTube reload responses with the existing bounded retry; real-device playback and download confirmation remains outstanding.
- Bound automatically queued playback failures and stalled ordinary video or audio buffering; preserve explicit queues and existing live recovery. Add deterministic contextual autoplay ranking while preserving publisher-defined podcast order; personalized and music-aware autoplay stages are not yet included.
- Keep fullscreen layout when playback ends, unify player action ordering and visibility, use the activity theme for popup permission dialogs, and restore modern popup playback controls.

### Radio, TV, subscriptions and discovery

- Add bounded station availability checks, status filters, bulk station saving and unsaving, queue position and size, preserve Radio browsing after saving, and open profile-scoped Radio history from the Radio menu.
- Retain successful playlist refresh pages when continuation fails or cycles; support native tag filter option pages and bulk removal of remote playlist bookmarks.
- Separate subscription browsing and editor actions, improve feed mute confirmations, support custom background refresh intervals and respect kiosk pull-to-refresh settings.
- Normalize BiliBili DASH response fields, preserve SoundCloud audio delivery methods, open selected comment images in an external browser, and review detected plugin updates without restarting checks.

### Interface, privacy and performance

- Add the optional Liquid Glass surface foundation, shared surface integration and bounded bubble and smooth motion effects; add user-facing appearance and motion controls with interactive previews; physical-device visual and performance qualification remains outstanding.
- Expose searchable current-version release notes, keep comment filters in a single scrollable header, and improve SponsorBlock badge explanations and segment editing.
- Read History queue durations without hydrating dormant items, keep local artwork cache bindings consistent, and retire obsolete Device Sync startup work and expired translation requests.
- Isolate playback notification publication ownership and keep private error reports out of notifications. Physical-device qualification remains outstanding.

## WizeStream 1.66.0 (`1066000`)

### Subscriptions and Universal Tags

- Add bookmarked remote playlists to profile-owned subscription groups, including mixed channel and playlist selection, backup round trips and profile transfer.
- Combine cached channel and playlist items chronologically, deduplicate before pagination and apply group watched filters. Playlist refreshes are bounded to five pages and 500 entries per playlist; real-service refresh and paired-device synchronization still require qualification.
- Add a customizable Tags Home section with profile-scoped collected tags, 100-item paging, search, sorting, saved presets, content type, duration and publication filters.
- Save favorite and followed tags, browse exact collected tag matches and related topics, and advance a native PeerTube tag browsing candidate. Native service coverage and production qualification remain incomplete.

### Interface, playback and downloads

- Add configurable video screenshot controls and export, detailed download progress notifications and grouped active download notifications with safe actions.
- Unify filter and sort headers across stream lists, remember quick-filter visibility, and place local playlist editing and selection beside the title.
- Preserve selected and prepared Learning lessons during playback startup, prioritize Feed refresh, ignore obsolete list preference callbacks and handle missing extractor list metadata.
- Preserve explicit authentication-restriction classification in wrapped extraction failures and improve account-free playback and download error messages. This does not establish resolution of the reported Android 10 playback failure.
- Retain local file likes and use saved local metadata for recommendations; update Ukrainian localization.

### Performance, privacy and experimental integrations

- Stream compact History selections directly from cursors, preserve lazy playback slots during appends, queue rebuilds and disk restoration, and avoid unnecessary hydration during state saves. Fully windowed History queues and physical-device memory profiling remain outstanding.
- Bound in-flight playback requests and resolved media source retention to the preparation window, scope download observations to attached list windows and retire destroyed list views.
- Guard extraction cache, feed duration and local unwatched writes across incognito transitions; bound realtime translation sessions and retire obsolete caption cues.
- Advance host-owned isolated plugin listing pages, guarded stream selection and consent/session retirement. Production plugin registration, player integration and compatibility qualification remain outstanding.
- Retire stopped background Device Sync work without interrupting manual synchronization; retain diagnostic coverage for notification stops, fullscreen touch dispatch and adapter memory retention. Physical-device confirmation remains outstanding.

## WizeStream 1.65.2 (`1065002`)

- Add the candidate cached chronological feed for mixed subscription groups with bounded playlist refreshes and deduplication before pagination.

## WizeStream 1.65.1 (`1065001`)

- Add the profile-scoped database foundation for bookmarked playlist membership in subscription groups; the management interface and combined feed are not yet enabled.

## WizeStream 1.65.0 (`1065000`)

### Interface, playlists and navigation

- Add collapsible quick filters and an enable/disable switch to History and local playlists; preserve selected chips, contextual search, sorting and saved playlist order. Move History sorting beside Jump to date.
- Keep local playlist selection controls and the normal toolbar from appearing together; restore their visibility and content spacing on exit, including the incognito indicator. Preserve the active Material You palette in contextual selection menus.
- Show local and remote playlist names in their action dialogs, and expose the existing service-section visibility preference in Customize Sidebar.
- Round channel playlist and podcast thumbnails with their count badges, keep unplayed detail previews aligned during scrolling, apply floating navigation styling to video detail tabs, and collapse search controls with the list header.
- Add safe subscription group moves and profile-owned unsubscribe actions; separate Live TV playlist selection from management.

### Playback, local media and networking

- Add optional chapter navigation on the player overlay and improve previous-playback position recovery, notification seeks, queue ordering after exhaustion and Media3 source-removal guards.
- Respect safe DVR seek positions and end accelerated catch-up near live buffer exhaustion. Prefer complete progressive MP4 for compatible on-demand Cast receivers and retain active YouTube storyboard metadata.
- Keep shared live chat retry available after upstream failure and recover explicit Bandcamp album metadata from valid embeds and YouTube channel join dates from alternate About metadata.
- Choose local artwork for custom radio stations, retain artwork picker ownership, include profile-owned station artwork in explicit radio backups, and use artwork in playback and queue surfaces.
- Refresh local media session metadata, reject stale tag results, expose local likes in verified download-library actions, and recommend visible local files using bounded profile History.
- Add saved proxy management, optional failover for eligible routes, credential scoping, shared connection recovery and explicit TCP connection latency measurement. Keep public IPv6 destinations on the configured proxy.

### Performance, privacy and reliability

- Stream filtered History metadata into compact indexes, prefilter date ranges in SQL, cancel obsolete selection scans and sorting, and resume pending windows after read failures.
- Reduce playback queue allocations and unnecessary lazy-item hydration, remove stale navigation references after edits, release completed media-source subscriptions, and separate bounded queue metadata windows from complete queue snapshots. Fully incremental History playback remains outstanding.
- Extend opt-in large-History playback memory-soak coverage to sixty minutes. Physical-device memory and stutter measurements remain outstanding.
- Retire automatic History, radio, live TV and recommendation work across private-session transitions; prevent private queue recovery and search state persistence, protect private autofill, and keep activity restoration within the owning profile.
- Preserve interruption during Device Sync transport recovery. Paired physical-device synchronization verification remains outstanding.

### Plugins and experimental transport and encoding

- Advance isolated plugin execution with bounded executable descriptor frames, verified installed inputs, actual runtime dispatch, typed extractor pages and playback metadata, host-mediated network requests, signed permission declarations and profile-scoped consent.
- Scope approved plugin login cookies to their exact origins and add session-guarded isolated progressive, HLS, DASH and subtitle media sources. Production service registration and full compatibility qualification remain outstanding; ordinary plugin loading is unchanged.
- Add an Android 14+ platform HttpEngine and Media3 HTTP/3 qualification candidate; production HTTP/3 routing and performance claims remain pending.
- Bulk-copy PCM frames into the reusable native MP3 encoder buffer and add a separately signed ARM test APK. Ordinary releases retain Java LAME; physical ARM performance and native distribution qualification are still required.
- Prepare typed provider disclosure data for local recommendation ranking; verified provider list-level disclosure extraction remains outstanding.

## WizeStream 1.64.0 (`1064000`)

### Home, subscriptions and navigation

- Customize individual Home tab names, icon/text presentation and colors, subscription group colors and sidebar visibility independently per profile.
- Add an optional toolbar profile selector and a privacy-aware Resume playback Quick Settings tile on supported Android versions. Source-specific tiles remain follow-ups.
- Preserve Home navigation across playback-widget re-entry and fragment replacement, keep subscription separators in service-scoped lists, and collapse shared History, playlist and channel controls during scrolling.
- Confirm bulk watched actions for cached channel groups before writing progress; provide guarded Recent Actions undo without creating synthetic History visits. Offer whole-keyword matching for literal content filters.

### Playback, radio and local media

- Defer automatic fullscreen rotation until current-video geometry is known, add reverse landscape tools, keep player actions within available width and preserve the previous video's playback timestamp.
- Validate live-window ownership and stale playback positions during accelerated DVR catch-up and resume. Extend slow Chromecast receiver loading, recover expired media URLs and improve legacy Android video recovery.
- Add Live Radio volume boost, Find radio station and Switch to Player actions without replacing the active queue. Keep shared live chat feeds active for their collectors and retry failed realtime translations after a cooldown.
- Discover bounded embedded Matroska/WebM subtitle metadata when the platform extractor reports none. Metadata discovery does not guarantee subtitle playback support.
- Preserve Bandcamp genre metadata, bind MP3 metadata editing to the originally selected document, and discard selected download artwork after explicit cancellation. Validate storyboard frame geometry.

### Performance, memory and reliability

- Reduce History selection, sorting and queue hydration overhead; use compact lazy playback queues and batch Media3 timeline placeholder insertion. Bound local playback-state queries to 400-row windows while preserving duplicate occurrences and profiles.
- Reduce local playlist loading, filtering and sorting allocations, keep recent-action dialogs from retaining undo payloads, and bound disposable Coil image disk caching to 128 MiB on ordinary devices or 64 MiB on low-RAM devices. These are image-cache limits, not total application cache or heap limits.
- Extend the 67,000-entry History workload with Unicode search, title ordering and bounded metadata-window checks. Preserve the existing six-tab active-playback stress test.
- Serialize Device Sync listener retirement and replacement, repair discovery and recover signed invitations through bounded LAN rediscovery. Add trusted-peer restart and synchronization regression coverage.
- Improve download checkpoint atomicity, interrupted local profile cleanup, settings indicator indexing, theme preview draft handling and plugin update-state decoding.

### Privacy, plugins and experimental native MP3

- Keep playback queues that start in or enter incognito from writing automatic History, progress and recommendation data even after incognito is disabled. Protect activity windows, request reduced personalized IME learning and disable disk caching for shared private image requests.
- Add an optional, disabled-by-default restriction on common explicit saving actions in incognito. Preserve imports, incoming synchronization and ordinary saving outside incognito.
- Support optional provider-defined native kiosk filters, exact-scope continuation and refresh, and opt-in private remembered selections. Existing native API 2.0 and legacy plugin contracts remain compatible.
- Add isolated plugin runtime IPC, host authorization, request lifecycle and verified read-only executable staging foundations. Production plugin sandbox routing and host-mediated execution are not enabled.
- Integrate opt-in native LAME MP3 encoding with complete Java fallback, end-to-end conversion tests, native release reproducibility checks, a physical ARM benchmark harness and source/relinking qualification. Ordinary releases continue using Java LAME; native default enablement requires physical-device and distribution acceptance.
- Physical-device confirmation of reported memory, stuttering, synchronization, fullscreen, subtitle and other playback issues remains outstanding. Automated regression coverage and diagnostic work do not establish resolution of every reported issue.

## WizeStream 1.63.0 (`1063000`)

### Settings and plugins

- Organize settings into expandable sections, highlight newly available settings across app updates, and provide a What's new in settings destination. Add an optional preference for original YouTube video titles when available.
- Keep plugin installation dialog actions accessible, add manual update checks for installed plugins, refresh update offers, and preserve compatibility, source consent, signature and publisher checks.
- Support mixed stream, playlist and channel items in plugin discovery kiosks; add pull-to-refresh, bounded idle refresh and locale-aware cache invalidation. Update the plugin development template for locale-aware kiosks.
- Refresh discovery personalization when preferences or profiles change, normalize matching text, and scope watched-history filtering to the active profile.
- Preview literal blocked-keyword matches and add bounded saved proxy endpoint and isolated credential storage foundations.

### Local media, radio and Android Auto

- Load local playlists without waiting for uploader artwork repair; run bounded artwork work independently. Add searchable custom channel and playlist pickers.
- Clarify saved radio station metadata and expose distinct Play station and Search song actions in song history. Add bounded local radio artwork decoding and profile-scoped storage foundations; local image-picker and backup integration are not included.
- Expose the cached What's New subscription feed in Android Auto, loading bounded feed rows on demand. Physical head-unit verification remains outstanding.
- Probe high-resolution YouTube download artwork, preserve independently available storyboard qualities and retry preferred storyboard quality on another page.
- Extend Android regression coverage for safe MP3 metadata copies and radio artwork storage quotas; measure MP3 conversion stages separately without replacing the production encoder.

### Playback, memory and reliability

- Recover live chat after sustained healthy polling and improve trusted paired-device address recovery without retrying security failures.
- Release disposable extractor results under memory pressure, bound recommendation observation allocation, and retire queued recommendation learning across playback lifecycle changes.
- Avoid oversized related-item fragment state and recover missing related items through extraction. Install the restored fragment host before profile-triggered restart.
- Guard Recent Actions undo against stale profile selections. Extend fullscreen panel and Android 10 title-rendering diagnostics.
- Physical-device memory, synchronization, rendering and playback reports still require verification. Actual on-device translation latency and native Android MP3 acceleration are not established.

## WizeStream 1.62.0 (`1062000`)

### Local and downloaded media

- Group audio by artist, album, genre, track, disc, compilation, format, duration and codec, and video by folder, format, duration, resolution, artist, genre and codec. Use bounded, cancellable metadata-only scans and distinguish same-named folders by their location.
- Preserve explicit Bandcamp and SoundCloud music metadata, including artist, album, genre and track number where supplied. Embed supported metadata into MP3 and MP4 downloads; fill missing native MP3 text fields without overwriting existing tags or artwork. Preserve verified source categories, publication dates and tags in offline records, including after file renames.
- Edit title, artist, album and genre in a separate verified MP3 copy. Preserve original media and unedited tag frames; refuse unsupported ID3 layouts and destinations. In-place edits and other formats are not included.
- Read bounded Matroska/WebM chapters and explicitly referenced QuickTime chapter tracks. Show embedded and matching local subtitle metadata, link downloaded-description hashtags to their source service, and download remote captions using a complete GET without HEAD or Range probes.

### Playback and live chat

- Match automatic fullscreen orientation to the active video's displayed geometry, restore portrait geometry when attaching popup playback, and revoke native PiP eligibility before closing the player.
- Keep the player accessible while scrolling live chat and wrap long messages and URLs. Measure moving danmaku beyond the viewport when needed, while bounding text, duration and concurrent bubbles.
- Choose complete receiver-compatible Cast media sources, improve storyboard preview recovery, and initialize downloaded-media Details spacing before playback attaches.
- Bound official Invidious directory loading, reject redirected directory responses, and pause playback when media-origin trust is denied.

### Home, channels and subscriptions

- Apply content-country changes without restarting, refresh channels with a pull gesture, keep the Home toolbar owned by the selected tab, and expose Copy video URL at the current playback time.
- Read exact YouTube upcoming schedules from thumbnail badges and preserve ended broadcast types during fast subscription refresh.
- Display provider-supplied PeerTube account and video-channel creation months in About.

### Reliability, memory and compatibility

- Verify full backup archives before reporting export success, and recover trusted-peer diagnostics before Device Sync profile transfer. Stop synchronization retries when rediscovery is cancelled.
- Bound extractor-cache retention by response size, reduce allocation in unfiltered History indexing, release retired channel views and observers, and avoid partially published download worker arrays.
- Stop cancelled artwork verification before replacing audio, retire expired real-time translation work before newer visible text, and keep danmaku preview controls reachable in compact Material dialogs.
- Extend Android 17 translation measurements, long-playback garbage-collection diagnostics, DVR regression coverage, native Android crash logging, MP3 encoder benchmarking and plugin upgrade tests. Device-specific crash, sync, playback and performance reports still require physical verification.

## WizeStream 1.61.0 (`1061000`)

### On-device translation

- Translate video titles and descriptions, stream-list metadata, channel and playlist text, tags, selected live-chat messages and transcript lines across supported services.
- Optionally translate danmaku, live chat and displayed primary or secondary text captions into the app language. Original text remains available when translation is late or unavailable; stored captions, recordings and copied messages retain their original content.
- Require Android 12 or newer and a compatible on-device translation service for these additions. Keep existing YouTube caption translation separate, and bound continuous translation requests and caches with deadline and lifecycle protection.

### History and playback resource management

- Page History rows in bounded windows while retaining a compact selection index and loading complete playback queues on demand. Suspend inactive Home History hydration and preserve profile-scoped history.
- Release retired list adapters, description resources and playback ownership, and remove canceled local-media reads from worker queues.
- Add large-history navigation coverage with 67,000 entries, six Home tabs and active playback, alongside long-playback memory and thermal diagnostics. Device-specific memory and freeze reports still require verification.

### Local and downloaded media

- Open local and downloaded audio in popup playback, configure queues created by tapping local media, and expose explicit playback actions.
- Show richer audio and video track metadata and chapter timestamp links in Details; read embedded Ogg and FLAC chapters.

### Upcoming streams and service reliability

- Recognize scheduled YouTube cards before live-text heuristics, retain real scheduled start times across sparse refreshes and supplement fast feeds with bounded upcoming-stream extraction.
- Recover Bandcamp release URLs and reuse captured discography.
- Retire abandoned Device Sync connection attempts and extend plugin persistence regression coverage after runtime reset and safe mode. Real upgrade and sync-recovery reports still need device verification.

### Material 3 interface

- Constrain custom modal widths to the host window, improve transcript and learning-note editors, and provide scrollable download schedule controls.
- Modernize podcast and service URL entry and blocked-content text fields, with inline URL validation.
- Improve playback control touch targets, channel dialog typography, settings search rows, right-to-left spacing, themed dialog content and adaptive tablet settings pane widths.

### MP3 conversion and offline SponsorBlock

- Avoid repeated source-size queries and buffer temporary MP3 writes without changing encoding quality or selected bitrates. Record transcode and final replacement timings for device comparisons.
- Cancel retired offline SponsorBlock provider reads away from player callbacks and retain stale-result protection.

### Verification and diagnostics

- Add bounded process diagnostics, repeatable long-playback benchmarks and native continuous-translation stress and latency measurements. Actual performance gains and device-specific reports require measurement rather than being inferred from the implementation.

## WizeStream 1.60.0 (`1060000`)

### Feed refresh

- Limit What’s New refreshes by calendar days or latest unique items per subscription, independently of channel browsing and selected feed tabs.
- Optionally replace older dated feed entries after complete refreshes while keeping history, playlists, live/upcoming items and the separate archive; incomplete or stale refreshes preserve cached membership.

### Profile replacement

- Clear the destination profile's old device-local live-DVR checkpoints when replacing its data, and cancel pending writes from before replacement. Preserve source checkpoints and Merge behavior.

### Downloaded media likes

- Like verified audio and video downloads using their original source, sharing one saved like with the online item and keeping it after the file is deleted.
- Unlike saved entries directly from Liked videos without loading a provider page, retaining each new like's original recommendation signal for a single, accurate reversal.
- Let eligible downloaded playback contribute through existing private recommendation settings, without extra initial signals from repeated metadata or decoder resumes.

### Fullscreen orientation

- Restore known video dimensions when the main player attaches so Auto fullscreen can match portrait videos without waiting for another decoder-size callback; keep dimensions tied to their current video.

### Fullscreen playback

- Keep fullscreen video inside the current window after tablet rotation or resizing, preserving picture-in-picture sizing and intentional zoom.

### Details navigation history

- Bound retained Details navigation to recent entries and inactive queue items while preserving complete current and playing queues, Back navigation, and service reconnection.

### Downloaded captions

- Recognize caption and video filenames with automatic duplicate-name suffixes while requiring the same non-empty original source URL.

### History transfer

- Filter watch and search history by event date and service, with watch source types and exact saved categories, including an explicit choice for entries without a category.
- Review new, duplicate, conflicting and excluded entries before importing into the selected profile; keep existing data or skip conflicting entries, and review again if history changes before confirmation.
- Preserve categories in version 2 JSON archives while accepting version 1 files, and avoid importing the same watch events again after device sync combines history rows.

### Large podcast feeds

- Accept larger RSS and Atom podcast feeds with up to 5,000 unique playable episodes, ignore duplicate or non-playable entries when counting the limit, and browse channel episodes in pages without truncating subscription extraction.

### Audio download artwork

- Convert supported WebP thumbnails to PNG at their original dimensions for MP3/M4A artwork, within bounded image and request limits, while preserving existing JPEG/PNG bytes and successful audio downloads when optional artwork fails.
- Identify unsupported image formats in artwork diagnostics without exposing response headers, media URLs, titles or paths.

### Playback performance diagnostics

- Add an opt-in, 30-second inline playback capture in Debug settings, correlating UI responsiveness with buffering and decoder counters without recording media URLs, titles or comment text.

### Saved radio stations

- Rename saved custom Live Radio stations and edit or clear their HTTPS logo URLs while preserving their identity, metadata and saved position.
- Move saved radio stations up or down, or browse them alphabetically without changing their manual order; station actions are now available from each row.

### Live Radio and Live TV backups

- Include saved radio stations and TV libraries in manual and scheduled full backups, preserving profiles, order, metadata, stream alternatives and favorites.
- Validate and stage libraries before restore, keep rollback copies until import succeeds, and preserve existing libraries when importing older backups without these entries.

### Player action customization

- Hide the Listen action in player settings while keeping Return to video available during Listen mode, including after reconnecting the player.
- Identify actions by their icons and names in visibility and portrait-order settings, with separate checkboxes and drag handles, accessible move actions, and support for larger text and right-to-left layouts.

### Settings transfer

- Select all settings or invert the current selection, see the selected count, and use dated filenames when exporting selected settings.

### Scheduled streams

- Read scheduled premiere times from YouTube's current card metadata, including localized numeric dates, so available start times reach list countdowns and the subscriptions feed.
- Use the request locale for ambiguous dates and leave unknown schedules undated instead of guessing a start time.

### Live playback

- Recover sustained live buffering in the popup player with the same bounded retries as the main player, preserving Full live rewind instead of silently switching sources.

### VPN requirement

- Add an optional Require VPN for internet setting, with network-bound requests, paused online playback/downloads on VPN loss, and continued local playback.
- Retire active connections across VPN changes and document HTTP proxy, CAPTCHA browser, local device sync, and Android system-enforcement limits.

### Playback notifications

- Keep notification seeking available when a timeline becomes seekable after the system connects, without changing configured action buttons.

### Offline SponsorBlock

- Load saved offline SponsorBlock segments off the player callback thread and discard results from replaced items or released playback engines.

### TV casting

- Show connecting and loading states accurately and report when a receiver fails to connect or start playback, while keeping playback on the phone until the TV confirms it has started.

## WizeStream 1.59.0 (`1059000`)

### Player details

- Fix overlapping headers when opening Details with background or popup playback already connected.

### Learning playlists

- Keep playlists marked for Learning usable when an entry has no uploader name, preserving the entries and their saved order.

### Subscription group layouts

- Choose Horizontal row, Grid or List from the Groups header, independently of Classic or Floating actions; keep the existing layout until a choice is made.

### Video adjustments

- Retry playback once with adjustments disabled if the video effects processor cannot initialize.

### Live Radio volume

- Open volume controls from station artwork without restarting playback, using the device media volume or the existing independent player volume setting.

### Podcast subscriber counts

- Hide unavailable subscriber counts in podcast subscription rows and podcast pages, while retaining episode counts and subscription actions.

### Live Radio playlists

- Import saved radio stations from local M3U or PLS files with a preview, keeping existing station details and order, and export saved stations in either format.
- Keep file operations with their selected profile and report unsupported entries without importing HLS segments as stations.

## WizeStream 1.58.0 (`1058000`)

### Adding to playlists

- Finish accepted playlist additions and thumbnail updates after the picker closes, keeping the original profile and selected streams; report failures even after leaving the screen.

### Audio artwork diagnostics

- Report why optional audio artwork could not be fetched, validated or embedded while allowing the audio download to finish; keep media URLs, titles and local paths out of these diagnostics.

### Podcast library and discovery

- Follow the selected service in Subscriptions and the playlist overview by default, with an explicit All services choice, consistent subscription counts and actions, and an empty state for services without saved content.
- Show local playlists under every provider they contain, identify mixed playlists, and preserve their complete contents and saved order; keep empty playlists available in All services.
- Fill podcast Related items with other episodes from the same feed in publisher order, reusing the playback request and preserving saved-episode fallback.
- Search for podcast shows through Podcast Index without an account or API key, then open the publisher's feed to subscribe. Keep local library filtering, direct feed entry and OPML import, with visible search-provider attribution and privacy information.

### Audio podcast player

- Show episode artwork for audio podcasts, fall back to show artwork after an image failure, and use a neutral audio image when artwork is unavailable or images are disabled.
- Hide Video adjustments when the current media or presentation has no video, dismiss unavailable adjustment dialogs, and prevent earlier artwork requests from replacing the current episode.

### Subscription group cards

- Keep Classic channel-group cards in one horizontally scrollable row, including New, Import, All, custom groups and Ungrouped, instead of wrapping above the subscriptions.
- Preserve group actions and scroll position, with complete icons and space for two-line names at larger text sizes; retain the existing List and Floating layouts and their visible-row setting.

### Launcher shortcuts

- Add home-screen shortcuts from service, channel, playlist, Live TV, Live Radio and Learning pages, and from radio or TV station actions, using the launcher's normal confirmation.
- Keep shortcut destinations with their creating profile, reuse normal content restrictions, and show a clear message when a profile, station or service is unavailable or the launcher does not support shortcuts.

### Extractor requests

- Keep provider credentials on their original origin across redirects and honor requests that need the original redirect response, including BiliBili short links, while preserving Invidious destination checks.
- Pass HTTP 429 responses to Vimeo, Invidious and other providers' own error handling, while preserving genuine YouTube challenge handling.

### Playback reconnection

- Reconnect the retained mini-player when starting new playback after dismissing the previous player, while ignoring connections and updates from retired playback.

### Playback resume

- Cancel pending history lookups when a newer playback action arrives, preventing a delayed resume from replacing the selected video, radio station or queue, or starting after a profile change or player shutdown.

### Automatic downloads

- Run automatic channel downloads for eligible inactive profiles, keep downloads and podcast data with their owner, and skip late results after removal, muting or download-rule changes.

### Device synchronization discovery

- Stop advertising and discovering synchronization listeners when they stop, publish the current port after a restart, and ignore late discovery callbacks from a previous listener.

### Playback targets

- Separate TV casting, playback on paired WizeStream devices, and Kodi with distinct player actions and icons; open the existing TV receiver picker directly from the main player.

### Regional Live TV

- Browse IPTV-org by country or region, including Worldwide, or choose its separate International playlist while retaining existing saved country directories.
- Preserve channel favorites and stream origins across directory refreshes and overlapping areas, and support large regional directories with bounded loading and storage.

### Android Auto playback

- Preserve local media, radio and Live TV details when playing History or saved playlists in Android Auto, including playlist order and the selected item.
- Honor paused preparation independently of saved-position resume, and cancel unfinished playback requests after a new selection, profile switch or player shutdown.

### Android Auto history

- Keep car history notifications lightweight during playback, and load only the recent entries needed for History, Continue listening and playback resumption.
- Preserve profile-specific history, separate visits and the latest saved entry when looking up a history item.

### Chat replay

- Copy the complete text of a normal live-chat message from its long-press menu, including messages longer than the visible row.
- Offer YouTube chat replay for completed broadcasts without changing their normal video playback, and confirm chat availability from the provider response.
- Read supported live and replay continuation formats, preserve replay position and seeking, and show retryable chat failures separately from unavailable chat instead of silently returning no messages.

### Live DVR resume

- Resume rewound online broadcasts at the same program moment when the source provides reliable broadcast and timeline information, including YouTube Full live playback.
- Start at the live position when the saved moment has left the available window, the broadcast changed, or its timing cannot be verified; retain direct TV and radio live playback behavior.
- Keep live checkpoints separate from ordinary video progress, private to the active profile and this device, and clear them with history while respecting Incognito and disabled watch history.

### Live rewind discovery

- Check for an available visionOS DASH rewind window when an anonymous YouTube live response supplies only HLS, while preserving the original playable stream and authenticated playback behavior.
- Limit optional live-manifest discovery to one shared deadline, cancel timed-out requests, and retain playback when the provider has no additional rewind window.

### Player timeline

- Keep the wavy seek bar separate from straight buffered and remaining tracks while preserving chapter gaps and the native thumb.
- Update the open chapter list at actual chapter boundaries and immediately after playback changes, preserving exact seek timestamps.

### Player channel navigation

- Open the uploader channel from its name or avatar in the fullscreen player while keeping playback in the miniplayer.

### Player quality and sound controls

- Show reported video codecs consistently beside ordinary and live quality choices, without duplicating legacy AV1 labels.
- Give volume boost a distinct speaker-plus icon and choose one mute button location: beside fullscreen, in the action row, or hidden. Keep remembered channel mute choices when moving or hiding the control.

### Comment translation lifecycle

- Cancel translation work for comments and replies that are replaced or closed, and limit queued language checks during scrolling and window resizing.

### Channel video sections

- Choose Show, Hide or Use default for a channel’s comments and Related items from its Video sections menu, with independent choices for each profile. Default inherits a parent account choice when available, then Content settings.
- Remove hidden sections from player navigation, swiping and the wide recommendations sidebar, and refresh the displayed channel when its choices change.

### Feed visibility and refresh

- Keep refresh progress, channel names and errors with the profile that started the refresh, including after switching profiles or canceling a service.
- Apply visibility changes immediately and let explicit upcoming or watch-status filters override their defaults before cached-feed pagination. Use the provider’s upcoming status consistently when a publication date is missing or approximate.
- Add a pull-to-refresh switch for What’s New while keeping manual refresh and cancellation available; preserve the existing floating Refresh button preference.

### Subscription management

- Manage channels excluded from the All feed in a searchable list, select all or matching channels, and restore them together with Undo while keeping subscriptions and channel-group membership intact.
- Choose Manual, Name A–Z or Name Z–A ordering for each profile. Alphabetical views preserve separators and the saved manual arrangement; entering the Subscription Editor returns to Manual.

### Radio genres

- Keep long station names and details compact without shortening their accessibility text, and add View genres to the station actions while preserving Save and Remove.
- Show station genres in a separate list and search the directory by a selected genre, clearing earlier name, country and language filters and respecting the active profile.

### Radio player controls

- Add an accessible close button over expanded radio artwork, using the same stop-and-dismiss behavior as the mini-player close button in regular and wide layouts.

### Video aspect ratio

- Choose Original, 1:1, 4:3, 16:9, 18:9, 21:9 or a validated custom display shape in Video and audio settings or by holding the player’s Fit/Fill/Zoom control, with the original geometry and scaling defaults preserved.

### Local playback reopening

- Honor the configured autoplay behavior when reopening a local video after closing the miniplayer, including selecting the same file again.
- Reveal the selected player before checking immediate local playback, while preserving autoplay restrictions and later dismissal.

### Buffering controls

- Add Original, Data saver, Longer buffer and validated custom streaming-buffer presets, with bounded memory targets and up to two next-source preparations, optional unmetered-only preparation and clear separation from the playback disk cache.

### Remember search filters

- Optionally remember applied content, sort, date, duration and downloaded-only search filters for each profile, service and YouTube Music mode. Restore them for new searches while preserving saved searches and restored screens.
- Resolve remembered filters by stable provider names when extractor IDs change, skip saving incognito choices, and add a clear action in Content settings.

### Playlist editing order

- Keep the displayed order when opening playlist editing, and preserve reversed order when saving manual moves and restoring the screen.
- Switch metadata-based sorts to Playlist order only after a manual move, with a visible explanation, while preserving duplicate entries and filtered-out items.
- Name the reverse option Reverse playlist order to distinguish saved position from the date a video was added.

### Preview and provider feedback

- Keep seek-preview bitmaps alive when they already match the display size and clear unavailable previews.
- Load BiliBili danmaku from decoded or compressed XML, recover missing video-part metadata, and use source timestamps without an added delay.
- Show valid BiliBili comment pictures consistently in inline previews and the image viewer, including HTTP and protocol-relative CDN URLs.

### Video thumbnail frames

- Choose approximate beginning, middle or end frames for video lists in Content settings, using provider storyboards or supported local videos and completed downloads without requiring DeArrow, with ordinary artwork as the fallback.
- Keep Original artwork as the default, limit new storyboard requests to unmetered networks by default, and bound background work and caches while cancelling recycled rows and respecting image-loading and profile changes.

### Manual backups

- Export a consistent database snapshot, including recent saved changes, so ongoing library updates cannot change the database while the backup ZIP is being written; clean up the temporary copy after success or failure.

---

## WizeStream 1.57.0 (`1057000`)

### Manage services

- Choose which built-in and installed plugin services appear when browsing, with separate YouTube and YouTube Music switches and choices remembered for each profile.
- Open the searchable list from Settings → Content → Manage services or the sliders button beside the service selector, and use Show all to restore visible entries.
- Apply visibility changes immediately while preserving saved content, ongoing playback, subscription refreshes and downloads; keep an available browsing entry selected and retain parent access in Kids Mode.

### HTTPS verification

- Restore certificate and hostname verification for media playback and downloads, while retaining trusted certificate compatibility on Android 6 and 7.0.
- Apply proxy changes immediately to new requests and close old idle connections in the background, preventing crashes when changing proxy settings after HTTPS requests.

### History responsiveness

- Defer secure synchronization setup until a history change is recorded, keeping history screens and list construction free of synchronization key reads while preserving profile ownership and transactional updates.

### History export

- Export and import manually marked watched items with zero playback views in History JSON, preserving their counts and existing validation limits instead of failing the entire export.

### Playback view lifecycle

- Release mini-player queue listeners when the details view closes or is recreated, preventing duplicate updates and retained screens while background or popup playback continues.

### Sparse feed results

- Continue looking through cached feed items when filters or search leave too few results to scroll, including when the first matches are beyond the initial 500 items.
- Skip empty cached windows while keeping memory bounded, preserve visible matches and page navigation, and restart from the beginning when filters or the selected service change.

### Caption requests

- Preserve provider request headers when loading second captions and searchable transcripts, while keeping private headers scoped to the original server across redirects, including when Invidious is enabled.

### Downloaded captions

- Recognize separately downloaded captions named with a hyphen before the language, restoring their CC tracks for downloaded-video and local playback while retaining source and filename matching.

### Legacy plugin settings

- Pass saved token settings to compatible legacy PipePipe services, preserving profile-specific preferences and leaving ambiguous token configurations unchanged.

### Plugin startup diagnostics

- Show the underlying exception and recognized missing class or method when an installed plugin fails to start, with copyable plugin, API, app and Android versions that omit raw messages and private paths.

### Inline caption downloads

- Export subtitles supplied directly as text, including companion captions, through the existing filename and download controls, with bounded UTF-8 input and offline support.
- Preserve queued exports across restarts, allow cancellation and retry, and convert inline TTML captions to correctly labelled SRT files.

### TV and radio playback

- Prevent a failure while closing the previous TV video surface from stopping a newly selected radio station or leaving its playback controls unusable.

### Live TV history

- Record watched TV channels in profile history after playback starts, retaining their names, groups and logos without adding visits for metadata updates, buffering or pause/resume.
- Reopen channels directly from History, including the Live filter and supported playback actions, with no stale broadcast-position resume.
- Respect disabled history, Incognito and deleted profiles; include TV entries in History JSON export/import while keeping them outside Device Sync.

### Feed quick filters

- Collapse or expand the feed filter rows without changing their selected content types, watch states or Downloaded choice, with the presentation remembered for each profile and feed group.
- Temporarily turn quick filters off and restore the saved choices when turning them back on, while retaining feed visibility defaults, content blocking and Kids Mode restrictions.
- Restore the chosen filter presentation after refreshes and screen recreation, with accessible controls that remain usable in narrow layouts and with larger text.

### RSS podcasts

- Add audio and video podcasts by RSS or Atom feed URL, with normal channel subscriptions, groups and What's New refresh.
- Import and export podcast subscriptions as OPML while retaining the existing all-service JSON subscription backup.
- Keep episode identities stable when publisher GUIDs stay the same, and retain the last known media enclosure for episodes removed from the current feed, with profile-scoped storage and full backup support.
- Use publisher links when sharing or opening podcasts outside WizeStream.

## WizeStream 1.56.0 (`1056000`)

### Radio now playing and live TV quality

- Show song titles, artists and embedded artwork supplied by radio streams in the player, miniplayer, notifications and system media controls, with station details as the fallback.
- Copy the current song or choose a service to search for it, independently of song-history recording.
- Offer Auto and manual video quality for live TV streams with multiple supported variants, retaining the choice through manifest refreshes and temporary background/audio playback.

### Radio and TV details

- Expand radio and TV details with station or channel information, favorites, previous and next controls, sleep timers and live playback information.
- Keep radio playing in the background while its details are open, and expose TV background, picture-in-picture and popup playback.
- Preserve original channel identifiers and stream sources for copying and reporting, including imported playlists and grouped alternative streams.

### Material 3 dialogs

- Use rounded Material 3 dialogs for plugin prompts and remaining confirmation, selection, download and playlist windows, with colors that follow the selected theme.
- Use Material date and time pickers for feed filters, download schedules and study reminders, retaining pending choices through rotation and saving them only after confirmation.
- Give the legacy file picker's New folder dialog and floating tablet window the same rounded appearance while preserving folder-name validation.

### Remote playlist saving

- Load every page of a finite remote playlist before saving it locally, preserving its original order and repeated songs even when the screen is filtered or sorted.
- Allow playlist loading to be cancelled and avoid saving a partial playlist when a later page fails to load.

### Compact stream rows

- Keep video titles, channel names and statistics close together, with consistent thumbnail spacing in standard lists and local playlists.
- Preserve channel navigation with bounded touch expansion, while titles, statistics and surrounding row space retain their video actions.

### Subscription editor buttons

- Add spacing around the selection and move buttons and keep their heights equal when labels wrap.

### Settings search

- Remove the duplicate Search settings row and use the toolbar search action throughout Settings.

## WizeStream 1.55.0 (`1055000`)

### Subscription service filters

- Filter subscribed channels by service, including saved plugin services, from the channel header in browsing and edit modes.
- Combine the service choice with search, retain hidden channels and selections during editing, and restore the choice within the same profile after screen recreation.

### Adult plugin visibility

- Require an adult-content warning and explicit confirmation of being 18 or older before showing NSFW plugin choices.
- Keep Show NSFW plugins off and disabled in Kids Mode, including when a parent temporarily unlocks settings.

### Thumbnail duration labels

- Keep duration labels close to the bottom of video thumbnails when watch progress is shown, preserving a small gap above the progress bar across video lists, local playlists and What's New.

### Plugin updates

- Add optional automatic plugin update checks, off by default, and a combined review to select which updates to download and install.
- Allow plugins installed from projects, URLs, or local files to use an explicitly approved publisher update source, while keeping local package selection available for offline updates.
- Keep accepted update progress across app restarts, show each plugin's result, and offer a restart when updated plugins are ready to activate.

### Local playlists

- Make content, watch-status and Downloaded filter chips work in local playlists, combined with search and sorting, while preserving saved order, duplicate entries and hidden items during playlist edits.
- Restore filter choices after screen recreation and refresh Downloaded results when local media availability changes.

### Plugin subscription feeds

- Keep videos from subscribed plugin channels in What's New when the service does not provide upload dates.

### Channel navigation

- Open uploader channels reliably when tapping channel names and avatars in video lists, including What's New.

### Radio recovery

- Restore radio station details when playback state is lost after process recreation.

## WizeStream 1.54.0 (`1054000`)

### Settings layout

- Use a compact toolbar with the settings title beside the back button, leaving more space for preferences.
- Keep the last settings rows fully reachable above the system navigation buttons, including after restoring a scrolled page.

### HLS video downloads

- Add manual MP4 downloads for completed HLS videos when a service has no direct video file, with the selected HLS quality shown in the download dialog.
- Preserve the original AVC video and optional AAC audio without re-encoding, including separate audio renditions, while retaining provider headers, signed URLs, proxy settings and pause/resume support.
- Keep completed download input for retry if MP4 export or the final file write fails. Export uses the cached input without additional network requests.
- Reject live, unfinished, encrypted/DRM, discontinuous and gapped playlists. HLS downloads do not support selected ranges, companion captions or MP3 conversion.

### Single-channel feed refresh

- Add Refresh channel feed to subscribed channels' menus to fetch their saved feed immediately, including muted channels, while keeping the mute setting enabled for regular updates.
- Refresh only the selected channel in its original profile, respecting its saved YouTube modes and feed tab settings. Keep refresh progress across screen recreation and prevent duplicate channel requests.

### Home tab chooser

- Keep the Customize home tab chooser open with an empty list when a search has no matches, and restore the available tabs when the query is cleared.

### Plugins

- Show complete, copyable plugin import errors in a Material 3 dialog, including package and catalog versions, checksum comparisons and metadata rejection details.
- Fix release-only failures when native plugins load search results and video details, including existing signed plugin packages.

### Library navigation

- Keep the Bookmarks list in place when returning to the tab with unchanged categories, preserving its selection, order and scroll position.
- Avoid rebuilding unchanged subscription rows and count headers after database updates, while continuing to show changes to channels, profiles, searches and saved arrangements.

### YouTube channel sorting

- Fix Popular and Oldest ordering on channel Videos and Live tabs when YouTube places sorting inside a dropdown beside membership filters.

### Update storage

- Remove obsolete in-app update APKs in the background after a grace period, while keeping newer pending updates and files needed by active downloads or the Android installer.

### Live chat controls

- Hide the live-chat controls when scrolling messages up and reveal them when scrolling down, using the same behavior as What's New. Incoming messages keep the controls in place.
- Use compact Material 3 recording and menu actions with space between controls and the screen edges. Show Retry only after a connection failure, and keep Saved chat and danmaku available from the menu.
- Keep the newest messages visible above the bottom navigation while the video header is expanded.

### Channel playback mute

- Add a mute button beside fullscreen in the main and popup video controls, available without opening the extra tools.
- Remember mute and unmute for each service and channel across videos and app restarts. Videos without a channel keep a temporary choice for that video.

## WizeStream 1.53.0 (`1053000`)

### Retained subscription alerts

- Optionally keep future new-video subscription alerts until closed, with offline, silent restoration after restarting the app, rebooting or updating. Close one video, a channel or all retained alerts for the current profile; opening content keeps its alert. System swipes, where Android permits them, also close alerts permanently. Turning the option or new-video notifications off clears retained alerts.
- Store pending alerts independently of the feed cache and isolate them by profile. Existing notifications keep their current behavior unless this option is enabled.
- Keep already retained alerts when muting a channel, while preventing a pending batch from sounding if that channel is muted before it is posted.

### Muted feeds

- Pause feed updates for individual channels or selected subscriptions, with visible and accessible mute states in channel lists and the subscription editor.
- Move muted subscriptions to the bottom from Arrange subscriptions, keeping section boundaries and relative order. Save to keep the arrangement; alphabetical remains the default.
- Refresh Arrange subscriptions with Material 3 action buttons, typography, drag handles and an outlined separator editor that follow the active theme.
- Skip muted channels during All, group, Ungrouped and background refreshes, including forced refreshes and new-video alerts. Keep cached videos, saved alert preferences and direct channel-page browsing and reloading available.
- Keep mute choices local to each profile, default existing subscriptions to unmuted on upgrade, and preserve choices during metadata updates or repeat imports. Portable subscription exports and device sync keep their current format.

### Download metadata

- Keep download status and localized dates readable without overlapping uploader names or file sizes, including narrow layouts, large text and right-to-left languages.

### Player lifecycle

- Release detail-view player and navigation listeners when the view is destroyed so recreating it does not accumulate callbacks.
- Keep the mini-player thumbnail loading during detail refreshes so switching a video to background playback shows its artwork.
- Keep fullscreen aligned with late video dimensions, preserve manual exits, and finish manual fullscreen requests after rotation or player attachment, including tablets with automatic fullscreen disabled.

### Subscription group actions

- Manage a channel's groups directly from Subscriptions, or add and remove groups for several selected channels while preserving their other memberships.

### Feed sorting

- Add Most viewed first to the subscription feed, sorting cached view counts before pagination while keeping videos with unknown counts last.

### Playlist loading

- Show cached local and bookmarked playlists while feed updates are being saved, and keep the list stable when feed changes do not affect its contents.

### History controls

- Place Jump to date below the History filters so both filter rows can use the full screen width.

### History loading

- Prevent large History lists from crashing when marking a video unwatched and adding it to a playlist while the list is loading.

### Ungrouped subscriptions

- Add a built-in Ungrouped entry for channels without a group, with matching feed refresh, channel navigation and filters that update as memberships change.

### Comment layout

- Shrink shortened comments and their action rows to the displayed text height, including after expanding and collapsing a long comment.

### YouTube channel lists

- Keep channel sorting and pagination results visible when YouTube sends a separate filter-header update alongside the video list.

### Channel activity

- View weekly or monthly activity for a subscribed channel using retained feed history, with the latest observed upload, the configured feed time window and clear notices when local history is incomplete.

### Live chat recording

- Respond immediately to Stop recording, show saving progress and update chat controls after saving or recreating the view.
- Resume a saved recording by appending to its existing messages and timeline. Share a limit of 20 minutes of active capture or 5,000 messages across resumptions; pauses remain gaps in the timeline and do not use the capture-time budget.
- Keep earlier saved messages intact if reading or saving fails, offer Retry saving for captured messages, and discard pending capture when Incognito is enabled or the profile changes or is deleted.

### Live playback

- Return accelerated DVR playback to normal speed when it catches up to live, including Go live and behind-window recovery, while preserving saved playback speed choices and the rewind window.
- Include coarse network availability, background restrictions and power state in playback error reports to help diagnose cellular and background failures.
- Preserve DVR playback for live DASH windows that advance from unbounded segment templates without periodic manifest reloads.

### Scrollable channel groups

- Choose how many channel-group rows remain visible in Subscriptions and scroll within longer group lists, while keeping Unlimited as the default and preserving the current group position.

### Danmaku settings

- Update the existing Bullet comments settings sliders immediately after applying changes in the appearance preview, and refresh their values when returning to the settings screen.

### Custom colors and theme packs

- Apply custom accent seeds consistently to the app and player, refresh seekbar colors after HEX edits,
  and preserve exact custom colors in version 3 theme exports. Older Android devices use the closest
  built-in accent when generated palettes are unavailable.

### Casting diagnostics

- Show receiver command failures and add bounded casting error reports identifying the protocol, source format and failing stage while keeping playback on the phone until the receiver starts.

### Local media playback

- Honor the external audio and video player choices when opening downloaded or local files, with temporary read access for the selected file. Preserve local-media queue actions and switching between WizeStream's players.
- Keep opening and sharing downloaded files working for files saved directly to device storage.

### Plugin sources

- Add repositories or install individual plugins from public GitHub and GitLab projects, releases,
  and HTTPS catalog links directly from the Plugins screen.
- Import a local repository snapshot or choose a plugin package from storage with its matching signed
  catalog. Keep signature, publisher-key, compatibility, and update checks on every installation path.
- Show a source-specific warning before adding an unofficial repository, including the community
  shortcut, or installing a plugin directly from a project, URL, or local file.

### Invidious directory

- Keep official-directory failures visible with a specific reason, an explicit Retry action and copyable diagnostic details. Restore the directory action when leaving settings during a request.

### Android 10 debug diagnostics

- Add an opt-in, memory-only rendering capture in Android 10 debug builds, with explicit preview, copy and clear controls for investigating disappearing detail content.

## WizeStream 1.52.2 (`1052002`)

### Subscription editing and groups

- Let subscription editing controls scroll with the channels so complete rows remain reachable above the mini-player, including short landscape windows.
- Preserve channel selection, reordering and scroll position when moving between browsing and editing.
- Remember the selected Grid/List layout for channel groups across app restarts and screen recreation.

### Feeds and filters

- Make pull-to-refresh consistent between Home and feeds opened from Subscriptions, including All and feeds with collapsed headers.
- Preserve the optional floating Refresh/Cancel controls as the alternative refresh method.
- Reduce shared stream filters from three rows to two and remove faded horizontal edges. Watch-status choices and the independent Downloaded filter share the second row.
- Keep selected filters visible when restoring a screen, with support for longer labels, larger text and right-to-left layouts.
- Use themed Material 3 buttons for publication-date selection and Clear in the What's New visibility dialog.

### Captions

- Fix opening the second-caption language picker in the main and floating players.
- Display very short secondary captions at their cue boundaries and update timing after seeking, playback-speed changes and caption-offset adjustments.
- Restore caption availability and menus when the video interface reconnects to an existing player.

### YouTube Charts

- Handle empty YouTube Charts groups and retain available videos from later result groups.

## WizeStream 1.52.1 (`1052001`)

### Upcoming visibility

- Keep scheduled YouTube broadcasts in Upcoming while they are still waiting, including delayed events and cards without a start time.
- Preserve confirmed upcoming status in saved feeds and update it when a broadcast starts or becomes a recording.
- Apply the Upcoming visibility choice consistently while preserving explicit filter selections.

## WizeStream 1.52.0 (`1052000`)

### Floating navigation

- Add optional floating bottom navigation with adjustable spacing and a reset in Appearance settings; Classic remains the default.
- Offer an independent floating New group and Search layout for Subscriptions, using the configured search action and hiding the buttons while the keyboard is open.

### Service plugins

- Use the WizeStream Plugins catalog by default instead of the former PipePipe built-in catalog, while preserving installed plugins and added repositories.
- Install compatible PipePipe plugins and WizeStream-specific service plugins from HTTPS JSON repositories in Settings → Plugins.
- Verify signed packages and updates, reject duplicate built-in providers, and keep existing service IDs and saved data intact.
- Keep plugin preferences and optional login cookies separate for each profile, with restart-based installation and profile changes.
- Add a WizeStream plugin SDK and signed-package template for independent plugin authors. Plugins require Android 7 or newer; the app continues to support Android 6.

### Local recommendations

- Refresh local recommendations on demand from the recommendations screen.

### YouTube Live tabs

- Add sorting to YouTube channel Live tabs and keep Live and Videos sort choices separate when switching tabs.

### Interface controls

- Improve right-to-left layouts and compact playlist and subscription controls, including long labels and larger text.
- Add Appearance options for toolbar title alignment, voice search button visibility, and the subscription Import shortcut.

### Playback information

- Keep the playback information panel within the available space after player size or orientation changes.
- Let the panel scroll without dragging the player sheet or app bar.

## WizeStream 1.51.0 (`1051000`)

### Subscription group icons

- Add 16 more channel-group icons while preserving existing saved icon choices.
- Keep icon IDs compatible across backups, profile data and device synchronization.

### Embedded local chapters

- Read supported embedded chapter markers from local MP3 and MP4/M4A files, including precise timestamps and Unicode titles.
- Use embedded markers when saved download chapters are unavailable, while preserving ordinary playback for files with unsupported or damaged chapter metadata.

### Offline chapters and transcripts

- Keep chapter metadata with new downloads, preserve precise chapter timestamps, and remap chapters to selected-range exports.
- Play recorded companion captions offline and open searchable local transcripts with timestamp navigation, including when playback has not started yet.
- Add previous and next chapter controls and reject stale media or caption associations when downloaded files are replaced or edited.

### Previous playback

- Return to the previous video with its queue, shuffle order and playback position using the new Return to previous playback action in video details and player controls.
- Keep the saved play/pause state when returning, including with autoplay disabled, and clear this temporary navigation history when the playback session or privacy scope changes.

### Audio download artwork

- Optionally embed the best available original artwork in new MP3 and M4A downloads, including downloads that do not need conversion.
- Preserve existing covers and unrelated metadata, retain original image resolution, and keep the audio safe if artwork fetching or writing fails.
- Reduce memory retained by local cover-art metadata, preserve original artwork, and refresh cached tags and thumbnails after local media changes or rescans without dropping pending player loads.

### Subscription names

- Add an optional Scroll long subscription names setting in Appearance so names that do not fit can scroll within subscription lists and groups.
- Keep the option off by default and preserve channel selection, long-press actions and full accessibility labels.

### Subscription section controls

- Put a compact subscription count, pencil edit action, search and independent expand/collapse controls beside the Subscriptions heading below channel groups.
- Remember channel-list visibility per profile, reveal search results when searching, and keep an accessible Done action while editing subscriptions.
- Let header actions wrap below long or enlarged labels so phone and TV controls stay usable.

### Remaining playback time

- Tap the player's total duration to switch to estimated remaining playback time, accounting for playback speed and enabled automatic SponsorBlock skips without counting overlaps twice.
- Remember the display choice and refresh it after seeking or changing playback options; show an unavailable indicator for live, casting or active A-B repeat sessions.

### Customize Home

- Keep the final Home section's Remove and Reorder controls clear of the Add button, including compact layouts and large text.
- Let the full Customize Home instructions scroll with the list so large text does not crowd out the section controls.

### Fullscreen comments and chat

- Keep portrait fullscreen comments readable in a full-width panel below the video, with resizable space for playback and complete scrollable filter labels.
- Keep exposed mobile playback controls usable while comments, replies or live chat are open, preserve TV remote focus, and restore the video viewport when the panel closes.
- Prevent ordinary detail scrolling from moving fullscreen phone video out of view.

### Fullscreen controls

- Keep fullscreen bottom player actions clear of the seekbar after opening or closing More controls, including interrupted animations and repeated layout changes.

### Channel tabs

- Restore channel and About tab labels after returning from icon-only Home tabs while preserving Home icons and accessibility titles.

### YouTube playback messages

- Remove unsupported login advice from unavailable YouTube playback errors and distinguish a missing player response from a confirmed SABR-only stream.

### App updates

- Select the matching ARM or x86_64 release APK for in-app updates, including native x86_64 selection on systems that also support ARM translation.
- Offer the release page when a matching APK is unavailable instead of downloading an incompatible or unrecognized asset.

### Captions

- Keep the optional second caption track coordinated with primary-language changes, restore it when switching between the main and popup player, and apply the session subtitle timing adjustment to both tracks.
- Read secondary captions from verified downloaded files without a network fallback, reject replaced caption files, and cancel pending caption reads when the player changes or closes.

### Profile history synchronization

- Apply incoming watch-history changes using indexed records for the affected videos, and process whole-profile clears in bounded groups while preserving synchronization ordering.
- Keep watch history, playback progress and history deletions synchronized for every profile after the first exchange, even when the active profile changes while a write is pending.
- Preserve existing deletion ordering and avoid seeding history from locally unavailable profiles during synchronization.

### Video notes

- Add a Note button tap action setting under Video and audio > Behavior, with an option to add a timestamped note on one tap and open video notes on hold.
- Keep tap-to-open and hold-to-add as the default, and update note-button accessibility labels and empty-notes guidance to match the available actions.

### Playlist opening category

- Add an Open Playlists in row to both category menus, with Last used as the default or a choice of All, Uncategorized, Learning when enabled, or a specific category.
- Keep the opening choice on this device for each profile, preserve the current filter when returning or recreating the screen, and fall back to All when a category is removed or unavailable.
- Preserve playlist membership and saved order when choosing an opening category, and keep assigning playlists separate from the remembered filter.

### Player actions

- Choose which optional player actions are visible, including separate controls for casting to a paired WizeStream device, casting to a TV and playing with Kodi.
- Keep hidden tools out of portrait, fullscreen, popup and TV controls while preserving feature availability, essential playback controls and the existing portrait action order.

### Community posts

- Open comments and replies from YouTube community-post cards inside WizeStream, including sorting and pagination.
- Keep post discussions on the selected YouTube or Invidious backend and preserve their identity when opening replies or restoring the screen.
- Reuse optional saved-comment archives while preventing in-flight requests from writing after profile or privacy settings change.

### App fonts

- Add an App font selector with System default, Sans serif, Serif and Monospace choices and a preview in Appearance settings.
- Keep the selected font consistent across app controls and recycled lists while preserving text sizing, emphasis, accessibility scaling and separate caption settings.

### Synchronization diagnostics

- Include optional receiver-side history-batch processing time and aggregate app-process CPU time so synchronization can be compared in both directions.
- Make optional Device Sync performance diagnostics available in Device synchronization settings on release builds, keeping them off by default.

### Profile deletion

- Ignore delayed history, search and playback-position changes after their local profile is removed, without redirecting pending work when switching profiles.
- Keep profile removal local to the current device, preserving the profile's history, playback progress, searches, subscriptions, playlists and feed groups on paired devices.
- Prevent later synchronization from recreating a removed local profile while keeping normal item deletions and pending synchronization changes working.

### Replay heatmap

- Add an optional Most replayed graph for supported YouTube videos using replay data from the existing metadata request.
- Add Next replay peak navigation while preserving normal seeking, chapters, SponsorBlock markers and seek history; hide replay controls when data is unavailable.

### Video lists

- Fix excessive spacing between channel avatars, channel names and video details in What's New, Live and History, including wide windows and right-to-left layouts.

### List scrollbars

- Choose whether to show the side scrollbar on subscriptions, playlists, feeds and comments in Appearance settings.
- Apply the setting to open lists immediately, while keeping normal touch scrolling and TV navigation available.

### History loading

- Show the latest history entries sooner while older entries load in the background. Keep full-history search, filters, sorting, date navigation, and playback queues available after loading completes, and preserve the scroll position when the complete list arrives.
- Keep large history loads efficient on older Android versions when joining saved playback positions.

### Vimeo

- Add Vimeo public videos and shared unlisted links with native playback and available captions, plus paginated public creator/channel uploads and Staff Picks.
- Open full public showcases and legacy albums as playlists, including custom showcase links; keep restricted or incomplete collections explicit.
- Add public live-event links with active, upcoming and archived playback states while preserving recurring event identity.
- Add optional global video search and public comments/replies through a user-supplied, public-only Vimeo API token, verified and encrypted locally outside backups and Device Sync.
- Keep Search Vimeo available from local search, offer direct API setup when needed, and continue with the original query after configuration.
- Use Open link for public Vimeo navigation; downloads require an advertised progressive video file. Account sign-in, comment posting, live chat and protected videos remain unsupported.

### Feed filters

- Keep content-type, watch-status and downloaded filters fully visible in What's New instead of clipping the lower rows.
- Move saved feed visibility defaults into Feed options in the overflow menu while preserving date and members-only controls.

### Device pairing

- Copy the existing one-time pairing code or paste it in Device synchronization to pair without a camera, using the same signed invitation, expiry and replay checks as QR scanning.
- Save pairing and listener-start failures in the synchronization log with safe diagnostic categories, without storing invitation codes, tokens or network addresses in these setup records.
- Keep pairing dialogs scrollable and explain the reachable local-network connection needed when pairing a phone with Waydroid.

### Local playlists

- Add Move to playlist for selected occurrences, including creating a destination, with atomic source removal and destination insertion while preserving duplicates and headings.
- Distinguish Copy to playlist, Move to playlist and Reorder selected in the selection menu.
- Make Select items available outside Edit mode, with actions to remove, add to another playlist, enqueue, download or move the selected entries.
- Select only the current filtered results while keeping duplicate occurrences distinct and preserving hidden entries and the saved playlist order.
- Keep local media in selected queues and playlist copies, and explain skipped items when a selection includes entries that cannot be downloaded.

### Documentation

- Refresh the README and website for the reviewed 1.50.0 release and newer merged source, keeping release availability and external comparison review dates distinct.
- Document manual pairing and Waydroid setup, synchronization diagnostics and the limits of recent synchronization and Home memory fixes.

## WizeStream 1.50.0 (`1050000`)

### Channel pages

- Align both halves of the subscription control and keep its bottom border visible, including with large text and right-to-left layouts.

### History and library

- Expand History filters for live audio and post-live video and audio.
- Add History-only Tracks, Podcasts and Courses filters when explicit provider metadata is available; preserve known categories across partial refreshes and leave unknown items unclassified.
- Update local recommendations after manual watched actions and distinguish local media folders with the same name.

### Playback and offline media

- Add an optional second caption track, reorderable portrait player actions and a landscape live-chat overlay.
- Add optional usernames and hold, drag and copy controls for danmaku messages.
- Allow opt-in live-chat capture and offline replay, show saved-chat badges in Downloads, and cache viewed comments and replies for offline reading.
- Reconnect visible live chat after transient failures, show time until scheduled streams and premieres, and restore collapsed miniplayer details when starting popup playback.
- Release obsolete Home pager references, coalesce playback recovery writes and acknowledge checkpoints only after they are saved.
- Fall back when a seekbar storyboard quality fails and auto-hide the fullscreen Unlock button while keeping touch lock usable.

### Settings and navigation

- Preview danmaku appearance, portrait player action order and notification action selections while editing.
- Make the Home tab picker searchable and fast-scrollable, restore pull-to-refresh and contextual search for Home channel-group feeds, and keep feed controls clear of fast-scroller touch areas.
- Prevent translated subscription labels from clipping and make bulk notification changes transactional.
- Add optional Device Sync stage timings and app CPU metrics, plus release dates in parentheses in the in-app changelog.

## WizeStream 1.49.1 (`1049001`)

### Downloads hotfix

- Fix a crash when switching Downloads to List view caused by a missing caption badge in the linear download item layout.
- Add regression coverage ensuring both Downloads layouts provide the required item views.

## WizeStream 1.49.0 (`1049000`)

### Playback and live media

- Preserve fullscreen-to-landscape browsing and use more compact phone landscape player, video-list and channel layouts.
- Improve player queue recovery checkpoints, popup playback quality, picture-in-picture sizing and Media3 title/artwork continuity.
- Allow seeking within supported live-DVR windows, retain selected livestream speed and stabilize post-live audio transitions.
- Correct live-chat replay position sampling on the Media3 main thread.

### Feeds, history and local library

- Show optional seen markers and clearer watched states in What's New, plus downloaded-video badges on thumbnails.
- Browse older cached feed pages, retain recent feed entries for 26 weeks, and include bounded feed archives in full backups.
- Expand watch-history sorting and date filters, add view-only reverse local-playlist ordering and preserve long quick-add playlist IDs in backups.
- Support full YouTube channel searching, show attached images in comments, and improve video-card touch targets and subscription menu actions.

### Personalization, settings and devices

- Refine local-like controls and recommendation learning so queued events remain attached to the correct profile.
- Cast videos to and control playback on paired WizeStream devices, with bounded Device Sync transport retries.
- Preview selective settings imports and allow exporting or resetting supported preferences, with improved Home-tab defaults and tooltips.
- Clarify rate-limiting and HTTP 403 errors and refine fast-scroller positioning in subscriptions.

### Community reviews

- Let maintainers publish official developer replies under moderated reviews.
- Allow original reviewers to propose changes without altering their published ratings or text before moderation approval.
- Add optional browser-local Remember My Review and My Reviews management without accounts or cookies.

## WizeStream 1.48.0 (`1048000`)

### Playback and reliability

- Stabilize high-speed popup quality changes and fit portrait videos to the popup window.
- Keep recently ended livestreams playing through temporary background transitions.
- Present upcoming livestreams as Upcoming/Waiting without trying to play unavailable sources.
- Restore appropriate popup, background and download controls for livestreams, and improve live-chat tab visibility.

### Feeds, recommendations and interface

- Add an opt-in, per-profile feed archive with bounded retention and cleanup on profile deletion.
- Load older cached feed videos progressively, with an optional deeper YouTube channel-history fetch.
- Restore channel avatars in For You and local-like controls on video details.
- Add faster list scrolling, comment display controls and a limited Recent Actions undo menu.

### Synchronization, downloads and tests

- Retry additional temporary peer network failures during Device Sync.
- Keep downloaded captions with the selected video destination and improve offline subtitle handling.
- Improve Android emulator graphics test reliability while retaining physical-device assertions.

## WizeStream 1.47.0 (`1047000`)

### Playback and presentation

- Choose Auto, Portrait or Landscape fullscreen orientation and correct portrait-video fullscreen behavior when video dimensions arrive.
- Add optional fullscreen ambient glow using the existing thumbnail, disabled by default.
- Preserve caption language preferences across videos and improve playback queue recovery.

### Home, feeds and playlists

- Collapse subscription channel groups independently for each profile.
- Modernize the What's New refresh indicator with lightweight Material styling and reduced-motion support.
- Improve large-feed pagination, move recommendation work off the main thread and reduce responsiveness delays.
- Add more local playlist sorting options and allow selecting a Home startup tab.

### Settings, imports and synchronization

- Add shared collapsing headers throughout Settings.
- Import search history from NewPipe backups and refine migration behavior.
- Improve Device Sync diagnostics for received history events.

## WizeStream 1.46.0 (`1046000`)

### Playback and downloads

- Choose when player controls hide after touch or D-pad input. Use the default, 5, 10, or 15 seconds, or keep them visible.
- Play downloaded audio and video inside WizeStream with cached media details and artwork when available. Use Open with for external playback.
- Start popup playback from Local Media, change watch status, copy titles, manage Learning, and open the actions for completed downloads.
- Save companion captions in the same folder as the video when choosing a custom download location.
- Play SoundCloud tracks that use unencrypted 96 kbps AAC streams.

### Home, feed and playlists

- Reduce memory use when switching Home tabs and reuse unchanged For You results. Score each What's New item once per relevance sort.
- Fill in missing YouTube video durations in What's New when details are already available for the active profile.
- Show each video's uploader in YouTube playlists, with a playlist-level fallback for auto-generated albums.

### Website

- Link the current release and GitHub APK downloads to the latest GitHub release page.

## WizeStream 1.45.0 (`1045000`)

### Playback and downloads

- Set custom rewind and fast-forward durations independently and choose a custom hold-to-speed multiplier.
- Minimize the player from the comments header while keeping the video playing in the mini-player.
- Add real-time volume boost up to +12 dB and improve the visibility of controls in portrait playback.
- Preserve the last confirmed position when recovering playback after an interruption.
- Cache media details for completed downloads and show them in Downloads.

### Discovery and recommendations

- Export or import Your Taste for the active profile and include the full local model in app backups.
- Remove learned interests from Your Taste and keep them out of future recommendations and learning.
- Add opt-in controls that rank Shorts and short regular videos lower in For You. Reduce passive
  learning from videos with YouTube's structured AI or synthetic-content disclosure.
- Keep What's New responsive when sorting by relevance.
- Show YouTube channel join dates and external links in the channel About tab.
- Discover monitored HTTPS Invidious instances from the official directory in settings.

### Home, history and playlists

- Reduce memory pressure when switching between distant Home tabs.
- Start new installations and reset Home layouts on the search-first tab, with current-service
  search selected by default for new installations.
- Add an Audio filter in Watch history and use a Material 3 confirmation for clearing search history.
- Add Play All, Enqueue next, Enqueue and Edit playlists actions to bookmarked playlist menus.
- Keep new subscriptions outside separator groups.

### Website

- Add Reviews to the main website navigation.

## WizeStream 1.44.1 (`1044001`)

### Reliability and recovery

- Fix a crash when opening or returning to For You with local recommendations enabled.
- Add crash recovery from the error-report screen, allowing WizeStream to start temporarily with
  safe defaults, access backup and restore, restore the original settings or keep the safe settings
  without removing subscriptions, playlists, history, downloads or other saved data.

## WizeStream 1.44.0 (`1044000`)

### Discovery and personalization

- Add a Material 3 Sort feed dialog to What's New, including device-local Relevance sorting when
  local recommendations are enabled.
- Add device-local interest chips and All, Videos, Shorts and Audio filters to For You.
- Allow every Home tab to use any feed-group icon, with stable persistence and one-tap reset.

### Interface

- Add an enabled-by-default Appearance switch for hiding or restoring local-like controls without
  removing saved likes or playlists.
- Improve channel layouts for long names, subscription controls, compact filter scrolling and
  spacing across screen sizes.
- Keep channel content above the collapsed mini-player.

### Distribution

- Upload architecture-specific release APKs to the official website automatically after each
  successful GitHub release.

## WizeStream 1.43.0 (`1043000`)

### Recommendations and appearance

- Improve private local recommendations with explicit local likes, bounded public-like signals,
  channel affinity, recent activity, per-video explanations and a per-profile Your taste summary.
- Add a direct action for placing For you on Home and compact, accessible Like locally and Liked
  videos controls.
- Add custom Material accent colors while preserving the existing theme modes.

### Playback and live media

- Extend playback speed controls to 10×.
- Restore chat replay for finished livestreams and show details for upcoming streams.
- Preserve pending live HTTP 403 recovery while playback preparation is still in progress.

### Performance, TV and diagnostics

- Speed up large history loading, reduce resource use on low-memory Android TV devices and avoid
  retaining large manual feed-refresh results.
- Make SponsorBlock category settings TV-accessible and fix subscription button text clipping.
- Add privacy-respecting direct-download badges, refresh their counts promptly and include version
  diagnostics in Device Sync logs.

## WizeStream 1.42.0 (`1042000`)

### Library and migration

- Add Like locally controls and per-profile Liked videos playlists, with duplicate prevention,
  library shortcuts and support for full database-and-settings backups.
- Import and export FreeTube subscriptions and playlists with previews and duplicate handling.
- Preserve channel notification settings when importing backups.

### Community features and website

- Launch [WizeStream.org](https://wizestream.org) with mobile-friendly documentation, app details,
  competitor comparisons, downloads, FAQs and privacy information.
- Add optional, moderated community reviews without an account and a live README rating badge.
- Link About to the website, FAQ and review page. Offer an optional review prompt after 15 app
  openings, with a five-day reminder and Don't ask again.
- Keep review reminders active when opening the review page; opening a browser does not confirm
  that a review was submitted.
- Add optional full-video SponsorBlock sponsorship disclosures and separate opt-in segment
  submissions and voting.

### Playback and reliability fixes

- Preserve protected live DVR playback across missing DASH refreshes and refresh compatible
  live media URLs while retaining buffered playback.
- Bound live preparation retries, recheck ended broadcasts and renew the URL recovery budget
  after 30 seconds of successful playback.
- Prevent backpressure failures in throttled feed, subscription and library UI streams.

### Playback settings

- Add separate switches for 360° playback and A–B repeat in Video and audio settings, both off
  by default. Hide their controls while disabled; disabling restores flat playback or clears the
  active repeat range immediately.

## WizeStream 1.41.0 (`1041000`)

### Playback

- Add 360° video playback with automatic projection detection, manual equirectangular mode,
  touch and D-pad panning, optional motion tracking, and Recenter.

### Improvements

- Add optional thumbnail previews to new-stream notifications.

- Search loaded video comments and author names, with a clear action and explicit page loading.
- Play or queue a stream's audio on a self-hosted [yt-fifo](https://github.com/jagjordi/yt-fifo)
  server (Snapcast home audio) from the long-press menu and the Cast picker, once its HTTPS URL is set
  in the video and audio settings. Validate replies and keep existing casting connections intact.

- Add radio song titles supplied by stations to profile history, with station names and logos,
  duplicate suppression, and support for Incognito and disabled watch history.

- Use Edit mode for channel selections, with select-all and clear-selection actions, and keep
  unsubscribe behavior consistent between library groups and the subscription screen.
- Hold player controls to see their labels, while preserving existing long-press actions.

### Fixes

- Add spacing between the miniplayer preview and channel details in standard and wide landscape layouts.
- Guard miniplayer video-surface reparenting against duplicate attachments.
- Improve Bandcamp requests with the client verification cookie.

- Recover AAC decoder failures separately for each audio language and remember same-track Opus
  fallbacks while switching languages, without granting repeated retries to failed tracks.

- Load deferred channel-tab pages before showing an empty list, including past livestreams.
- Use Material 3 dialogs when deleting entries from watch history.

- Display each community-post photo once instead of repeating its different thumbnail resolutions.
- Clear the previous video's details when starting Live Radio and keep audio-only live streams
  from displaying the previous video surface.

### Live TV

- Show a search button beside the Live TV search field while text is entered, matching Live Radio.
- Add a Material 3 Live TV screen beneath Live Radio, with M3U file/HTTPS URL import,
  channel logos, group filters, search, favorites, and playlist management.
- Browse worldwide country lists from IPTV-org by default or Free-TV, with cached lists and
  automatic refresh when opening or resuming after 24 hours. Retain cached channels if refresh fails.
- Combine duplicate directory channels, preserve directory favorites across stream URL changes,
  and allow manual selection of alternative streams.
- Cache playlists and favorites per profile and play channels through the existing video player
  with fullscreen and TV remote controls.

## WizeStream 1.40.1 (`1040001`)

### Interface

- Add the optional Glass theme with translucent, blurred navigation surfaces. On supported phone
  portrait layouts, What’s New can scroll beneath the toolbar and bottom navigation.
- Add a Playlists shortcut beside Folders in Local Media videos and a Tracks tab between Albums
  and Genres in audio.

### Build improvements

- Correct unstable generated-interface ordering in the release compiler that caused independent
  rebuilds to differ. Independent verification is still required.
- Compare clean release APKs under different JVM identity-hash strategies and preserve artifacts
  when reproducibility checks fail.

## WizeStream 1.40.0 (`1040000`)

### Improvements

- Discover worldwide stations in Live Radio, save favorites, and add custom HTTPS audio or HLS streams.
- Search station names and pick country, language, and genre from searchable lists. Applied filters
  are remembered per profile and synchronize through Device Sync when Filters is enabled.
- Filter What’s New by publication date.

### Interface

- Show the station logo, name, and details in the collapsed Live Radio miniplayer.
- Keep What’s New updates arriving during refresh while reducing unnecessary row updates and showing
  a single completion banner when new highlighted items appear.

### Fixes

- Recover YouTube playback from timed-out CDN connections and AAC decoder output failures.

## WizeStream 1.39.0 (`1039000`)

### Improvements

- Combine content type and watch status in stream lists, so you can filter for unwatched videos or other combinations.
- Improve compatibility with installed speech recognizers for voice search on Android TV.

### Interface

- Distinguish YouTube Music filters from regular YouTube filters in the combined search dialog.
- Keep playlist and album search results compact in landscape and Samsung DeX.
- Keep the Incognito status visible without crowding the search field.

### Fixes

- Keep the What’s New refresh bar visible alongside the channel count while cached results are displayed.
- Fix subscription feed errors from YouTube course cards and skip cards that have no usable URL.
- Handle missing Bandcamp item URLs.
- Preserve the full live DVR window during playback recovery, with bounded retries.
- Allow more time to process watch-history sync requests and identify which stage timed out.
- Respect the disabled dislike-fetching setting when falling back to other metadata sources.

## WizeStream 1.38.0 (`1038000`)

### Improvements

- Added session-only A–B repeat for non-live playback, with controls in the expanded player.
- Added subtitle timing adjustment in 100 ms steps from the caption menu; the offset resets when the track changes.
- Added a home-screen playback widget with previous, play/pause, and next controls.
- Added an option to download a companion caption file with a video in the selected language.
- Added daily download windows for internal transfers, with optional unmetered-network and charging requirements.
- Added YouTube Courses channel tabs where channels provide them.
- Added chapter boundaries to standard and Wavy seek bars, with chapter titles while seeking and haptic feedback where supported.
- Added Brotli compression for supported service metadata responses.

### Interface

- Moved the What’s New channel-group selector into the toolbar.
- Improved Android TV remote navigation: mini-player buttons can be focused individually, and moving left from home content returns focus to the selected navigation item.

### Fixes

- Improved recovery from transient YouTube media redirects and truncated CDN responses.
- Refreshed live media URLs after repeated rejected segments before the player exhausts its buffer, with bounded retries.

## WizeStream 1.37.0 (`1037000`)

### Improvements

- Added optional muted video previews to What’s New cards, with seeking, mute controls, and full-player position handoff. Previews start only after a tap, stop off-screen or when leaving the feed, and do not write watch history.
- Added profile-specific Quick add to playlist in What’s New, with one-tap saving, saved-state checkmarks, duplicate prevention, and Undo. Uses local playlists and is disabled by default.
- Added a channel-group selector directly in What’s New, preserving the selected group and filters.
- Show subscription feed results progressively as channels finish refreshing, with stable new-video highlights. Refresh can continue while navigating or playing videos.
- Added optional automatic fullscreen for landscape videos on tablets while preserving manual overrides and keeping portrait videos unforced.
- Added an optional perceptual brightness gesture for finer low-light control.
- Added a playback information panel showing current playback formats, decoder details, buffering, and dropped frames.

### Interface

- Refined feed previews with a translucent Material 3 Preview button and lighter control panels. Preview actions hide with the playback controls, and the thumbnail duration badge is hidden during playback.

## WizeStream 1.36.1 (`1036001`)

### Improvements

- Added local subscription and group-channel search by saved YouTube handles, with or without @ and regardless of letter case. Handles populate when full channel metadata is loaded or refreshed; fast feed updates preserve previously saved handles.
- Added microphone search on phones and TVs using an installed speech-recognition provider.
- Added search within feed-group channel lists and optional cleanup after leaving the app.

### Fixes

- Restored video geometry after seamless autoplay and improved miniplayer surface restoration.
- Restored Invidious descriptions and comment avatars for additional response formats.


## WizeStream 1.36.0 (`1036000`)

### Improvements

- Added searchable caption transcripts with language selection, tap-to-seek, copying, and editable timestamped video notes. Captions load on request and stay in memory.
- Added profile-scoped smart playlists with watched-state, duration, title, subscribed-channel, and Learning-content rules. Results update from locally indexed feeds, playlists, and history.
- Added opt-in offline-library cleanup for newly tracked automatic channel downloads, with per-channel retention, storage limits, watched-file cleanup, permanent protection, and a manual deletion preview. Manual downloads and imports are excluded.
- Added explicit recovery of the current and previous playback queues per profile, including the saved position. Queues stay on-device for seven days, require watch history, and are never saved in Incognito.
- Added LibreTube JSON backup imports with a preview and selectable subscriptions, groups, history, playback positions, and playlists.
- Added text-file imports of YouTube video URLs into new or existing local playlists, with a preview, duplicate handling, and per-line results.
- Added Default, Blue, Green, and Purple launcher icons with matching Android TV banners under Appearance settings.
- Added a charging-only option for scheduled device synchronization; manual sync and incoming requests remain available.
- Increased explicitly trusted Invidious media servers to 16 per instance.

### Fixes

- Preserved progressing live buffers during recovery and prevented quality feedback from resetting working playback.
- Improved recovery from AAC decoder output-buffer failures.
- Restored supported Invidious thumbnail proxy URLs without falling back to direct YouTube requests.
- Fixed Android 10 video-detail controls with a scoped software-rendering layer.
- Restored SoundCloud chart playlist pagination.
- Kept the Android TV mini-player reachable while browsing.

## WizeStream 1.35.0 (`1035000`)

### Improvements

- Expanded theme packs with version 2 glass surfaces, native listening-player styles, and embedded PNG skins, artwork, and icons. Added the Glass Record preset and updated creator documentation. Packs customize supported native templates; arbitrary layouts and effects are not supported.
- Added read-only YouTube live chat in a video-details tab and fullscreen panel.
- Added preferred audio quality with a separate override for metered networks.
- Added comment filters, bounded regular-expression rules, and more reliable channel blocking.
- Added YouTube channel Releases browsing and optional player seek buttons.
- Displayed YouTube content-origin disclosures below video descriptions when supplied by YouTube.
- Added explicitly trusted HTTPS Companion media servers per Invidious instance, with setup documentation and protection against forwarding instance credentials. Direct YouTube requests remain blocked while using Invidious.

### Fixes

- Corrected post-live DVR classification, shortened live/post-live metadata caching, and preserved duration and available quality controls for manifest-backed archives.
- Increased live buffer headroom after rebuffering to help reduce recurring pauses on unstable connections. Playback may move farther behind live after a stall; results still depend on the connection and stream.
- Fixed authenticated SOCKS5 proxy connections on Android.
- Added recovery for AAC decoder output failures.
- Prevented orphaned settings dialogs after screen rotation.
- Constrained video surfaces to the current window bounds and preserved explicit link timestamps during playback startup.
- Fixed Android 10 detail-text rendering and retained undated YouTube feed uploads during feed extraction.
- Added a validated YouTube client-version fallback and handled missing avatar URLs safely.

## WizeStream 1.34.0 (`1034000`)

### Improvements

- Added optional on-device recommendations with a For you home tab, personalized Shorts and autoplay, and separate learning for each profile. Learning uses new activity after enabling the feature, respects history settings and Incognito, and includes pause, reset, and video/topic exclusions. Recommendation data is not uploaded or included in device sync or Android backups.
- Added community theme-pack import/export, day/night previews, and restoration of previous appearance settings under Settings → Appearance → Theme packs. Version 1 combines existing light, dark, AMOLED, Eye Comfort, and accent palettes.
- Added Forest, Ocean, and Midnight theme packs, plus a detailed creator guide, JSON Schema, and example files for sharing compatible packs.

### Fixes

- Fixed permission-related crashes when opening or sharing downloaded files, and handled unavailable file access without crashing.
- Applied default resolution and metered-network limits to live playback, preserved valid quality choices across manifest updates, and excluded unsupported tracks.
- Kept SoundCloud HLS streams available as a playback fallback when progressive streams are also listed.
- Kept Eye Comfort colours in player controls when system-colour accents are selected.

## WizeStream 1.33.0 (`1033000`)

### Improvements

- Added per-profile Kids Mode under Settings → Profiles, with a device-local parent PIN protecting settings and profile changes. Kids Mode disables YouTube search and subscription actions; it does not filter video content.
- Added Invidious community posts with text, photos, video and playlist attachments, read-only polls, and pagination. Post images use the selected Invidious instance without silently falling back to direct YouTube requests.
- Added topic chips to related videos using the current video's tags and description hashtags. Topics filter loaded recommendations locally, and All restores the original list without changing autoplay recommendations.
- Added an Allow AV1 video setting for devices where AV1 playback stutters or shows a black screen, while keeping other 60fps formats available.
- Added inline thumbnail-row selection in bookmarks and local playlists, kept editing controls visible while scrolling, and preserved subscription scroll position when changing edit mode or sorting.
- Replaced the feed header refresh control with a compact icon.
- Improved watch-history synchronization by reusing history snapshots within each sync batch.

### Fixes

- Kept Android TV remote controls inside the player lock and prevented locked remote actions from changing playback or escaping into underlying content.
- Restored swipe-down while video details are still loading when no scrolling child is available.
- Corrected video quality labels to reflect the selected format's actual frame rate.

## WizeStream 1.32.1 (`1032001`)

### Improvements

- Added bulk unsubscribe to the Subscriptions menu, with channel selection, search filtering, and a confirmation showing the selected count. Removal affects only the current profile.

### Fixes

- Restored SoundCloud playback for tracks requiring authorization and added support for unprotected 160 kbps AAC streams.
- Restored D-pad access to the fullscreen button when bottom player controls are enabled on Android TV.
- Kept Android TV fullscreen focus inside the player so navigation cannot scroll the video off-screen into underlying details or comments.
- Fixed playback queue artwork appearing as solid-colored rectangles due to inherited icon tint.
- Allowed swipe-down during media buffering and on loading or error details screens, and prevented hidden player controls from blocking the gesture.

## WizeStream 1.32.0 (`1032000`)

### Improvements

- Added profile merge and replacement with an affected-data preview, duplicate handling, and preservation of the source profile. Another profile can become the default, allowing deletion of the original Default profile.
- Isolated search history, suggestions, deletions, imports, exports, and device synchronization by profile. Existing search history stays in the Default profile.
- Added Incognito mode to pause recording searches, watch history, playback progress, and learning activity across profiles and services.
- Kept video visible in the minimized player and allowed minimizing while video details load.
- Added preferred audio and caption languages with a Show all languages option.
- Added Open album for YouTube Music tracks with available album metadata.
- Kept part of the video visible while browsing chapters using adaptive side and bottom panels.
- Saved available SponsorBlock segments with newly completed full downloads for offline skipping without modifying the media file.
- Added SDR video color inversion to playback adjustments, including Remember and Reset.
- Added an explicit, confirmed switch to direct YouTube playback after Invidious failures.
- Added optional background feed refresh across profiles, configurable intervals, and an unmetered-network option.
- Added copying subscription groups to another profile, subscription totals and Edit controls, and multi-item moves in bookmarks and local playlists.
- Added the yellow accent theme, Basque translation, a Material feed help dialog, and a larger feed header refresh control.
- Clarified Mark as watched behavior for scheduled videos.

### Fixes

- Show subscriptions from all services in the current profile, including edit mode.
- Restored missing upload dates for compact YouTube date labels and preserved fetched feed results when another tab or continuation fails.
- Allowed another DASH refresh after stable Full live playback to improve rewind preservation across separate buffering incidents.
- Moved synchronization response processing off network event loops to prevent slow history work blocking other categories.
- Updated channel metadata asynchronously without overwriting subscription settings, saved feed refreshes atomically, and preserved group channel positions.
- Supported current and legacy PeerTube avatar formats.
- Improved recovery from released video codecs and surface-detach timeouts, and ignored progress callbacks after player disconnection.
- Fixed legacy download folder selection, update-download cancellation and install prompts, and the Eye Comfort Appearance summary.

## WizeStream 1.31.9 (`1031009`)

### Improvements

- Added Allowed channels under Content blocking, with subscribed-channel selection and exceptions to keyword, channel, and AiSList hiding rules; explicitly blocked videos remain hidden.
- Added 60% size presets for video titles, channel names, metadata, and comment bodies.
- Added optional bold media and comment text under Appearance, preserving each view’s original typeface when disabled.
- Made Bookmarks and local playlist separators independent, reorderable rows, including consecutive and trailing headings, with migration of existing separators.
- Updated play queue controls to use the active Material primary color and kept the AMOLED header black in portrait and landscape.

### Fixes

- Fixed the startup crash after selecting Eye Comfort by using resource-backed theme colors.
- Fixed dragging interruptions in lists with separators and restored the original presentation row when undoing video removal.
- Added one DASH URL refresh with playback position preserved before Full live falls back to HLS after sustained buffering.

## WizeStream 1.31.8 (`1031008`)

### Improvements

- Added Eye Comfort (warm dark) under Appearance → Theme, with a fixed warm interface palette across services while leaving video colors unchanged.
- Added remote-accessible Move up and Move down actions to Customize home, preserving touch dragging and saving reordered sections.
- Added a headphones icon beside the selected audio-track name in the player.
- Added Edit/Done controls to Bookmarks and local playlists, with reorder handles available only while editing.
- Added an optional Content setting for swipe-to-remove playlist videos, disabled by default and active only in Edit mode; home-screen playlists retain horizontal tab navigation.

### Fixes

- Fixed the LIVE mode selector’s single-choice row inflation failure with player themes, including AMOLED styling.
- Preserved intervening section order when dragging home sections across multiple rows and guarded invalid positions.

## WizeStream 1.31.7 (`1031007`)

### Improvements

- Load seek-preview images only when needed, with a bounded cache to reduce background downloads and memory use.
- Added a setting to show the floating feed refresh button, hidden by default; enabling it replaces swipe-to-refresh and the upper refresh button, with theme-colored background and icon.
- Combined channel subscription and group actions into a split control.
- Added optional rounded upper corners to the collapsed mini-player, enabled by default under Appearance, with corners flattening as the player expands.
- Moved the Notes button beside Comments; tap opens video notes and long press adds a note at the current playback position.

### Fixes

- Fixed seek-preview frame selection for rectangular storyboard grids.
- Recreated feed card holders after orientation changes to prevent mixed portrait and landscape layouts after refresh.
- Fixed the LIVE mode selector crash on phones and Samsung DeX by attaching its dialog to the player window.

## WizeStream 1.31.6 (`1031006`)

### Improvements

- Added Normal and Full live playback modes, with a saved default and a mode selector on long press of LIVE; Full live can rewind through the history supplied by the stream.
- Displayed the current resolution beside Auto and added live automatic quality-change notifications at the top in portrait and bottom in landscape.
- Added Delete playlist to the local playlist menu, with confirmation and support for empty playlists.
- Added Copy all notes to the Notes tab and per-video notes dialog, preserving timestamps, Unicode, and line breaks.
- Enabled adding and editing video notes during playback, with long press of the note button starting a note at the current position.
- Added note-text search from Bookmarks and local playlists, with matching videos shown once and notes accessible on long press.
- Added named separators to Bookmarks and local playlists, with rename/delete on long press, per-profile storage, and headings excluded from playback queues and video counts.
- Added a floating feed refresh action, including Cancel during refresh and remote access by pressing Up from the first video row.
- Added 50% size options for video titles, channel names, video metadata, and comment text.
- Added long press of Open in browser to open on-demand YouTube videos at the current playback timestamp.

### Fixes

- Protected the selected Learning lesson when reopening a new detail screen and ignored late player callbacks after dismissal.
- Removed the TV focus effect that could tint the video or add white edges while retaining focus outlines on controls.
- Preserved repeated directional seeking on TV after seek feedback appears, while retaining navigation when controls are explicitly opened.

## WizeStream 1.31.5 (`1031005`)

### Improvements

- Added Cyan to the theme color options for light, dark, and AMOLED themes.
- Made Auto list view use Card view unless the active layout selects a large landscape grid.
- Added monthly search collection for a selected year, with a shared page limit, cancellation, and duplicate removal.
- Added adaptive two-pane Settings and Learning overview layouts in windows at least 840 dp wide.
- Reduced YouTube loading overhead by overlapping independent metadata requests with playback extraction and replacing CPU polling with completion waits.
- Removed the recurring Keep Android Open startup dialog.

### Fixes

- Kept the selected Learning lesson during player reconnection.
- Attached DeX and desktop player dialogs to the player window to improve their visibility.
- Added one stream URL refresh for sustained live HLS buffering stalls while preserving playback position and pause state.
- Fixed asynchronous response completion races and preserved live timing when metadata arrives before playback selection.

## WizeStream 1.31.4 (`1031004`)

### Improvements

- Added optional fullscreen playback dimming after 1, 5, or 10 minutes of inactivity, with continued audio and wake-up by touch, remote key, or accessibility action; disabled by default.
- Added separate portrait and landscape video layouts and grid column counts under Appearance, available on phones without enabling Tablet mode.
- Preserved the visible list position when changing layouts on rotation and included the orientation-specific preferences in device sync.
- Updated the play queue with Material 3 surfaces, rounded thumbnails, two-line titles, a clearer playback icon, and accessible drag handles.
- Replaced the decorative empty-list face and message with a simple "No items to show" message.

### Fixes

- Applied saved channel intro skips when resuming inside the intro, while respecting explicit timestamp links, manual seeks, and positions beyond the intro.
- Opened player choices in themed Material dialogs in DeX and desktop mode to address menus that did not open, with safe dismissal during player teardown.

## WizeStream 1.31.3 (`1031003`)

### Improvements

- Added optional independent player volume for quieter playback on earbuds, with a saved level that works with mute, audio focus, equalizer headroom, and sleep timer fades.
- Updated the speed and pitch dialog to Material 3 with themed sliders and wrapping selection chips.
- Removed the 100% speed/pitch adjustment step; retained the 1%, 5%, 10%, and 25% choices.
- Added a compact, focusable CC control for subtitle selection when captions are available.
- Improved portrait player metadata spacing and readability.
- Added custom search batches of 1–250 additional pages and configurable request delays of 0.3–10 seconds, defaulting to 2 seconds.
- Added subscribe and unsubscribe actions for channels inside subscription groups.

### Fixes

- Replaced cascading player choice menus with flat anchored lists to address the DeX quality-menu crash.
- Kept speed/pitch selection labels visible on narrow dialog layouts.
- Preserved underlying stream and manifest extraction errors in copied reports and explained Invidious responses containing no media formats or manifests.
- Redacted URLs and bounded Invidious API error details consistently, including errors returned with successful HTTP status codes.
- Kept usable YouTube streams playable when watch-next metadata requests time out, with one metadata retry before continuing without optional details.
- Enabled the existing one-shot DASH-to-HLS recovery for sustained live playback stalls in the background and rearmed recovery when resuming while already buffering.
- Added rate-limited debug diagnostics for live media loading and buffer state without logging signed media URLs or request headers.
- Updated BiliBili video metadata requests to the public WBI endpoint to reduce legacy-endpoint risk-control failures while preserving playback authentication and multipart selection.

## WizeStream 1.31.2 (`1031002`)

### Improvements

- Replaced the long search filter popup with compact chips in expandable sections.
- Added saved filter presets with load, update, and delete actions, separated by profile, service, and YouTube Music mode.
- Added custom YouTube upload-date ranges and relative days, weeks, months, and years, resolved once per search and retained across pagination.
- Added longest-first and shortest-first search result ordering with optional minimum and maximum durations in hours.
- Added cancellable deeper search with progress, retained partial results, duplicate removal, and bounded collection of additional pages.
- Added a Last lesson watched card to Learning progress, with course context and progress, resuming unfinished lessons and replaying completed lessons.
- Updated the Subscribe button with theme-aware outlined and filled states for light, dark, AMOLED, and Material You palettes.
- Added support for proxied Invidious DASH-only livestream manifests while retaining instance-only media requests.

### Fixes

- Prevented native player hover tooltips from crashing in DeX and other desktop windows.
- Kept navigation surfaces and their system-bar backing pure black in AMOLED mode.
- Applied updated per-channel intro and outro skip settings during playback, including after pause and resume.
- Parsed Odysee publication timestamps supplied as SDK strings.
- Recovered safely from unreadable main-tab saved state.
- Explained Invidious API access failures and unusable media or manifest responses with instance-switching guidance.
- Prevented truncated DASH XML from stalling manifest parsing and retained network-error handling.

## WizeStream 1.31.1 (`1031001`)

### Improvements

- Added inline subscription sorting with drag handles, multi-selection, and bulk moves under existing or new separators.
- Preserved selected channels and their relative order across search and service filters while saving layouts automatically per profile.
- Added search to blocked channels, videos, and keywords.
- Added saved Invidious instances and a quick instance selector.

### Fixes

- Restored fullscreen when replaying videos on Android TV and made Back close embedded playback.
- Reported video output surface dimensions to video effects.
- Prevented rejected Invidious suggestion requests from interrupting search and clarified API failures.
- Loaded Invidious feeds through paginated channel tabs, including enabled video, Shorts, and live-stream tabs within existing feed limits.

## WizeStream 1.31.0 (`1031000`)

### New features

- Added an Arrange subscriptions editor with drag-and-drop ordering and named separators, independent of channel groups.
- Saved subscription layouts separately for each profile and included them in full settings backups.
- Added timestamp playback and text-only copying through long-press gestures in video notes.

### Improvements

- Added separate timestamp, text, edit, and delete controls to the per-video notes dialog.
- Kept the fullscreen button visible on phones and desktop displays.

### Fixes

- Prevented player popup menus from opening on detached views or invalid windows and dismissed them during player teardown.
- Applied fullscreen entry and exit directly in DeX and multi-window mode, including Back navigation.
- Prevented desktop windows from re-entering fullscreen automatically because of landscape orientation.
- Refreshed YouTube media URLs after CDN connection failures, preserving playback position and limiting recovery attempts.

## WizeStream 1.30.0 (`1030000`)

### New features

- Added an optional Invidious backend for YouTube.
- Added an optional external downloader.
- Added a quick profile switcher to the navigation drawer.
- Added saved-note indicators to video thumbnails.

### Improvements

- Made per-channel intro and outro skip durations available from the playback speed dialog.
- Used a Material switch for new-stream notifications.

### Fixes

- Kept scrolling responsive while marking videos as watched.
- Restored video output when replaying the current item and improved video-surface cleanup.
- Made TV Back dismiss player lists and controls before exiting fullscreen, without a timed double press.
- Restored the player channel name and removed tinting from uploader avatars.
- Used Odysee publication dates before claim-update timestamps.
- Added an HLS fallback for live DASH HTTP 403 failures after refresh retries.
- Validated profile identities consistently across device synchronization categories.

## WizeStream 1.29.0 (`1029000`)

### New features

- Added an optional all-platform scope for What's New and channel groups; the current-platform scope remains the default.
- Added per-channel intro and outro skip durations, disabled by default.
- Included lesson difficulty settings in backups and added optional synchronization of ratings between matching profiles.

### Fixes

- Validated profile synchronization identities consistently across Android versions.
- Added a dark branded starting window on Android versions before Android 12.
- Preserved muxed video selection during temporary background playback, including Odysee streams.
- Kept the fullscreen button visible on Android TV when tablet mode is disabled.

## WizeStream 1.28.0 (`1028000`)

### Improvements

- Added a Video metadata text size setting for views, upload dates, and duration badges.
- Restored D-pad focus movement between fullscreen player controls and options on Android TV.

### Fixes

- Displayed video controls for manifest-only YouTube live streams instead of an audio-only icon.
- Added a one-time HLS retry when a manifest-only YouTube live stays buffering after playback begins.

## WizeStream 1.27.0 (`1027000`)

### New features

- Added an assignable Sync now remote shortcut that runs device synchronization without leaving playback.
- Added an optional animated Wavy player slider under Video and audio settings; Standard remains the default.
- Added timestamped sharing, browser opening, and link copying for non-live YouTube playback.
- Added per-video notes to saved-playlist menus, available without Learning mode and shared across playlists containing the same video.

### Improvements

- Added an explicit Refresh all now action while normal What's New refreshes respect the configured update threshold.
- Improved feed focus entry and kept player directional shortcuts within playback controls.
- Added clearer profile catalog validation diagnostics without exposing profile identities.

### Fixes

- Fixed channel description/About-tab crashes and the BitChute trending tab icon crash.
- Refreshed cached stream information after stale YouTube DASH manifests.
- Improved Odysee claim validation and handling of missing optional stream metadata.
- Applied the saved night mode on initial activity creation and used the active theme background for feed and subscription pages.
- Minimized embedded playback on Back and released forced phone orientation when collapsing the player.

## WizeStream 1.26.1 (`1026001`)

### New features

- Added playlist-wide Learning notes browsing, editing, deletion, and export as plain text or CSV.
- Added optional, per-profile lesson difficulty ratings with searchable review, hardest-first ordering, and Hard-only shortcuts. Ratings are stored locally and are not synchronized between devices.
- Added Subscribe and Channel groups actions to remote-video long-press menus.

### Improvements

- Added a bottom-sheet recommendations grid on TV when pressing Up during fullscreen playback with controls hidden, plus explicitly assignable D-pad shortcuts.
- Added uploader avatars to player metadata, enlarged related-video thumbnails, reduced channel details, and added a 70% title/channel text-size option.
- Updated subscription menus and the group reorder dialog to Material 3 styling.

### Fixes

- Backfilled older videos during full-channel What's New refreshes and prevented undated Shorts from crowding source-dated videos out of the feed's 500-item selection.
- Avoided redundant video-surface rebinds that could trigger Media3 detach timeouts on Android 13 and newer.
- Restored content-aware portrait and square-video fullscreen on phones.
- Kept channel avatars and titles visible during group selection and preserved the picker's scroll position.
- Repaired Odysee JSON-RPC requests, API error handling, channel Videos tabs, and continuation loading for subscription feeds.

## WizeStream 1.26.0 (`1026000`)

### New features

- Added a Learning home tab, course navigation, daily reminders, and per-profile Learning inclusion.
- Added an optional SmartTube-inspired fullscreen player layout and customizable remote buttons for playback and navigation.

### Improvements

- Kept fullscreen comments and replies beside the playing video instead of minimizing playback.
- Improved group-channel browsing and media display controls across phones and Android TV.
- Kept Device Sync discovery on physical LAN networks when a VPN is active.
- Improved native Picture-in-Picture so portrait video remains visible as the PiP window resizes.
- Added safer watch-history deletion and new search-history controls.

### Fixes

- Refreshed subscriptions and groups immediately when switching profiles.
- Restored live rewind and prevented silence skipping from interfering with live playback.
- Prevented normal search queries from being misidentified as Odysee links and handled services without a default kiosk at startup.
- Stopped undated Shorts from appearing as newly published and preserved explicit Shorts metadata so ordinary short-duration videos remain Videos.

## WizeStream 1.25.0 (`1025000`)

### New features

- Added an experimental Odysee service integration.

### Improvements

- Improved Android TV fullscreen D-pad navigation between playback controls and the action row.
- Made fullscreen comments panels more compact on TVs and phones.
- Applied the Subscriptions grid column presets to feed groups as well as subscribed channels.
- Improved native-library compatibility with Android devices using 16 KB memory pages.

### Fixes

- Restored SoundCloud charts using public chart playlists when the legacy charts endpoint is unavailable.
- Fixed a crash when opening the channels inside a feed group.
- Kept fullscreen exit available after playback finishes, including Back, the exit button, and the swipe-down gesture.

### Known issues

- Odysee search, playback, channel browsing, and subscription refresh may fail. Request handling, URL recognition, and pagination fixes are still pending.

## WizeStream 1.24.0 (`1024000`)

### New features

- Added a privacy-friendly GitHub star prompt that can open the project page without requiring a WizeStream account.
- Added direct access to the channels inside an opened subscription group.
- Added fullscreen comments in a side panel so video playback can remain fullscreen while browsing comments.
- Added configurable Subscriptions grid column presets alongside the responsive Auto layout.

### Improvements

- Improved Subscriptions search so both subscribed channels and feed groups are filtered by the current query.
- Improved Feed refresh progress with the current/total count and the channel currently being fetched.
- Improved Android TV playback with direct D-pad left/right seeking and double-Back player exit behavior.
- Improved Shorts thumbnail presentation so portrait artwork is preserved instead of zoom-cropped.
- Added subscription/group actions to searched channels and improved playlist thumbnail/title click targets.

### Fixes

- Show clearer content-unavailable messages for known removed, copyright-taken-down, community-guidelines, deleted, and unavailable videos while preserving real parser errors.
- Honor the global members-only hiding preference consistently in the Feed.

## WizeStream 1.23.0 (`1023000`)

### New features

- Added optional danmaku bullet-comment overlays for supported services.
- Added live-stream quality selection and adaptive Auto quality for supported streams.
- Added Local Media exclusions plus an option to group the All media view by filesystem folder.
- Added selectable Device Sync categories so individual data groups can be enabled or disabled per paired device.

### Improvements

- Modernized dialogs, settings, cards, chips, playback controls, search surfaces, and shared widgets across WizeStream with Material 3 styling and typography.
- Improved Android TV D-pad navigation and moved Mark as watched / Mark as unwatched higher in stream action menus for easier TV access.
- Added NicoNico live discovery and clearer reporting when subscriptions fail to refresh.
- Improved native Picture-in-Picture transitions and kept the Android navigation area transparent in landscape.
- Improved fullscreen behavior, adaptive video quality selection, decoder fallback, and transient audio-output recovery.

### Fixes

- Restored long-press actions for searched bookmarked playlists, including Tablet Mode Grid view, while keeping reordering disabled during filtering.
- Kept fullscreen letterbox areas black and made explicit fullscreen entry consistently target landscape.
- Guarded search refreshes after view teardown and repaired legacy profile timestamp values during migration.

## WizeStream 1.22.2 (`1022002`)

### Improvements

- Added “Subscribe to profile…” to the Subscriptions-tab long-press menu when multiple local profiles exist, without switching away from the active profile.
- Added an optional “Also match channel names” Content Blocking setting so blocked keywords can also match uploader and channel names while preserving the existing title-only behavior by default; the setting is synchronized through Device Sync.
- Improved channel pages on phones in landscape by hiding the banner and allowing the metadata header to scroll away, leaving more room for the video list.

### Fixes

- Prevented double-tap fast seeking from crashing on affected Android resource configurations when the internal seek counter resets to zero.
- Improved Rumble playback reliability by reusing the active session headers for page requests.
- Handled incomplete PeerTube API responses more safely instead of failing the whole request.

## WizeStream 1.22.1 (`1022001`)

### Improvements

- Applied the existing default, popup, and mobile-data video resolution preferences consistently across supported video services, including PeerTube and Rumble, with nearest-quality fallback when the exact resolution is unavailable.
- Kept BitChute videos playable when BitChute marks them as restricted while preserving the existing restricted-content preference behavior for other services.
- Refined the optional Wavy feed refresh indicator so the inactive track stays straight and only the active progress wave moves.

### Fixes

- Fixed a crash when opening Settings > Content after the members-only preference was moved into Content Blocking.
- Prevented Rumble tracking redirects from looping while resolving stream URLs.
- Recovered safely from stale main-tab fragment state after activity or navigation restoration.

## WizeStream 1.22.0 (`1022000`)

### New features

- Added channel actions for assigning subscriptions to feed groups and subscribing a channel to another local profile without switching profiles.
- Added device synchronization for blocked videos, blocked channels, blocked keywords, blocking targets, and AiSList behavior while keeping downloaded AiSList data local to each device.
- Added members-only feed visibility controls, including a global Content Blocking preference synchronized across devices and a feed-specific visibility choice.
- Added an Appearance option to choose Wavy or Line for the feed refresh indicator, with Wavy as the default.

### Improvements

- Hardened profile deletion behind a neutral Profile actions entry while retaining the final confirmation step and protecting the Default profile.
- Added bounded retries for transient YouTube channel-feed server errors while keeping permanent client errors non-retryable.
- Polished stream action dialogs with Material 3 surfaces, typography, and touch targets.
- Reused the active decoder across repeated Video Adjustments off/on cycles to avoid unnecessary player rebuilds.

### Fixes

- Restored PeerTube TLS compatibility on Android 6 and 7.0 while preserving normal hostname verification and modern Android trust behavior.
- Prevented Android 17 foreground-service restart crashes in the persistent Device Sync listener.
- Restored uncropped bookmarked playlist artwork in Card and Grid views.
- Recovered the video surface after native Picture-in-Picture entry to prevent intermittent black video, especially with portrait streams.
- Kept What’s New feed cards consistent when switching or refreshing List, Card, and Grid layouts.

## WizeStream 1.21.0 (`1021000`)

### New features

- Added local profiles so subscriptions, feed groups, watch history and progress, playlists, saved search feeds, imports, backups, and device synchronization can stay separated between profiles.
- Added on-device comment translation that keeps translation local to the device and hides the Translate action when a comment is already in the selected language.
- Added optional AiSList-based labeling, warning, or hiding for likely AI-generated YouTube content with local matching and no WizeStream account requirement.

### Improvements

- Made backup, restore, NewPipe/PipePipe/Takeout migration, and peer-to-peer device synchronization profile-aware while preserving compatibility with the Default profile.
- Made content-blocking refreshes target-aware so blocking a channel or video refreshes Related immediately without unnecessarily reloading Comments.
- Made bookmarked playlist and YouTube Music album artwork more resilient by falling back from playlist artwork to track artwork and then uploader artwork while preserving valid stored covers.

### Fixes

- Prevented Android service restarts with a null PlayerService intent from crashing playback startup.
- Fixed repeated Video Adjustments rebuilds on Android 9 by giving each ExoPlayer its own LoadControl and preserving the latest playback position.
- Corrected comment-translation action alignment and long-text layout handling.

## WizeStream 1.20.2 (`1020002`)

### Improvements

- Expand large-screen and TV grid density with 5–7 column choices and optional compact navigation.
- Refine Material popup contrast and typography across shared popup surfaces.
- Combine feed filters and refresh controls into one compact row, showing the full-width loader and cancel action only while refreshing.
- Support PeerTube channel video tabs.

### Fixes

- Restore YouTube and YouTube Music playlist or album artwork when page-header hero-image metadata is returned.
- Recover unsupported legacy player resize preferences instead of crashing playback startup on affected TVs and Android devices.
- Keep paired devices reachable for background synchronization with a persistent trusted-device listener.
- Handle missing or null avatar metadata without crashing image loading.
- Make rotation-driven fullscreen content-aware so portrait and near-square videos are not forced into landscape fullscreen.
- Keep manually entered portrait-video fullscreen locked to portrait until fullscreen exits.

## WizeStream 1.20.1 (`1020001`)

### Improvements

- Keep feed refresh non-blocking with a compact progress strip while the feed and filter controls remain usable.
- Modernize stream-action, toolbar, and queue popup surfaces with rounded Material styling and the active theme palette.

### Fixes

- Prevent video-adjustment restarts from reusing a Media3 track selector across replacement players, fixing Android 9 crashes while preserving adjustment values.
- Repair fullscreen enter and exit when orientation and split/two-pane layout state become temporarily inconsistent.
- Restore full-backup import on the current database schema, including Android TV devices.
- Recover device sync from transient peer disconnects by refreshing LAN addresses and retrying the failed category once.
- Restore YouTube and YouTube Music playlist or album artwork in Bookmarked Playlists when the newer playlist metadata layout is returned.

## WizeStream 1.20.0 (`1020000`)

### New features

- Choose Fixed, Follow system rotation, or Follow device sensors for player rotation, while preserving the previous rotation preference.
- Sort the subscription feed by publication date or first discovery, preserving discovery times when videos are refreshed.

### Fixes

- Import channel groups and their memberships with subscriptions from NewPipe and PipePipe database backups, preserving existing groups and channels.
- Fall back to normal playback when video-adjustment effects cannot be installed, and keep crash reporting independent of automatic-download initialization.
- Improve contrast between played, buffered, and remaining seek-bar ranges across player modes and themes.
- Restrict saved CAPTCHA and restricted-mode cookies to secure YouTube destinations, including redirected requests.
- Play inline subtitle text produced by Bilibili and YouTube caption deduplication without downloading it again.
- Register the media session during internal playback startup so Android can receive the configured custom notification actions.

## WizeStream 1.19.0 (`1019000`)

### New features

- Added Video adjustments to the expanded player controls, with live brightness, contrast, and
  saturation sliders, Reset, and optional remembered settings for local and streamed SDR videos.
  Adjustments carry across fullscreen, rotation, popup, and PiP. HDR bypasses the adjustments,
  and processing failures fall back to normal playback.

### Improvements

- Added a prominent Search settings entry and search access inside settings categories.
- Improved settings search with localized names, descriptions, available choices, and category paths,
  including caption translation and SponsorBlock categories. Results open and highlight the option;
  going back restores the search, and the query survives rotation.
- Updated playback and image-loading components.

### Fixes

- Restored the correct player height, system bars, and detail tabs when returning in portrait after
  turning the screen off in landscape fullscreen. Fixed rotation into fullscreen becoming stuck
  after this sequence.
- Removed the unintended "I-albhamu - " prefix from YouTube Music album titles while preserving
  user-created playlist names.
- Fixed NicoNico video and background-audio playback authentication, including fresh session cookies
  for playlists, segments, and encryption keys. Restored the final quality option in HLS playlists.
- Fixed the player seek bar retaining the default green color with wallpaper-based themes, including
  Black mode and popup playback. Its colors now refresh when the selected theme changes.
- Kept the rounded settings search field inset from the screen edge.
- Fixed circular search-field theme colors that could still crash copying text on Android 9/ColorOS.
- Restored inherited highlight colors in toolbar popups and search suggestions.

## WizeStream 1.18.0 (`1018000`)

### New features

- Added a bundled, offline changelog and a first-launch release-notes dialog with access to the full
  release history from the dialog, navigation drawer, and About.
- Added downloads for selected time ranges and chapters.
- Added optional automatic channel downloads on unmetered connections.
- Added discovery personalization and automatic playback of available downloaded copies.
- Added Google Takeout import for YouTube playlists, subscriptions, watch history, and search history.

### Improvements

- Remembered the selected YouTube comment sorting mode.
- Expanded NewPipe-compatible exports to include local and bookmarked playlists, channel groups,
  and search history.

### Fixes

- Fixed orientation synchronization when leaving fullscreen with Back.
- Kept download, playlist, and channel-group dialogs consistent with the active system color palette.
- Made screen backgrounds follow the active Material surface color while preserving AMOLED-black mode.

## WizeStream 1.17.0 (`1017000`)

### New features

- Added scheduled automatic backups and NewPipe-compatible data export.
- Added a fullscreen touch lock to prevent accidental player gestures.
- Added multi-select actions in search results, channel pages, and feeds.
- Added playlist categories to organize and filter bookmarked playlists.
- Added optional loudness normalization and compression for more consistent audio levels.
- Added **Top** and **Newest** sorting for YouTube comments.

### Improvements

- Made All playlists and category/search results follow the selected List, Card, or Grid view mode.
- Matched bookmark backgrounds, category controls, and rounded thumbnails to the active app theme.
- Preserved playlist layouts while filtering and kept drag-to-reorder available in every view mode
  when viewing all playlists.

### Fixes

- Improved recovery for YouTube livestreams that provide only a streaming manifest.
- Kept Shorts auto-queues limited to short-form videos.
- Fixed a crash when opening the playback queue in landscape.
- Fixed phones being incorrectly detected as desktop windows when entering fullscreen.
- Corrected the theme used by copy-notification toasts on older Android versions.

## WizeStream 1.16.1 (`1016001`)

### New features

- Added an **Upcoming** stream filter and controls to show or hide live streams, videos, and Shorts
  in What’s New.

### Fixes

- Restored Shorts that had missing dates in subscription feeds and distributed their approximate
  dates so they no longer dominate the top of What’s New.
- Fixed subscription-file imports and restored subscription migration from NewPipe and PipePipe
  backups.
- Added automatic recovery when a YouTube HLS playlist becomes stuck during playback.
- Smoothed audio visualizer animations after the Media3 migration by pacing decoded audio frames.

## WizeStream 1.16.0 (`1016000`)

### New features

- Added an **Apply blocking to** selector so content-blocking rules can be enabled separately for
  search results, kiosks and What’s New, related items, channel pages, subscriptions and channel
  groups, remote playlists, and comments.

### Fixes

- Fixed fullscreen requests being lost while the detail layout was recreated in landscape and
  restored custom notification actions when Android System UI connects to the media session.
- Prevented the player-start receiver from restarting the player service while WizeStream is in the
  background.
- Improved BiliBili risk-control, invalid-response, missing-metadata, and unavailable-video handling
  so these conditions produce clear errors instead of malformed playback states.

## WizeStream 1.15.2 (`1015002`)

### Fixes

- Prevented a native Android Runtime crash while OkHttp repeatedly parsed YouTube API hostnames on
  some Android 16 custom ROMs.
- Restored the video surface and correct aspect ratio after the screen is turned off and back on,
  preventing stretched or black video.

## WizeStream 1.15.1 (`1015001`)

### New features

- Added a setting to choose whether Android Picture-in-Picture or Popup Player is the primary
  floating-player action while keeping the other action available in the secondary controls.

### Improvements

- Strengthened player, extractor, and CI regression coverage and migrated additional low-risk
  components to Kotlin.
- Improved local folder and playlist artwork handling, including deterministic avatar reuse.

### Fixes

- Fixed notification button configurations not applying reliably, including empty and reordered
  action slots.
- Prevented cold-start media-button broadcasts from causing a foreground-service timeout crash.
- Prevented video-surface detach timeouts during player teardown from being reported as playback
  crashes.
- Kept the active video visible above scrolling details and corrected local folder artwork tinting.

## WizeStream 1.15.0 (`1015000`)

### New features

- Added YouTube caption auto-translation with a configurable target language.
- Expanded local music metadata and artwork support, including embedded OGG/Opus artwork and
  same-folder `cover`, `folder`, `albumart`, or `front` image fallbacks.
- Added one-tap local playlist shuffle plus direct Play All / Shuffle navigation into the Play queue
  for local albums, artists, genres, folders, and playlists.
- Added local-library navigation from the Play queue so users can jump back to all local songs.

### Improvements

- Migrated playback and media-session internals to AndroidX Media3 and decomposed the Player core
  into focused Kotlin controllers for improved maintainability and playback stability.
- Improved local-media metadata propagation across the player, Play queue, notifications,
  lock screen, and Android Auto.
- Moved backup import validation off the UI thread and decomposed structured preference sync storage
  to reduce blocking work and simplify synchronization maintenance.

### Fixes

- Forced live streams to play at normal 1.0x speed while preserving saved speed preferences for
  non-live videos.
- Fixed Share and Picture-in-Picture transitions that could force distorted fullscreen states, and
  restored Repeat / Close actions in Android System UI media controls.
- Fixed a crash when opening caption translation settings because the language preference registered
  its dependency before the parent preference was attached.
- Improved handling of YouTube anti-bot access blocks and unreleased premieres.
- Fixed local audio artwork covering the song title after playback starts.

## WizeStream 1.14.0 (`1014000`)

### New features

- Added a configurable global-search default so Search can prefer the current tab/context or the
  current streaming service.
- Kept the main bottom navigation or navigation rail available while Search is open, with direct
  handoff back to the selected main destination.
- Added a quick return-to-top action for What's New by reselecting the active What's New
  navigation destination.

### Improvements

- Remembered What's New stream filters separately for each subscription group across app restarts.
- Updated the live-stream-not-started prompt to use WizeStream's Material 3 dialog styling while
  preserving Close and Retry behavior.

### Fixes

- Fixed the fullscreen-orientation regression that could fail to enter fullscreen in landscape,
  remain fullscreen after returning to portrait, or leave a black video surface after exiting
  fullscreen on affected devices.
- Stabilized the video surface and fullscreen handoff so phone landscape rotation no longer gets
  interrupted by the wide video-detail layout transition.

## WizeStream 1.13.0 (`1013000`)

### New features

- Added a **Videos** filter to What's New so standard videos can be shown separately from Shorts.
- Added a default-enabled **Rotate device to enter fullscreen** option that responds to physical
  rotation even when Android's system orientation is locked.
- Expanded NewPipe/PipePipe migration with compatible settings and PipePipe SponsorBlock settings,
  while preserving history and local-playlist migration.
- Added a History-style Local Media toolbar with on-demand search, a compact rounded search field,
  an overflow menu, and a full local-media refresh/rescan action.

### Improvements

- Made the player PiP action enter Android's native Picture-in-Picture directly while keeping the
  legacy floating Popup player available separately.
- Smoothed fullscreen-to-mini-player transitions and restored normal device orientation when the
  fullscreen player is minimized.

### Fixes

- Prevented opening the Play Queue from triggering Picture-in-Picture and guarded PiP APIs on
  Android versions that do not support them.
- Improved local-video surface recovery after fullscreen changes, including a targeted fresh
  SurfaceView lifecycle for high-resolution videos affected by stale hardware-compositor surfaces.

## WizeStream 1.12.0 (`1012000`)

### New features

- Added import of history and playlists from NewPipe-compatible backups.
- Added YouTube Music search filter chips.
- Added adjustable comment text and optional drawer service sections.

### Improvements

- Improved tablet video details, fullscreen rotation, grid titles, and feeds.
- Polished refresh and watched-progress indicators.

### Fixes

- Fixed BiliBili playback, blocked keywords, comments, playlist swipes, search, and avatars.

## WizeStream 1.11.5 (`1011005`)

### New features

- Added optional full video titles in grid layouts.
- Added configurable tablet grid columns with responsive thumbnails.
- Added a copy-title action to video menus.

### Improvements

- Made automatic queues prefer Shorts when watching Shorts.
- Stabilized tablet video details after rotation.
- Made reproducible release builds portable across independent build environments.

## WizeStream 1.11.4 (`1011004`)

### New features

- Added a tablet setting to place app navigation on the left rail or bottom bar.

### Fixes

- Prevented Android 6 feed filtering failures when opening or refreshing What's New.
- Made tablet grids recalculate from the available content width after navigation and orientation
  changes.
- Selected the single- or two-pane video-detail layout from the current screen width and removed
  navigation-rail gaps from expanded and fullscreen playback.

## WizeStream 1.11.3 (`1011003`)

### Fixes

- Serialized the complete release pipeline, including Gradle, D8/L8, R8, and child JVMs, to
  prevent nondeterministic DEX interface ordering across independent build environments.
- Added a fail-fast processor-count check and limited reproducible release builds to one Gradle
  worker while retaining normal parallelism for debug and test builds.

## WizeStream 1.11.2 (`1011002`)

### Fixes

- Kept fullscreen video edge-to-edge while protecting interactive controls from status bars,
  navigation bars, and display cutouts.
- Kept video-detail tabs and content above system navigation and restored compact fullscreen seek
  feedback.
- Prevented long fullscreen titles, channel names, and audio-track labels from being clipped.
- Reset video-surface geometry between queue transitions so cached return previews fill the player
  correctly, including rotated and anamorphic video.

## WizeStream 1.11.1 (`1011001`)

### Fixes

- Kept the expanded video-detail player below the status bar and prevented the parent screen from
  covering it during loading transitions.
- Restored compact player-overlay text and icons while preserving 48dp accessible touch targets.
- Corrected the collapsed mini-player layout and hid content behind an opaque system-navigation
  surface.
- Hardened YouTube search suggestions and feed view-count parsing against malformed metadata.
- Prevented preference updates from reaching a destroyed feed view and handled unsupported channels.
- Prevented Android 6 device-sync linkage failures, bounded the image cache, and reused player
  thumbnails to reduce memory pressure.
- Rejected incompatible foreign databases before they could replace WizeStream data.

## WizeStream 1.11.0 (`1011000`)

### New features

- Added BitChute and Rumble browsing, search, channels, comments, live streams, and playback.

### Improvements

- Added direct notification keyword management to subscribed channel menus.
- Polished feed refreshing with a translucent overlay, circular progress, and immediate cancellation.
- Updated colors, typography, components, seekbars, and navigation indicators to Material 3.
- Added adaptive bottom navigation and navigation rails for phone, tablet, and landscape layouts.
- Improved player-control accessibility and touch targets.

### Fixes

- Prevented feed refreshes and filters from crashing when the displayed list shrinks to zero items.
- Prevented the circular feed refresh indicator from being clipped along its edges.
- Handled Rumble videos that do not provide related items.
- Kept navigation and drawer content clear of status bars, display cutouts, gesture navigation,
  and three-button navigation while preserving fullscreen playback.

## WizeStream 1.10.4 (`1010004`)

### New features

- Enabled BiliBili and NicoNico as selectable streaming services.
- Added reusable saved-search feeds with service-specific filters, persistent bounded result
  caching, pagination, deduplication, manual refresh, and cached-result fallback.

### Improvements

- Reproducible release APK builds via pinned toolchain.
- Auto-refreshes Subscriptions/What's New on service switch.

### Fixes

- Instantly halts deleted downloads & clears temp files.
- Fixed empty-body POST requests in extractors.
- Prevented FCast crashes from missing stream manifests.
- Handled BiliBili risk-control blocks & fallbacks.
- Restored YouTube HD, audio & download options.
- Added Retry dialog for unstarted livestreams.
- Fixed layout overlap in portrait videos.  

## WizeStream 1.10.3 (`1010003`)

### Fixes

- Restored live playback when a service provides only an HLS or DASH manifest without separate
  audio or video stream entries.
- Kept manifest-only YouTube live streams playing by preferring their refreshable HLS source over
  a finite DASH DVR window.
- Fixed selected bottom-navigation labels occasionally being truncated until the app was
  restarted.

## WizeStream 1.10.2 (`1010002`)

### Fixes

- Restored playback for YouTube videos incorrectly reported as unavailable by using the standard
  Android Reel request path and retaining the existing client fallbacks.
- Retried transient YouTube page-reload responses once automatically before showing an error.
- Bounded persistent database growth by clearing feed caches and unreferenced stream metadata,
  compacting inactive sync journals while preserving paired-device synchronization state.

## WizeStream 1.10.1 (`1010001`)

### Improvements

- Sped up MP3 encoding while retaining the selected output quality.
- Kept caption controls accessible on small screens.

### Fixes

- Restored audio downloads when only muxed MP4 streams are available and made the download dialog
  fit its content while remaining scrollable on smaller screens.
- Stopped active or queued downloads immediately when their entries are deleted, while preserving
  the previous state when the deletion is undone.
- Restored channel avatars and banner artwork, including reliable banner rendering inside the
  collapsible channel header.

## WizeStream 1.10.0 (`1010000`)

### Fixes

- Fixed the bottom navigation occasionally remaining translated off-screen after an interrupted
  player-sheet transition, leaving a clipped blank area until the app was restarted.
- Fixed NewPipe subscription imports failing completely when one channel is unavailable; valid
  channels now import independently and the result reports imported and skipped counts.
- Made history date scrolling transient, consistently show month and year, and process large
  histories without blocking the interface or unnecessarily reloading the database.
- Fixed Material You wallpaper colors falling back to green with the Black night theme, while
  preserving true-black surfaces, and made the player seek bar follow the selected accent color.

### Improvements

- Moved the History date scrollbar closer to the screen edge while preserving its accessible touch
  target, and added smooth cancellable fade transitions.

### New features

- Added separate x86_64 release APKs for Waydroid and Android-x86 environments while keeping the
  existing ARM release download unchanged.
- Added optional on-device MP3 audio downloads at 128, 192, 256, or 320 kbps, with conversion
  progress, cancellation-safe temporary files, and title, uploader, and source URL metadata.
- Added per-channel keyword and phrase filters for new-stream notifications.
- Added date-aware fast scrolling and a calendar jump action for navigating large watch histories.
- Added an option to prioritize main-tab swiping when viewing pinned channels.

## WizeStream 1.9.1 (`1009001`)

### Fixes

- Kept channel metadata and Subscribe controls reachable while the banner collapses, including in
  landscape and on channels without banners.
- Fixed YouTube Android VR AV1/HFR streams repeatedly failing with HTTP 403 by temporarily falling
  back to the nearest available stream without changing the saved quality preference.
- Fixed duplicate global and contextual search actions appearing together on channel pages.
- Fixed channel names and avatars not opening their channels from History and local playlists.

## WizeStream 1.9.0 (`1009000`)

### New features

- Added a first-class Listen mode that switches videos to audio-only playback without losing the
  queue or playback position and keeps the normal player controls available.
- Added a permission-free spectrum visualizer for Listen mode, driven directly by decoded player
  audio without microphone access.
- Added Android Auto media browsing and voice-search playback for audio-only listening, with video
  and visualization intentionally excluded from the driving surface.
- Added Android Auto media resumption, a bounded Continue listening section, car-friendly content
  style hints, and time-limited browse requests for a more reliable driving experience.
- Added continuous pinch-to-zoom from 100% to 400% and two-finger panning in the main player, with
  a default-enabled Behavior setting, while preserving the vertical two-finger speed gesture.
- Added opt-in native Android picture-in-picture for visible video playback on Android 8 and newer,
  with automatic Android 12+ entry, media-session controls, and popup-player fallback on older
  devices.
- Added app-wide HTTP and SOCKS5 proxy configuration for remote browsing, playback, images, and
  downloads, including securely stored proxy authentication and automatic local-network bypass
  for casting and device synchronization.

### Improvements

- Added 15 selectable Listen-mode visualizers and a distinct waveform icon so Listen mode is no
  longer confused with the Background player action.
- Fixed History filter chips not updating the displayed watched-video list.
- Added bulk video and audio downloads directly from local playlists; entries that already point to
  local media files are skipped.

### Fixes

- Fixed rotating a playing video to landscape no longer entering fullscreen after native
  picture-in-picture configuration handling was added.
- Fixed a crash when opening video details in landscape on large-screen devices.
- Fixed channel metadata and Subscribe controls disappearing on channels without banners.
- Fixed playback failing with an audio visualizer runtime error on newer Android versions.

## WizeStream 1.8.0 (`1008000`)

### New features

- Added bulk video and audio downloads for complete playlists and loaded play queues, with default-quality selection, collision-safe filenames, and optional track-number prefixes.
- Added local content blocking for individual videos, channels, and title/uploader keywords, with long-press actions and a dedicated management screen.
- Added in-page search for channel tabs, remote playlists, and local playlists.
- Added optional DeArrow titles and thumbnails for YouTube lists and video details, with request deduplication, in-memory caching, and automatic fallback to original metadata.
- Added TV casting to discovered FCast and Chromecast-compatible receivers from video details on
  Android 8 and newer.

### Improvements

- Embedded title, uploader, genre, upload date, and source URL metadata in generated M4A, MP4, and Opus downloads.
- Improved subscription group management with an Import shortcut and a clearer Material 3 creation and editing dialog with guided validation.

### Fixes

- Fixed channel and playlist search crashing when restored before the initial content load completed.

## WizeStream 1.7.1 (`1007001`)

### Improvements

- Improved recovery and client fallback for expiring or rejected YouTube media URLs.

### Fixes

- Fixed YouTube playback stopping with HTTP 403, including streams failing around the one-minute mark.
- Fixed media.ccc.de live streams failing to open.

## WizeStream 1.7.0 (`1007000`)

### New features

- Added local music and video browsing and playback, including search, filters, thumbnails, background playback, popup playback, and queue integration.
- Added local media information such as format, resolution, duration, capture date, and audio quality.

### Improvements

- Improved recovery from temporary YouTube playback failures by refreshing media URLs with bounded retries while preserving playback position.

### Fixes

- Restored YouTube comment author avatars.
- Fixed UTF-8 YouTube search queries.
- Fixed the app-data export picker on Android 8.
- Fixed bookmark removal before playlist loading completes.

## WizeStream 1.6.0 (`1006000`)

### New features

- Added a built-in 10-band audio equalizer with five presets, automatic clipping headroom, and one persistent custom curve.
- Added read-only YouTube channel posts with text, images, polls, links, attached videos and playlists, and continuation-page support.

### Improvements

- Improved device synchronization recovery after hotspot or local-network address changes.

### Fixes

- Restored channel metadata in portrait layouts.
- Fixed timestamped note button visibility during Learning Mode playback.

## WizeStream 1.5.0 (`1005000`)

### New features

- Added optional Learning Mode with timestamped notes, study sessions, playlist progress, and a learning dashboard.
- Added **Members only** badges for membership-restricted videos, an explanation when they are opened, and an option to hide them from content lists.
- Added swipe-to-remove with an Undo action for videos in local playlists.

### Improvements

- Restored the main-player position and playback state after returning from popup playback.

### Fixes

- Fixed repeated bookmark-removal actions and reduced memory usage when removing very large playlists.

## WizeStream 1.4.1 (`1004001`)

### Improvements

- Improved consistency between the main and video-detail navigation bars.

### Fixes

- Fixed a crash when displaying feed cards in landscape mode.

## WizeStream 1.4.0 (`1004000`)

### New features

- Introduced the new WizeStream visual identity across the launcher, splash screen, notifications, updater, and Android TV.
- Added channel avatars to stream lists and made channel identity areas open their channels.

### Improvements

- Restored conventional YouTube playback and downloading, removing SABR and its bundled runtime to reduce complexity and APK size.
- Optimized subscription feed refreshes by increasing lightweight RSS concurrency and replacing long blocking pauses with short, cancellable rate-limit delays only for full YouTube extraction batches.
- Made the two-finger playback-speed gesture respect the configured speed increment.
- Improved launcher-logo scale and themed-icon consistency.

### Fixes

- Fixed exiting fullscreen sometimes leaving the device locked in landscape orientation.
- Fixed release builds failing on duplicate Bouncy Castle license and notice metadata.

**Compatibility note:** YouTube playback and downloads now use conventional stream extraction. SABR support introduced in WizeStream 1.2.0 has been removed.

## WizeStream 1.3.0 (`1003000`)

### New features

- Added configurable bottom-navigation labels: **Always visible**, **Active only**, or **Hidden**.
- Added an optional two-finger vertical swipe gesture for adjusting playback speed.

### Improvements

- Optimized release APKs for ARM devices to reduce download and installation size.
- Improved YouTube Music and Movies/Shows Trending charts.

### Fixes

- Changed the default playback speed from **1.2× to 1.0×** for new installations. Existing saved speeds remain unchanged.
- Improved recovery from temporary YouTube media-server DNS failures while preserving playback position.
- Fixed playback stopping during longer SABR redirect chains.
- Added redirect-loop detection and bounded stream-information recovery.
- Locked single-finger player gestures to their initial direction, preventing volume or brightness gestures from unexpectedly becoming seeking gestures—and vice versa.
- Fixed Nightly release cleanup occasionally deleting the newly published build.

**Compatibility note:** Official release APKs now support ARM64 and ARMv7 Android devices. x86 and x86_64 device builds are no longer included.

## WizeStream 1.2.0 (`1002000`)

- Added YouTube SABR playback and downloading.
- Added dedicated YouTube Music and YouTube Shorts destinations.
- Separated Subscriptions and What's New by service, including independent refresh states.
- Added remote playlist sorting.
- Improved device synchronization and player transitions.
- Fixed WebView and large-download crashes, channel headers, playlist counts, and synchronization stability.

## WizeStream 1.1.1 (`1001001`)

- Redesigned local search with a dedicated floating button for searching the selected streaming service.
- Automatically carries the typed query into the online search.
- Keeps local and online search actions clearly separated.
- Improved search-button positioning above bottom navigation and bottom tabs.
- Pressing Done now dismisses the keyboard without switching search modes.

## WizeStream 1.1.0 (`1001000`)

- Added secure peer-to-peer sync for subscriptions, playlists, history, settings and download metadata, including automatic background sync.
- Added "Download on this device" for synchronized media missing locally.
- Added search filters, channel sorting, podcast tabs and per-channel playback profiles.
- Added multi-audio selection with clearer original, dubbed and descriptive labels.
- Improved live-stream playback and fixed startup, artwork and migration issues.

## WizeStream 1.0.0 (`1000000`)

- Adopted an independent semantic version and release cycle.
- Added unified filters for stream lists.
- Fixed subscription import when a source has no matching placeholder.
- Improved release and update validation.

## WizeStream 0.28.8-m14 (`101314`)

### Hotfix

- Fixed a crash when opening or restoring local search with no matching results.
- Added release-build and Android API 23/35 regression checks.

Based on NewPipe 0.28.8.

## WizeStream 0.28.8-m13 (`101313`)

- Completed project-wide rebranding from NewPipe Material to WizeStream.
- Added sleep timer presets, custom time, end-of-video/queue and fade-out.
- Added search to subscriptions, playlists, feeds, history and Downloads.
- Modernized video details navigation while keeping playback visible.
- Hardened updates with checksum and APK identity checks.
- Fixed YouTube reloads, metadata and double splash on older Android.

Based on NewPipe 0.28.8.

## WizeStream 0.28.8-m12 (`101312`)

- Added swipe down to the miniplayer without disabling fullscreen swipe, with a default-on toggle.
- Added an option to keep the video visible while scrolling.
- Added view and subscriber counts.
- Positioned the miniplayer above bottom navigation.
- Improved the splash transition, playlist dialog theming, and update dialogs on small screens.

Based on NewPipe 0.28.8.

## WizeStream 0.28.8-m11 (`101311`)

- Fixed playback option checkboxes that could render incorrectly.
- Fixed the search keyboard not closing reliably on older Android versions.
- Improved the warning shown before enabling GitHub update checks.
- Pinned PipePipeExtractor to ensure consistent and reproducible builds.
- Unified local, CI, and external builds through shared build scripts and updated documentation.

Based on NewPipe 0.28.8.

## WizeStream 0.28.8-m10 (`101310`)

- Added customizable Home navigation with Downloads and smarter drawer entries.
- Added per-category SponsorBlock behavior, colors, presets, and playback improvements.
- Polished SponsorBlock settings with app switches, aligned headers, and icons.
- Updated the launcher icon to follow the Android 12+ system palette.
- Improved update downloads on Android.
- Clarified GitHub update safety and handled missing browsers.

Based on NewPipe 0.28.8.

## WizeStream 0.28.8-m9 (`101309`)

- Added a clearer in-app update flow with changelog preview, APK download progress, and install prompt.
- Improved Backup/Restore safety and user experience.
- Improved large-screen and landscape layouts with Material 3 styling.
- Updated launcher, splash, and TV banner artwork to use Material 3 colors.
- Added playback retry handling for HTTP 403/404 errors.
- Recognized WizeStream release builds correctly.
- Fixed PipePipeExtractor source checkout instructions.
- Disabled Android dependency metadata in APK builds.

Based on NewPipe 0.28.8.

## WizeStream 0.28.8-m8 (`101308`)

- Updated the app base version to NewPipe 0.28.8.
- Improved YouTube thumbnail, poster, and avatar loading.
- Improved YouTube embedded web playback request handling.
- Fixed channel tab pagination compatibility with the updated extractor.
- Improved release build stability.

Based on NewPipe 0.28.8.

## WizeStream 0.28.7-m7 (`101207`)

- Switched to the latest PipePipeExtractor source checkout to improve YouTube compatibility.
- Updated app integration for the new extractor API and Java 21 bytecode requirements.
- Improved YouTube live and post-live stream compatibility through the updated extractor.
- Improved YouTube rating compatibility when likes and dislikes are not provided directly by the extractor.
- Suppressed non-critical optional metadata extraction warnings in release builds when stream loading still succeeds.
- Continued extractor compatibility and release stability cleanup.

Based on NewPipe 0.28.7.

## WizeStream 0.28.7-m6 (`101206`)

- Added an Updates settings screen with current version, installed app version, manual update checks, changelog viewing, and optional automatic background update checks.
- Improved update checks for WizeStream GitHub Releases, including prerelease-aware release selection and in-app manual check results.
- Added Swipe seek, Fullscreen swipe, and Hold to speed up player gesture settings under Video and audio.
- Added Show dislikes in Appearance, enabled by default where supported by the extractor.
- Added SponsorBlock settings, category controls, automatic skipping, manual skip overlay button, and seek-bar segment markers for supported YouTube segments.
- Improved YouTube quality availability through the updated extractor client strategy, allowing higher adaptive qualities such as 720p and 1080p when available.
- Continued Material settings polish and stability cleanup.

Based on NewPipe 0.28.7.

## WizeStream 0.28.7-m5 (`101205`)

- Added helpful summaries to the main settings categories.
- Switched to the modified NewPipeExtractor source checkout with HLS fallback support to improve livestream playback reliability.
- Added README instructions for setting up the NewPipeExtractor source checkout.
- Fixed bottom navigation staying visible when only one main page tab is enabled.

Based on NewPipe 0.28.7.

## WizeStream 0.28.7-m4 (`101204`)

- Cleaned up release workflow after pausing custom F-Droid repo publishing.
- Kept GitHub release/artifact publishing with APK signature verification.
- Shortened release changelog metadata for F-Droid readiness.
- Prepared release metadata flow for IzzyOnDroid and official F-Droid submission.

Based on NewPipe 0.28.7.

## WizeStream 0.28.7-m3 (`101203`)

- Added localized Fastlane metadata and store assets.
- Updated screenshots and feature artwork.
- Improved player popup readability.
- Improved comment reply contrast.
- Expanded contribution and release QA docs.
- Cleaned up README release links.

Based on NewPipe 0.28.7.

## WizeStream 0.28.7-m2 (`101202`)

- Added WizeStream version identity using the 0.28.7-m2 format.
- Updated release workflow to publish signed APKs from m-tags.
- Added per-release changelog support from `changelogs/m*.txt`.
- Improved GitHub release naming and APK artifact naming.
- Continued Material polish and stability cleanup.

Based on NewPipe 0.28.7.

## WizeStream 0.28.7-m1 (`101201`)

- First WizeStream release based on NewPipe 0.28.7.
- Added Material 3 visual polish across the app.
- Improved bottom navigation with Material-style bottom navigation behavior.
- Improved About screen fork attribution.
- Added WizeStream identity and fork attribution.
- Fixed fullscreen status bar restoration after rotating video playback.
- Removed flaky live YouTube dependency from subscription instrumentation tests.
- Completed Material readiness audit and release QA documentation.

Based on NewPipe 0.28.7.

