import os, re, sys, zipfile, shutil, subprocess, xml.etree.ElementTree as ET
from pathlib import Path

HOME=Path.home()
REPOS=[HOME/"workspace/free-convert/local-repo",HOME/"workspace/free-music/local-repo"]
SDK=HOME/"workspace/free-music/tools/android-sdk"
BT=HOME/"workspace/free-convert/tools/android-15"
JAVA=HOME/"workspace/free-music/tools/jdk-17.0.21.1+2/bin"
PROJ=HOME/"workspace/free-convert"
WORK=PROJ/"manual"
NS={'m':'http://maven.apache.org/POM/4.0.0'}

def find(parent,tag):
    e=parent.find('m:'+tag,NS)
    return e.text.strip() if e is not None and e.text else None

def artifact_path(g,a,v,ext):
    for R in REPOS:
        p=R/g.replace('.','/')/a/v/f"{a}-{v}.{ext}"
        if p.exists(): return p
    return REPOS[0]/g.replace('.','/')/a/v/f"{a}-{v}.{ext}"

def versions(g,a):
    vs=set()
    for R in REPOS:
        d=R/g.replace('.','/')/a
        if d.exists(): vs.update(p.name for p in d.iterdir() if p.is_dir())
    return sorted(vs)

def resolve_version(g,a,v):
    vs=versions(g,a)
    if not vs: return None
    if v in vs: return v
    # strip range
    v2=re.sub(r'[\[\](),]','',v or '').split(',')[-1].strip()
    if v2 in vs: return v2
    # highest non-alpha-ish
    def key(x): return [int(t) if t.isdigit() else 0 for t in re.split(r'[.-]',x)]
    return sorted(vs,key=key)[-1]

seeds=[("androidx.startup","startup-runtime","1.1.1"),
       ("androidx.appcompat","appcompat","1.7.0"),
       ("androidx.recyclerview","recyclerview","1.3.2"),
       ("com.tom-roush","pdfbox-android","2.0.27.0"),
       ("com.antonkarpenko","ffmpeg-kit-full","3.0.1")]
resolved={}
queue=list(seeds)
while queue:
    g,a,v=queue.pop(0)
    if g in ("org.jetbrains.kotlin",) and a.startswith("kotlin-stdlib-jdk"):
        continue
    v=resolve_version(g,a,v)
    if v is None:
        print("MISSING",g,a); continue
    if (g,a) in resolved:
        continue
    resolved[(g,a)]=v
    pom=artifact_path(g,a,v,"pom")
    if not pom.exists():
        print("NO POM",g,a,v); continue
    try: root=ET.parse(pom).getroot()
    except Exception as e: print("POM parse fail",pom,e); continue
    props={}
    pe=root.find('m:properties',NS)
    if pe is not None:
        for c in pe: props[c.tag.split('}')[-1]]=(c.text or '').strip()
    # parent pom props/deps (one level, for versions)
    managed={}
    dm=root.find('m:dependencyManagement/m:dependencies',NS)
    if dm is not None:
        for d in dm.findall('m:dependency',NS):
            managed[(find(d,'groupId'),find(d,'artifactId'))]=find(d,'version')
    deps=root.find('m:dependencies',NS)
    if deps is None: continue
    for d in deps.findall('m:dependency',NS):
        dg,da,dv=find(d,'groupId'),find(d,'artifactId'),find(d,'version')
        scope=find(d,'scope') or 'compile'
        if scope in ('test','provided'): continue
        if find(d,'optional')=='true': continue
        if dg is None or da is None: continue
        if dv is None: dv=managed.get((dg,da))
        if dv and '${' in dv:
            m=re.match(r'\$\{(.+)\}',dv)
            dv=props.get(m.group(1),dv) if m else dv
        if dv is None: continue
        if (dg,da) not in resolved:
            queue.append((dg,da,dv))

print(f"Resolved {len(resolved)} artifacts")
for (g,a),v in sorted(resolved.items()): print(g,a,v)

# collect files
if WORK.exists(): shutil.rmtree(WORK)
(WORK/"aar").mkdir(parents=True)
jars=[]; aars=[]
for (g,a),v in resolved.items():
    aar=artifact_path(g,a,v,"aar"); jar=artifact_path(g,a,v,"jar")
    if aar.exists(): aars.append(aar)
    elif jar.exists(): jars.append(jar)
    else: print("NO FILE",g,a,v)
print("AARs",len(aars),"JARs",len(jars))

# extract aars
res_dirs=[]; manifest_libs=[]
for aar in aars:
    dest=WORK/"aar"/aar.stem
    dest.mkdir(parents=True,exist_ok=True)
    with zipfile.ZipFile(aar) as z: z.extractall(dest)
    if (dest/"classes.jar").exists(): jars.append(dest/"classes.jar")
    for extra in dest.glob("libs/*.jar"): jars.append(extra)
    if (dest/"res").exists() and any((dest/"res").iterdir()): res_dirs.append(dest/"res")
    if (dest/"AndroidManifest.xml").exists(): manifest_libs.append(dest/"AndroidManifest.xml")
    # jni libs
    # (none expected)

def run(cmd,**kw):
    print("+"," ".join(str(c) for c in cmd[:6]),"...")
    r=subprocess.run([str(c) for c in cmd],capture_output=True,text=True,**kw)
    if r.returncode!=0:
        print(r.stdout[-3000:]); print(r.stderr[-3000:]); sys.exit(r.returncode)
    return r

# aapt2 compile all res
compiled=[]
all_res=[PROJ/"app/src/main/res"]+res_dirs
for i,rd in enumerate(all_res):
    out=WORK/f"res{i}.zip"
    run([BT/"aapt2","compile","--dir",rd,"-o",out])
    compiled.append(out)

# link
gen=WORK/"gen"; gen.mkdir()
unsigned=WORK/"unsigned.apk"
extra_pkgs=[]
for aar_dir in sorted((WORK/"aar").iterdir()):
    mf=aar_dir/"AndroidManifest.xml"
    if mf.exists():
        m=re.search(r'package="([^"]+)"', mf.read_text(errors="ignore"))
        if m and m.group(1) not in extra_pkgs: extra_pkgs.append(m.group(1))
print("extra-packages (library R classes):", extra_pkgs)
cmd=[BT/"aapt2","link","-o",unsigned,
     "--extra-packages", ":".join(extra_pkgs),
     "-I",SDK/"platforms/android-34/android.jar",
     "--manifest",PROJ/"app/src/main/AndroidManifest.xml",
     "--java",gen,
     "--auto-add-overlay",
     "--min-sdk-version","21","--target-sdk-version","33",
     "--version-code","3","--version-name","1.2"]
for c in compiled: cmd.append(c)
run(cmd)

# javac
classes=WORK/"classes"; classes.mkdir()
sources=list((PROJ/"app/src/main/java").rglob("*.java"))+list(gen.rglob("*.java"))
cp=":".join(str(j) for j in jars)+":"+str(SDK/"platforms/android-34/android.jar")
run([JAVA/"javac","-source","17","-target","17","-cp",cp,"-d",classes]+sources)

# d8
dexdir=WORK/"dex"; dexdir.mkdir()
class_files=list(classes.rglob("*.class"))
# d8 accepts jar; jar up classes
run([JAVA/"jar","cf",WORK/"classes.jar","-C",classes,"."])
skip=("annotations-","annotation-1","resourceinspection","kotlin-stdlib-common","error_prone")
dex_jars=[j for j in jars if not any(k in Path(j).name for k in skip)]
print("dex jars",len(dex_jars))
run([BT/"d8","--release","--min-api","21","--lib",SDK/"platforms/android-34/android.jar",
     "--output",dexdir,WORK/"classes.jar"]+dex_jars)

# add dex to apk (root classes.dex etc)
import glob
dexes=sorted(dexdir.glob("*.dex"))
print("dex files",[d.name for d in dexes])
with zipfile.ZipFile(unsigned,'a',zipfile.ZIP_DEFLATED) as z:
    for d in dexes: z.write(d,d.name)
    for aar_dir in (WORK/"aar").iterdir():
        jni=aar_dir/"jni"
        if jni.exists():
            for abi in ("arm64-v8a","armeabi-v7a"):
                d=jni/abi
                if d.exists():
                    for so in d.glob("*.so"):
                        z.write(so,f"lib/{abi}/{so.name}")
                        print("jni",abi,so.name,so.stat().st_size)
        assets=aar_dir/"assets"
        if assets.exists():
            for f in assets.rglob("*"):
                if f.is_file():
                    z.write(f,"assets/"+str(f.relative_to(assets)))
                    print("asset",f.relative_to(assets))

# zipalign + sign
aligned=WORK/"aligned.apk"
run([BT/"zipalign","-f","4",unsigned,aligned])
final=PROJ/"FreeConvert-v1.2.apk"
run([BT/"apksigner","sign","--ks",PROJ/"release.keystore",
     "--ks-pass","CHANGE_ME","--key-pass","CHANGE_ME",
     "--ks-key-alias","freeconvert",
     "--v1-signing-enabled","true","--v2-signing-enabled","true","--v3-signing-enabled","false",
     "--out",final,aligned])
print("DONE",final,final.stat().st_size)
