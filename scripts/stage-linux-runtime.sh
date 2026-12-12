#!/usr/bin/env bash
# Stage an experimental ARM64 PRoot and loader, pinned to an upstream commit.
# This script does not install a Linux rootfs or enable it in the app. Review
# licensing and corresponding source before distributing the resulting APK.
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
sha=4ee28730225dddce0d942f84fbc2ad9431a68241
base="https://raw.githubusercontent.com/oonid/pr/$sha/android/proot-engine/src/main/jniLibs/arm64-v8a"
cache="$root/.staging-cache/linux-arm64-$sha"
dest="$root/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$cache" "$dest"
fetch() {
  local name="$1" expected="$2" f="$cache/$1"
  if [[ ! -f "$f" ]] || [[ "$(sha256sum "$f" | cut -d' ' -f1)" != "$expected" ]]; then
    curl -fsSL --retry 2 "$base/$name" -o "$f.part"
    [[ "$(sha256sum "$f.part" | cut -d' ' -f1)" == "$expected" ]] || { rm -f "$f.part"; echo "Digest mismatch: $name" >&2; exit 1; }
    mv "$f.part" "$f"
  fi
  python3 - "$f" <<'PY'
import struct,sys
b=open(sys.argv[1],'rb').read()
def fail(s):raise SystemExit('Invalid Linux runtime ELF: '+s)
if b[:7]!=b'\x7fELF\x02\x01\x01' or len(b)<64:fail('header')
typ,machine=struct.unpack_from('<HH',b,16)
if typ!=2 or machine!=183:fail('not AArch64 executable')
o=struct.unpack_from('<Q',b,32)[0];size,n=struct.unpack_from('<HH',b,54)
if size!=56 or not 0<n<4096 or o+size*n>len(b):fail('program headers')
loads=0
for i in range(n):
 p=o+i*size;t,flags,off,addr,_,fs,ms,align=struct.unpack_from('<IIQQQQQQ',b,p)
 if t==3:fail('unexpected interpreter')
 if t==1:
  loads+=1
  if fs>ms or off+fs>len(b) or align<16384 or align&(align-1) or off%align!=addr%align:fail('segment alignment')
if not loads:fail('no segments')
PY
  if [[ -e "$dest/$name" ]]; then
    [[ "$(sha256sum "$dest/$name" | cut -d' ' -f1)" == "$expected" ]] || { echo "Refusing to replace existing $dest/$name" >&2; exit 1; }
  else
    cp "$f" "$dest/$name"
  fi
  printf 'Verified and staged: %s\n' "$name"
}
fetch libproot.so 1e97a7fa6d9a52c808c34ed4a54982a634d2c6ec42e6c87ec28e19e44ed3b2fe
fetch libproot-loader.so e427c4fac91d18a197e6624e5907b408b1868f86de9022f06e8f39448b991fe1
