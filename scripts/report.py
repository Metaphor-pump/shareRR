from pathlib import Path
import re,json,collections
w=Path('work')
d=Path('docs')
def out(name,body):
 (d/(name+'.md')).write_text(body.strip()+'\n')
a=(w/'classes.dex.a').read_text(errors='replace').split('Class #5898 annotations:')[1].split("Class #5898            -")[0]
rows=[]
for num,name,s in re.findall(r"Annotations on method #(\d+) '([^']+)'\n(.*?)(?=\nAnnotations|\Z)",a,re.S):
 r=re.search(r'VISIBILITY_RUNTIME L(wCa|FCa);(?: value="([^"]*)")?',s)
 if not r:continue
 sig=re.search(r'Signature; value=\{ (.*?) \}',s)
 sig=''.join(re.findall('"([^"]*)"',sig[1])) if sig else ''
 rows.append(f"|{num}| `{name}` |{'GET' if r[1]=='wCa' else 'POST'}| `{r[2] or '动态路径'}` | `{sig or '—'}` |")
out('05-api',f'''# jA 接口索引

外层 DEX 1 的类 #5898，共 {len(rows)} 条 GET / POST 注解。编号为方法索引。保留 DEX 泛型签名。动态路径仅表示注解没有给出固定字符串。可用性未联网验证。

|编号|方法|动词|路径|泛型签名|
|---|---|---|---|---|
'''+'\n'.join(rows))
core=set('Kf Lf oo00OoO0 Df of oooO0000 Gz Fz Dd Cd Ol ld yd sd wd bd cd dd gA jA mA oA Uz pA zA rA tf Te Ve Re rf sf pf qf jf hf gf if mf kf lf oo0O00o oo0Oooo0 oo0oOoOO oo00o00 oo00O oo0OoO oo0OOoOO'.split())
def keep(c):return c in core or c.startswith(('module.','model.greenrobot.','service.'))
def read(path):
 ret={}
 for l in open(path,errors='replace'):
  if '] ' not in l:continue
  pos,tail=l.strip().split('] ',1)
  if ':(' in tail.split(' ')[0]:
   c=tail.split(':')[0].rsplit('.',1)[0]
   calls=None
   if keep(c):
    calls=[]
    ret[tail]=(pos+']',calls)
  elif calls is not None:
   m=re.search(r' ([a-f0-9]{4}) L([^;]+);\.([^:]+):(\(.*)',tail)
   if m:calls.append((m[1],m[2].replace('/','.'),m[3],m[4]))
 return ret
outer=read(w/'methods')
inner=read(w/'inner/methods')
sql=[]
for l in open(w/'methods'):
 if ' model.greenrobot.' in l and ' "\\"' in l and 'PRIMARY KEY' in l:
  sql.append('## '+l.split()[1].split('.')[2]+' · '+l.split()[0]+'\n\n```sql\nCREATE TABLE '+json.loads(l.split(' ',3)[3]).replace(',"',' ,"' ).replace(' ,',',\n  ').replace(' (',' (\n  ').replace(');','\n);')+'\n```')
out('06-schema','# 九个 DAO 的建表语句\n\n来自外层 DEX 的建表常量，省略可选 IF NOT EXISTS。这里未读取手机数据库。\n\n'+'\n\n'.join(sql))
groups=collections.defaultdict(list)
same=0
for sig,(pos,calls) in outer.items():
 c=sig.split(':')[0].rsplit('.',1)[0]
 eq=sig in inner and [x[1:] for x in calls]==[x[1:] for x in inner[sig][1]]
 same+=eq
 edges=list(dict.fromkeys(f'{b}.{n}' for pc,b,n,t in calls if keep(b) and b!=c))
 groups[c].append(f"|{pos}| `{sig[len(c)+1:]}` |{'同' if eq else '异' if sig in inner else '缺'}| "+' '.join('`'+e+'`' for e in edges)+' |')
intro=f'''# 方法与直接依赖

外层选中 {len(groups)} 个类的 {len(outer)} 个有代码方法。范围为 module、service、model.greenrobot 和手工定位的关键混淆类。位置第一位为 DEX 编号，方括号内为 code_item 十六进制偏移。包名前缀 com.hengye.share 已简化。

内层列按同名同签名匹配，{same} 个方法的直接调用目标序列相同。比较忽略地址，不比较常量、分支、字段或运行时替换。异表示调用序列不同，缺表示未匹配。最后一列仅列选中类之间的跨类调用，按首次出现去重，省略被调签名。自行调用、框架、反射与事件订阅不能靠这一列还原。
'''
for part,cond in [('07-core',lambda c:c in core or c.startswith(('module.sso','module.status.','module.accountmanage'))),('08-modules',lambda c: not (c in core or c.startswith(('module.sso','module.status.','module.accountmanage'))))]:
 out(part,intro+''.join('\n## '+c+'\n\n|位置|方法与 DEX 签名|内层|直接依赖|\n|---|---|---|---|\n'+'\n'.join(groups[c])+'\n' for c in sorted(groups) if cond(c)))
print(len(rows),len(sql),len(outer),same)
