const fs = require('fs');
module.exports = async ({ win, api, lib, app }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = (c) => win.webContents.executeJavaScript(c).catch((e) => { console.log('EV FAIL', c.slice(0, 70), e.message); });
  const shot = async (n) => fs.writeFileSync('/tmp/shots/' + n + '.png', (await win.webContents.capturePage()).toPNG());
  win.setSize(1180, 820);
  const d = '/home/claude/ereader/samples/';
  await api.importPaths([d + 'test-epub3.epub', d + 'test-kf8.mobi', d + 'test.pdf']);
  lib.addHistory && lib.addHistory(1, '1:0', 1500000); lib.addHistory && lib.addHistory(2, '1:0', 900000);
  await ev('location.reload()'); await sleep(1500);
  await ev(`document.querySelector('button[title="Birden çok kitap seç"]').click()`); await sleep(300);
  await ev(`document.querySelectorAll('.card')[0].click()`); await sleep(200);
  await ev(`document.querySelectorAll('.card')[1].click()`); await sleep(300);
  await shot('40-select');
  await ev(`document.querySelector('.pickbar .btn.primary').click()`); await sleep(300);
  await ev(`document.querySelector('button[title="Okuma istatistikleri"]').click()`); await sleep(500);
  await shot('41-stats');
  app.quit();
};
