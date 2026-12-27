"""Folia integration test. Use a fresh .p01 child and the P04 NODE_PATH."""
import re,shutil,subprocess as sp,sys,time,zipfile
from pathlib import Path
base=Path(sys.argv[1]).resolve()
v=int(sys.argv[2])
assert base.parent==Path('.p01').resolve() and not base.exists() and v in (21,25)
data=base/'plugins/Shepherd'
cfg=data/'config.yml'
sample=Path('docs/shepherd-v2/examples/p04.yml').read_text(encoding='utf8')
ore=sample.split('ores:\n')[1].split('bonus-drops:')[0]
items=sample.split('items:\n')[1].split('  lignite:')[0]
multi=sample.replace('  lignite:',items.replace('malachite','testgem')+'  lignite:').replace('bonus-drops:',ore.replace('malachite','testgem').replace('version: 1','version: 7')+'bonus-drops:')
multi=multi.replace('version: 1','version: 3').replace('chance: 0.2\n','chance: 1\n').replace('[-32, 64]','[-45, -25]').replace('[2, 4]','[8, 8]')
def wait(token,pos=0):
    for _ in range(1200):
        t=log.read_bytes()[pos:].decode('utf8','replace')
        if token in t: return t
        if server.poll()!=None or ' ERROR]' in t or 'AssertionError' in t: break
        time.sleep(.1)
    raise AssertionError((token,t[-1500:]))
def command(action,token):
    pos=log.stat().st_size
    (base/'control').write_text(action)
    return wait(token,pos)
for phase in range(2):
    old=set(base.glob('run-*.log'))
    with sp.Popen([sys.executable,'scripts/ore_probe.py',base,str(v),'multi']) as server:
        try:
            for _ in range(600):
                log=next(iter(set(base.glob('run-*.log'))-old),None)
                if log: break
                assert server.poll()==None
                time.sleep(.1)
            wait('Done (')
            wait('Shepherd ready')
            if not phase:
                reuse=multi.replace('model: ll:testgem','model: ll:malachite')
                cfg.write_text(reuse,encoding='utf8')
                command('shepherd check','ll:testgem_ore=added')
                command('shepherd reload','Published')
                cfg.write_text(multi,encoding='utf8')
                command('shepherd check','.model missing')
                for suffix in ('','_ore'):
                    shutil.copy(data/f'pack/malachite{suffix}.png',data/f'pack/testgem{suffix}.png')
                command('shepherd check','ll:testgem_ore=updated')
                command('shepherd reload','Published')
                command('shepherd pack generate','Pack generated')
                with zipfile.ZipFile(next((data/'releases').glob('*.zip'))) as z:
                    for suffix in ('','_ore'):
                        assert f'assets/ll/items/testgem{suffix}.json' in z.namelist()
            ids=re.search(r'MULTI OK (.+)',command('genmulti','MULTI OK')).group(1)
            print(v,phase,'multi IDs',len(ids.split(',')),flush=True)
            action='genlegacycheck' if phase else 'genlegacy'
            command(action,'LEGACY OK '+action)
            print(v,action,'OK',flush=True)
            if not phase: original=ids
            else:
                assert ids==original
                client=base/'testgem.cjs'
                variant=base/'testgem.yml'
                variant.write_text(sample.replace('malachite','testgem'),encoding='utf8')
                client.write_text(Path('scripts/fixture/ore.cjs').read_text(encoding='utf8').replace('malachite','testgem').replace('docs/shepherd-v2/examples/p04.yml',variant.as_posix()),encoding='utf8')
                sp.run(['node',client,base,'p04'],check=True,timeout=240)
        finally:
            if server.poll()==None:
                (base/'control').write_text('stop')
                server.wait(timeout=90)
        assert server.returncode==0 and 'Shepherd stopped' in wait('Shepherd stopped') and ' ERROR]' not in wait('Shepherd stopped')
print('MULTI PASS',v)
