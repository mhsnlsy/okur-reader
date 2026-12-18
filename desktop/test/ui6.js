const fs = require('fs');
module.exports = async ({ win, api, lib, app }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = (c) => win.webContents.executeJavaScript(c).catch((e) => { console.log('EV FAIL', c.slice(0, 70), e.message); });
  const shot = async (n) => fs.writeFileSync('/tmp/shots/' + n + '.png', (await win.webContents.capturePage()).toPNG());
  const key = (k) => { win.webContents.sendInputEvent({ type: 'keyDown', keyCode: k }); win.webContents.sendInputEvent({ type: 'keyUp', keyCode: k }); };
  win.setSize(1180, 820);
  await api.importPaths(['/home/claude/ereader/samples/test-epub3.epub']);
  lib.state.settings.reader.reader.effect = 'CURL';
  lib.state.settings.reader.reader.speed = 'SLOW';
  await ev('location.reload()'); await sleep(1500);
  await ev(`document.querySelector('.card').click()`); await sleep(2500);
  key('Right'); await sleep(2800); // first turn finished
  key('Right'); await sleep(420);
  await shot('50-curl-a'); await sleep(260);
  await shot('51-curl-b'); await sleep(1500);
  key('Left'); await sleep(450);
  await shot('52-curl-back');
  await sleep(1500);
  await shot('53-after');
  app.quit();
};
