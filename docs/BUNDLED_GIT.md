# Local Git in the Android 2.4.4-android.3 test build

The Android .3, .4 and .5 prereleases package an experimental, statically linked Git 2.56.1
binary for each APK ABI. It is intended for local repository initialization,
status, diffs and worktrees. From .5, the server exposes the bundled executable
under the name `git` through a private symlink on PATH and sets `GIT_EXEC_PATH`;
this is intended to support shell commands and Git's worktree subprocesses, but
still requires Android testing. The build excludes curl, OpenSSL, Perl, Python,
Tcl/Tk, gettext and expat. **HTTPS clone/fetch/push are unavailable**, and other
external Git helpers, hooks, SSH, credentials and Git's shell-script commands
are not bundled or verified. Android execution and app integration require
on-device testing. Host tests do not establish Android compatibility.

Git is distributed under its source's `COPYING` file (GPL version 2 with the
conditions stated there); zlib is distributed under its `README` license. These
files are included in the APK at `assets/licenses/`. The release also provides
the exact Git and zlib source archives used. Git source SHA-256:
`f0b0bf89264b9bd2e1c640363e7529643989da76281600473c50745cd34a607f`;
zlib source SHA-256:
`9a93b2b7dfdac77ceba5a558a580e74667dd6fede4585b91eefb60f03b72df23`.

## Build commands

Extract the Git 2.56.1 and zlib 1.3.1 release source archives into separate
build directories. The following uses a musl.cc cross compiler, with `TRIPLE`
set to `aarch64-linux-musl` or `x86_64-linux-musl`, and `PATH` containing its
`bin` directory. `ZPREFIX` must be an absolute writable output directory.
Use a separate clean tree for each ABI.

```sh
cd zlib-1.3.1
CHOST="$TRIPLE" ./configure --static --prefix="$ZPREFIX"
make -j2 && make install
cd ../git-2.56.1
make -j2 CC="$TRIPLE-gcc" AR="$TRIPLE-ar" RANLIB="$TRIPLE-ranlib" \
  ZLIB_PATH="$ZPREFIX" LDFLAGS=-static NO_RUST=YesPlease \
  NO_GETTEXT=YesPlease NO_CURL=YesPlease NO_OPENSSL=YesPlease \
  NO_EXPAT=YesPlease NO_PERL=YesPlease NO_PYTHON=YesPlease \
  NO_TCLTK=YesPlease NO_ICONV=YesPlease NO_REGEX=YesPlease git
"$TRIPLE-strip" git
```

The tested toolchain archive SHA-256 values were
`c909817856d6ceda86aa510894fa3527eac7989f0ef6e87b5721c58737a06c38`
for `https://musl.cc/aarch64-linux-musl-cross.tgz`, and
`c5d410d9f82a4f24c549fe5d24f988f85b2679b452413a9f7e5f7b956f2fe7ea`
for `https://musl.cc/x86_64-linux-musl-cross.tgz`. Those hashes record the
archives used; they are not independent authentication of the toolchains.
Toolchain licensing and source information are provided by musl.cc. The app's
normal staging script does not yet build or download these Git binaries.
