import argparse,re,sqlite3
from pathlib import Path
parser=argparse.ArgumentParser()
parser.add_argument('--source-only',action='store_true',help='仅检查仓库内的文档、接口索引和数据库结构')
args=parser.parse_args()
files=[Path('README.md'),*Path('docs').glob('*.md')]
for f in files:
    body=f.read_text()
    for link in re.findall(r'\]\(([^)]+\.md)\)',body):
        assert (f.parent/link).is_file(),link
    assert body.count('```')%2==0,f
sql=re.findall(r'```sql\n(.*?)\n```',Path('docs/06-schema.md').read_text(),re.S)
assert len(sql)==9
db=sqlite3.connect(':memory:')
for q in sql:
    db.execute(q)
api=Path('docs/05-api.md').read_text()
assert len(re.findall(r'^\|\d+\|',api,re.M))==146
for n,p in re.findall(r'^\|(42\d+) .*?\|(?:POST|GET) ([^|]+)\|',Path('docs/03-network.md').read_text(),re.M):
    assert any(l.startswith('|'+n+'|') and '`'+p+'`' in l for l in api.splitlines()),p
index=''.join(f.read_text() for f in files if f.name.startswith(('07','08')))
assert len(re.findall(r'^\|[12]\[',index,re.M))==2415
assert index.count('|异|')==11
print('通过：文档链接、接口索引、方法计数、9 张表的 SQLite 内存建表')
if not args.source_only:
    positions={line.split()[0] for line in open('work/methods') if '] ' in line}
    for f in files:
        for pos in re.findall(r'[12]\[[0-9a-f]{6}\]',f.read_text()):
            assert pos in positions,(f,pos)
    print('通过：DEX 定位')
