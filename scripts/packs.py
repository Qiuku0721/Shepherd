"""Local Folia pack lifecycle. Requires the same NODE_PATH and isolated templates as compat.py."""
from pathlib import Path
import sys, subprocess as sp, time, json, re, hashlib, zipfile, threading, urllib.request, http.server

root = Path(__file__).resolve().parents[1]
base = Path(sys.argv[1]).resolve()
v = int(sys.argv[2])
assert base.parent == root/'.p01' and not base.exists() and v in (21,25)
data = base/'plugins/Shepherd'
out = data/'releases'
cfg = data/'pack.yml'
port = 25900+v
bot = None
def wait(fn, seconds=8):
    for _ in range(20*seconds):
        if result:=fn(): return result
        time.sleep(.05)
    raise AssertionError((log.read_bytes().decode('utf8','replace')[-1300:],client()[-600:]))
def read(): return log.read_bytes().decode('utf8','replace')
def send(action, file='control'):
    path=base/file
    wait(lambda:not path.exists())
    tmp=path.with_suffix('.tmp')
    tmp.write_text(action)
    tmp.replace(path)
def cmd(action, expected):
    n=len(read())
    send(action)
    return wait(lambda: next((line for line in read()[n:].splitlines() if expected in line),None),15)
def pack(action,expected=None):
    return cmd('shepherd pack '+action,'Pack '+(expected if expected is not None else action+'ed'))
def status(token):
    time.sleep(.28)
    line=pack('status','')
    assert token in line,line
    print(line,flush=True)
def policy(mode='builtin',strategy='immediate',required=False,timeout=10):
    text=original.replace('25980',str(port)).replace('mode: builtin','mode: '+mode).replace('strategy: delayed','strategy: '+strategy)
    if mode=='external': text=text.replace(str(port)+'/{sha1}',str(port+10)+'/{sha1}')
    for k,val in [('required',str(required).lower()),('combat-seconds',4),('delay-seconds',1),('timeout-seconds',timeout),
                  ('retry-seconds',1),('failure-limit',2)]:
        text=re.sub('(?m)^'+k+': .*',k+': '+str(val),text)
    cfg.write_text(text,encoding='utf8')
def publish(expected='published'):
    pack('generate','generated')
    line=pack('publish',expected)
    print(line,flush=True)
    return json.loads((out/'active.json').read_text(encoding='utf8'))['current']['sha1']
def client(): return (base/'client.txt').read_bytes().decode('utf8','replace') if (base/'client.txt').exists() else ''
def adds(): return re.findall(r'ADD ([\w-]+) (\w+) (\w+)',client())
def connect():
    global bot
    pos=len(read())
    bot=sp.Popen(['node',root/'scripts/fixture/compat.cjs',str(25800+v)],cwd=base,
                  stdout=(base/'client.txt').open('ab'),stderr=sp.STDOUT)
    wait(lambda:'PROBE ready ' in read()[pos:],40)
def request(sha,forced=False):
    global seen
    wait(lambda:len(adds())>seen)
    uuid,h,flag=adds()[seen]
    seen+=1
    assert (h,flag)==(sha,str(forced).lower()),client()
    return uuid
def ack(uid,code=0):
    send(f'ack {uid} {code}','input')
    time.sleep(.17)
def quiet(t=.6):
    time.sleep(t)
    assert len(adds())==seen,client()
def start():
    global server,log
    old=set(base.glob('run*log'))
    server=sp.Popen([sys.executable,root/'scripts/ore_probe.py',base,str(v)],cwd=root)
    log=wait(lambda:next(iter(set(base.glob('run*log'))-old),None),60)
    wait(lambda:'Done (' in read(),90)
    assert 'Shepherd ready' in read()
def stop():
    if bot and bot.poll() is None:
        send('stop','input')
        bot.wait(timeout=10)
    if server.poll() is None:
        send('stop')
        assert server.wait(timeout=90)==0
    assert 'Shepherd stopped' in read() and ' ERROR]' not in read(),read()[-1600:]
seen=0
class Static(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        path=out/self.path.lstrip('/')
        if not re.fullmatch(r'/[a-f0-9]{40}[.]zip',self.path) or not path.is_file():
            self.send_error(404)
            return
        self.send_response(200)
        self.end_headers()
        self.wfile.write(b'bad' if broken else path.read_bytes())
broken=False
http=http.server.ThreadingHTTPServer(('127.0.0.1',port+10),Static)
threading.Thread(target=http.serve_forever,daemon=True).start()
try:
    start()
    original=cfg.read_text(encoding='utf8')
    policy()
    pack('check')
    connect()
    a=publish()
    one=request(a)
    ack(one,3)
    status('pending=1')
    ack(one)
    status('loaded=1')
    with zipfile.ZipFile(out/(a+'.zip')) as z:
        assert len(z.namelist())==30 and z.testzip() is None and not any('minecraft/' in n for n in z.namelist())
        assert len(json.loads(z.read('assets/ll/items/malachite_ore.json'))['model']['entries'])==10
    assert hashlib.sha1(urllib.request.urlopen(f'http://127.0.0.1:{port}/{a}.zip').read()).hexdigest()==a
    cmd('ore','mode=ore')
    time.sleep(.5)
    pos=len(read())
    send('place','input')
    wait(lambda:'PROBE placed ' in read()[pos:])
    def inspect():
        line=cmd('packinspect','PROBE packinspect')
        assert 'amount=15 model=ll:malachite_ore' in line and 'uuid=-' not in line,line
        return line.split('packinspect ')[1]
    old=inspect()
    line=cmd("packneighbor","PROBE adjacent")
    assert old.split("uuid=")[1] in line and "views=1 model=[ll:malachite_ore]" in line,line
    ore=inspect()
    print(ore)
    cmd('packother','mode=packother')
    wait(lambda:'00000000-0000-0001-0000-000000000001' in client())
    config=data/'config.yml'
    config.write_text(config.read_text(encoding='utf8').replace('孔雀石','Revised'),encoding='utf8')
    cmd('shepherd reload','Published ')
    publish('unchanged')
    quiet()
    manifest=data/'pack/base.json'
    saved=manifest.read_text()
    manifest.write_text(saved.replace('lignite.json"','malachite.json"'))
    conflict=pack('check','rejected')
    assert 'conflicts with generated' in conflict
    print(conflict)
    manifest.write_text(saved.replace('"version": 1','"version": 2'))
    assert 'version' in pack('check','rejected')
    manifest.write_text(saved)
    png=data/'pack/malachite.png'
    initial=png.read_bytes()
    png.write_bytes(b'bad')
    assert 'malachite.png' in pack('check','rejected')
    png.write_bytes((data/'pack/lignite.png').read_bytes())
    policy('external')

    pack('generate','generated')
    b=json.loads((out/'candidate.json').read_text(encoding='utf8'))['sha1']
    assert a!=b
    (out/(b+'.zip')).write_bytes(b'bad')
    assert 'local ZIP SHA-1 mismatch' in pack('publish','rejected')
    broken=True
    assert publish('rejected')==a
    broken=False
    cfg.write_text(cfg.read_text(encoding='utf8').replace('/{sha1}', '/missing/{sha1}'),encoding='utf8')
    assert publish('rejected')==a
    status('loaded=1')
    policy('external')
    assert publish()==b
    stale=request(b)
    pack('rollback','published')
    current=request(a)
    ack(stale)
    status('pending=1')
    ack(current)
    status('loaded=1')
    assert inspect()==ore
    assert 'POP null' not in client() and 'POP undefined' not in client() and 'POP 00000000-0000-0001' not in client()
    policy('delegated')
    publish()
    pack('sendall','unavailable')
    quiet()
    policy('external','delayed')
    publish()
    quiet(.45)
    ack(request(b))
    status('loaded=1')
    cmd('packcombat','mode=packcombat')
    png.write_bytes(initial)
    policy()
    publish()
    status('combat=1')
    png.write_bytes((data/'pack/lignite.png').read_bytes())
    publish()
    quiet(.7)
    ack(request(b))
    status('loaded=1')
    policy(strategy='login',timeout=2)
    png.write_bytes(initial)
    publish()
    quiet()
    send('stop','input')
    bot.wait(timeout=8)
    connect()
    current=request(a)
    ack(stale)
    status('pending=1')
    ack(current,1)
    status('declined=1')
    pack('sendall','batch')
    quiet()
    send('self','input')
    late=request(a)
    again=request(a)
    ack(late)
    status('pending=1')
    ack(again,2)
    status('failed=1')
    pack('send ProbeBot','request')
    ack(request(a),2)
    ack(request(a),2)
    status('paused=true')
    pack('sendall','unavailable')
    quiet()
    policy(required=True)
    publish()
    first=request(a,True)
    pack('send ProbeBot','request')
    second=request(a,True)
    ack(first,1)
    status('pending=1')
    ack(second,1)
    wait(lambda:'ProbeBot left the game' in read()[read().rindex('PROBE ready '):])
    print('forced decline disconnected')
    stop()
    start()
    status(a)
    connect()
    ack(request(a,True))
    status('loaded=1')
finally:
    stop()
    http.shutdown()
    http.server_close()
print('P05 OK',v)
