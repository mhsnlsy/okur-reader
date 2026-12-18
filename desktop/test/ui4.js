const fs = require('fs');
module.exports = async ({ win, api, lib, app }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = (c) => win.webContents.executeJavaScript(c).catch((e) => console.log('EV FAIL', c.slice(0, 60)));
  win.setSize(1180, 820);
  const d = '/home/claude/ereader/samples/';
  await api.importPaths([d + 'test-epub3.epub', d + 'test-kf8.mobi', d + 'test.pdf']);
  await ev('location.reload()'); await sleep(1500);
  await ev(`document.querySelector('button[title="Ayarlar"]').click()`); await sleep(600);
  fs.writeFileSync('/tmp/shots/30-settings.png', (await win.webContents.capturePage()).toPNG());
  await ev(`document.querySelector('.dialog button.btn.primary').click()`); await sleep(300);
  await ev(`document.querySelector('.topbar button[title^="Kapak"], .topbar button[title^="Liste"]').click()`); await sleep(500);
  fs.writeFileSync('/tmp/shots/31-list.png', (await win.webContents.capturePage()).toPNG());
  app.quit();
};
