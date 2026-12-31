import os, subprocess, xml.etree.ElementTree as ET, re
from collections import deque
ROOT=os.path.expanduser('~/workspace/free-convert/local-repo')
SHARED=os.path.expanduser('~/workspace/free-music/local-repo')
REPOS=['https://dl.google.com/dl/android/maven2','https://repo.maven.apache.org/maven2','https://repo1.maven.org/maven2']
NS={'m':'http://maven.apache.org/POM/4.0.0'}
def path(g,a,v,ext): return f"{g.replace('.','/')}/{a}/{v}/{a}-{v}.{ext}"
def fetch(rel):
    dest=os.path.join(ROOT,rel)
    if os.path.exists(dest) and os.path.getsize(dest)>0: return dest
    shared=os.path.join(SHARED,rel)
    if os.path.exists(shared) and os.path.getsize(shared)>0:
        os.makedirs(os.path.dirname(dest),exist_ok=True)
        subprocess.run(['cp',shared,dest]); return dest
    os.makedirs(os.path.dirname(dest),exist_ok=True)
    for repo in REPOS:
        r=subprocess.run(['curl','-sfL','--retry','3','-o',dest,f'{repo}/{rel}'],capture_output=True)
        if r.returncode==0 and os.path.getsize(dest)>0: return dest
    if os.path.exists(dest): os.remove(dest)
    return None
def txt(el,tag):
    e=el.find(f'm:{tag}',NS); return e.text.strip() if e is not None and e.text else None
seen=set(); failed=[]
queue=deque([
 ('com.tom-roush','pdfbox-android','2.0.27.0'),
 ('com.antonkarpenko','ffmpeg-kit-full','3.0.1'),
])
while queue:
    g,a,v=queue.popleft()
    if '[' in v or '(' in v: v=re.sub(r'[\[\]() ]','',v).split(',')[-1]
    if (g,a,v) in seen: continue
    seen.add((g,a,v))
    pom=fetch(path(g,a,v,'pom'))
    # gradle module metadata if exists (optional)
    fetch(path(g,a,v,'module'))
    if not pom: failed.append((g,a,v,'pom')); continue
    try: root=ET.parse(pom).getroot()
    except Exception as e: failed.append((g,a,v,str(e))); continue
    props={}
    pe=root.find('m:properties',NS)
    if pe is not None:
        for c in pe: props[c.tag.split('}')[1]]=(c.text or '').strip()
    props.update({'project.version':v,'pom.version':v,'project.groupId':g})
    def sub(s):
        return re.sub(r'\$\{([^}]+)\}',lambda m: props.get(m.group(1),m.group(0)),s) if s else s
    packaging=txt(root,'packaging') or 'jar'
    par=root.find('m:parent',NS)
    if par is not None: queue.append((txt(par,'groupId'),txt(par,'artifactId'),sub(txt(par,'version'))))
    dm={}
    dme=root.find('m:dependencyManagement/m:dependencies',NS)
    if dme is not None:
        for d in dme.findall('m:dependency',NS):
            dm[(txt(d,'groupId'),txt(d,'artifactId'))]=sub(txt(d,'version'))
    deps=root.find('m:dependencies',NS)
    if deps is not None:
        for d in deps.findall('m:dependency',NS):
            scope=txt(d,'scope') or 'compile'
            if scope in ('test','provided','system'): continue
            if txt(d,'optional')=='true': continue
            dg,da=sub(txt(d,'groupId')),sub(txt(d,'artifactId'))
            dv=sub(txt(d,'version')) or dm.get((dg,da))
            if dv and '${' not in dv: queue.append((dg,da,dv))
    if packaging in ('jar','aar','bundle'):
        ext='aar' if packaging=='aar' else 'jar'
        if not fetch(path(g,a,v,ext)): failed.append((g,a,v,ext))
    print('got',g,a,v,packaging,flush=True)
print('DONE',len(seen),'failed',failed)
