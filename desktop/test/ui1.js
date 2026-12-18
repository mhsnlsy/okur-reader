const fs = require('fs');
const out = '/tmp/shots'; fs.mkdirSync(out, { recursive: true });
module.exports = async ({ win, api, lib, app }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const shot = async (n) => { const img = await win.webContents.capturePage(); fs.writeFileSync(`${out}/${n}.png`, img.toPNG()); };
  const ev = (c) => win.webContents.executeJavaScript(c);
  try {
    win.setSize(1180, 820);
    const dir = '/home/claude/ereader/samples/';
    const r = await api.importPaths([dir + 'test-epub3.epub', dir + 'test-mobi6.mobi', dir + 'test.pdf']);
    console.log('import', JSON.stringify(r));
    await ev("location.reload()"); await sleep(1500);
    await shot('01-library');
    const b = lib.state.books.find((x) => x.fileType === 'EPUB');
    await ev(`document.querySelector('.card').click()`); await sleep(2500);
    await shot('02-reader');
    console.log('state', await ev(`JSON.stringify(document.querySelector('.status')?.textContent)`));
    await ev(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowRight',bubbles:true}))`); await sleep(900);
    await shot('03-next');
    await ev(`document.querySelector('button[title^="Okuma ayarları"]').click()`); await sleep(500);
    await shot('04-quick');
  } catch (e) { console.log('TEST ERROR', e); }
  app.quit();
};
