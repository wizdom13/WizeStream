# Structured disclosures on recommendation candidates

Related: [#1407](https://github.com/wizdom13/WizeStream/issues/1407).

Full YouTube details already carry the structured provider disclosure through
`YoutubeContentDisclosure`. There is no verified equivalent list-level response
in the repository's current fixtures. The absence of that field is unknown,
not evidence that the video was made without AI.

This change prepares an optional typed field on `StreamInfoItem` and preserves
that field in the bounded, profile-owned local recommendation candidate record.
Only a positive typed YouTube disclosure affects the existing opt-in preference;
missing, unknown and other-service values do not. The ranking adjustment is a
one-point penalty, independent of short-video preferences. No extra requests,
text classification, shared external state or database migration are introduced.

The production YouTube list extractor is intentionally unchanged until a
provider-authored list renderer is captured and qualified. Tests attach synthetic
typed values to exercise the model contract; they are not provider-response
evidence. The existing full-detail display and passive-learning behavior are
unchanged. Unseen YouTube classification is still blocked on a reliable source.
