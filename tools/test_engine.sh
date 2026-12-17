#!/usr/bin/env bash
# Desktop test for the Pathoway injection engine + v2 signer.
# Builds a synthetic Unity arm64 "fangame" APK, patches it, and checks the result
# with apksigner and a Python ZIP/alignment inspector. No Quest needed.
set -euo pipefail
cd "$(dirname "$0")/.."
BT="/opt/android-sdk/build-tools/37.0.0"
OUT="build/test"
rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/work"

javac --release 11 -d "$OUT/classes" app/java/com/casefir/pathoway/Injector.java app/java/com/casefir/pathoway/ApkSigner.java

python3 - "$OUT/work" <<'EOF'
import os, sys, zipfile
out = sys.argv[1]
def make(path, with_libmain=True):
    with zipfile.ZipFile(path, 'w') as z:
        def add(name, data, store=False):
            zi = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))
            zi.compress_type = zipfile.ZIP_STORED if store else zipfile.ZIP_DEFLATED
            z.writestr(zi, data)
        add('AndroidManifest.xml', b'placeholder' * 30, True)
        add('classes.dex', b'dex\n035\x00' + b'FAKEDEX' * 200)
        add('resources.arsc', b'RESOURCES' * 100, True)
        if with_libmain:
            add('lib/arm64-v8a/libmain.so', b'ORIGINAL-LIBMAIN' * 200, True)
        add('lib/arm64-v8a/libil2cpp.so', b'FAKE-IL2CPP' * 300, True)
        add('lib/arm64-v8a/libunity.so', b'FAKE-UNITY' * 400, True)
        add('assets/level1', b'level data' * 100)
        add('assets/big.bin', os.urandom(300000))
        add('META-INF/MANIFEST.MF', b'Manifest-Version: 1.0\n')
        add('META-INF/CERT.SF', b'Signature-Version: 1.0\n')
        add('META-INF/CERT.RSA', b'fake')
make(os.path.join(out, 'fangame.apk'), True)
make(os.path.join(out, 'fangame_nomain.apk'), False)
EOF

run_engine() {
    local src="$1" dst="$2" name="$3" pkg="$4" spoof="$5" menu="$6"
    java -cp "$OUT/classes" com.casefir.pathoway.Injector "$src" "$dst" \
        build/native/libpathoway_main.so build/native/libpathoway_shield.so "build/native/$menu" \
        "$name" "$pkg" "$spoof" app/assets/signing.p12 pathoway pathoway
}

echo "== case 1: full patch with checksum shield"
run_engine "$OUT/work/fangame.apk" "$OUT/work/patched.apk" "Full Kit" "com.example.fangame" 1 libpathoway_full.so
"$BT/apksigner" verify --verbose --min-sdk-version 29 --max-sdk-version 34 "$OUT/work/patched.apk" 2>&1 \
    | grep -E "Verifies|Verified using v2|Number of signers"

python3 - "$OUT/work" <<'EOF'
import hashlib, struct, sys, zipfile
w = sys.argv[1]
src = open(w + '/fangame.apk', 'rb').read()
raw = open(w + '/patched.apk', 'rb').read()
z = zipfile.ZipFile(w + '/patched.apk')
zs = zipfile.ZipFile(w + '/fangame.apk')
assert z.read('assets/pathoway/original.apk') == src, 'embedded original mismatch'
assert z.read('AndroidManifest.xml') == zs.read('AndroidManifest.xml'), 'manifest changed'
assert z.read('resources.arsc') == zs.read('resources.arsc'), 'resources changed'
assert z.read('lib/arm64-v8a/libmain.so') == open('build/native/libpathoway_main.so', 'rb').read()
assert z.read('lib/arm64-v8a/libmain_orig.so') == zs.read('lib/arm64-v8a/libmain.so')
assert z.read('lib/arm64-v8a/libpathoway_menu.so') == open('build/native/libpathoway_full.so', 'rb').read()
sh = z.read('lib/arm64-v8a/libpathoway_shield.so')
assert sh.count(b'PWAYCFG1|') == 1
assert b'unity_bridge_status' in sh and b'unity_bridge_install' in sh, 'neutral exports missing'
assert b'pathoway_shield_status' not in sh and b'pathoway_shield_install' not in sh, 'old exports present'
cfg = sh[sh.find(b'PWAYCFG1|'):].split(b'\0', 1)[0].decode()
assert f'sha256={hashlib.sha256(src).hexdigest()}' in cfg, cfg
assert 'pkg=com.example.fangame' in cfg and 'size=%d' % len(src) in cfg and 'spoof=1' in cfg, cfg
assert not [n for n in z.namelist() if n.startswith('META-INF/')], 'v1 signature files kept'
for zi in z.infolist():
    if zi.filename.startswith('lib/') and zi.filename.endswith('.so'):
        nl, el = struct.unpack_from('<HH', raw, zi.header_offset + 26)
        data = zi.header_offset + 30 + nl + el
        assert zi.compress_type == zipfile.ZIP_STORED and data % 16384 == 0, zi.filename
print('case 1 OK: entries, shield config, alignment, embedded original')
print('  original sha256:', hashlib.sha256(src).hexdigest())
print('  patched  sha256:', hashlib.sha256(raw).hexdigest())
EOF

echo "== case 2: checksum shield off"
run_engine "$OUT/work/fangame.apk" "$OUT/work/nospoof.apk" "Party" "com.example.fangame" 0 libpathoway_party.so >/dev/null
python3 - "$OUT/work" <<'EOF'
import sys, zipfile
w = sys.argv[1]
z = zipfile.ZipFile(w + '/nospoof.apk')
assert 'assets/pathoway/original.apk' not in z.namelist()
sh = z.read('lib/arm64-v8a/libpathoway_shield.so')
cfg = sh[sh.find(b'PWAYCFG1|'):].split(b'\0', 1)[0].decode()
assert 'spoof=0' in cfg and 'menu=Party' in cfg, cfg
print('case 2 OK: no embedded original, shield disabled in config')
EOF
"$BT/apksigner" verify --min-sdk-version 29 --max-sdk-30 "$OUT/work/nospoof.apk" 2>&1 | grep -E "Verifies|ERROR" || true

echo "== case 3: APK without libmain.so (loader added)"
run_engine "$OUT/work/fangame_nomain.apk" "$OUT/work/nomain_patched.apk" "Movement" "com.example.fangame" 1 libpathoway_movement.so | tail -1
python3 - "$OUT/work" <<'EOF'
import sys, zipfile
w = sys.argv[1]
z = zipfile.ZipFile(w + '/nomain_patched.apk')
assert z.read('lib/arm64-v8a/libmain.so') == open('build/native/libpathoway_main.so', 'rb').read()
assert 'lib/arm64-v8a/libmain_orig.so' not in z.namelist()
print('case 3 OK: wrapper libmain.so added')
EOF

echo "== case 4: re-patching an already patched APK is rejected"
if run_engine "$OUT/work/patched.apk" "$OUT/work/again.apk" "Full Kit" "com.example.fangame" 1 libpathoway_full.so >/dev/null 2>&1; then
    echo "ERROR: re-patch was accepted"
    exit 1
else
    echo "case 4 OK: rejected"
fi
echo "ALL ENGINE TESTS PASSED"
