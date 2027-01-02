"""Local-only test fixture. Run from Shepherd root with a new .p01 subdirectory."""
from pathlib import Path
import re, os, shutil, subprocess as sp, sys, time
base=Path(sys.argv[1]).resolve()
v=int(sys.argv[2])
if base.parent != Path('.p01').resolve() or v not in (21,25):
    raise ValueError('Use a new .p01 child and JVM 21 or 25')
marker=base/'.ore-probe'
home=Path.home()/'.jdks'/('ms-21.0.11' if v==21 else 'ms-25.0.4.1')
template=Path('.p01/final')/str(v)
if not base.exists():
    base.mkdir()
    for name in ('cache','versions','libraries'):
        shutil.copytree(template/name,base/name)
    for name in ('server.jar','server.properties','eula.txt'):
        shutil.copy(template/name,base)
    for name in ('world','world_nether','world_the_end'):
        shutil.copytree(template/'backup'/name,base/name)
    (base/'tmp').mkdir()
    (base/'plugins').mkdir()
    if sys.argv[3:]==['compat']:
        # This scenario starts with three items and hot-adds sulfur.
        initial=Path('docs/shepherd-v2/examples/p02.yml').read_text(encoding='utf8').split('limits:')[0]
        config=base/'plugins/Shepherd/config.yml'
        config.parent.mkdir()
        config.write_text(initial,encoding='utf8')
    if sys.argv[3:]==['retrogen']:
        initial=Path('src/main/resources/config.yml').read_text(encoding='utf8')
        config=base/'plugins/Shepherd/config.yml'
        config.parent.mkdir()
        config.write_text(initial.replace('natural-generation: true','natural-generation: false'),encoding='utf8')
    marker.write_text(str(v))
if not marker.exists() or marker.read_text()!=str(v):
    raise ValueError('Refusing to modify a non-fixture server')
props=(base/'server.properties').read_text().splitlines()
if 'server-ip=127.0.0.1' not in props or f'server-port={25800+v}' not in props:
    raise ValueError('Unexpected test address')
assert not (base/'control').exists()
shutil.copy(Path('.p01/identity/build/libs/Foundry-0.0.1.4-SNAPSHOT.jar'),base/'plugins/Foundry.jar')
classes=base/'probe'
classes.mkdir(exist_ok=True)
cp=os.pathsep.join(map(str,[Path('build/libs/Shepherd-0.2.0.jar'),*template.glob('libraries/**/*.jar'),*Path('.p01/identity/foundry-api/build/libs').glob('*.jar')]))
probe=Path('scripts/fixture/OreProbe.java')
if sys.argv[3:]==['multi']:
    variant=base/'OreProbe.java'
    variant.write_text(probe.read_text(encoding='utf8').replace('malachite','testgem'),encoding='utf8')
    probe=variant
sp.run([Path.home()/'.jdks/ms-21.0.11/bin/javac.exe','-proc:none','-encoding','UTF-8','--release','21','-cp',cp,'-d',classes,probe,'scripts/fixture/StressProbe.java','scripts/fixture/CompatProbe.java','scripts/fixture/WorldProbe.java'],check=True)
shutil.copy('scripts/fixture/probe.yml',classes/'plugin.yml')
sp.run([home/'bin/jar.exe','cf',base/'plugins/OreProbe.jar','-C',classes,'.'],check=True)
shutil.copy('build/libs/Shepherd-0.2.0.jar',base/'plugins/Shepherd.jar')
log=base/('run-%d.log'%time.time())
print(log,flush=True)
with log.open('wb') as stream, sp.Popen([home/'bin/java.exe',f'-Djava.io.tmpdir={base/"tmp"}',
        '-XX:ActiveProcessorCount=4','-Xmx1600M','-jar','server.jar','--nogui'],
        cwd=base,stdin=sp.PIPE,stdout=stream,stderr=sp.STDOUT) as server:
    try:
        for i in range(12000):
            if server.poll() is not None: break
            time.sleep(.1)
            control=base/'control'
            if not control.exists(): continue
            action=control.read_text().strip()
            if not action: continue
            control.unlink()
            if action=='stop': break
            if re.fullmatch(r'shepherd retrogen (?:status|cancel|(?:preview|apply) (?:all|world(?: -?\d+ -?\d+ \d)?)(?: --ore ll:[a-z0-9_-]+)?)', action) or action in ('shepherd pack generate','shepherd pack publish','shepherd pack check','shepherd pack rollback','shepherd pack sendall','shepherd pack status','shepherd pack send ProbeBot','shepherd check','shepherd reload','shepherd give ProbeBot ll:lignite 1','shepherd give ProbeBot ll:malachite 65',
                          'shepherd give ProbeBot ll:sulfur 1','shepherd give ProbeBot ll:malachite 64'):
                server.stdin.write((action+'\n').encode())
                server.stdin.flush()
                continue
            assert action in ('tabon','menuon','menuoff','menufull','menucheck','genpresets','gennetpresets','genlegacy','genlegacycheck','genmulti','collectsilk','packneighbor','packcombat','packother','packgem','packcoal','packdrop','packinspect','restoreperm','deep','placecu','copper','fortune','late','nodrop','vetoloot','replace','revoke','genrestore','genmix','gencheck','genoff','genold','genbulk','genzero','gennet','gennetnew','genstop','ore','deny','vanilla','axe','pick','cancel','wood','gold','iron','diamond','eff','fatigue','haste','turn','silk','warm','away','home','observe','wall','load0','load256','load1024','load2048','seal','window','open','far','back','drain','seed','verify','chest','auto','craft','trade','normaltrade','paid','normalpaid','version','bump')
            server.stdin.write(('probe '+action+'\n').encode())
            server.stdin.flush()
    finally:
        if server.poll() is None:
            server.stdin.write(b'stop\n')
            server.stdin.flush()
            server.wait(timeout=90)
    assert server.returncode==0
