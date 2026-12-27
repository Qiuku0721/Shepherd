"""Run against disposable P01 copies. Set NODE_PATH to the P01 protocol modules."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import csv, zipfile, json, shutil, subprocess as sp, sys, time, hashlib

root = Path(__file__).resolve().parents[1]
out = Path(sys.argv[1]).resolve()
out.mkdir()
jar = root/'build/libs/Shepherd-0.1.0-SNAPSHOT.jar'
print(hashlib.sha256(jar.read_bytes()).hexdigest(),flush=True)

with zipfile.ZipFile(jar) as plugin:
    rows=list(csv.DictReader(plugin.read('minerals.psv').decode('utf8').splitlines(),delimiter='|'))
    assert len({r['row'] for r in rows})==64 and len({r['id'] for r in rows})==65
    assert not {'ll:gear','ll:tungsten_drill','ll:auto_miner','ll:titanium_pickaxe'} & {r['id'] for r in rows}
with zipfile.ZipFile(root/'build/libs/Shepherd-P02-items.zip') as pack:
    assert {p for p in pack.namelist() if p.startswith('assets/ll/items/')}=={
        'assets/ll/items/'+key+'.json' for key in ('malachite','malachite_ore','lignite')}
    assert all(not any(k in p for k in ('gear','drill','auto_miner','pickaxe')) for p in pack.namelist())
print('catalog and resources OK',flush=True)

def run(v):
    java = Path.home()/'.jdks'/('ms-21.0.11' if v==21 else 'ms-25.0.4.1')/'bin/java.exe'
    template = root/'.p01/final'/str(v)
    base = out/str(v)
    base.mkdir()
    for name in ('cache','versions','libraries'):
        shutil.copytree(template/name,base/name)
    for name in ('server.jar','server.properties','eula.txt','ops.json'):
        shutil.copy(template/name,base)
    assert 'server-ip=127.0.0.1' in (base/'server.properties').read_text().splitlines()
    for name in ('world','world_nether','world_the_end'):
        shutil.copytree(template/'backup'/name,base/name)
    (base/'tmp').mkdir()
    plugins = base/'plugins'
    plugins.mkdir()
    shutil.copy(root/'.p01/identity/build/libs/Foundry-0.0.1.4-SNAPSHOT.jar', plugins/'Foundry.jar')
    shutil.copy(jar,plugins/'Shepherd.jar')
    cfg = plugins/'Shepherd/config.yml'
    if v == 25:
        cfg.parent.mkdir()
        shutil.copy(template/'plugins/Shepherd/config.yml',cfg)
    for phase in ('first','restart'):
        log = base/(phase+'.log')
        with log.open('wb') as stream, sp.Popen([java,f'-Djava.io.tmpdir={base/"tmp"}',
                '-XX:ActiveProcessorCount=4','-Xmx1600M','-jar','server.jar','--nogui'],
                cwd=base,stdin=sp.PIPE,stdout=stream,stderr=sp.STDOUT) as server:
            def wait(token,offset=0):
                for _ in range(500 if not offset else 65):
                    if token in log.read_bytes()[offset:].decode('utf8','replace'): return
                    if server.poll() is not None: break
                    time.sleep(.15)
                raise AssertionError((log,token))
            def cmd(line,expected):
                pos=log.stat().st_size
                server.stdin.write((line+'\n').encode())
                server.stdin.flush()
                wait(expected,pos)
            bot=None
            try:
                wait('Done (')
                wait('Shepherd ready',1)
                if phase=='first':
                    bot=sp.Popen(['node',root/'scripts/fixture/p02.cjs',str(25800+v)],
                                 stdout=(base/'client.log').open('wb'),stderr=sp.STDOUT)
                    wait('P01Miner joined',1)
                    wait('P01Admin joined',1)
                    wait('P01Guarded joined',1)
                    time.sleep(1.5)
                    assert 'No permission' in (base/'client.log').read_text(encoding='utf8')
                    cmd('shepherd give @a ll:malachite 64','P01Miner received 64')
                    cmd('shepherd give P01Miner ll:lignite 1','received 1 ll:lignite')
                    cmd('shepherd give P01Miner ll:malachite_ore 1','received 1 ll:malachite_ore')
                    cmd('shepherd give P01Miner ll:malachite 4096','insufficient space')
                    slots = {}
                    for line in (base/'client.log').read_text(encoding='utf8').splitlines():
                        if not line.startswith('P01Miner {'): continue
                        packet = json.loads(line.split(' ',1)[1])
                        if 'slot' not in packet: continue
                        item = packet['item']
                        if not item['itemCount']: continue
                        data = {c['type']: c['data'] for c in item['components']}
                        tags = data['custom_data']['value']['PublicBukkitValues']['value']
                        assert tags['ll:schema']['value']==2
                        key = tags['foundry:item_id']['value']
                        assert key==data['item_model']
                        slots[packet['slot']] = (key,item['itemCount'],item['itemId'])
                    assert len(slots)==3 and slots[36][2]==slots[37][2], slots
                    assert [slots[n][:2] for n in (36,37,38)] == [('ll:malachite',64),('ll:lignite',1),('ll:malachite_ore',1)]
                    assert 'P01Admin received 2 ll:lignite' in (base/'client.log').read_text(encoding='utf8')
                    admin_packets=[json.loads(line.split(' ',1)[1]) for line in
                        (base/'client.log').read_text(encoding='utf8').splitlines() if line.startswith('P01Admin {')]
                    assert any(p.get('item',{}).get('itemCount')==3 and p['item']['itemId']==slots[36][2]
                        and not p['item'].get('components') for p in admin_packets), 'vanilla give missing'
                    print(v,'vanilla give OK',flush=True)
                    cmd('shepherd give P01Guarded ll:malachite 2240', 'P01Guarded received 2240')
                    pos=log.stat().st_size
                    cmd('shepherd give @a ll:lignite 1','P01Guarded insufficient space')
                    for name in ('P01Admin','P01Miner'):
                        wait(name+' received 1 ll:lignite',pos)
                    for n in ('0','-1','4097'):
                        cmd('shepherd give P01Miner ll:malachite '+n,'1..4096')
                    cmd('shepherd give @z ll:malachite 1','Invalid or offline')
                    current=cfg.read_text(encoding='utf8')
                    def change(text,expected,action='reload'):
                        cfg.write_text(text,encoding='utf8')
                        cmd('shepherd '+action,expected)
                    for key in ('gear','tungsten_drill','auto_miner','titanium_pickaxe'):
                        cmd('shepherd give P01Miner ll:'+key+' 1','Unknown or disabled')
                    cmd('shepherd give P01Miner ll:sulfur 1','received 1 ll:sulfur')
                    change(current.replace('model: ll:lignite','model: ll:missing'),'.model missing')
                    change(current.replace('lignite:', 'malachite:'),'duplicate key')
                    change(current.replace('prismarine_crystals','charcoal'),'migration required')
                    next_cfg=current.replace('  lignite:', '  fresh_mineral:').replace('孔雀石','测试孔雀石')
                    change(next_cfg,'ll:fresh_mineral=added','check')
                    cmd('shepherd give P01Miner ll:fresh_mineral 1','Unknown or disabled')
                    change(next_cfg,'Published')
                    cmd('shepherd give P01Miner ll:fresh_mineral 1','received 1 ll:fresh_mineral')
                    cmd('shepherd give P01Miner ll:lignite 1','Unknown or disabled')
                    change('schema: 0','Expected schema')
                    cmd('shepherd give P01Miner ll:malachite 1','received 1 ll:malachite')
                else:
                    wait('ll:lignite=disabled',1)
                    wait('ll:fresh_mineral=added',1)
                    cmd('shepherd check','Expected schema')
            finally:
                if bot: bot.terminate(); bot.wait()
                if server.poll() is None:
                    server.stdin.write(b'stop\n')
                    server.stdin.flush()
                    try: server.wait(timeout=60)
                    except sp.TimeoutExpired: server.kill()
            assert server.returncode==0 and 'Shepherd stopped' in log.read_text(errors='ignore')
            assert ' ERROR]' not in log.read_text(errors='ignore'),log
            print(v,phase,'OK',flush=True)

with ThreadPoolExecutor(2) as pool:
    list(pool.map(run,(21,25)))
