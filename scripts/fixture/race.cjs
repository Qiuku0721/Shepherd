const fs = require('node:fs')
const path = require('node:path')
const mc = require('minecraft-protocol')
const assert = require('node:assert/strict')
const base = process.argv[2]
const version = Number(fs.readFileSync(path.join(base,'.ore-probe'),'utf8'))
assert([21,25].includes(version))
const log = path.join(base,'logs/latest.log')
const read = () => fs.readFileSync(log,'utf8')
const mark = () => read().length
const sleep = ms => new Promise(r=>setTimeout(r,ms))
const control = path.join(base,'control')
const dest = 2152
let a, b
async function until(offset,re,ms=12000) {
  const deadline=Date.now()+ms
  while(Date.now()<deadline) {
    const match=read().slice(offset).match(re)
    if(match) return match
    await sleep(40)
  }
  throw Error('Timeout '+re+'\n'+read().slice(offset).slice(-1400))
}
async function command(action) {
  const start=mark()
  assert(!fs.existsSync(control))
  fs.writeFileSync(control+'.tmp',action)
  fs.renameSync(control+'.tmp',control)
  for(let i=0;i<50 && fs.existsSync(control);i++) await sleep(50)
  return start
}
async function join(name) {
  const start=mark()
  const bot=mc.createClient({host:'127.0.0.1',port:25800+version,username:name,version:'1.21.11',auth:'offline'})
  bot.seq=0
  bot.on('position', p=>{
    bot.write('teleport_confirm',{teleportId:p.teleportId})
    bot.write('position_look',{...p,flags:{onGround:true}})
  })
  bot.on('login',()=>setTimeout(()=>bot.write('player_loaded',{}),300))
  await until(start,new RegExp('PROBE ready .*player='+name),45000)
  await sleep(350)
  return bot
}
async function slot(bot,slotId) {
  bot.write('held_item_slot',{slotId})
  await sleep(300)
}
async function place(bot,x=104) {
  await slot(bot,0)
  const start=mark()
  bot.write('block_place',{hand:0,location:{x,y:201,z:108},direction:2,cursorX:.5,cursorY:.62,cursorZ:0,
    insideBlock:false,worldBorderHit:false,sequence:++bot.seq})
  const id=(await until(start,new RegExp('PROBE placed '+x+',201,107 .*uuid=([a-f0-9-]{36}) .*views=1')))[1]
  await slot(bot,1)
  return id
}
function dig(bot,status,x=104) {bot.write('block_dig',{status,location:{x,y:201,z:107},face:2,sequence:++bot.seq})}
async function observe(id,stage='0',x=104) {
  const start=await command('observe')
  const hit=await until(start,new RegExp('STRESS target x='+x+' id='+id+' views='+(id==='-'?0:1)+' stage=('+stage+')'))
  console.log(hit[0])
  return Number(hit[1])
}
async function move(away) {
  const start=await command(away?'away':'home')
  const arrival=await until(start,new RegExp('arrived ok=true player=DiggerA ownsHome='+!away+' ownsFar='+away+' modifier='+(away?'false':'(true|false)')+' wear=\\d+'),45000)
  console.log(arrival[0])
  await sleep(350)
}
function check(trace,n) {
  for(const re of [/PROBE break cancelled=false /g,/PROBE damage=1 cancelled=false /g,/PROBE loot id=ll:malachite amount=1 /g])
    assert.equal((trace.match(re)||[]).length,n,re+' '+trace.slice(-600))
}
async function test() {
  a=await join('DiggerA')
  b=await join('DiggerB')
  await slot(b,1)
  let id=await place(a)
  const warm=await command('warm')
  await until(warm,/warm ownsHome=false ownsFar=true/,90000)
  // Keep B in the source region as witness while A leaves mid-dig.
  let start=mark()
  dig(a,0)
  await sleep(300)
  await observe(id,'[1-9]')
  await move(true)
  await sleep(1200)
  await observe(id)
  check(read().slice(start),0)
  console.log('cross-region cancel OK')
  const far=await place(a,dest)
  start=mark()
  dig(a,0,dest);dig(b,0)
  await sleep(1250)
  dig(a,2,dest);dig(b,2)
  await sleep(750)
  await observe('-',-1,dest);await observe('-',-1)
  const trace=read().slice(start)
  check(trace,2)
  for (const x of [104,dest]) assert(trace.includes('type=PRISMARINE_CRYSTALS x='+x))
  console.log('two owned regions OK',far)
  await move(false)
  id=await place(b)
  // Abrupt socket close while still mining, with no abort packet.
  start=mark()
  dig(a,0)
  await sleep(400)
  await observe(id,'[1-9]')
  a.socket.destroy()
  await until(start,/quit player=DiggerA .*modifier=false wear=1/)
  await sleep(1250)
  await observe(id)
  check(read().slice(start),0)
  console.log('quit cleanup OK')
  a=await join('DiggerA')
  await slot(a,1)
  await observe(id)
  // Sequential starts, independent crack stages, one interruption.
  start=mark()
  dig(a,0)
  await sleep(430)
  dig(b,0)
  await sleep(220)
  const before=await observe(id,'[1-9]')
  dig(a,1)
  await sleep(90)
  const after=await observe(id,'[1-9]')
  assert(after<before)
  await sleep(1000)
  dig(b,2)
  await sleep(550)
  check(read().slice(start),1)
  assert.match(read().slice(start),/damage=1 .*wear=1 player=DiggerB/)
  console.log('independent cracks OK',before,after)
  // One miner goes offline while a second keeps the same ore targeted.
  id=await place(a)
  start=mark()
  dig(b,0)
  await sleep(400)
  dig(a,0)
  await sleep(260)
  const high=await observe(id,'[1-9]')
  b.socket.destroy()
  await until(start,/quit player=DiggerB .*modifier=false wear=2/)
  const low=await observe(id,'[1-9]')
  assert(low<high)
  await sleep(1050)
  dig(a,2)
  await sleep(500)
  check(read().slice(start),1)
  assert.match(read().slice(start),/damage=1 .*wear=0 player=DiggerA/)
  console.log('shared quit OK',high,low)
  b=await join('DiggerB')
  await slot(b,1)
  const winners=new Set()
  for(let i=0;i<10;i++){
    id=await place(a)
    start=mark()
    dig(a,0);dig(b,0)
    await sleep(1250)
    const both=read().slice(start)
    for(const name of ['DiggerA','DiggerB'])assert.match(both,new RegExp('start cancelled=false .*uuid='+id+' .*player='+name))
    const [first,last]=i%2?[a,b]:[b,a]
    dig(first,2)
    if(i>=6) await sleep(150)
    dig(last,2)
    await sleep(450)
    await observe('-',-1)
    check(read().slice(start),1)
    const winner=read().slice(start).match(/PROBE break cancelled=false .*player=(Digger[AB])/)[1]
    winners.add(winner)
    if(i>=6) assert.equal(winner,i%2?'DiggerA':'DiggerB')
    assert.match(read().slice(start),new RegExp('damage=1 .*player='+winner))
    console.log('race OK',i+1,winner)
  }
  assert.equal(winners.size,2)
  // Both clients leave. Reconnect without an observer keeping the mine active.
  id=await place(a)
  b.end()
  await sleep(600)
  start=mark()
  dig(a,0)
  await sleep(300)
  await observe(id,'[1-9]')
  a.socket.destroy()
  await until(start,/quit player=DiggerA .*modifier=false/)
  await sleep(1600)
  a=await join('DiggerA')
  await observe(id)
  check(read().slice(start),0)
  console.log('last quit OK')
  await slot(a,1)
  start=mark()
  dig(a,0)
  await sleep(1250)
  dig(a,2)
  await sleep(450)
  await observe('-',-1)
  check(read().slice(start),1)
  console.log('reconnect mining OK')
}
test().then(()=>{a.end();console.log('PASS',version);setTimeout(()=>process.exit(0),500)})
.catch(error=>{console.error(error);process.exit(1)})
