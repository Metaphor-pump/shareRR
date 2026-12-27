import re,glob,os
for path in ['work','work/inner']:
 with open(path+'/methods','w') as m,open(path+'/types','w') as t:
  for f in sorted(glob.glob(path+'/*.dex.txt')):
   for line in open(f,errors='replace'):
    if line.startswith('  Class descriptor'):
     c=line.split("'")[1][1:-1]
    if line.startswith('  Superclass'): print(c,line.split("'")[1][1:-1],file=t)
    if '|' not in line:continue
    s=line.partition('|')[2].rstrip()
    if s.startswith('['): h=os.path.basename(f)[7:8].replace('.','1')+s.replace('com.hengye.share.','');print(h,file=m)
    elif s[4:6]==': ':
     a=s[6:].split(' // ')[0].replace('Lcom/hengye/share/','L')
     if a.startswith(('invoke','const-string','new-instance','sget','iget','iput','sput','const-class','check-cast')):
      print(h.split(':')[0],s[:4],a.split(', ',1)[-1] if not a.startswith('invoke') else a.split('}, ')[-1],file=m)
