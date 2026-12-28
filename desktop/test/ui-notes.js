// Electron smoke test: a note reference opens the note over the page, the book stays where it is; an ordinary link still moves it.
const fs = require('fs'), path = require('path');
const out = '/tmp/shots-notes'; fs.mkdirSync(out, { recursive: true });
module.exports = async ({ win, api, lib, app }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = (c) => win.webContents.executeJavaScript(c);
  const res = [];
  const click = (id) => ev(`document.querySelector('iframe:not(.counter)').contentWindow.document.getElementById('${id}').click()`);
  const status = () => ev(`document.querySelector('.rbar.bottom').innerText.replace(/\\s+/g,' ')`);
  try {
    win.setSize(1180, 820);
    await api.importPaths([path.join(__dirname, '../../app/src/androidTest/assets/notes.epub')]);
    await ev('location.reload()'); await sleep(1500);
    await ev(`document.querySelector('.card').click()`); await sleep(3500);
    const before = await status();
    for (const id of ['a1', 'a2', 'a9', 'a11']) {
      await click(id); await sleep(500);
      const t = await ev(`document.querySelector('.fn-text') ? document.querySelector('.fn-text').textContent : ''`);
      res.push(`${id}: ${t ? 'ok' : 'FAIL'} ${JSON.stringify(t)} moved=${(await status()) !== before}`);
    }
    fs.writeFileSync(out + '/note.png', (await win.webContents.capturePage()).toPNG());
    await ev(`[...document.querySelectorAll('.pop button')].find(x=>x.textContent==='Notun yerine git').click()`); await sleep(1000);
    await click('b2'); await sleep(2500);
    res.push(`link moves: ${(await status()) !== before} popup=${await ev(`!!document.querySelector('.fn-text')`)}`);
  } catch (e) { res.push('TEST ERROR ' + e.stack); }
  fs.writeFileSync('/tmp/ui-notes.txt', res.join('\n'));
  app.quit();
};
