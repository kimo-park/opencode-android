# Packaged Android media tools

The ARM64 release contains FFmpeg and ffprobe 9.1 and jq 1.8.2. The Android-shell server environment attempts to create `ffmpeg`, `ffprobe`, `jq`, `rg`, and `bun` command names as symlinks to executables unpacked from the signed APK. It does not make downloaded binaries executable. If the managed link directory conflicts with existing content, no existing file is replaced and the server starts without these convenience names. A user/project shell override may use a different PATH. Check `command -v ffmpeg`, `ffmpeg -version`, `ffprobe -version`, and `jq --version` on the actual device.

The optional PRoot Linux shell has a separate guest PATH. It does not automatically expose these Android-native tools. Guest package installation and DNS are separate opt-ins and need their own verification; the presence of packaged tools does not prove that guest `apt`, `pip`, Python, yt-dlp or internet access works.

Examples after checking the actual environment:

```sh
ffprobe -v error -show_streams -show_format -of json input.mp4
ffmpeg -i input.mp4 -vn -ac 1 -ar 48000 -f wav audio.wav
ffmpeg -i input.mp4 -filter_complex ebur128 -f null -
ffmpeg -i input.mp4 -vf 'fps=1/2,scale=320:-1,tile=4x3' -frames:v 1 sheet.png
ffmpeg -ss 00:00:10 -i input.mp4 -frames:v 1 still.png
```

This FFmpeg build disables GPL and nonfree features and third-party autodetection. It uses Android system libraries and zlib, has no external GPL codecs and no TLS library, and does not guarantee H.264 encoding or HTTPS support. Inspect `ffmpeg -encoders`, `-decoders`, `-filters`, and `-protocols` for actual capabilities. Treat downloaded media as untrusted; these tools run with the Android app's permissions, not in a separate security sandbox.

The script `scripts/build-media-tools.sh` builds pinned sources with NDK r27c and checks the resulting SHA-256 hashes; two clean builds produced the same tool binaries. Release packaging checks those hashes, the pinned FFmpeg source archive and notice files. The APK contains source and notices under `assets/licenses/media-tools/`; rename `ffmpeg-source.tar.xz.bin` to `ffmpeg-source.tar.xz` after extracting it. jq's source hash and upstream URL are recorded in the build script. Actual Android installation and operation must still be tested on device.

`android_save_downloads` shows an estimated free-space warning before copying if its optional `reserveMiB` threshold would be crossed (default 1024 MiB). It is advisory, configurable per call, and does not protect arbitrary shell writes, downloads, or other volumes. It never deletes files to create space.
