from pathlib import Path
import json,os,subprocess as sp
base=Path('.p01/realclient')
java=Path.home()/'.jdks/ms-21.0.11/bin'
cp=[*base.glob('.fabric/processedMods/*.jar'),*base.glob('.fabric/remappedJars/minecraft-1.21.11-0.20.1/client-intermediary.jar'),
    Path('D:/ACL/acse/meta/libraries/net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar')]
classes=base/'probe'
classes.mkdir(exist_ok=True)
sp.run([java/'javac.exe','-proc:none','--release','21','-cp',os.pathsep.join(map(str,cp)),
    '-d',classes,'scripts/fixture/ClientProbe.java'],check=True)
(classes/'fabric.mod.json').write_text(json.dumps(dict(schemaVersion=1,id='shepherd_probe',version='1.0.0',
    environment='client',entrypoints={'client':['probe.ClientProbe']},depends={'minecraft':'1.21.11','fabric-lifecycle-events-v1':'*'})))
sp.run([java/'jar.exe','cf',base/'mods/client-probe.jar','-C',classes,'.'],check=True)
