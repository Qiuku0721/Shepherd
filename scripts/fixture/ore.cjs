const mc = require('minecraft-protocol')
const fs = require('node:fs')
const path = require('node:path')
const base = process.argv[2]
const props = fs.readFileSync(path.join(base,'server.properties'),'utf8')
const port = Number(props.match(/^server-port=(\d+)/m)[1])
if (![25821,25825].includes(port) || !fs.existsSync(path.join(base,'plugins/OreProbe.jar'))) throw Error('Fixture only')
const log = path.join(base, 'logs/latest.log')
let offset = fs.statSync(log).size
const pause = ms => new Promise(resolve => setTimeout(resolve,ms))
async function wait(pattern) {
  for (let i=0;i<200;i++) {
    const data = fs.readFileSync(log).subarray(offset)
    const match = data.toString().match(pattern)
    if (match) {
      offset += Buffer.byteLength(data.toString().slice(0,match.index+match[0].length))
      console.log(match[0])
      return match[1]
    }
    await pause(100)
  }
  throw Error('Timeout '+pattern)
}
const client = mc.createClient({host:'127.0.0.1',port,username:'ProbeBot',version:'1.21.11',auth:'offline'})
client.on('position', p => {
  client.write('teleport_confirm',{teleportId:p.teleportId})
  client.write('position_look',{...p,flags:{onGround:true}})
})
client.on('login',()=>setTimeout(()=>client.write('player_loaded',{}),300))
let sequence=0
const target={x:104,y:201,z:107}
async function mode(action) {
  fs.writeFileSync(path.join(base,'control'), action)
  await wait(new RegExp('mode='+action+' .*'))
  await pause(350)
}
async function place(action, pattern) {
  await mode(action)
  client.write('block_place',{hand:0,location:{...target,z:108},direction:2,cursorX:0.5,cursorY:0.62,cursorZ:0,insideBlock:false,worldBorderHit:false,sequence:++sequence})
  return wait(pattern)
}
function dig(status) {
  client.write('block_dig',{status,location:target,face:2,sequence:++sequence})
}
async function test() {
  await wait(/vanilla-neighbors .*down=false,east=true,north=true,south=false,up=true,west=false\] uuid=-/)
  if (process.argv[3]==='tab') return require('./tab.cjs')({client,wait,pause,base})
  if (process.argv[3]==='menu') return require('./menu.cjs')({client,wait,pause,base})
  if (process.argv[3]==='p04') return settlement()
  const record=path.join(base,'placed.txt')
  const uuid=await wait(fs.existsSync(record) ? /ready .* uuid=([a-f0-9-]+) .*views=1 model=\[ll:malachite_ore\]/ : /ready .* uuid=([a-f0-9-]+) .*views=0/)
  if(fs.existsSync(record)) {
    if(uuid==='-' || uuid!==fs.readFileSync(record,'utf8').trim()) throw Error('Lost identity '+uuid)
    console.log('restored '+uuid)
    return
  }
  if(uuid!=='-') throw Error('Occupied test position')
  await place('deny',/placed .*minecraft:air uuid=- .*count=16/)
  await place('vanilla',/placed .*minecraft:brown_mushroom_block.* uuid=- .*count=15 .*views=0/)
  await mode('pick')
  dig(0)
  await pause(150)
  dig(1)
  await wait(/abort .*uuid=- .*wear=0/)
  await pause(400)
  dig(0)
  await pause(900)
  dig(2)
  await wait(/broken .*minecraft:air uuid=- .*wear=1/)
  const id=await place('ore',/placed .* uuid=([a-f0-9-]{36}) .*count=15 .*views=1 model=\[ll:malachite_ore\]/)
  for (const [action, tool] of [['axe','IRON_AXE'], ['wood','WOODEN_PICKAXE'], ['gold','GOLDEN_PICKAXE']]) {
    await mode(action)
    dig(0)
    await wait(new RegExp('start cancelled=true .*uuid='+id+' .*'+tool+' .*wear=0'))
    dig(1)
    await pause(150)
  }
  for (const [action, rate] of [['iron',6/90],['diamond',8/90],['eff',9/90],['fatigue',1.2/90],['haste',4.8/90]]) {
    await mode(action)
    dig(0)
    const actual = Number(await wait(/progress=([0-9.]+)/))
    if (Math.abs(actual-rate)>0.00001) throw Error(action+' speed '+actual+' expected '+rate)
    await wait(new RegExp('start cancelled=false .*uuid='+id))
    await pause(150)
    dig(1)
    await wait(/abort .*speed=1.0/)
  }
  await mode('cancel')
  dig(0)
  await wait(/start cancelled=true .*/)
  await pause(150)
  dig(1)
  await wait(new RegExp('abort .*uuid='+id+' .*wear=1'))
  await mode('pick')
  dig(0)
  await pause(250)
  dig(1)
  await wait(/abort .*speed=1.0 .*wear=1/)
  await pause(1300)
  dig(0)
  await pause(850) // Vanilla accepts ~70% progress. Shepherd must reject this early finish.
  dig(2)
  await wait(/break cancelled=true .*STONE_PICKAXE .*wear=1/)
  await wait(/broken .*uuid=[a-f0-9-]{36} .*wear=1 views=1/)
  dig(0)
  await wait(/start cancelled=false .*wear=1/)
  await pause(150)
  client.write('held_item_slot',{slotId:3})
  await pause(1100)
  dig(2)
  await wait(/break cancelled=true .*IRON_AXE .*wear=0/)
  await mode('pick')
  dig(0)
  await wait(/progress=0\.04444/)
  await pause(1200)
  dig(2)
  await wait(/loot id=ll:malachite amount=1/)
  await wait(/broken .*minecraft:air uuid=- .*speed=1.0 .*wear=2 views=0/)
  await place('ore',/placed .* uuid=([a-f0-9-]{36}) .*count=14/)
  await mode('silk')
  dig(0)
  await wait(/progress=0\.06666/)
  await pause(850)
  dig(2)
  await wait(/loot id=ll:malachite_ore amount=1/)
  await wait(/broken .*minecraft:air uuid=- .*IRON_PICKAXE .*wear=1 views=0/)
  const retained=await place('ore',/placed .* uuid=([a-f0-9-]{36}) .*count=13/)
  if(retained===id) throw Error('Reused instance')
  fs.writeFileSync(record,retained)
}
test().then(()=>{client.end();setTimeout(()=>process.exit(0),500)}).catch(e=>{console.error(e);process.exit(1)})
async function settlement() {
  const assert=require('node:assert/strict')
  await wait(/ready .*views=0/)
  const sample=fs.readFileSync('docs/shepherd-v2/examples/p04.yml','utf8')
  for(const [data,pattern] of [
    [sample,/Preview .*/],
    [sample.replace('minecraft:copper_ore','minecraft:stone'),/expected vanilla ore/],
    [sample.replace('0.08','1.08'),/expected 0.0..1.0/],
    [sample.replace('xp: [0, 2]','xp: -1'),/xp = -1/],
    [sample.replace('0.08, count: 1','0.08, count: 65'),/expected integer 1..64/]
  ]) {
    fs.writeFileSync(path.join(base,'plugins/Shepherd/config.yml'),data)
    fs.writeFileSync(path.join(base,'control'),'shepherd check')
    await wait(pattern)
  }
  async function reload(chance,silk=true) {
    const config=sample
      .split('bonus-drops:')[0].replace('enabled: true','enabled: false')
      .replace('xp: [0, 2]','xp: 4').replace('chance: 0.05','chance: 1')
      .replace('silk-touch: true','silk-touch: '+silk)
    fs.writeFileSync(path.join(base,'plugins/Shepherd/config.yml'),config+'bonus-drops:\n'+
      ['malachite','lignite'].map(item=>'  - item: ll:'+item+'\n    sources:\n'+
        ['copper_ore','deepslate_copper_ore'].map(t=>'      minecraft:'+t+': {chance: '+chance+', count: 1}\n').join('')).join(''))
    fs.writeFileSync(path.join(base,'control'),'shepherd reload')
    await wait(/Published .*/)
  }
  async function mine(action,expected=[],xp=0,cancel=false) {
    await mode(action==='reload'?'pick':action)
    const start=offset
    dig(0)
    await wait(/start cancelled=false .*/)
    if(action==='reload') await reload(1)
    await pause(action==="silk" || action==="fortune" ? 900 : 1350)
    dig(2)
    await wait(/broken .*/)
    await pause(350)
    const trace=fs.readFileSync(log).subarray(start).toString()
    const items=[...trace.matchAll(/loot id=(\S+) amount=(\d+) type=(\w+)/g)]
    const actual=items.map(m=>m[1].startsWith('ll:')?m[1]:m[3])
    console.log(action,items.map(m=>m[0]),trace.match(/xp=\d+|damage=\d+|break cancelled=\w+/g))
    assert.deepEqual(actual.sort(),expected.sort())
    assert.deepEqual(trace.match(/xp=\d+/g)||[],xp?['xp='+xp]:[])
    assert.deepEqual(trace.match(/damage=\d+/g)||[],cancel?[]:['damage=1'])
    assert.ok(trace.includes('break cancelled='+cancel))
    for(const m of items) if(m[1].startsWith('ll:'))
      assert.ok(+m[2]>=1 && +m[2]<=(m[1]==='ll:malachite'?(action==='fortune'?5:2):1))
  }
  for(const chance of [0,1]) {
    await reload(chance)
    for(const type of ['copper','deep']) {
      await mode(type)
      await mine('pick',chance?['RAW_COPPER','ll:malachite','ll:lignite']:['RAW_COPPER'])
    }
  }
  await mode('copper')
  await mine('silk',['COPPER_ORE'])
  await mode('copper')
  await mine('late',[],0,true)
  await mine('nodrop')
  await mode('deep')
  await mine('vetoloot')
  await place('placecu',/placed .*minecraft:copper_ore/)
  await mine('late',[],0,true)
  await mine('pick',['RAW_COPPER'])
  const ore=()=>place('ore',/placed .*views=1/)
  await ore()
  for(const a of ['late','reload','revoke']) await mine(a,[],0,true)
  await mode('restoreperm')
  const normal=['ll:malachite','FLINT']
  await mine('pick',normal,4)
  await ore()
  await mine('fortune',normal,4)
  await ore()
  await mine('silk',['ll:malachite_ore'])
  await mode('collectsilk')
  await pause(1100)
  await mode('packinspect')
  assert.ok(fs.readFileSync(log,'utf8').includes('PROBE packinspect amount=14 model=ll:malachite_ore'))
  await reload(1,false)
  await place('ore',/placed .*count=13 .*views=1/)
  await mine('silk',normal,4)
  await ore()
  await mine('replace',[],0,true)
  console.log('P04 PASS')
}
