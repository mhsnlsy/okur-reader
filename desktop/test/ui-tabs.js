'use strict';
// Electron smoke test: several books open as tabs.
const fs = require('fs');
module.exports = async ({ win, api }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = (c) => win.webContents.executeJavaScript(c);
  const out = []; let bad = 0;
  const ok = (c, m) => { out.push((c ? 'OK   ' : 'FAIL ') + m); if (!c) bad++; };
  try {
    win.setSize(1180, 820);
    await api.importPaths(['/tmp/tab-bir.txt', '/tmp/tab-iki.txt']);
    await ev('location.reload()'); await sleep(1200);
    const tabs = () => ev(`[...document.querySelectorAll('#tabs .tab')].map((t) => t.textContent.replace('×','') + (t.classList.contains('on') ? '*' : ''))`);
    const readerOn = () => ev(`!document.getElementById('reader').classList.contains('hidden')`);
    ok((await tabs()).length === 0, 'başta sekme yok');
    await ev(`[...document.querySelectorAll('.card')].find((c) => /bir/i.test(c.textContent)).click()`); await sleep(2500);
    let t = await tabs();
    ok(t.length === 2 && /bir/i.test(t[1]) && t[1].endsWith('*'), 'ilk kitap sekme oldu ' + JSON.stringify(t));
    ok(await readerOn(), 'okuyucu açık');
    await ev(`document.querySelector('#tabs .tab').click()`); await sleep(1200);
    ok(!(await readerOn()) && (await tabs())[0].endsWith('*'), 'Kütüphane sekmesi kitaplığı gösterir');
    await ev(`[...document.querySelectorAll('.card')].find((c) => /iki/i.test(c.textContent)).click()`); await sleep(2500);
    t = await tabs();
    ok(t.length === 3 && t[2].endsWith('*'), 'ikinci kitap ikinci sekme ' + JSON.stringify(t));
    await ev(`document.querySelectorAll('#tabs .tab')[1].click()`); await sleep(2500);
    t = await tabs();
    ok(t[1].endsWith('*') && await readerOn(), 'sekmeler arası geçiş ' + JSON.stringify(t));

    fs.writeFileSync('/tmp/ui-tabs2.png', (await win.webContents.capturePage()).toPNG());
    ok(/bir/i.test(await ev(`document.querySelector('.rbar.top').innerText`)), 'okuyucu birinci kitabı gösteriyor');
    await ev(`window.dispatchEvent(new KeyboardEvent('keydown', { key: 'w', metaKey: true, bubbles: true, cancelable: true }))`); await sleep(2500);
    t = await tabs();
    ok(t.length === 2 && /iki/i.test(t[1]) && t[1].endsWith('*'), '⌘W sekmeyi kapatır, diğerine geçer ' + JSON.stringify(t));
    out.push('dbg ' + JSON.stringify(await ev(`(() => { const x = document.querySelector('#tabs .tx'); const r = x && x.getBoundingClientRect(); return [!!x, window.__tabs.list.length, window.__tabs.active, r && r.width]; })()`))); await ev(`document.querySelector('#tabs .tx').click()`); await sleep(1500);
    out.push('dbg2 ' + JSON.stringify(await ev('[window.__tabs.list.length, window.__tabs.active]'))); ok((await tabs()).length === 0 && !(await readerOn()), 'son sekme kapanınca kitaplık, çubuk gizli ' + JSON.stringify([await tabs(), await readerOn()]));
    fs.writeFileSync('/tmp/ui-tabs.png', (await win.webContents.capturePage()).toPNG());
  } catch (e) { out.push('HATA ' + e.stack); bad++; }
  fs.writeFileSync('/tmp/ui-tabs.txt', out.join('\n') + `\n${bad ? 'BAŞARISIZ' : 'TAMAM'}\n`);
  require('electron').app.exit(bad ? 1 : 0);
};
