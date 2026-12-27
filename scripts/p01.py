"""Run isolated Folia smoke tests using an existing local Folia test installation."""
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
import hashlib
import shutil
import subprocess
import sys
import time
import zipfile

root = Path(__file__).resolve().parents[1]
template, java21, java25, output = map(Path, sys.argv[1:])
output.mkdir(parents=True, exist_ok=False)
foundry = root / '.p01/identity/build/libs/Foundry-0.0.1.4-SNAPSHOT.jar'
shepherd = root / 'build/libs/Shepherd-0.1.0-SNAPSHOT.jar'
for jar in (foundry, shepherd, template / 'server.jar'):
    print(jar.name, hashlib.sha256(jar.read_bytes()).hexdigest(), flush=True)


def run(pair):
    jvm, home = pair
    base = output / str(jvm)
    base.mkdir()
    (base / 'tmp').mkdir()
    for name in ('cache', 'versions', 'libraries'):
        shutil.copytree(template / name, base / name)
    for name in ('server.jar', 'eula.txt'):
        shutil.copy(template / name, base)
    (base / 'server.properties').write_text(
        f'server-ip=127.0.0.1\nserver-port={25800+jvm}\nonline-mode=false\n'
        'level-seed=7190009\nview-distance=3\nsimulation-distance=3\n'
        'enable-rcon=false\nenable-query=false\n')
    errors = []
    for case in ('missing', 'wrong', 'invalid', 'valid', 'restart'):
        plugins = base / 'plugins'
        if case != 'restart':
            if plugins.exists():
                plugins.rename(base / ('plugins-' + previous))
            plugins.mkdir()
            shutil.copy(shepherd, plugins / 'Shepherd.jar')
            if case == 'wrong':
                with zipfile.ZipFile(foundry) as src, zipfile.ZipFile(plugins / 'Foundry.jar', 'w') as dest:
                    for item in src.infolist():
                        data = src.read(item)
                        if item.filename == 'plugin.yml':
                            data = data.replace(b'0.0.1.4-SNAPSHOT', b'0.0.1.3-fixture')
                        dest.writestr(item, data)
            elif case != 'missing':
                shutil.copy(foundry, plugins / 'Foundry.jar')
            if case == 'invalid':
                (plugins / 'Shepherd').mkdir()
                (plugins / 'Shepherd/config.yml').write_text('schema: 2\nnamespace: invalid\n')
        previous = case
        log = base / (case + '.log')
        with log.open('wb') as out:
            with subprocess.Popen([home / 'bin/java.exe', f'-Djava.io.tmpdir={base.resolve() / "tmp"}',
                                   '-XX:ActiveProcessorCount=4', '-Xmx1800M',
                                   '-jar', 'server.jar', '--nogui'], cwd=base, stdin=subprocess.PIPE,
                                  stdout=out, stderr=subprocess.STDOUT) as p:
                try:
                    for _ in range(600):
                        if p.poll() is not None or 'Done (' in log.read_text(errors='ignore'):
                            break
                        time.sleep(.2)
                    if p.poll() is None:
                        p.communicate(b'stop\n', timeout=60)
                finally:
                    if p.poll() is None:
                        p.kill()
        data = log.read_text(errors='ignore')
        ok = p.returncode == 0 and 'Done (' in data
        if case in ('valid', 'restart'):
            ok &= data.count('Shepherd ready') == data.count('Shepherd stopped') == 1
            ok &= 'Disabling Foundry' in data and 'ERROR' not in data
        else:
            ok &= 'Shepherd ready' not in data
            if case == 'missing':
                ok &= 'UnknownDependencyException' in data and 'Foundry' in data and 'Enabling Shepherd' not in data
            else:
                expected = 'found 0.0.1.3-fixture' if case == 'wrong' else 'Expected schema: 2'
                ok &= expected in data and data.count('Shepherd stopped') == 1
        print(jvm, case, p.returncode, 'PASS' if ok else 'FAIL', flush=True)
        if not ok:
            errors.append(case)
        if case == 'valid':
            for name in ('world', 'world_nether', 'world_the_end', 'plugins'):
                if (base / name).exists():
                    shutil.copytree(base / name, base / 'backup' / name)
    return errors


with ThreadPoolExecutor(2) as pool:
    results = list(pool.map(run, [(21, java21), (25, java25)]))
sys.exit(int(any(results)))
