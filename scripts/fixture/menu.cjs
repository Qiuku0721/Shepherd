// Run with ore.cjs <fresh fixture> menu after starting scripts/ore_probe.py.
const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')
module.exports = async function ({client, wait, pause, base}) {
  let windowId, stateId, items
  client.on('open_window', p => { windowId = p.windowId; items = null })
  client.on('window_items', p => {
    if (p.windowId === windowId) { stateId = p.stateId; items = p.items }
  })
  client.on('set_slot', p => { if (p.windowId === windowId) stateId = p.stateId })
  const send = action => fs.writeFileSync(path.join(base, 'control'), action)
  async function check(action, allowed, count, top) {
    send(action)
    await wait(new RegExp(`${action} allowed=${allowed} ore=${count} top=${top} cursor=0`))
  }
  async function page(action, count) {
    const last = windowId
    action()
    for (let i=0; i<60 && (windowId === last || !items); i++) await pause(50)
    assert.notEqual(last, windowId)
    assert.equal(items.length, 90)
    assert.equal(items.slice(0,45).filter(i => i.itemCount > 0).length, count)
  }
  function click(slot, mouseButton=0, mode=0) {
    client.write('window_click', {windowId,stateId,slot,mouseButton,mode,changedSlots:[],cursorItem:null})
  }
  await wait(/ready .*player=ProbeBot/)
  client.chat('/shepherd menu')
  await pause(500)
  await check('menucheck',false,16,5)
  await check('menuon',true,0,5)
  // Default catalog has 72 items. Block items sort first by full ID.
  const malachiteSlot = 5
  await page(()=>client.chat('/shepherd menu'),45)
  await page(()=>click(53),72-45)
  await page(()=>click(45),45)
  click(malachiteSlot,0,1); await pause(200)
  click(malachiteSlot,1,2); await pause(200)
  await check('menucheck',true,0,54)
  click(malachiteSlot); await pause(250)
  await check('menucheck',true,1,54)
  click(malachiteSlot,1); await pause(250)
  await check('menucheck',true,65,54)
  await check('menufull',true,65,54)
  click(malachiteSlot,1); await pause(250)
  await check('menucheck',true,65,54)
  await check('menuoff',false,65,54)
  click(malachiteSlot); await pause(250)
  await check('menucheck',false,65,5)
  await check('menuon',true,0,5)
  await page(()=>client.chat('/shepherd menu 孔雀石'),2)
  await page(()=>click(47),45)
  click(51); await pause(250)
  await check('menucheck',true,0,5)
  await page(()=>client.chat('/shepherd menu LL:MALACHITE_ORE'),1)
  send('shepherd reload'); await wait(/Published /)
  click(0); await pause(250)
  await check('menucheck',true,0,5)
  console.log('Mineral menu PASS')
}
