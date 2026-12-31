'use strict';
// Electron smoke test: select a word in a PDF; the meaning shows on the selection bar; Çevir saves it and shows the dictionary dialog.
const fs = require('fs');
module.exports = async ({ win, api }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = (c) => win.webContents.executeJavaScript(c);
  const out = []; let bad = 0;
  const ok = (c, m) => { out.push((c ? 'OK   ' : 'FAIL ') + m); if (!c) bad++; };
  try {
    win.setSize(1180, 820);
    await api.importPaths([require('path').join(__dirname, '../../samples/test.pdf')]);
    await ev('location.reload()'); await sleep(1200);
    await ev(`document.querySelector('.card').click()`); await sleep(3500);
    await ev(`(() => { const sp = [...document.querySelectorAll('.textLayer span')].find((s) => /house|city|river|tree/i.test(s.textContent)) || [...document.querySelectorAll('.textLayer span')].filter((s) => s.textContent.trim().length > 4)[0]; sp.firstChild.textContent = 'houses are old'; const m = /[A-Za-z]{4,}/.exec(sp.textContent) || { index: 0, 0: sp.textContent }; const r = document.createRange(); r.setStart(sp.firstChild, m.index); r.setEnd(sp.firstChild, m.index + m[0].length); window.__w = m[0]; const s = getSelection(); s.removeAllRanges(); s.addRange(r); document.querySelector('.pdfwrap').dispatchEvent(new MouseEvent('mouseup', { bubbles: true })); })()`);
    await sleep(900);
    const word = await ev('window.__w');
    ok(await ev(`!!document.querySelector('.selbar')`), 'seçim çubuğu: ' + word);
    ok(await ev(`![...document.querySelectorAll('.selbar button')].some((b) => b.title === 'Sözlük')`), 'Sözlük düğmesi kalktı');
    const q = await ev(`document.querySelector('.selbar .selq') ? document.querySelector('.selbar .selq').textContent : ''`);
    ok(q.length > 0, 'seçim çubuğunda anlam satırı: ' + q);
    fs.writeFileSync('/tmp/ui-translate1.png', (await win.webContents.capturePage()).toPNG());
    // offline: the dictionary dialog opens instead of the browser
    await ev(`Object.defineProperty(navigator, 'onLine', { get: () => false, configurable: true })`);
    await ev(`[...document.querySelectorAll('.selbar button')].find((b) => b.title === 'Çevir').click()`); await sleep(900);
    const dlg = await ev(`document.querySelector('.dialog') ? document.querySelector('.dialog').innerText : ''`);
    ok(/Sözcük defterine eklendi/.test(dlg) && /FreeDict/.test(dlg), 'çevrimdışı: sözlük penceresi + deftere eklendi');
    const list = await ev(`window.okur.call('vocabList')`);
    ok(list.length === 1 && list[0].word.toLowerCase() === word.toLowerCase(), 'defterde kayıt var');
    fs.writeFileSync('/tmp/ui-translate2.png', (await win.webContents.capturePage()).toPNG());
  } catch (e) { out.push('HATA ' + e.stack); bad++; }
  fs.writeFileSync('/tmp/ui-translate.txt', out.join('\n') + `\n${bad ? 'BAŞARISIZ' : 'TAMAM'}\n`);
  require('electron').app.exit(bad ? 1 : 0);
};
