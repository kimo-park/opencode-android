OpenCode Android ARM64 media tools

FFmpeg and ffprobe are built from unmodified FFmpeg 9.1, with GPL and nonfree features disabled. The configuration is LGPL-2.1-or-later and enables Android system libraries and zlib, without extra third-party codecs. The exact unmodified source archive is embedded beside this file as ffmpeg-source.tar.xz.bin. Rename it to ffmpeg-source.tar.xz after extracting this APK as a ZIP. Its SHA-256 is 1a4d394ae63d190a526cd052eb4415c156b5c5e2df37efab41a7de0b8fde2433. The build script is BUILD-MEDIA-TOOLS.sh, using Android NDK 27.2.12479018. FFmpeg license text is FFMPEG-LGPL-2.1.txt. FFmpeg source and the scripts to build and install the binaries are also available with the source release.

jq 1.8.2 is built from its official source release, including bundled Oniguruma. jq and component notices are in JQ-COPYING.txt and ONIGURUMA-COPYING.txt. The pinned source and full build commands are in BUILD-MEDIA-TOOLS.sh. Source SHA-256: 71b8d6e8f5fe81f6c6d0d110e3892251f6ce76ed095abd315e26e6e1193af3af. Android NDK notices are under assets/licenses/embedded-linux/.

These command-line programs are separate executables. Source and notice inclusion does not by itself establish device compatibility or constitute legal advice. FFmpeg's available codecs and protocols depend on its build configuration; this build does not include external GPL codecs or a TLS library.
