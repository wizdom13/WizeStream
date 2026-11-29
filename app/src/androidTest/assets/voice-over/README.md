# Voice playback fixture

`translated.mp3.base64` is an original synthetic 880 Hz tone generated for the
offline voice playback test. It contains eight seconds of mono 16 kHz MP3 audio
at 32 kbps, with the source tone attenuated to 25%. It contains no speech or
third-party media.

Generated with:

```sh
ffmpeg -f lavfi -i sine=frequency=880:sample_rate=16000:duration=8 \
  -filter:a volume=0.25 -codec:a libmp3lame -b:a 32k -ac 1 \
  -map_metadata -1 translated.mp3
base64 translated.mp3 > translated.mp3.base64
```

The device test maps a synthetic HTTPS URL directly to this file and fails if
any other URL is requested. Its primary video and captions use the existing
offline download fixture; the original audio is a locally generated 440 Hz tone.
