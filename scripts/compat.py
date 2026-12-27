"""Exercise A02, A04, A05 and A08 with a local client, live workstations and an interrupted reload."""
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
def wait(token,pos=0,timeout=25):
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
def click(action):
    send(action,'input')
    time.sleep(.4)
def mine():
    cmd('ore','mode=ore')
    time.sleep(.5)
    pos=len(text())
    click('place')
    wait('PROBE placed ',pos)
    cmd('pick','mode=pick')
    time.sleep(.6)
    pos=len(text())
    click('start')
    time.sleep(1.0)
    click('finish')
    return wait('PROBE broken ',pos)
def check_trade(custom):
    prefix='' if custom else 'normal'
    cmd(prefix+'trade','merchant open')
    time.sleep(.5)
    pos=len(text())
    click('trade')
    wait('trade clicked cancelled='+str(custom).lower(),pos)
    cmd(prefix+'paid',prefix+'paid OK')
for phase in ['first','restart']:
    old=set(base.glob('run-*.log'))
    server=sp.Popen([sys.executable,root/'scripts/ore_probe.py',base,str(v),'compat'],cwd=root)
    bot=None
    try:
        for _ in range(600):
            log=next(iter(set(base.glob('run-*.log'))-old),None)
            if log: break
            if server.poll() is not None: raise RuntimeError('server exit')
            time.sleep(.1)
        wait('Done (',timeout=90)
        wait('Shepherd ready')
        bot=sp.Popen(['node',root/'scripts/fixture/compat.cjs',str(25800+v)],cwd=base,
                     stdout=(base/(phase+'.client')).open('wb'),stderr=sp.STDOUT)
        wait('PROBE ready ',timeout=60)
        time.sleep(.9)
        if phase=='first':
            cmd('seed','seed OK')
            original=cfg.read_text(encoding='utf8')
            assert 'loot id=ll:malachite amount=1' in mine()
            candidate=original.replace('"<green>孔雀石</green>"','"Revised"').replace('model: ll:malachite\n','model: ll:lignite\n')
            candidate=re.sub(r'    lore: .*','    lore: ["new lore"]',candidate).replace('  lignite:', '  lignite:\n    enabled: false')
            candidate+="""
  sulfur:
    name: Sulfur
    carrier: minecraft:prismarine_crystals
    model: ll:lignite
limits:
  give-max: 64
  refresh-slots-per-tick: 5
ores:
  malachite_ore:
    placement-item: ll:malachite_ore
    worlds:
      world:
        y: [-32, 64]
    mining:
      hardness: 3.0
      drops:
        - {item: "ll:malachite", chance: 0.0, count: 1}
"""
            changed=candidate.replace('Revised','Rejected').replace('hardness: 3.0','hardness: 4.0')
            change(changed,'Preview','shepherd check')
            cmd('shepherd give ProbeBot ll:sulfur 1','Unknown or disabled')
            before=confirmed.read_bytes()
            pos=len(text())
            change(changed,'Validated candidate #')
            cfg.write_text(candidate,encoding='utf8')
            send('shepherd reload')
            wait('Shepherd busy',pos)
            wait('config.yml changed, retry',pos)
            assert before==confirmed.read_bytes()
            print(v,'concurrent rejection OK',flush=True)
            pos=len(text())
            change(candidate,'Validated candidate #')
            send('bump')
            wait('Retrying registry conflict',pos)
            wait('Published',pos)
            time.sleep(1.1)
            cmd('verify','identity OK')
            cmd('shepherd give ProbeBot ll:sulfur 1','received 1 ll:sulfur')
            cmd('shepherd give ProbeBot ll:lignite 1','Unknown or disabled')
            cmd('shepherd give ProbeBot ll:malachite 65','1..64')
            assert 'loot id=' not in mine()
            saved=confirmed.read_bytes()
            for oldstr,newstr,why in [('y: [-32, 64]','y: [-65, 64]','.world.y'),
                    ('chance: 0.0','chance: .nan','.chance'),('count: 1','count: [4, 2]','.count'),
                    ('item: "ll:malachite"','item: "ll:missing"','.item unknown'),
                    ('item: "ll:malachite"','item: "ll:malachite_ore"','.item unknown'),
                    ('model: ll:lignite','model: ll:missing','.model missing'),
                    ('prismarine_crystals','charcoal','migration required'),
                    ('  sulfur:', '  malachite:','duplicate key')]:
                change(changed.replace(oldstr,newstr),why)
                assert confirmed.read_bytes()==saved and not pending.exists()
            # Reuse the disabled key itself, leaving all other carriers untouched.
            wrong=changed.replace('enabled: false','enabled: true').replace(
                '  lignite:\n    enabled: true\n    carrier: minecraft:prismarine_crystals',
                '  lignite:\n    enabled: true\n    carrier: minecraft:charcoal')
            change(wrong,'items.lignite.carrier expected')
            assert saved==confirmed.read_bytes()
            # In the disposable fixture only, occupy the target with a directory to force commit failure.
            backup=confirmed.with_suffix('.backup')
            confirmed.rename(backup)
            confirmed.mkdir()
            try:
                failure=change(changed,'config.yml:')
                assert ('pending.yml' in failure or 'confirmed.yml' in failure) and 'Published' not in failure
            finally:
                confirmed.rmdir()
                backup.rename(confirmed)
            assert not pending.exists()
            cmd('version','version name=Revised hardness=3.0')
            cmd('verify','identity OK')
            print(v,'disk rollback OK',flush=True)
            cmd('craft','craft OK')
            cmd('auto','machines OK')
            check_trade(True)
            check_trade(False)
            print(v,'isolation OK',flush=True)
        else:
            wait('Recovered confirmed.yml')
            assert len(list(cfg.parent.glob('interrupted-*.yml')))==1 and not pending.exists()
            assert confirmed.read_bytes()==saved
            cmd('verify','identity OK')
            cmd('chest','chest OK')
            cmd('version','version name=Revised hardness=3.0')
            cmd('shepherd give ProbeBot ll:lignite 1','Unknown or disabled')
            enabled=candidate.replace('enabled: false','enabled: true').replace('chance: 0.0','chance: 1.0')
            change(enabled,'Published')
            cmd('shepherd give ProbeBot ll:lignite 1','received 1 ll:lignite')
            assert 'loot id=ll:malachite amount=1' in mine()
            change(enabled.replace('hardness: 3.0','hardness: 4.0'),'Published')
            cmd('version','version name=Revised hardness=4.0')
            change(enabled.replace('ll:malachite", chance','minecraft:flint", chance'),'Preview','shepherd check')
            change((root/'docs/shepherd-v2/examples/p02.yml').read_text(encoding='utf8'),'Preview','shepherd check')
            cmd('version','version name=Revised hardness=4.0')
            print(v,'restart, chest, sample and drop rates OK',flush=True)
    finally:
        if bot and bot.poll() is None:
            send('stop','input')
            bot.wait(timeout=10)
        if server.poll() is None:
            send('stop')
            server.wait(timeout=90)
    assert server.returncode==0 and 'Shepherd stopped' in text() and ' ERROR]' not in text(),log
    if phase=='first': pending.write_text(changed,encoding='utf8')
    print(v,phase,'PASS',flush=True)
