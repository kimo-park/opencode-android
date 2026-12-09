# Bundled Git

OpenCode Android includes Git 2.56.1 for experimental local repository workflows. HTTPS remotes and external Git helpers are not bundled. Git's `COPYING` and zlib's license are included in the app; the corresponding Git and zlib source archives are attached to the [.5 release](https://github.com/kimo-park/opencode-android/releases/tag/v2.4.4-android.5).

The source archive SHA-256 values are `f0b0bf89264b9bd2e1c640363e7529643989da76281600473c50745cd34a607f` for Git and `9a93b2b7dfdac77ceba5a558a580e74667dd6fede4585b91eefb60f03b72df23` for zlib. The builds use a static musl toolchain with curl, OpenSSL, Perl, Python, Tcl/Tk, gettext and expat disabled. For each ABI, build zlib statically and then Git with the following settings:

```bash
# TRIPLE is aarch64-linux-musl or x86_64-linux-musl; ZPREFIX is an absolute path.
cd zlib-1.3.1 && CHOST="$TRIPLE" ./configure --static --prefix="$ZPREFIX"
make -j2 && make install
cd ../git-2.56.1
make -j2 CC="$TRIPLE-gcc" AR="$TRIPLE-ar" RANLIB="$TRIPLE-ranlib" \
  ZLIB_PATH="$ZPREFIX" LDFLAGS=-static NO_RUST=YesPlease NO_GETTEXT=YesPlease \
  NO_CURL=YesPlease NO_OPENSSL=YesPlease NO_EXPAT=YesPlease NO_PERL=YesPlease \
  NO_PYTHON=YesPlease NO_TCLTK=YesPlease NO_ICONV=YesPlease NO_REGEX=YesPlease git
"$TRIPLE-strip" git
```
