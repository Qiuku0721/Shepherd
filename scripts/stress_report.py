"""Validate finished disposable test worlds and export concise evidence."""
from pathlib import Path
import csv, hashlib, json, re, sqlite3, statistics, sys

out = Path(sys.argv[1])
out.mkdir(parents=True,exist_ok=True)
race_prefix,wall_prefix=sys.argv[2:]
def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

with (out/'P02-stress.csv').open('w',encoding='utf8',newline='') as stream, (out/'P02-races.txt').open('w',encoding='utf8') as summary:
    writer=csv.writer(stream)
    writer.writerow(['jvm','stage','foundry','displays','tracked','tick_mean_ms','tick_p95_ms','tick_p99_ms',
        'tick_max_ms','over_75_ms','process_cpu_cores','heap_snapshot_MiB','batch_peak_us','fps_median','fps_min',
        'fps_change_from_base_pct','fps_samples','client_counts','fps_limit_reason','peak_creates_per_chunk_tick'])
    for v in [21,25]:
        race=Path('.p01')/(race_prefix+str(v))
        wall=Path('.p01')/(wall_prefix+str(v))
        for base in (race,wall):
            assert sha(base/'plugins/Shepherd.jar')==sha(Path('build/libs/Shepherd-0.1.0-SNAPSHOT.jar'))
            assert sha(base/'plugins/Foundry.jar')==sha(Path('.p01/identity/build/libs/Foundry-0.0.1.4-SNAPSHOT.jar'))
            assert sha(base/'plugins/Shepherd/config.yml')==sha(Path('src/main/resources/config.yml'))
            log=(base/'logs/latest.log').read_text(encoding='utf8')
            assert 'Shepherd stopped' in log and '/ERROR]' not in log and 'Exception' not in log
            with sqlite3.connect(f'file:{base}/plugins/Foundry/blocks.db?mode=ro',uri=True) as db:
                assert db.execute('select count(*) from blocks_v1').fetchone()[0]==0
            print(f'{base} clean, 0 persisted blocks', file=summary)
        phases=json.loads((wall/'metrics.json').read_text())
        stages=[p['stage'] for p in phases]
        if 'seal' in stages:
            assert stages==['load0','load256','load1024','load2048','seal','window','open','far','back','drain']
            full=int(phases[3]['views'])
            assert 0<full<2048
            for row,want in zip(phases[4:9],(0,1,full,0,full)):
                assert int(row['instances'])==2048
                assert int(row['desired'])==int(row['views'])==int(row['tracked'])==row['client']==want
                assert int(row['peak'])<=8
                print('visibility',v,row,file=summary)
            phases=[row for row in phases if 'samples' in row]
        assert [p['stage'] for p in phases]==['load0','load256','load1024','load2048','drain']
        for row in phases:
            assert row['limit']=='NONE'
            samples=row['samples']
            n=int(row['views'])
            assert int(row['instances'])==int(row['stage'].replace('load','').replace('drain','0'))
            assert int(row.get('desired',row['instances']))==int(row['tracked'])==n and all(c==n for _,c in samples)
            assert int(row.get('peak',0))<=8
            fps=[f for f,c in samples]
            assert len(fps)>=7 and row['medianFps']==statistics.median(fps)
            change=round(100*(row['medianFps']/phases[0]['medianFps']-1),1)
            writer.writerow([v,*[row[k] for k in ['stage','instances','views','tracked','meanMs','p95Ms','p99Ms',
                'maxMs','over75','cpuCores','heapMiB','peakBatchUs','medianFps','minFps']],change,
                ' '.join(map(str,fps)), ' '.join(str(c) for _,c in samples),row['limit'],row.get('peak','')])
        report=race.with_suffix('.txt').read_text(encoding='utf8') if race.with_suffix('.txt').exists() else ''
        if report:
            assert 'PASS '+str(v) in report and 'clean shutdown' in report
            print(report.replace(str(race.resolve()),race.name),file=summary)
        log=(race/'logs/latest.log').read_text(encoding='utf8')
        # Each completion has one wear and one matching drop, including remote and reconnect trials.
        winners=re.findall(r'PROBE break cancelled=false .*?player=(Digger[AB])',log)
        wear=re.findall(r'PROBE damage=1 cancelled=false .*?player=(Digger[AB])',log)
        drops=re.findall(r'PROBE loot id=ll:malachite amount=1 .*? x=(104|2152)',log)
        assert len(winners)==len(wear)==len(drops)==15 and drops.count('2152')==1
        assert sorted(winners)==sorted(wear)
        assert 'warm ownsHome=false ownsFar=true' in log
        print('JVM',v,'breaks',len(winners),'wear',len(wear),'drops',len(drops),file=summary)
        for line in log.splitlines():
            if 'STRESS ' in line or re.search(r'PROBE (break |loot |damage=|start cancelled=false)',line):
                print(line.split('[OreProbe] ')[-1].replace('minecraft:brown_mushroom_block[down=true,east=true,north=true,south=true,up=true,west=true] ',''),file=summary)
