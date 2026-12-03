#!/usr/bin/env bash
# stage-runtime.sh — download, verify, and stage the OpenCode Android runtime payload.
#
# Produces (inside this repo):
#   app/src/main/jniLibs/<abi>/libocbun.so    Bun-for-Android runtime (exec'd from
#                                             nativeLibraryDir — the only exec-legal
#                                             location for untrusted_app, targetSdk>=29)
#   app/src/main/jniLibs/<abi>/libocrg.so     ripgrep (static musl; OPENCODE_RG_PATH)
#   app/src/main/jniLibs/<abi>/libocpty.so    opencode-pty (static musl; OPENCODE_PTY_BIN)
#   app/src/main/jniLibs/<abi>/libocgit.so    optional staged git (OPENCODE_GIT_PATH)
#   app/src/main/jniLibs/<abi>/libocbash.so   optional staged bash
#   app/src/main/assets/runtime/VERSION       payload version marker
#   app/src/main/assets/runtime/server/**     the Bun-target JS bundle (+ embedded web UI archive)
#   app/src/main/assets/runtime/node_modules/bun-pty/**   optional ephemeral-PTY binding
#
# (libocshim.so is built by the Gradle/NDK externalNativeBuild step, not here.)
#
# Usage:
#   scripts/stage-runtime.sh --opencode-src /path/to/opencode-checkout [options]
#
# Options:
#   --opencode-src DIR   upstream opencode checkout at the pinned tag with patches/
#                        applied (see README). Required unless the bundle is staged
#                        directly with --bundle-dir.
#   --bundle-dir DIR     use an already-built dist-android directory instead of
#                        (re)building from --opencode-src.
#   --with-archive FILE  prebuilt web UI archive (.bin) to embed; if omitted and
#                        --opencode-src is given, the archive is built first (needs
#                        ~3GB RAM for the vite step; see docs/BUILDING.md).
#   --abis LIST          space-quoted ABIs to stage (default "arm64-v8a x86_64")
#   --skip-download      reuse .staging-cache/ downloads without re-fetching
#   --skip-bundle        stage native payloads only (JS bundle must already exist)
#   --help
#
# Environment:
#   scripts/versions.env pins every payload version + sha256 (verified on download).
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=versions.env
source "$REPO_ROOT/scripts/versions.env"

CACHE="$REPO_ROOT/.staging-cache"
JNI_DIR="$REPO_ROOT/app/src/main/jniLibs"
ASSETS="$REPO_ROOT/app/src/main/assets/runtime"
ABIS="arm64-v8a x86_64"
OPENCODE_SRC=""
BUNDLE_DIR=""
ARCHIVE=""
SKIP_DOWNLOAD=0
SKIP_BUNDLE=0

log() { printf '[stage-runtime] %s\n' "$*"; }
die() { printf '[stage-runtime] ERROR: %s\n' "$*" >&2; exit 1; }

while [[ $# -gt 0 ]]; do
  case "$1" in
    --opencode-src) OPENCODE_SRC="$2"; shift 2 ;;
    --bundle-dir) BUNDLE_DIR="$2"; shift 2 ;;
    --with-archive) ARCHIVE="$2"; shift 2 ;;
    --abis) ABIS="$2"; shift 2 ;;
    --skip-download) SKIP_DOWNLOAD=1; shift ;;
    --skip-bundle) SKIP_BUNDLE=1; shift ;;
    --help|-h) sed -n '2,40p' "$0"; exit 0 ;;
    *) die "unknown argument: $1" ;;
  esac
done

abi_for_bun() { case "$1" in arm64-v8a) echo aarch64 ;; x86_64) echo x64 ;; *) die "unsupported abi $1" ;; esac; }
abi_for_rg() { case "$1" in arm64-v8a) echo aarch64-unknown-linux-musl ;; x86_64) echo x86_64-unknown-linux-musl ;; esac; }
abi_for_pty() { case "$1" in arm64-v8a) echo arm64 ;; x86_64) echo x64 ;; esac; }
# versions.env key names per abi (the env file uses ARM64/X64/AARCH64/X86_64 spellings)
sha_key_bun() { case "$1" in arm64-v8a) echo BUN_ARM64_ANDROID_ZIP_SHA256 ;; x86_64) echo BUN_X64_ANDROID_ZIP_SHA256 ;; *) die "unsupported abi $1" ;; esac; }
sha_key_rg() { case "$1" in arm64-v8a) echo RG_AARCH64_MUSL_SHA256 ;; x86_64) echo RG_X86_64_MUSL_SHA256 ;; *) die "unsupported abi $1" ;; esac; }
sha_key_pty() { case "$1" in arm64-v8a) echo PTY_ARM64_MUSL_SHA256 ;; x86_64) echo PTY_X64_MUSL_SHA256 ;; *) die "unsupported abi $1" ;; esac; }

fetch() { # fetch URL DEST [SHA256_ENV_KEY] — resumable, sha256-verified when a key is given
  local url="$1" dest="$2" sha_var="${3:-}"
  if [[ -n "$sha_var" ]]; then
    # The key must exist in versions.env; fail loudly rather than skip verification.
    [[ -n "${!sha_var:-}" ]] || die "checksum key $sha_var not defined in scripts/versions.env"
  fi
  if [[ -f "$dest" ]]; then
    if [[ -n "$sha_var" ]]; then
      local want="${!sha_var}" got
      got="$(sha256sum "$dest" | cut -d' ' -f1)"
      if [[ "$got" == "$want" ]]; then log "cached: $(basename "$dest")"; return 0; fi
      log "checksum mismatch for $(basename "$dest"), re-downloading"
    else
      log "cached: $(basename "$dest")"; return 0
    fi
  fi
  [[ "$SKIP_DOWNLOAD" == "1" ]] && die "missing $dest and --skip-download set"
  mkdir -p "$(dirname "$dest")"
  log "downloading $url"
  curl -fsSL --retry 3 -o "$dest.part" "$url" && mv "$dest.part" "$dest"
  if [[ -n "$sha_var" ]]; then
    verify_sha256 "$dest" "$sha_var"
  fi
}

verify_sha256() { # verify_sha256 FILE SHA256_ENV_KEY — versions.env hashes of rg/pty
                 # are of the EXTRACTED binaries, not their archives
  local file="$1" sha_var="$2" want got
  [[ -n "${!sha_var:-}" ]] || die "checksum key $sha_var not defined in scripts/versions.env"
  want="${!sha_var}"
  got="$(sha256sum "$file" | cut -d' ' -f1)"
  [[ "$got" == "$want" ]] || die "sha256 mismatch for $file (want $want, got $got)"
  log "sha256 OK: $(basename "$file")"
}

check_elf() { # check_elf FILE EXPECTATION(interpreter|static) — python3, no binutils dependency
  python3 - "$1" "$2" <<'PYEOF'
import struct, sys
path, expectation = sys.argv[1], sys.argv[2]
with open(path, 'rb') as f:
    data = f.read()
assert data[:4] == b'\x7fELF', f"{path}: not an ELF file"
is_64 = data[4] == 2
assert is_64, f"{path}: not ELF64"
e_phoff = struct.unpack_from('<Q', data, 0x20)[0]
e_phentsize, e_phnum = struct.unpack_from('<HH', data, 0x36)
interp = None
for i in range(e_phnum):
    off = e_phoff + i * e_phentsize
    p_type = struct.unpack_from('<I', data, off)[0]
    p_offset = struct.unpack_from('<Q', data, off + 0x08)[0]
    if p_type == 3:  # PT_INTERP
        end = data.index(b'\x00', p_offset)
        interp = data[p_offset:end].decode()
if expectation == 'static':
    assert interp is None, f"{path}: expected static, has interpreter {interp}"
else:
    assert interp == '/system/bin/linker64', (
        f"{path}: expected interpreter /system/bin/linker64, got {interp!r}. "
        "PackageManager may refuse to extract libraries whose interpreter is not the "
        "Android linker — see docs/LIMITATIONS.md (W^X)."
    )
print(f"  elf OK: {path} ({expectation})")
PYEOF
}

# ---------------------------------------------------------------- native payloads
stage_native() {
  local abi="$1" bun_arch rg_arch pty_arch
  bun_arch="$(abi_for_bun "$abi")"; rg_arch="$(abi_for_rg "$abi")"; pty_arch="$(abi_for_pty "$abi")"
  local dest="$JNI_DIR/$abi"
  mkdir -p "$dest"

  # Bun runtime (official android build). Extracted binary is a bionic dynamic
  # executable: PT_INTERP must be /system/bin/linker64 or PackageManager will not
  # extract it to nativeLibraryDir.
  local bun_zip="$CACHE/bun-linux-${bun_arch}-android.zip"
  fetch "https://github.com/oven-sh/bun/releases/download/bun-v${BUN_VERSION}/bun-linux-${bun_arch}-android.zip" \
        "$bun_zip" "$(sha_key_bun "$abi")"
  log "extracting bun ($abi)"
  rm -rf "$CACHE/bun-extract-$bun_arch" && mkdir -p "$CACHE/bun-extract-$bun_arch"
  unzip -q -o "$bun_zip" -d "$CACHE/bun-extract-$bun_arch"
  local bun_bin
  bun_bin="$(find "$CACHE/bun-extract-$bun_arch" -type f -name bun | head -1)"
  [[ -n "$bun_bin" ]] || die "bun binary not found in $bun_zip"
  cp "$bun_bin" "$dest/libocbun.so"
  chmod 0755 "$dest/libocbun.so"
  check_elf "$dest/libocbun.so" interpreter

  # ripgrep (static musl). Version pinned in packages/core/src/ripgrep/binary.ts;
  # resolved via OPENCODE_RG_PATH (patches/0001) so the server never downloads it.
  # versions.env pins the hash of the EXTRACTED rg binary, so the tarball itself is
  # fetched unverified and the binary verified after extraction.
  local rg_url="https://github.com/BurntSushi/ripgrep/releases/download/${RG_VERSION}/ripgrep-${RG_VERSION}-${rg_arch}.tar.gz"
  local rg_tgz="$CACHE/ripgrep-${RG_VERSION}-${rg_arch}.tar.gz"
  fetch "$rg_url" "$rg_tgz"
  log "extracting ripgrep ($abi)"
  rm -rf "$CACHE/rg-extract-$rg_arch" && mkdir -p "$CACHE/rg-extract-$rg_arch"
  tar -xzf "$rg_tgz" -C "$CACHE/rg-extract-$rg_arch"
  local rg_bin
  rg_bin="$(find "$CACHE/rg-extract-$rg_arch" -type f -name rg | head -1)"
  [[ -n "$rg_bin" ]] || die "rg binary not found in $rg_tgz"
  verify_sha256 "$rg_bin" "$(sha_key_rg "$abi")"
  cp "$rg_bin" "$dest/libocrg.so"
  chmod 0755 "$dest/libocrg.so"
  check_elf "$dest/libocrg.so" static

  # opencode-pty persistent-PTY helper (static musl). Resolved via OPENCODE_PTY_BIN
  # (binary.bun.ts prefers the env var over any bundled platform package).
  local pty_pkg="@opencode/pty-linux-${pty_arch}-musl"
  local pty_ver_enc
  pty_ver_enc="$(python3 -c "import urllib.parse,sys;print(urllib.parse.quote(sys.argv[1],safe=''))" "$PTY_VERSION")"
  local pty_tgz="$CACHE/${pty_pkg//\//_}-${PTY_VERSION}.tgz"
  fetch "https://registry.npmjs.org/${pty_pkg}/-/${pty_pkg##*/}-${pty_ver_enc}.tgz" "$pty_tgz"
  log "extracting opencode-pty ($abi)"
  rm -rf "$CACHE/pty-extract-$pty_arch" && mkdir -p "$CACHE/pty-extract-$pty_arch"
  tar -xzf "$pty_tgz" -C "$CACHE/pty-extract-$pty_arch"
  local pty_bin
  pty_bin="$(find "$CACHE/pty-extract-$pty_arch" -type f -name opencode-pty | head -1)"
  [[ -n "$pty_bin" ]] || die "opencode-pty binary not found in $pty_tgz"
  verify_sha256 "$pty_bin" "$(sha_key_pty "$abi")"
  cp "$pty_bin" "$dest/libocpty.so"
  chmod 0755 "$dest/libocpty.so"
  check_elf "$dest/libocpty.so" static
}

stage_optional_bins() {
  # Optional userland binaries (git/bash). No canonical static arm64-android builds
  # exist upstream; if the user supplies them (path or URL), stage and wire them.
  # See docs/LIMITATIONS.md ("git and bash").
  local abi="$1" dest="$JNI_DIR/$1"
  if [[ -n "${OPENCODE_GIT_BIN:-}" && -f "$OPENCODE_GIT_BIN" ]]; then
    cp "$OPENCODE_GIT_BIN" "$dest/libocgit.so" && chmod 0755 "$dest/libocgit.so"
    log "staged custom git for $abi"
  fi
  if [[ -n "${OPENCODE_BASH_BIN:-}" && -f "$OPENCODE_BASH_BIN" ]]; then
    cp "$OPENCODE_BASH_BIN" "$dest/libocbash.so" && chmod 0755 "$dest/libocbash.so"
    log "staged custom bash for $abi"
  fi
}

# ---------------------------------------------------------------- JS bundle
stage_bundle() {
  local bundle_src=""
  if [[ -n "$BUNDLE_DIR" ]]; then
    bundle_src="$BUNDLE_DIR"
  elif [[ -n "$OPENCODE_SRC" ]]; then
    local cli="$OPENCODE_SRC/packages/cli"
    [[ -d "$cli" ]] || die "--opencode-src does not look like an opencode checkout: $OPENCODE_SRC"
    # Patches must be applied before building (they are the Android compat layer).
    grep -q "OPENCODE_RG_PATH" "$OPENCODE_SRC/packages/core/src/ripgrep/binary.ts" \
      || die "patches not applied to $OPENCODE_SRC (see patches/ and README)"
    grep -q "OPENCODE_GIT_PATH" "$OPENCODE_SRC/packages/core/src/util/git-executable.ts" \
      || die "patches not applied to $OPENCODE_SRC (see patches/ and README)"
    cp "$REPO_ROOT/scripts/build-android.ts" "$cli/script/build-android.ts"
    cp "$REPO_ROOT/scripts/build-app-archive.ts" "$cli/script/build-app-archive.ts"
    (
      cd "$cli"
      export OPENCODE_CHANNEL="${OPENCODE_CHANNEL:-latest}"
      export OPENCODE_VERSION="$OPENCODE_VERSION"
      if [[ ! -f .cache/bun-app-archive-android.bin || -n "$ARCHIVE" ]]; then
        [[ -n "$ARCHIVE" ]] && cp "$ARCHIVE" .cache/bun-app-archive-android.bin
        if [[ ! -f .cache/bun-app-archive-android.bin ]]; then
          log "building web UI archive (memory-heavy: needs ~3GB; see docs/BUILDING.md)"
          env OPENCODE_APP_ARCHIVE="" bun run script/build-app-archive.ts --out=.cache/bun-app-archive-android.bin
        fi
      fi
      log "building server bundle"
      OPENCODE_APP_ARCHIVE=.cache/bun-app-archive-android.bin \
        bun run script/build-android.ts --outdir=dist-android
    )
    bundle_src="$cli/dist-android"
  else
    die "provide --opencode-src (build) or --bundle-dir (prebuilt dist-android)"
  fi
  [[ -f "$bundle_src/index.js" ]] || die "bundle missing index.js in $bundle_src"

  log "copying bundle into assets/runtime/server"
  rm -rf "$ASSETS/server" && mkdir -p "$ASSETS/server"
  cp -a "$bundle_src/." "$ASSETS/server/"

  # Optional: bun-pty for ephemeral PTY sessions (lazy #pty import; graceful
  # degradation without it). Its arm64 musl .so is dlopen-legal from app data.
  if [[ -n "$OPENCODE_SRC" ]]; then
    local bpty
    bpty="$(find "$OPENCODE_SRC/node_modules/.bun" -maxdepth 4 -type d -name bun-pty -path "*bun-pty@*" 2>/dev/null | head -1 || true)"
    if [[ -n "$bpty" ]]; then
      mkdir -p "$ASSETS/node_modules"
      rm -rf "$ASSETS/node_modules/bun-pty"
      cp -a "$bpty" "$ASSETS/node_modules/bun-pty"
      log "staged bun-pty from $bpty"
    else
      log "bun-pty not found in checkout; ephemeral PTY will degrade gracefully"
    fi
  fi

  printf '%s+bun%s\n' "$OPENCODE_VERSION" "$BUN_VERSION" > "$ASSETS/VERSION"
  log "wrote VERSION: $(cat "$ASSETS/VERSION")"
}

# ---------------------------------------------------------------- main
mkdir -p "$CACHE"
command -v python3 >/dev/null || die "python3 required"
command -v curl >/dev/null || die "curl required"
command -v unzip >/dev/null || die "unzip required"

for abi in $ABIS; do
  log "staging native payloads for $abi"
  stage_native "$abi"
  stage_optional_bins "$abi"
done

if [[ "$SKIP_BUNDLE" != "1" ]]; then
  command -v bun >/dev/null || die "bun required for the JS bundle step"
  stage_bundle
fi

log "done. Payload sizes:"
du -sh "$JNI_DIR"/* 2>/dev/null || true
[[ -d "$ASSETS/server" ]] && du -sh "$ASSETS" || true
log "next: ./gradlew :app:assembleDebug (or see docs/BUILDING.md — do NOT treat a successful build as functional proof)"