"""Run P03 on a new local fixture, including graceful stop during pre-generation."""
import sys,time,subprocess as sp,re
from pathlib import Path
root=Path(__file__).resolve().parents[1]
base=Path(sys.argv[1]).resolve()
v=int(sys.argv[2])
assert base.parent==root/'.p01' and not base.exists() and v in (21,25)
cfg=base/'plugins/Shepherd/config.yml'
confirmed=cfg.with_name('confirmed.yml')
pending=cfg.with_name('pending.yml')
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
for phase in ['first','restart']:
    old=set(base.glob('run-*.log'))
    server=sp.Popen([sys.executable,root/'scripts/ore_probe.py',base,str(v),'retrogen'],cwd=root)
    bot=None
    try:
        for _ in range(600):
            log=next(iter(set(base.glob('run-*.log'))-old),None)
            if log: break
            if server.poll() is not None: raise RuntimeError('server exit')
            time.sleep(.1)
        wait('Done (',timeout=90)
        wait('Shepherd ready')
        time.sleep(1)
        if phase=='first':
            assert test('genold')[:3]==(0,0,0)
            change(sample.replace('[minecraft:stone, minecraft:deepslate]','[]'),'.replace requires')
            change(sample.replace('[2, 4]','[100, 101]'),'exceeds 256')
            change(sample.replace('chance: 1\n','chance: 0\n'),'Published')
            assert test('genzero')[:3]==(1,0,0)
            change(sample,'Published')
            assert test('genold')[:3]==(0,0,0)
            assert test('gennet')[:3]==(0,0,0)
            nether=sample.replace('    mining:',"""      world_nether:
        enabled: true
        y: [30, 30]
        version: 3
        chance: 1
        veins: 3
        size: 6
        replace: [minecraft:netherrack, minecraft:basalt, minecraft:blackstone]
    mining:""")
            change(nether,'Published')
            assert test('gennet')[:3]==(0,0,0)
            assert test('gennetnew')[0]==1
            change(sample,'Published')
            baseline=test('genbulk',144)
            assert baseline[0]==144 and baseline[1]>0 and baseline[2]==0
            change(sample.replace('  malachite_ore:\n    carrier','  malachite_ore:\n    enabled: false\n    carrier'),'Published')
            assert test('genoff')[:3]==(0,0,0)
            change(sample,'Published')
            assert test('genoff')[:3]==(0,0,0)
            assert test('genbulk',144)==baseline
            assert test('genzero')[:3]==(1,0,0)
            bot=sp.Popen(['node',root/'scripts/fixture/compat.cjs',str(25800+v)],cwd=base,
                         stdout=(base/'mix.client').open('wb'),stderr=sp.STDOUT)
            wait('PROBE ready ',timeout=60)
            time.sleep(.8)
            mixed=cmd('genmix','P03 mixed OK')
            placed=re.search(r'placed=BlockIdentity.*instanceId=([a-f0-9-]+)',mixed).group(1)
            send('stop','input')
            bot.wait(timeout=10)
            cmd('genstop','P03 genstop done=5 ')
        else:
            assert test('genbulk',144)==baseline
            assert test('genold')[:3]==(0,0,0)
            assert test('genzero')[:3]==(1,0,0)
            assert test('genoff')[:3]==(0,0,0)
            assert test('gennetnew')[0]==1
            assert placed in cmd('genrestore','P03 restored mixed')
            result=test('gencheck',400)
            assert result[0]>=5 and result[0]+result[4]==400 and result[2]==0
    finally:
        if bot and bot.poll() is None:
            send('stop','input')
            bot.wait(timeout=10)
        if server.poll() is None:
            send('stop')
            server.wait(timeout=90)
    assert server.returncode==0 and 'Shepherd stopped' in text() and ' ERROR]' not in text(),log

    print(v,phase,'PASS',flush=True)
