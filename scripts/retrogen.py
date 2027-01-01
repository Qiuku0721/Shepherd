"""Explicit old-chunk generation on a fresh disposable Folia fixture."""
import sys,time,subprocess as sp,re
from pathlib import Path
root=Path(__file__).resolve().parents[1]
base=Path(sys.argv[1]).resolve()
v=int(sys.argv[2])
assert base.parent==root/'.p01' and not base.exists() and v in (21,25)
cfg=base/'plugins/Shepherd/config.yml'
def text():
    return log.read_bytes().decode('utf8','replace')
def wait(token,pos=0,timeout=100):
    for _ in range(timeout*50):
        t=text()[pos:]
        if token in t: return t
        if server.poll() is not None or ' ERROR]' in t or 'AssertionError' in t or 'Exception' in t: break
        time.sleep(.02)
    raise AssertionError((token,t[-1700:]))
def send(action,path='control'):
    file=base/path
    assert not file.exists()
    tmp=file.with_suffix('.tmp')
    tmp.write_text(action)
    tmp.replace(file)
def cmd(action,token):
    pos=len(text())
    send(action)
    return wait(token,pos)
def change(value,token,action='shepherd reload'):
    cfg.write_text(value,encoding='utf8')
    return cmd(action,token)

sample=(root/'docs/shepherd-v2/examples/p03.yml').read_text(encoding='utf8')
sample=sample.replace('[-32, 64]','[-30, -30]').replace('chance: 0.2','chance: 1').replace('version: 1','version: 3')
def test(action,count=1):
    token=f'P03 {action} done={count} '
    data=cmd(action,token)
    line=next(x for x in data.splitlines() if token in x)
    print(v,line,flush=True)
    return tuple(map(int,re.search(r'complete=(\d+) blocks=(\d+) repairs=(\d+) hash=(-?\d+) absent=(\d+)',line).groups()))
sweep=sys.argv[3:]==['sweep']
presets=sys.argv[3:]==['presets']
def full(mode,scope,ore=None):
    pos=len(text())
    send(f'shepherd retrogen {mode} {scope}' + (f' --ore {ore}' if ore else ''))
    token=f'Retrogen {mode} scope={scope} ' + (f'ore={ore} ' if ore else '')
    for _ in range(1800):
        line=next((s for s in text()[pos:].splitlines() if token in s and 'Progress:' not in s),None)
        if line: break
        if server.poll()!=None or ' ERROR]' in text()[pos:]: raise AssertionError(text()[-1700:])
        time.sleep(.1)
    assert line and 'aborted' not in line,text()[-1700:]
    print(v,line,flush=True)
    stats={k:int(n) for k,n in re.findall(r'(\w+)=(\d+)',line)}
    assert stats['failed']==stats['remaining']==stats['active']==0 and 'cancelled' not in line
    assert stats['checked']>0 and stats['checked']+stats['missing']==stats['candidates']
    return stats
phases=['prepare','sweep','verify'] if sweep else ['presets'] if presets else ['first','restart']
for phase in phases:
    old=set(base.glob('run-*.log'))
    server=sp.Popen([sys.executable,root/'scripts/ore_probe.py',base,str(v),*([] if presets else ['retrogen'])],cwd=root)
    try:
        for _ in range(600):
            log=next(iter(set(base.glob('run-*.log'))-old),None)
            if log: break
            if server.poll() is not None: raise RuntimeError('server exit')
            time.sleep(.1)
        wait('Done (',timeout=90)
        wait('Shepherd ready')
        time.sleep(1)
        if phase=='presets':
            cmd('genpresets','PRESETS OK genpresets decisions=7')
            cmd('gennetpresets','PRESETS OK gennetpresets decisions=1')
            cmd('shepherd retrogen preview all --ore ll:hematite_ore','No enabled ore generation rules')
        elif phase=='prepare':
            cmd('shepherd pack generate','Pack generated')
            assert test('genold')[:3]==(0,0,0)
            assert test('genbulk',144)[:3]==(0,0,0)
            assert test('gennet')[:3]==(0,0,0)
            defaults=(root/'src/main/resources/config.yml').read_text(encoding='utf8')
            change(defaults.replace('peak-y: 32','peak-y: 999',1),'peak-y = 999','shepherd check')
            change(defaults+'bonus-drops: [{item: "ll:jet", sources: {minecraft:coal_ore: {chance: 1, count: 1}}}]\n',
                   'eligible for drops','shepherd check')
            ore_item=defaults.split('  hematite_ore:\n',1)[1].split('  magnetite_ore:',1)[0]
            raw_item=defaults.split('  hematite:\n',1)[1].split('  bismuthinite:',1)[0]
            second=sample.split('ores:\n',1)[1].replace('malachite','hematite')
            second=second.replace('    worlds:', '    natural-generation: false\n    retrogen-enabled: true\n    worlds:')
            second=second.replace('        chance:', '        peak-y: -30\n        chance:')
            change(sample.replace('limits:\n','  hematite:\n'+raw_item+'  hematite_ore:\n'+ore_item+'\nlimits:\n')
                   .replace('    mining:', '''      world_nether:
        enabled: true
        y: [30, 30]
        version: 3
        chance: 1
        veins: 3
        size: 6
        replace: [minecraft:netherrack, minecraft:basalt, minecraft:blackstone]
    mining:''')+second,'Published')
        elif phase=='sweep':
            cmd('shepherd retrogen preview all','Retrogen indexing all')
            cmd('shepherd retrogen status','Retrogen ')
            cmd('shepherd retrogen cancel','cancelled')
            cmd('shepherd retrogen preview all --ore ll:jet','Unknown ore block')
            hematite=full('preview','world','ll:hematite_ore')
            assert hematite['decisions']>0 and hematite['blocks']>0
            before=full('preview','all','ll:malachite_ore')
            assert before['blocks']>0
            after=full('apply','all','ll:malachite_ore')
            assert after['blocks']==before['blocks'] and after['decisions']==before['decisions']
            bulk=test('genbulk',144)
            assert bulk[0]==144 and bulk[1]>0 and bulk[2]==0
            assert test('gennet')[0]==1
            original=test('genold')
            assert original[0]==1 and original[1]>0 and original[2]==0
        elif phase=='verify':
            assert full('apply','world','ll:malachite_ore')['decisions']==0
            assert full('apply','world','ll:hematite_ore')['decisions']==hematite['decisions']
            assert test('genbulk',144)==bulk
            assert test('genold')==original
        else:
            (base/'plugins/pin-old').touch()
            def retro(mode,coords='-400 -400 0'):
                data=cmd(f'shepherd retrogen {mode} world {coords}', 'Retrogen '+mode+' world=')
                line=next(x for x in data.splitlines() if 'Retrogen '+mode+' world=' in x)
                print(v,line,flush=True)
                return tuple(map(int,re.search(r'chunks=(\d+) decisions=(\d+) blocks=(\d+) unloaded=(\d+) failed=(\d+) remaining=(\d+)',line).groups()))
            if phase=='first':
                assert test('genold')[:3]==(0,0,0)
                cmd('shepherd retrogen preview world -400 -400 0','No enabled ore generation rules')
                change(sample.replace('chance: 1\n','chance: 0\n'),'Published')
                assert test('genzero')[:3]==(1,0,0)
                change(sample,'Published')
                cmd('shepherd retrogen apply world -400 -400 9','radius 0..8')
                assert retro('apply','-12000 -12000 1')==(0,0,0,9,0,0)
                assert retro('apply','-401 -400 0')==(0,0,0,0,0,0)
                assert test('genzero')[:3]==(1,0,0)
                before=retro('preview')
                assert before[2]>0 and before==(1,1,before[2],0,0,0)
                assert test('genold')[:3]==(0,0,0)
                assert retro('apply')==before
                original=test('genold')
                assert original[:3]==(1,before[2],0)
                change(sample.replace('version: 3','version: 4'),'Published')
            assert test('genold')==original
            assert retro('apply')==(0,0,0,0,0,0)
            assert test('genold')==original
    finally:
        if server.poll() is None:
            send('stop')
            server.wait(timeout=90)
    assert server.returncode==0 and 'Shepherd stopped' in text() and ' ERROR]' not in text(),log
    print(v,phase,'PASS',flush=True)
