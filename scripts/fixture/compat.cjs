const fs=require('node:fs')
const mc=require('minecraft-protocol')
const port=Number(process.argv[2])
if(![25821,25825].includes(port)) throw Error('Local fixture only')
const bot=mc.createClient({host:'127.0.0.1',port,username:'ProbeBot',version:'1.21.11',auth:'offline'})
bot.on('position',p=>{
  bot.write('teleport_confirm',{teleportId:p.teleportId})
  bot.write('position_look',{...p,flags:{onGround:true}})
})
bot.on('login',()=>setTimeout(()=>bot.write('player_loaded',{}),300))
bot.on('add_resource_pack',p=>console.log('ADD',p.uuid,p.hash,p.forced,p.url))
bot.on('remove_resource_pack',p=>console.log('POP',p.uuid))
let id=0,state=0,seq=0
bot.on('open_window',p=>{id=p.windowId;state=0;console.log('open',id)})
for(const type of ['window_items','set_slot'])bot.on(type,p=>{if(id===p.windowId)state=p.stateId})
setInterval(()=>{
 if(!fs.existsSync('input'))return
 const action=fs.readFileSync('input','utf8').trim()
 if(!action)return
 fs.unlinkSync('input')
 console.log(action,id,state)
 if(action.startsWith('ack ')){
   const [,uuid,result]=action.split(' ')
   bot.write('resource_pack_receive',{uuid,result:Number(result)})
 }
 if(action==='self')bot.chat('/shepherd pack reload')
 if(action==='trade')bot.write('window_click',{windowId:id,stateId:state,slot:2,mouseButton:0,mode:1,changedSlots:[],cursorItem:null})
 if(action==='place')bot.write('block_place',{hand:0,location:{x:104,y:201,z:108},direction:2,cursorX:.5,cursorY:.62,cursorZ:0,insideBlock:false,worldBorderHit:false,sequence:++seq})
 if(action==='start'||action==='finish')bot.write('block_dig',{status:action==='start'?0:2,location:{x:104,y:201,z:107},face:2,sequence:++seq})
 if(action==='stop'){bot.end();setTimeout(()=>process.exit(0),400)}
},40)
