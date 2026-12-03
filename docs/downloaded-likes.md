# Downloaded media likes and local recommendations

## Supported media

The local heart supports online video and audio, and WizeStream downloads whose saved download-time file signature still matches the accessible file. Downloads opened through a supported URI alias or after a rename keep the original service and source URL. Playback continues to use the file URI; liking a download does not replace its playback item with an online item or fetch a provider page.

Online and downloaded copies share one entry in the profile's existing **Liked videos** playlist. This playlist also holds audio likes. Its Room stream row preserves the source URL, title and uploader independently of the downloaded file and its metadata record. Removing the file does not remove that liked entry. **Unlike locally** in the liked entry's menu removes the preference without opening the provider page.

Verified selected-range exports can like their original source. Their export marker is removed only after file validation, and their clip duration is not stored as the full source's duration. They remain ineligible for the separate complete-downloaded-copy playback substitution.

## Learning and durability

Recommendation learning remains optional, profile-specific and disabled in Incognito or while learning is paused. Explicit likes remain deliberate local library actions even when learning is disabled. No vote is sent to a provider.

New explicit likes keep an immutable record of their original topic and channel contribution in the existing private recommendation preferences. These records are independent of the model's 200 recent liked IDs and of file availability. A repeated like does not train twice, and an explicit unlike reverses its original contribution once even if the displayed title or uploader has changed. Only explicit changes rebuild these contributions; ordinary playback and ranking continue to use the bounded model. Recommendation reset and profile deletion clear the corresponding contribution records. The liked playlist itself survives a recommendation reset.

The contribution record and the bounded model are written in one preference edit. Like/unlike database writes and submission of their learning events are serialized. Each accepted action captures its profile and reset generation before asynchronous work. Queued events check those captured values and the current privacy and learning settings before updating the model. A completed library write does not depend on its original view remaining attached to submit that guarded event.

Eligible downloaded playback uses the existing elapsed-playing-time tracker. It counts active time, not seek distance or paused time. Repeated metadata delivery and a decoder rebuild of the same queue item do not add another initial learning signal. Starting another playback can contribute again through the existing bounded rules; there is no new completed-rewatch counter.

This applies both to files opened from Downloads and to online queue entries that use an available downloaded copy. Reset rejects previously queued learning and discards accumulated playing time. If learning remains enabled and the same playback continues after reset, fresh elapsed playing time can contribute to the new model; its old initial signal and pre-reset time are not replayed.

## Deliberate limits

- Arbitrary device files and old mission-only download records without a matching saved file signature do not acquire a provider identity. Filenames, embedded titles and apparent video IDs are never used to guess a service. Durable identities, missing-file presentation and relinking for unknown files remain separate work.
- A replaced or edited file loses access to its old download source mapping. Existing liked entries remain saved; a new file does not inherit their identity.
- New download records also retain the provider's uploader URL. Older verified records still use their original title and uploader name; an absent channel URL is not guessed.
- Older releases did not retain an original snapshot for every trained like. Their existing aggregate preferences and available reversal behavior are preserved; missing pre-upgrade snapshots cannot be reconstructed.
- The explicit **Unlike locally** action changes the recommendation preference. Ordinary playlist editing, including Delete and Undo, retains its existing library semantics.
- Private recommendation preferences are not part of Device Sync. The liked playlist retains the existing playlist backup and synchronization behavior; restoring a library does not import or replay recommendation training.

## Regression coverage

`DownloadedLikesTest` exercises real download file signatures, aliases, partial audio, the detail heart, Room deduplication, file deletion, the offline unlike menu, stale/unknown files and separate profile ownership. `ExplicitLikeSignalsTest` covers immutable reversal metadata, more than 200 likes, legacy aggregates, reset generations, paused learning and Incognito. `DownloadedWatchSessionTest` covers stale selections, playback resumes, repeated active playback, profile switches and cancellation. Existing liked-store and like-control tests continue to cover transactions, backup links and live appearance preferences.
