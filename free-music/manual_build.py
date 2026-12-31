import os, re, sys, pathlib, zipfile, shutil, subprocess, xml.etree.ElementTree as ET
from pathlib import Path

HOME=Path.home()
REPO=HOME/"workspace/free-music/local-repo"
SDK=HOME/"workspace/free-music/tools/android-sdk"
BT=HOME/"workspace/free-convert/tools/android-15"
JAVA=HOME/"workspace/free-music/tools/jdk-17.0.21.1+2/bin"
PROJ=HOME/"workspace/free-music"
WORK=PROJ/"manual"
NS={'m':'http://maven.apache.org/POM/4.0.0'}

def find(parent,tag):
    e=parent.find('m:'+tag,NS)
    return e.text.strip() if e is not None and e.text else None

def artifact_path(g,a,v,ext):
    return REPO/g.replace('.','/')/a/v/f"{a}-{v}.{ext}"

def versions(g,a):
    d=REPO/g.replace('.','/')/a
    return sorted([p.name for p in d.iterdir() if p.is_dir()]) if d.exists() else []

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
       ("com.google.android.material","material","1.12.0"),
       ("androidx.recyclerview","recyclerview","1.3.2"),
       ("androidx.media3","media3-exoplayer","1.3.1"),
       ("androidx.media3","media3-exoplayer-hls","1.3.1"),
       ("androidx.media3","media3-session","1.3.1"),
       ("com.github.bumptech.glide","glide","4.16.0"),
       ("androidx.drawerlayout","drawerlayout","1.1.1"),
       ("androidx.customview","customview","1.1.0")]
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


# drop duplicate SearchView styleable from material (appcompat defines it; gradle merge handles, aapt2 doesn't)
for _f in (WORK/"aar").glob("material-*/res/values/*.xml"):
    _t=_f.read_text(errors="ignore")
    import re as _re
    _t2=_re.sub(r'<declare-styleable name="SearchView">.*?</declare-styleable>','',_t,flags=_re.S)
    if _t2!=_t: _f.write_text(_t2); print("patched",_f)


for _f in (WORK/"aar").glob("media-*/res/values/*.xml"):
    _t=_f.read_text(errors="ignore")
    import re as _re
    for _n in ["primary_text_default_material_dark","secondary_text_default_material_dark"]:
        _t=_re.sub(r'<color name="'+_n+r'">.*?</color>','',_t)
    _t=_re.sub(r'<integer name="cancel_button_image_alpha">.*?</integer>','',_t)
    _f.write_text(_t); print("patched media",_f)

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
cmd=[BT/"aapt2","link","-o",unsigned,
     "-I",SDK/"platforms/android-34/android.jar",
     "--manifest",PROJ/"manual-manifest.xml",
     "--java",gen,
     "--auto-add-overlay",
     "--min-sdk-version","21","--target-sdk-version","33",
     "--version-code","24","--version-name","3.11",
     "--output-text-symbols",str(WORK/"R.txt")]
for c in compiled: cmd.append(c)
run(cmd)


# --- generate library R classes (AARs ship without R; manual build must create them
#     with final resource IDs from aapt2 symbols, else launch crashes NoClassDefFoundError)
import collections
symbols=collections.defaultdict(list)
for line in (WORK/"R.txt").read_text().splitlines():
    m=re.match(r'(int\[\]|int) (\w+) ([\w.]+) (.+)', line.strip())
    if m: symbols[m.group(2)].append((m.group(1),m.group(3),m.group(4)))
pkgs=set()
for mf in manifest_libs:
    mm=re.search(r'package="([\w.]+)"', mf.read_text(errors="ignore"))
    if mm: pkgs.add(mm.group(1))
print("library R packages", sorted(pkgs))
for pkg in pkgs:
    if pkg=="com.xicun.freemusic": continue
    d=gen/pathlib.Path(pkg.replace('.','/')); d.mkdir(parents=True,exist_ok=True)
    out=[f"package {pkg};","public final class R {"]
    for typ,entries in sorted(symbols.items()):
        out.append(f"  public static final class {typ} {{")
        for kind,name,val in entries:
            jname=name.replace('.','_')
            if kind=="int[]":
                out.append(f"    public static final int[] {jname} = {val};")
            else:
                out.append(f"    public static final int {jname} = {val};")
        out.append("  }")
    out.append("}")
    (d/"R.java").write_text("\n".join(out))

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
skip=("listenablefuture-","annotations-","annotation-1","resourceinspection","kotlin-stdlib-common","error_prone")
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

# zipalign + sign
aligned=WORK/"aligned.apk"
run([BT/"zipalign","-f","4",unsigned,aligned])
final=PROJ/"FreeMusic-v3.11.apk"
run([BT/"apksigner","sign","--ks",PROJ/"release.keystore",
     "--ks-pass","CHANGE_ME","--key-pass","CHANGE_ME",
     "--ks-key-alias","freemusic",
     "--v1-signing-enabled","true","--v2-signing-enabled","true","--v3-signing-enabled","false",
     "--out",final,aligned])
print("DONE",final,final.stat().st_size)
