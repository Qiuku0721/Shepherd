"""Requires nbtlib. Uses a dedicated local Fabric game directory and its test-only input mod."""
from pathlib import Path
import subprocess as sp, sys, time, io, zipfile, http.server, threading

base = Path(sys.argv[1]).resolve()
v = int(sys.argv[2])
client = Path('.p01/realclient')
assert base.parent == Path('.p01').resolve() and not base.exists() and v in (21,25)
assert not (client/'input.txt').exists()
import nbtlib
servers=client/"servers.dat"
before=servers.read_bytes()
listing=nbtlib.load(servers)
for entry in listing["servers"]:
    if entry["ip"]==f"127.0.0.1:{25800+v}": entry["acceptTextures"]=nbtlib.Byte(1)
other=io.BytesIO()
with zipfile.ZipFile(other,"w") as z:
    z.writestr("pack.mcmeta",'{"pack":{"description":"Coexistence","min_format":[75,0],"max_format":[75,0]}}')
    z.writestr("assets/other/lang/en_us.json",'{"other.loaded":"Other"}')
class Other(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(200)
        self.end_headers()
        self.wfile.write(other.getvalue())
http=http.server.ThreadingHTTPServer(("127.0.0.1",25982),Other)
threading.Thread(target=http.serve_forever,daemon=True).start()
listing.save()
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
    data=base/'plugins/Shepherd'
    cfg=data/'pack.yml'
    cfg.write_text(cfg.read_text(encoding='utf8').replace('strategy: delayed','strategy: immediate'),encoding='utf8')
    command(base/'control','shepherd pack generate')
    wait_for(lambda:'Pack generated' in read() or 'Pack rejected' in read())
    print(read()[-500:])
    pack=next((base/'plugins/Shepherd/releases').glob('*.zip'))
    command(base/'control','shepherd pack publish')
    wait_for(lambda:'Pack published' in read())
    game=sp.Popen([sys.executable,'scripts/fixture/client.py',str(25800+v),'--pack',pack,'--remote-pack'])
    wait_for(lambda:'PROBE ready ' in read(),90)
    for _ in range(24):
        time.sleep(1)
        command(base/"control","shepherd pack status")
        if "loaded=1" in read(): break
    assert "loaded=1" in read(),read()[-800:]
    time.sleep(3)
    mode('packother')
    def resources():
        return [line for line in (client/'logs/latest.log').read_text(encoding='utf8',errors='ignore').splitlines() if 'Reloading ResourceManager:' in line]
    def both():
        return resources()[-1].count('server/')==2 and '00000000-0000-0001-0000-000000000001' in resources()[-1]
    wait_for(both)
    time.sleep(3)
    mode('ore')
    input_key('use')
    wait_for(lambda:'views=1 model=[ll:malachite_ore]' in read())
    time.sleep(1)
    mode('packneighbor')
    mode('ore')
    screenshot('placed')
    for action in ['packgem','packcoal','packdrop']:
        mode(action)
        time.sleep(1)
        screenshot(action)
    (data/'pack/malachite.png').write_bytes((data/'pack/lignite.png').read_bytes())
    for action in ['generate','publish','rollback']:
        pos=len(read())
        command(base/'control','shepherd pack '+action)
        if action=='generate':
            wait_for(lambda:'Pack generated' in read()[pos:])
            continue
        wait_for(lambda:'Pack published' in read()[pos:])
        for _ in range(25):
            time.sleep(1)
            command(base/'control','shepherd pack status')
            if 'loaded=1' in read()[pos:]: break
        assert 'loaded=1' in read()[pos:]
        time.sleep(10)
        wait_for(both)
        screenshot(action)
    (base/'resources.txt').write_text('\n'.join(resources()),encoding='utf8')
    print('visual OK',v,flush=True)
finally:
    http.shutdown()
    http.server_close()
    if game and game.poll() is None:
        (client/'input.txt').write_text('stop')
        game.wait(timeout=30)
    servers.write_bytes(before)
    if server.poll() is None:
        (base/'control').write_text('stop')
        server.wait(timeout=90)
    assert server.returncode==0
