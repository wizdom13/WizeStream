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
