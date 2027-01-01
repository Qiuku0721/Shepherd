// Run with ore.cjs <fresh ore_probe.py fixture> tab.
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')

module.exports = async function ({client, wait, pause, base}) {
  let transactionId = 0
  // Folia may omit an empty response. Follow it with a known nonempty request.
  async function empty(args) {
    await pause(220)
    const id = ++transactionId
    const capture = p => { if (p.transactionId === id) assert.deepEqual(p.matches, []) }
    client.on('tab_complete', capture)
    client.write('tab_complete', {transactionId: id, text: '/shepherd ' + args})
    assert.deepEqual(await tab('pa'), ['pack'])
    client.off('tab_complete', capture)
  }
  async function tab(args) {
    await pause(220)
    const text = '/shepherd ' + args
    const packet = await new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(Error('No suggestions packet for ' + text)), 4000)
      client.once('tab_complete', p => { clearTimeout(timer); resolve(p) })
      client.write('tab_complete', {transactionId: ++transactionId, text})
    })
    assert.equal(packet.transactionId, transactionId)
    const results = packet.matches.map(m => m.match).sort()
    console.log(text, results)
    return results
  }
  const send = action => fs.writeFileSync(path.join(base,'control'), action)
  await wait(/PROBE ready .*/)
  assert.deepEqual(await tab(''), ['pack'])
  assert.deepEqual(await tab('pack '), ['reload'])
  await empty('give ')
  await empty('pack send ')
  send('tabon')
  await wait(/tab permissions ready/)
  assert.deepEqual(await tab(''), ['check','give','menu','pack','reload','retrogen'])
  assert.deepEqual(await tab('re'), ['reload','retrogen'])
  assert.deepEqual(await tab('give '), ['@a','@p','@s','ProbeBot'])
  assert.deepEqual(await tab('give @s mal'), ['ll:malachite','ll:malachite_chip','ll:malachite_ore'])
  assert.deepEqual(await tab('give @s ll:malachite 6'), ['64'])
  assert.deepEqual(await tab('menu 孔'), ['孔雀石','孔雀石矿石','孔雀碎石'])
  assert.deepEqual(await tab('pack send p'), ['ProbeBot'])
  assert.deepEqual(await tab('pack '), ['check','generate','publish','reload','rollback','send','sendall','status'])
  assert.deepEqual(await tab('retrogen '), ['apply','cancel','preview','status'])
  assert.deepEqual(await tab('retrogen preview w'), ['world','world_nether','world_the_end'])
  assert.deepEqual(await tab('retrogen apply all '), ['--ore'])
  assert.deepEqual(await tab('retrogen preview world_nether --ore '), ['ll:sulfur_ore'])
  assert.deepEqual(await tab('retrogen preview world '), ['--ore','6'])
  assert.deepEqual(await tab('retrogen preview world -2 '), ['6'])
  assert.deepEqual(await tab('retrogen preview world -2 6 '), [...'012345678'])
  await empty('retrogen status ')
  assert.deepEqual(await tab('give @s ll:cry'), ['ll:cryolite'])
  const cfg = path.join(base,'plugins/Shepherd/config.yml')
  const original = fs.readFileSync(cfg,'utf8')
  try {
    fs.writeFileSync(cfg, original.replace('  cryolite:', '  cryolite:\n    enabled: false') + '\nlimits:\n  give-max: 3\n')
    send('shepherd reload')
    await wait(/Published /)
    await empty('give @s ll:cry')
    assert.deepEqual(await tab('give @s ll:malachite '), ['1','3'])
  } finally {
    fs.writeFileSync(cfg, original)
    send('shepherd reload')
    await wait(/Published /)
  }
  console.log('Tab checks passed', transactionId)
}
