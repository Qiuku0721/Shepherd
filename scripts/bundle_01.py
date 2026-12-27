"""Bundle the tested pair of JARs, the matching generated ZIP and operator notes."""
from pathlib import Path
import hashlib
import re
import zipfile

root = Path(__file__).resolve().parents[1]
docs = root / "docs/shepherd-v2"
libs = root / "build/libs"
resources = root / "src/main/resources"
jar = libs / "Shepherd-0.1.0-SNAPSHOT.jar"
foundry = root / ".p01/identity/build/libs/Foundry-0.0.1.4-SNAPSHOT.jar"
pack = libs / "Shepherd-P05.zip"
destination = root / "build/distributions/Shepherd-0.1-rc.zip"
expected = {
    jar: "de808e92908923e2cba9b8ebb0b0c352d76cdf13d55baffc0d70407cbb24de23",
    foundry: "e59eecd33dd39ae0d44eb6b539e080902757b09c1f34575c0cfb0f057d65593c",
    pack: "0bfd9027d20f50bfab113c1e55cb5328bf21d09f0c5897c97058777210ad0f1e",
}
files = {"plugins/" + jar.name: jar.read_bytes(), "plugins/" + foundry.name: foundry.read_bytes(),
         pack.name: pack.read_bytes(), "README.md": (docs / "operations.md").read_bytes(),
         "examples/p04.yml": (docs / "examples/p04.yml").read_bytes()}
for path, digest in expected.items():
    if hashlib.sha256(files[("plugins/" if path.suffix == ".jar" else "") + path.name]).hexdigest() != digest:
        raise ValueError(f"Candidate changed: {path}")
with zipfile.ZipFile(jar) as plugin:
    for name in ("pack.yml", "config.yml", "pack/base.json", "minerals.psv"):
        files["examples/" + name] = plugin.read(name)
guide = (docs / "packs.md").read_text(encoding="utf-8-sig")
guide = guide.replace("../../src/main/resources/", "examples/")
guide = re.sub(r"\[([^\]]+)\]\((?:P05|P02-placement|P02-visibility)\.md\)", r"\1", guide)
guide = guide.replace("[总纲](README.md) · P05 验收", "[运维手册](README.md)")
guide = guide.replace("[内置素材](examples/pack)", "JAR 内置素材")
files["packs.md"] = guide.encode()
files["SHA256SUMS.txt"] = "".join(
    f"{hashlib.sha256(data).hexdigest()}  {name}\n" for name, data in sorted(files.items())).encode()
destination.parent.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(destination, "w", zipfile.ZIP_DEFLATED) as bundle:
    for name, data in sorted(files.items()):
        entry = zipfile.ZipInfo(name)
        bundle.writestr(entry, data, compress_type=zipfile.ZIP_DEFLATED)
with zipfile.ZipFile(destination) as bundle:
    if bundle.testzip() or any(bundle.read(name) != data for name, data in files.items()):
        raise ValueError("Bundle verification failed")
print(destination, hashlib.sha256(destination.read_bytes()).hexdigest())
print(files["SHA256SUMS.txt"].decode())
