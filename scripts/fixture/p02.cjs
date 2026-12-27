const mc = require('minecraft-protocol')
const port = Number(process.argv[2])
if (![25821, 25825].includes(port)) throw Error('Expected local P01 port')
const connected = new Set()
for (const username of ['P01Admin', 'P01Miner', 'P01Guarded']) {
  const client = mc.createClient({ host: '127.0.0.1', port, username, version: '1.21.11', auth: 'offline' })
  client.on('position', p => {
    client.write('teleport_confirm', {teleportId: p.teleportId})
    client.write('position_look', {...p, flags: {onGround: true}})
  })
  client.on('login', () => setTimeout(() => {
    client.write('player_loaded', {})
    if (username === 'P01Miner') client.chat('/shepherd give @s ll:lignite 1')
    if (username === 'P01Admin') {
      client.chat('/shepherd give @p ll:lignite 2')
      setTimeout(() => client.chat('/minecraft:give @s minecraft:prismarine_crystals 3'), 650)
    }
    connected.add(username)
    console.log('Joined', username)
  }, 300))
  client.on('system_chat', p => console.log(username, JSON.stringify(p.content)))
  client.on('set_slot', p => console.log(username, JSON.stringify(p, (_,v) => typeof v==='bigint'?String(v):v)))
  client.on('end', () => connected.delete(username))
}
setTimeout(() => process.exit(connected.size === 3 ? 0 : 1), 180000)
