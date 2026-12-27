"""Run after ore_regression.py. Uses a dedicated local Fabric game directory and its test-only input mod."""
from pathlib import Path
import re, subprocess as sp, sys, time

base = Path(sys.argv[1]).resolve()
v = int(sys.argv[2])
client = Path('.p01/realclient')
assert base.parent == Path('.p01').resolve() and (base/'.ore-probe').read_text() == str(v)
assert (base/'placed.txt').exists() and not (client/'input.txt').exists()
previous = set(base.glob('run-*.log'))
server = sp.Popen([sys.executable,'scripts/ore_probe.py',base,str(v)])
game = None

def wait_for(check, seconds=20):
    for _ in range(int(seconds*20)):
        result = check()
        if result: return result
        if server.poll() is not None or (game and game.poll() is not None): break
        time.sleep(.05)
    raise TimeoutError('Check server and client logs')

def read():
    return log.read_bytes().decode('utf8',errors='ignore')

def command(file, action):
    wait_for(lambda:not file.exists(),5)
    pending=file.with_suffix('.pending')
    pending.write_text(action)
    pending.replace(file)
    wait_for(lambda:not file.exists(),5)

def mode(action):
    pos=len(read())
    command(base/'control',action)
    wait_for(lambda:'mode='+action+' ' in read()[pos:])
    time.sleep(.55)

def input_key(action):
    command(client/'input.txt',action)

def screenshot(name):
    name=f'shot-{v}-{run}-{name}'
    input_key(name)
    wait_for(lambda:(client/'screenshots'/(name+'.png')).exists())
    print(name,flush=True)

try:
    log=wait_for(lambda:next(iter(set(base.glob('run-*.log'))-previous),None),60)
    run=log.stem.split('-')[-1]
    wait_for(lambda:'Done (' in read(),90)
    game=sp.Popen([sys.executable,'scripts/fixture/client.py',str(25800+v),
                   '--pack', 'build/libs/Shepherd-P05.zip'])
    wait_for(lambda:'PROBE ready ' in read(),90)
    assert 'views=1 model=[ll:malachite_ore]' in read()
    time.sleep(4)
    screenshot('placed')
    for action in ['axe','wood','gold']:
        mode(action)
        pos=len(read())
        input_key('hit-4')
        time.sleep(.7)
        trace=read()[pos:]
        assert 'start cancelled=true' in trace and 'damage=' not in trace and 'break cancelled=false' not in trace, trace
    mode('pick')
    pos=len(read())
    input_key('hit-15')
    time.sleep(.50)
    screenshot('cracks')
    wait_for(lambda:'PROBE abort ' in read()[pos:])
    time.sleep(1.6)
    assert 'damage=' not in read()[pos:] and 'break cancelled=false' not in read()[pos:]
    screenshot('aborted')
    mode('fatigue')
    pos=len(read())
    input_key('hit-27')
    time.sleep(2)
    trace=read()[pos:]
    assert 'progress=0.01333' in trace and 'abort ' in trace and 'damage=' not in trace, trace
    mode('pick')
    pos=len(read())
    input_key('hit-34')
    time.sleep(2.5)
    trace=read()[pos:]
    print(trace,flush=True)
    start=int(re.search(r'start cancelled=false .*? tick=(\d+) hand=STONE_PICKAXE',trace)[1])
    result=re.search(r'break cancelled=false .*? tick=(\d+) hand=STONE_PICKAXE',trace)
    assert result, trace
    end=int(result[1])
    print('elapsed',end-start,'inclusive',end-start+1,flush=True)
    assert 'progress=0.04444' in trace and 21<=end-start<=26
    assert trace.count('damage=1 ')==1 and trace.count('loot id=ll:malachite amount=1')==1 and 'wear=1 views=0' in trace
    mode('ore')
    pos=len(read())
    input_key('use')
    wait_for(lambda:'views=1 model=[ll:malachite_ore]' in read()[pos:])
    (base/'placed.txt').write_text(re.search(r'PROBE placed .* uuid=([0-9a-f-]{36})',read()[pos:])[1])
    mode('pick')
    input_key('hit-40')
    time.sleep(.30)
    mode('turn')
    time.sleep(2)
    assert 'break cancelled=false' not in read()[pos:]
    mode('pick')
    screenshot('restored')
    print('client OK',v,flush=True)
finally:
    if game and game.poll() is None:
        (client/'input.txt').write_text('stop')
        game.wait(timeout=30)
    if server.poll() is None:
        (base/'control').write_text('stop')
        server.wait(timeout=90)
    assert server.returncode==0
