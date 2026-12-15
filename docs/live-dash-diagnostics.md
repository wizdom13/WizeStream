# Investigating YouTube Full live stalls

Use a debug build and direct YouTube playback. Normal live prefers HLS and does not produce DASH connection summaries. Release builds keep the existing transport. The new summaries are suppressed for incognito sessions.

1. Play a public DVR-enabled stream in Full live for two minutes without seeking or switching quality. Record the approximate times of any stalls.
2. Capture the relevant log lines with `adb logcat -v threadtime -s LiveLoadDiagnostics:D`. Review the output before sharing. Include the device, Android version, app commit and selected quality.
3. Repeat with Normal live on the same network. Compare buffering and dropped frames, allowing for different protocols and live positions.

Each completed OkHttp call produces one summary. Match its timestamp and duration to nearby Media3 load events and buffer levels. Concurrent loads may overlap.

- `kind` distinguishes the manifest from DASH chunks, including initialization data.
- `connects` counts connection attempts. `tls` counts TLS starts. Both can include retries. Neither proves which connection served the response.
- `acquired` counts connection acquisitions. Repeated `connection` values with zero new attempts suggest reuse. This process-local identity hash describes the last connection acquired and may collide.
- `closeRequested=true` indicates an explicit HTTP Connection close response. An absent header cannot rule out a server, network or client disconnect.
- `durationMs` covers the entire call including body consumption. Compare it with buffer depletion and recovery before attributing a stall to a handshake.

These observations help investigate issue #2444. They do not establish a cause or change retry, timeout, buffering or connection-pool behavior.
