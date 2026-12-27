"""Read the editor's resources from the local Share APK after scripts/analyze.zsh."""
from pathlib import Path
import json, mmap, os, re, subprocess, zipfile
from xml.sax.saxutils import quoteattr

sdk=Path(os.environ.get("ANDROID_HOME",Path.home()/"Library/Android/sdk"))
tools=sdk/"build-tools/36.0.0"
apk=zipfile.ZipFile("Share.apk")
res=Path("app/src/main/res")
icons=res/"drawable"
pics=res/"drawable-nodpi"
icons.mkdir(exist_ok=True)
pics.mkdir(exist_ok=True)
assets=Path("app/src/main/assets")
assets.mkdir(exist_ok=True)
resources=subprocess.check_output([tools/"aapt2","dump","resources","Share.apk"]).decode()
paths=dict(re.findall(r"resource 0x(7f08\w{4}) drawable/.*?\n\s+\(.*?\) \(file\) (\S+)",resources))
with open("work/classes.dex.txt","rb") as f:
    dex=mmap.mmap(f.fileno(),0,access=mmap.ACCESS_READ)
    start=dex.find(b"\n34f7f4:")
    end=dex.find(b"\n352ba8:")
    assert 0<start<end
    init=dex[start:end].decode()
groups={"O00000o":"weibo","O00000oO":"custom","O00000oo":"lxh"}
seen=set()
entries=[]
for block in re.split(r"sget-object v0, LCx;\.",init):
    kind=groups.get(block.split(":",1)[0])
    name=re.search(r'const-string v\d+, "(\[.+?\])"',block)
    image=re.search(r'// #(7f08[0-9a-f]{4})',block)
    if not kind or not name: continue
    if image: last=image[1]
    symbol=name[1]
    path=paths.get(last,"")
    if not path.endswith((".webp",".png",".jpg")) or symbol in seen: continue
    seen.add(symbol)
    key="wb_face_"+last[-4:]
    (pics/(key+Path(path).suffix)).write_bytes(apk.read(path))
    entries.append((kind,symbol,key))
assert len(entries)>130
print({g:sum(x[0]==g for x in entries) for g in groups.values()})
for src,name in [("qz","photos"),("qt","mention"),("s2","faces"),("sk","send")]:
    xml=subprocess.check_output([tools/"aapt","dump","xmltree","Share.apk","res/drawable-anydpi-v21/"+src+".xml"]).decode()
    data=re.findall(r'android:pathData\(.*?\)="([^"]+)"',xml)
    assert data
    body="\n".join('    <path android:fillColor="#FFFFFFFF" android:pathData='+quoteattr(line)+'/>' for line in data)
    (icons/("publish_"+name+".xml")).write_text('<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">\n'+body+'\n</vector>\n')
(pics/"publish_topic.png").write_bytes(apk.read("res/drawable-xxxhdpi-v4/q8.png"))
emoji=json.loads(apk.read("emojis.json"))
standard=[e["emojiChar"] for e in emoji if e.get("emojiChar") and "flag" not in e.get("tags",[])]
preferred=list("😀😃😄😁😆😅😂🤣😊😇🙂🙃😉😍😘😋😜🤔🤗😏😒😞😔😟😢😭😤😡😱😳😴👍👏🙏🎉💯🔥🌹")
(assets/"publish_emoji.txt").write_text("\n".join(dict.fromkeys(preferred+standard)))
refs="\n".join("        <item>@drawable/"+key+"</item>" for _,_,key in entries)
values="\n".join('        <item>'+kind+"|"+name.replace("&","&amp;")+"</item>" for kind,name,key in entries)
(res/"values"/"publish_faces.xml").write_text('<resources>\n    <string-array name="publish_faces" translatable="false">\n'+values+'\n    </string-array>\n    <array name="publish_icons">\n'+refs+'\n    </array>\n</resources>\n')
