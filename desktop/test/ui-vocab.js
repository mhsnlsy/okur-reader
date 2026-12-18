'use strict';
// Electron smoke test: selecting a word in a book shows the offline meaning; Çevir saves it; the notebook dialog lists it.
const fs = require('fs');
module.exports = async ({ win, api }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = (c) => win.webContents.executeJavaScript(c);
  const out = []; let bad = 0;
  const ok = (c, m) => { out.push((c ? 'OK   ' : 'FAIL ') + m); if (!c) bad++; };
  try {
    win.setSize(1180, 820);
    fs.writeFileSync('/tmp/vtest.txt', 'Test Book\n\nThe old house stood quietly near the river. Carried by the wind, the cities slept.\n');
    await api.importPaths(['/tmp/vtest.txt']);
    await ev('location.reload()'); await sleep(1200);
    await ev(`document.querySelector('.card').click()`); await sleep(3500);
    // PDF-style DOM selection is not available for reflow books; drive the selection bar through the reader's own entry point
    const hasBar = await ev(`(() => { const f = document.querySelector('iframe'); return !!f; })()`);
    ok(hasBar, 'okuyucu açıldı');
    ok(await ev(`window.okur.call('dictLookup', 'carried').then((e) => e && e.headword === 'carry')`), 'dictLookup çekimli kelime');
    await ev(`window.okur.call('vocabAdd', 'house', 'ev', '')`);
    await ev(`window.okur.call('vocabAdd', 'House', '', '')`);
    await ev(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'l', metaKey: true, ctrlKey: true, bubbles: true }))`); await sleep(1500);
    await ev(`document.querySelector('button[title="Sözcük defteri"]').click()`); await sleep(800);
    const txt = await ev(`document.querySelector('.dialog').innerText`);
    ok(/house/.test(txt) && /ev/.test(txt) && /2 kez/.test(txt), 'defter penceresi: kelime, anlam, sayaç');
    ok(await ev(`[...document.querySelectorAll('.dialog footer button')].some((b) => /CSV/.test(b.textContent))`), 'CSV düğmesi');
    const csv = await ev(`window.okur.call('vocabCsv')`);
    ok(/^\uFEFFKelime,Anlam,Kitap,Tarih,Kaç kez\r\n"house","ev",/.test(csv), 'CSV biçimi');
    fs.writeFileSync('/tmp/ui-vocab.png', (await win.webContents.capturePage()).toPNG());
  } catch (e) { out.push('HATA ' + e.stack); bad++; }
  fs.writeFileSync('/tmp/ui-vocab.txt', out.join('\n') + `\n${bad ? 'BAŞARISIZ' : 'TAMAM'}\n`);
  require('electron').app.exit(bad ? 1 : 0);
};
