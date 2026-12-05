# YouTube scheduled livestream follow-up (#1951)

The reporter confirmed missing countdowns and feed entries on 1.60.0 for
https://www.youtube.com/@zhivoygvozd/streams. Public page retrieval did not
expose its browse response. The existing captured premiere fixture is from
upstream NewPipeExtractor; these additional cases are constructed variants and
legacy renderer-shaped data, not new captures from the reporter.

Check explicit provider scheduling metadata before broad live-text heuristics.
Explicit started badges and completed stream types win over stale schedule
metadata. Recognize selected English/Russian schedule labels in known
metadata fields, never titles. Parse full calendar dates with clock times;
relative labels, invalid dates and unknown times remain undated. Legacy upcoming
thumbnail overlays and modern upcoming badges can also supply an exact clock time
through their text or accessibility label. No additional
network request is introduced here.

The precise reporter-channel response, locale and device result remain
unverified. These are source-level corrections and regression fixtures, not
confirmation that the original report is resolved.
