"""Copy the xxhdpi identity icons from the local Share 3.9.6 sample."""
from pathlib import Path
from zipfile import ZipFile
import re
import subprocess

root = Path(__file__).resolve().parents[1]
apk = root / 'Share.apk'
# Compose owns the dp sizes. Preserve the source pixels until draw time.
target = root / 'app/src/main/res/drawable-nodpi'
target.mkdir(exist_ok=True)
sdk = Path((root / 'local.properties').read_text().split('sdk.dir=')[1].splitlines()[0])
table = subprocess.check_output([sdk / 'build-tools/36.0.0/aapt2', 'dump', 'resources', apk],text=True)
names = {'005a':'blue', '005b':'gray', '005c':'star', '005d':'pink',
         '005e':'yellow', '005f':'gold', '0192':'gold_fan', '0193':'iron_fan', '01f7':'author'}
with ZipFile(apk) as archive:
    for suffix, name in names.items():
        match = re.search(r'resource 0x7f08'+suffix+r' drawable/\S+\s+\(xxhdpi\) \(file\) (\S+)',table)
        assert match, suffix
        src = match.group(1)
        (target / ('badge_'+name+Path(src).suffix)).write_bytes(archive.read(src))
