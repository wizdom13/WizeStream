# Full backup write verification

Manual and scheduled full exports share ImportExportManager.exportDatabase. The
ZIP writer now hashes and counts compressed bytes while writing them, closes the
destination, and then reopens it for a bounded-buffer comparison. Missing bytes,
unexpected trailing bytes, changed contents and readback errors fail the export
rather than recording success. The database source must be nonempty before the
destination is truncated.

The verification uses constant additional memory and one sequential read of the
completed archive. This increases storage I/O, especially for large backups or
remote document providers. It does not change the ZIP format, database schema,
profile data, or restore compatibility. Scheduled backup retention still occurs
only after a successful export.

Issue #2042 reports an empty manual backup on Android 17. This safeguard addresses
a confirmed missing integrity check; the reporter's original failure mechanism
has not yet been reproduced. Verify the real document provider and capture a
fresh error report if necessary.
