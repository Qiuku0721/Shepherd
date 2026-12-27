"""Run place, cancel, abort, break, replace and restart checks on a fresh world."""
from pathlib import Path
import subprocess as sp
import sys
import time

base=Path(sys.argv[1]).resolve()
v=int(sys.argv[2])
if base.exists():
    raise ValueError('Choose a fresh directory')
for phase in ('first','restart'):
    with sp.Popen([sys.executable,'scripts/ore_probe.py',base,str(v)]) as process:
        try:
            for _ in range(450):
                if process.poll() is not None:
                    raise RuntimeError('Fixture exited early')
                logs=sorted(base.glob('run-*.log'))
                if len(logs)==(1 if phase=='first' else 2) and 'Done (' in logs[-1].read_text(errors='replace'):
                    break
                time.sleep(.2)
            else:
                raise TimeoutError('Folia startup')
            sp.run(['node','scripts/fixture/ore.cjs',base],check=True,timeout=90)
        finally:
            if process.poll() is None and (base/'.ore-probe').is_file():
                (base/'control').write_text('stop')
                process.wait(timeout=100)
        assert process.returncode==0
        text=logs[-1].read_text(errors='replace')
        assert 'Shepherd stopped' in text and ' ERROR]' not in text
        print(v,phase,'OK',flush=True)
