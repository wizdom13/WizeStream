# Scheduled stream fixture

`lockup-premiere.json` is the anonymized captured YouTube lockup premiere response
from NewPipeExtractor commit `ebc0b8c8b1e08300d54ce6413720b33695cd6075`:

https://github.com/TeamNewPipe/NewPipeExtractor/blob/ebc0b8c8b1e08300d54ce6413720b33695cd6075/extractor/src/test/resources/mocks/v1/org/schabi/newpipe/extractor/services/youtube/youtubestreaminfoitem/lockupviewmodelpremiere.json

The JSON is retained unchanged. Tests replace the anonymized `VIDEO_ID` with a
syntactically valid test identifier. Derived cases change only the metadata under
test. The captured `Premieres 14/08/2025, 13:00` value exercises a provider format
that the old month/day/two-digit-year parser could not read. It is representative
provider evidence, not a capture from the reporter's channel.

Source: TeamNewPipe/NewPipeExtractor contributors, GPL-3.0-or-later.

`russian-live-lockup.json` retains the schedule and badge fields from a Russian
[Живой Гвоздь Live card](https://www.youtube.com/@zhivoygvozd/streams?hl=ru)
collected on 19 December 2026 for [issue #2607](https://github.com/wizdom13/WizeStream/issues/2607).
The ID, thumbnail, and title are placeholders. The default badge has no structured
scheduled status, so the card depends on the localized schedule label.

`zulu-live-lockup.json` uses the default badge and schedule text observed on
the same channel on 24 December 2026 via WizeStream's YouTube channel tab
extractor (`hl=zu`). The title, ID and image are placeholders. Unlike a browser
using Russian, the production request returns a hyphen before the ISO date.
