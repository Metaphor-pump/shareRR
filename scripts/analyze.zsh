#!/bin/zsh
set -eu
cd "${0:A:h:h}"
sdk=${ANDROID_HOME:-$HOME/Library/Android/sdk}
export PATH="$sdk/build-tools/36.0.0:$PATH"
echo '117039ff56d6130d7e75ba7e43411a470358124f99001476f6cd3a1940f07f6c  Share.apk' | shasum -a 256 -c -
mkdir -p work/inner docs
unzip -p Share.apk assets/Hook_apk > work/inner.apk
for folder in work work/inner; do
  apk=Share.apk
  manifest=work/manifest
  if [[ "$folder" == work/inner ]]; then
    apk=work/inner.apk
    manifest=work/inner.manifest
  fi
  aapt dump xmltree "$apk" AndroidManifest.xml > "$manifest"
  unzip -oq "$apk" 'classes*.dex' -d "$folder"
  for dex in "$folder"/classes*.dex; do
    dexdump -d "$dex" > "$dex.txt"
    if [[ "$folder" == work ]]; then
      dexdump -a "$dex" > "$dex.a"
    fi
  done
done
python3 scripts/index.py
python3 scripts/report.py
python3 scripts/check.py
