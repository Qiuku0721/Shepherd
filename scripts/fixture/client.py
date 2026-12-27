import pathlib,json,os,subprocess as sp,shutil,sys,uuid,time
P=pathlib.Path
m=P('D:/ACL/acse/meta')
v='1.21.11-0.20.1'
meta=m/'versions'/v
d=json.loads((meta/(v+'.json')).read_text(encoding='utf8'))
base=P('.p01/realclient').resolve()
base.mkdir(exist_ok=True)
for sub in ['mods','resourcepacks']: (base/sub).mkdir(exist_ok=True)
for f in (m.parent/'profiles/1.21.11-Fabric 0.20.1/mods').glob('sodium-fabric*.jar'): shutil.copy(f,base/'mods')
pack=P(sys.argv[sys.argv.index('--pack')+1]) if '--pack' in sys.argv else P('build/libs/Shepherd-P02-items.zip')
shutil.copy(pack,base/'resourcepacks')
(base/'options.txt').write_text('version:4671\nfullscreen:false\nrenderDistance:4\nsimulationDistance:5\nrawMouseInput:false\nmouseSensitivity:0.0\nresourcePacks:["vanilla","file/'+pack.name+'"]\nstartedCleanly:true\nonboardAccessibility:false\ntutorialStep:none\npauseOnLostFocus:false\nguiScale:2\nmaxFps:60\n')
if '--remote-pack' in sys.argv:
 opts=base/'options.txt'
 opts.write_text(opts.read_text().replace(',"file/'+pack.name+'"',''))
cp=[]
for a in d['libraries']:
 n=a['name'].split(':')
 if len(n)>3 and n[3]!='natives-windows':continue
 p=m/'libraries'/n[0].replace('.','/')/n[1]/n[2]/('-'.join(n[1:])+'.jar')
 if p.exists():cp.append(p)
cp.append(meta/(v+'.jar'))
port=int(sys.argv[1])
assert port in (25821,25825)
args=[P.home()/'.jdks/ms-21.0.11/bin/javaw.exe','-Dshepherd.test=true','-Xmx2500M','-XX:ActiveProcessorCount=5','-Djava.library.path='+str(m/'natives'/v),'-cp',os.pathsep.join(map(str,cp)),d['mainClass'],'--username','OreTester','--version','1.21.11','--gameDir',base,'--assetsDir',m/'assets','--assetIndex','29','--uuid',str(uuid.uuid4()),'--accessToken','0','--versionType','release','--width','854','--height','480','--quickPlayMultiplayer','127.0.0.1:'+str(port)]
if '--load' in sys.argv:
 args.insert(1,'-Dshepherd.load=true')
 opts=base/'options.txt'
 opts.write_text(opts.read_text().replace('maxFps:60','enableVsync:false\nmaxFps:260\ninactivityFpsLimit:"minimized"'))
with (base/('game-%d.log'%time.time())).open('wb') as f:
 p=sp.Popen(args,cwd=base,stdout=f,stderr=sp.STDOUT)
 print(p.pid,flush=True)
 p.wait()
