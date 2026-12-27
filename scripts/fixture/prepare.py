"""Prepare local protocol accounts and a protection fixture after p01.py."""
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
import os
import shutil
import subprocess as sp
import sys
import time

src = Path(__file__).resolve().parent
test, java21, java25 = map(Path, sys.argv[1:])
classes = test / 'guard'
classes.mkdir()
cp = os.pathsep.join(map(str, (test / '21/libraries').rglob('*.jar')))
sp.run([java21 / 'bin/javac.exe', '-proc:none', '--release', '21', '-cp', cp,
        '-d', classes, src / 'P01Guard.java'], check=True)
shutil.copy(src / 'plugin.yml', classes)
guard = test / 'P01Guard.jar'
sp.run([java21 / 'bin/jar.exe', 'cf', guard, '-C', classes, '.'], check=True)


def prepare(pair):
    jvm, java = pair
    base = test / str(jvm)
    props = (base / 'server.properties').read_text().splitlines()
    assert 'server-ip=127.0.0.1' in props and f'server-port={25800+jvm}' in props
    shutil.copy(guard, base / 'plugins')
    log = base / 'fixture.log'
    with log.open('wb') as out, sp.Popen(
            [java / 'bin/java.exe', f'-Djava.io.tmpdir={base.resolve() / "tmp"}',
             '-XX:ActiveProcessorCount=4', '-Xmx1800M', '-jar',
             'server.jar', '--nogui'], cwd=base, stdin=sp.PIPE, stdout=out, stderr=sp.STDOUT) as p:
        try:
            for _ in range(300):
                if 'Done (' in log.read_text(errors='ignore'):
                    break
                time.sleep(.2)
            else:
                raise RuntimeError(log)
            with (base / 'clients.log').open('wb') as bots:
                sp.run(['node', src / 'clients.cjs', str(25800+jvm)], stdout=bots, stderr=sp.STDOUT,
                       timeout=20, check=True)
            p.stdin.write(b'op P01Admin\n')
            p.stdin.flush()
            time.sleep(2)
            p.communicate(b'stop\n', timeout=60)
        finally:
            if p.poll() is None:
                p.kill()
    data = log.read_text(errors='ignore')
    assert p.returncode == 0 and 'ERROR' not in data and 'Enabling P01Guard' in data
    assert 'P01Admin' in (base / 'ops.json').read_text()
    print(jvm, 'prepared')


with ThreadPoolExecutor(2) as pool:
    list(pool.map(prepare, [(21, java21), (25, java25)]))
