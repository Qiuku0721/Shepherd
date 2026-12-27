"""Run the P04 settlement scenario in a fresh local world. Both clients use the normal protocol."""
from pathlib import Path
import subprocess as sp
import sys,time
base=Path(sys.argv[1]).resolve()
v=int(sys.argv[2])
if base.exists() or base.parent!=Path('.p01').resolve(): raise ValueError('Use a new .p01 directory')
with sp.Popen([sys.executable,'scripts/ore_probe.py',base,str(v)]) as server:
    try:
        for _ in range(500):
            if server.poll() is not None: raise RuntimeError('Server exited')
            if any('Done (' in f.read_text(errors='replace') for f in base.glob('run-*.log')): break
            time.sleep(.2)
        else: raise TimeoutError('Startup')
        sp.run(['node','scripts/fixture/ore.cjs',base,'p04'],check=True,timeout=240)
    finally:
        if server.poll() is None:
            (base/'control').write_text('stop')
            server.wait(timeout=100)
    log=next(base.glob('run-*.log')).read_text(errors='replace')
    assert server.returncode==0 and 'Shepherd stopped' in log and ' ERROR]' not in log
    print('clean shutdown',v)
