"""Measure one visible wall on an isolated server. Run only one benchmark client at once."""
from pathlib import Path
import sys,subprocess as sp,time,re,statistics,json
base=Path(sys.argv[1]).resolve()
v=int(sys.argv[2])
if base.exists() or base.parent!=Path('.p01').resolve() or v not in (21,25): raise ValueError('Fresh fixture required')
client=Path('.p01/realclient')
assert not (client/'input.txt').exists()
game=None
server=sp.Popen([sys.executable,'scripts/ore_probe.py',base,str(v)])
def wait(fn,timeout=60):
    for _ in range(timeout*10):
        result=fn()
        if result: return result
        if server.poll() is not None or (game and game.poll() is not None): break
        time.sleep(.1)
    raise TimeoutError(fn)
def send(path,cmd):
    wait(lambda:not path.exists(),5)
    temp=path.with_suffix('.tmp')
    temp.write_text(cmd)
    temp.replace(path)
    wait(lambda:not path.exists(),5)
def read():
    return log.read_text(encoding='utf8',errors='replace')
def frames():
    return (client/'logs/latest.log').read_text(encoding='utf8',errors='replace')
try:
    log=wait(lambda:next(base.glob('run-*.log'),None))
    wait(lambda:'Done (' in read())
    game=sp.Popen([sys.executable,'scripts/fixture/client.py',str(25800+v),'--load'])
    wait(lambda:'PROBE ready ' in read(),90)
    time.sleep(6)
    results=[]
    for stage in ('load0','load256','load1024','load2048','seal','window','open','far','back','drain'):
        transition=stage in ('seal','window','open','far','back')
        send(base/'control',stage)
        def event(kind):
            data=read()
            if ' ERROR]' in data: raise RuntimeError(data[-1300:])
            return re.search('STRESS '+kind+' '+stage+' (.*)',data)
        count=wait(lambda:event('sample'))[1]
        print(stage,count,flush=True)
        info=dict(re.findall(r'(\w+)=(\d+)',count))
        goal=int(info['desired'])
        assert int(info['views'])==int(info['tracked'])==goal and int(info['peak'])<=8
        if stage in ('open','back'): assert int(info['peak'])>0 and goal==full
        if stage=='load2048': full=goal
        if stage=='window': assert goal==1
        offset=len(frames())
        if stage in ('load0','load2048','seal','window','back'):
            send(client/'input.txt',f'shot-wall-{base.name.lower()}-{stage}')
        if transition:
            wait(lambda:len(re.findall(r'LOAD fps=\d+ views='+str(goal)+r' limit=NONE',frames()[offset:]))>=2,8)
            results.append(dict(stage=stage,jvm=v,**info,client=goal))
            continue
        result=wait(lambda:event('result'))[1]
        records=re.findall(r'LOAD fps=(\d+) views=(\d+) limit=(\w+)',frames()[offset:])
        assert records and all(limit=='NONE' for f,c,limit in records), records
        samples=[(int(f),int(c)) for f,c,limit in records]
        fps=[f for f,c in samples if c==goal and f>0]
        print(result,samples,flush=True)
        assert len(fps)>=7 and f'tracked={goal}' in count
        values=dict(re.findall(r'(\w+)=([0-9.]+)',' '.join([count,result,event('built')[1]])))
        results.append(dict(stage=stage,jvm=v,**values,samples=samples,limit='NONE',medianFps=statistics.median(fps),minFps=min(fps)))
        (base/'metrics.json').write_text(json.dumps(results,indent=2))
finally:
    if game and game.poll() is None:
        (client/'input.txt').write_text('stop')
        game.wait(timeout=35)
    if server.poll() is None:
        (base/'control').write_text('stop')
        server.wait(timeout=90)
assert 'Shepherd stopped' in read() and ' ERROR]' not in read() and server.returncode==0
print('PASS',v)
