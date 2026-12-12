OpenCode embedded Linux components

PRoot and its loader are built from oonid/pr commit 4ee28730225dddce0d942f84fbc2ad9431a68241; static talloc is from Samba commit 2f8dfde1210395175e726455bdb63a7b97245a72. PRoot is GPL-2.0-or-later; upstream identifies the statically linked binary as GPL-3.0 as a whole due to LGPL-3.0-or-later talloc. The loader is GPL-2.0-or-later. See the accompanying license files and upstream license map.

The included proot-source.tar.gz.bin contains the gzip-compressed source and scripts used to rebuild the exact PRoot and loader binaries, their component license texts and NDK notices. To obtain it, extract this APK as a ZIP and rename assets/licenses/embedded-linux/proot-source.tar.gz.bin to proot-source.tar.gz. Build instructions are included in the archive. The matching source is also distributed with the release.

The Android rootfs installer uses Apache Commons Compress and its Apache Commons dependencies. Their notices and licenses are included under apache-commons. Android NDK notices are supplied separately. OpenCode's own source and license are available with the release.
