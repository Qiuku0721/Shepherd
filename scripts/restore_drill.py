"""Cold restore drill. Use only a stopped, successful worldgen.py fixture."""
from pathlib import Path
import hashlib
import json
import re
import shutil
import sqlite3
import subprocess
import sys
import time
import urllib.request
import zipfile

root = Path(__file__).resolve().parents[1] / ".p01"
source, output = (Path(arg).resolve() for arg in sys.argv[1:])
if source.parent != root or output.parent != root or output.exists() or not __debug__:
    raise ValueError("Use a worldgen fixture and a new .p01 directory, assertions enabled")
v = int((source / ".ore-probe").read_text())
assert v in (21, 25)
last = sorted(source.glob("run-*.log"))[-1].read_text(encoding="utf8", errors="replace")
assert "Shepherd stopped" in last and "gencheck done=400" in last
bulk = re.search(r"genbulk done=144 complete=144 blocks=\d+ repairs=0 hash=-?\d+ absent=0", last)[0]
placed = re.search(r"restored mixed repairs=1 placed=BlockIdentity\[.*?\]", last)[0]
java = Path.home() / ".jdks" / ("ms-21.0.11" if v == 21 else "ms-25.0.4.1") / "bin/java.exe"
port = 26100 + v
output.mkdir()
stage, restored = output / "stage", output / "restored"
data = ("world", "world_nether", "world_the_end", "plugins/Foundry", "plugins/Shepherd")
runtime = ("server.jar", "server.properties", "eula.txt", "libraries", "versions", "cache",
           "plugins/Foundry.jar", "plugins/Shepherd.jar", "plugins/OreProbe.jar")


def prepare(dest):
    dest.mkdir()
    (dest / "tmp").mkdir()
    for name in runtime:
        path = source / name
        if path.is_dir():
            shutil.copytree(path, dest / name)
        else:
            (dest / name).parent.mkdir(exist_ok=True)
            shutil.copy2(path, dest / name)
    props = dest / "server.properties"
    lines = props.read_bytes().splitlines()
    assert [s for s in lines if s.startswith(b"server-ip=")] == [b"server-ip=127.0.0.1"]
    assert f"server-port={25800+v}".encode() in lines
    props.write_bytes(props.read_bytes().replace(f"server-port={25800+v}".encode(),
                                                f"server-port={26000+v}".encode()))


def start(base):
    log = base / "audit.log"
    with log.open("wb") as stream, subprocess.Popen(
        [java, f'-Djava.io.tmpdir={base / "tmp"}', "-XX:ActiveProcessorCount=4", "-Xmx1600M",
         "-jar", "server.jar", "--nogui"], cwd=base, stdin=subprocess.PIPE, stdout=stream,
        stderr=subprocess.STDOUT
    ) as process:
        def wait(token, command=None):
            offset = log.stat().st_size if command else 0
            if command:
                process.stdin.write((command + "\n").encode())
                process.stdin.flush()
            for _ in range(1200):
                text = log.read_bytes()[offset:].decode("utf8", "replace")
                if token in text:
                    print(next(line for line in text.splitlines() if token in line), flush=True)
                    return
                if process.poll() is not None or " ERROR]" in text:
                    break
                time.sleep(.1)
            raise AssertionError((command, token, text[-1400:]))

        try:
            wait("Done (")
            wait("Shepherd ready")
            if base == stage:
                wait("Pack generated", "shepherd pack generate")
                wait("Pack published", "shepherd pack publish")
            sha = json.loads((base / "plugins/Shepherd/releases/active.json").read_text(
                encoding="utf8"))["current"]["sha1"]
            assert re.fullmatch("[0-9a-f]{40}", sha)
            with urllib.request.urlopen(f"http://127.0.0.1:{port}/{sha}.zip", timeout=10) as response:
                assert hashlib.sha1(response.read()).hexdigest() == sha
            print("GET verified", sha)
            wait(bulk, "probe genbulk")
            wait(placed, "probe genrestore")
            wait("genold done=1 complete=0 blocks=0 repairs=0", "probe genold")
        finally:
            try:
                process.communicate(b"stop\n", timeout=90)
            except subprocess.TimeoutExpired:
                process.kill()
                raise
    text = log.read_text(encoding="utf8", errors="replace")
    assert process.returncode == 0 and "Shepherd stopped" in text and " ERROR]" not in text


def database(base):
    path = base / "plugins/Foundry/blocks.db"
    db = sqlite3.connect(path.as_uri() + "?mode=ro", uri=True)
    try:
        assert db.execute("PRAGMA integrity_check").fetchall() == [("ok",)]
        rows = db.execute("SELECT * FROM blocks_v1 ORDER BY world,x,y,z").fetchall()
        assert rows and any(row[4] == placed.split("instanceId=")[1][:36] for row in rows)
        print(base.name, "integrity_check ok, blocks", len(rows))
        return rows, db.execute("SELECT * FROM transfers_v1 ORDER BY id").fetchall()
    finally:
        db.close()


def manifest(base):
    return {p.relative_to(base).as_posix(): hashlib.sha256(p.read_bytes()).hexdigest()
            for name in data for p in sorted((base / name).rglob("*")) if p.is_file()}


prepare(stage)
for name in data:
    shutil.copytree(source / name, stage / name)
policy = stage / "plugins/Shepherd/pack.yml"
policy.write_bytes(policy.read_bytes().replace(b"25980", str(port).encode()))
start(stage)
expected = database(stage)
files = manifest(stage)
(output / "manifest.json").write_text(json.dumps(files, indent=2), encoding="utf8")
archive = output / "snapshot.zip"
with zipfile.ZipFile(archive, "x", zipfile.ZIP_DEFLATED, compresslevel=1) as z:
    for name in files:
        z.write(stage / name, name)
print("snapshot SHA256", hashlib.sha256(archive.read_bytes()).hexdigest())
prepare(restored)
with zipfile.ZipFile(archive) as z:
    z.extractall(restored)
assert manifest(restored) == files
print("identical files", len(files))
assert database(restored) == expected
start(restored)
assert database(restored) == expected
for name, digest in files.items():
    if name.startswith("plugins/Shepherd/"):
        assert hashlib.sha256((restored / name).read_bytes()).hexdigest() == digest, name
print(v, "RESTORE PASS")
