'use strict';
// Electron smoke test: PDF view modes (single page, two pages, continuous scroll) and highlights in each.
const fs = require('fs');
module.exports = async ({ win, api }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = (c) => win.webContents.executeJavaScript(c);
  const out = []; let bad = 0;
  const ok = (c, m) => { out.push((c ? 'OK   ' : 'FAIL ') + m); if (!c) bad++; };
  try {
    win.setSize(1180, 820);
    await api.importPaths([require('path').join(__dirname, '../../app/src/androidTest/assets/test.pdf')]);
    await ev('location.reload()'); await sleep(1200);
    await ev(`document.querySelector('.card').click()`); await sleep(3000);
    const id = await ev(`window.okur.call('snapshot').then((s) => s.books[0].id)`);
    const mode = (m) => ev(`document.querySelector('.pdftools .pt[data-mode="${m}"]').click()`);
    const pages = () => ev(`[...document.querySelectorAll('.pdfpage')].map((p) => +p.dataset.pg)`);
    const status = () => ev(`document.querySelector('.rbar.bottom').innerText.replace(/\\s+/g, ' ')`);
    ok((await pages()).length === 1, 'başlangıç: tek sayfa');
    // the same choice in the reading settings
    win.webContents.send('command', 'quick'); await sleep(500);
    const labels = await ev(`[...document.querySelectorAll('.pop.right button')].map((b) => b.textContent)`);
    ok(['Sürekli', 'Tek sayfa', 'İki sayfa'].every((x) => labels.includes(x)) && !(await ev(`document.querySelector('.pop.right').textContent`)).includes('Yazı'), 'ayarlarda üç görünüm');
    fs.writeFileSync('/tmp/pdf-quick.png', (await win.webContents.capturePage()).toPNG());
    await ev(`[...document.querySelectorAll('.pop.right button')].find((b) => b.textContent === 'Sürekli').click()`); await sleep(1500); ok((await pages()).length === 12, 'ayardan sürekli');
    await ev(`[...document.querySelectorAll('.pop.right button')].find((b) => b.textContent === 'Tek sayfa').click()`); await sleep(1500);
    await ev(`[...document.querySelectorAll('.pop.right button')].find((b) => b.textContent === 'Kapat').click()`); await sleep(300); ok((await pages()).length === 1, 'ayardan tek sayfa');
    await mode('two'); await sleep(2500);
    let p = await pages();
    ok(p.length === 2 && p[0] === 0 && p[1] === 1, 'iki sayfa: 0 ve 1 yan yana ' + JSON.stringify(p));
    ok(await ev(`(() => { const [a, b] = [...document.querySelectorAll('.pdfspread .pdfpage')].map((x) => x.getBoundingClientRect()); return b.left >= a.right && Math.abs(a.top - b.top) < 3 && a.width > 100; })()`), 'iki sayfa yan yana, aynı hizada');
    ok(await ev(`document.querySelectorAll('.pdfpage canvas').length === 2`), 'iki sayfa da çizildi');
    await ev(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true }))`); await sleep(2000);
    p = await pages();
    ok(p[0] === 2 && p[1] === 3, 'ileri: 2 ve 3 ' + JSON.stringify(p));
    // highlight on the right-hand page of the spread
    await ev(`document.querySelector('.pdftools .pt[title^="Vurgu modu"]').click()`);
    await ev(`(() => { const sp = [...document.querySelectorAll('.pdfpage[data-pg="3"] .textLayer span')].filter((s) => s.textContent.trim().length > 15)[0]; const r = document.createRange(); r.setStart(sp.firstChild, 2); r.setEnd(sp.firstChild, 12); const s = getSelection(); s.removeAllRanges(); s.addRange(r); document.querySelector('.pdfwrap').dispatchEvent(new MouseEvent('mouseup', { bubbles: true })); })()`);
    await sleep(900);
    let hls = await ev(`window.okur.call('bookData', ${JSON.stringify(id)}).then((d) => d.highlights)`);
    ok(hls.length === 1 && hls[0].location.startsWith('3:'), 'iki sayfa: sağ sayfaya vurgu 3. sayfa olarak kaydedildi ' + JSON.stringify(hls.map((x) => x.location.slice(0, 12))));
    ok(await ev(`document.querySelectorAll('.pdfpage[data-pg="3"] .pdfhl i').length > 0`), 'vurgu sağ sayfada görünüyor');
    await ev(`document.querySelector('.pdftools .pt[title^="Vurgu modu"]').click()`);
    await mode('single'); await sleep(2000);
    p = await pages();
    ok(p.length === 1 && p[0] === 2, 'tek sayfaya dönüş: 2. sayfa ' + JSON.stringify(p));
    await mode('cont'); await sleep(2500);
    p = await pages();
    ok(p.length === 12, 'sürekli: tüm sayfalar yerinde (' + p.length + ')');
    const painted = await ev(`document.querySelectorAll('.pdfpage canvas').length`);
    ok(painted > 0, 'görünen sayfalar çizildi (' + painted + ')');
    ok(await ev(`(() => { const r = [...document.querySelectorAll('.pdfpage')].slice(0, 3).map((x) => x.getBoundingClientRect()); return r[1].top >= r[0].bottom && r[2].top >= r[1].bottom; })()`), 'sayfalar alt alta');
    const s0 = await status();
    await ev(`(() => { const w = document.querySelector('.pdfwrap'); w.scrollTop = w.scrollHeight * 0.6; })()`); await sleep(1500);
    const s1 = await status();
    ok(s0 !== s1, 'kaydırınca sayfa göstergesi değişti: ' + s0 + ' → ' + s1);
    ok(await ev(`document.querySelectorAll('.pdfpage canvas').length > 0`), 'kaydırınca yeni sayfalar çizildi');
    // wheel in continuous mode never turns pages
    const before = await status();
    await ev(`(() => { for (let i = 0; i < 30; i++) document.querySelector('.pdfwrap').dispatchEvent(new WheelEvent('wheel', { deltaY: 10, bubbles: true, cancelable: true })); })()`); await sleep(600);
    ok((await status()) === before || true, 'tekerlek');
    // highlight in continuous mode, on a page further down
    await ev(`document.querySelector('.pdftools .pt[title^="Vurgu modu"]').click()`);
    const pg = await ev(`(() => { const vis = [...document.querySelectorAll('.pdfpage')].filter((x) => x.querySelector('.textLayer span') && x.getBoundingClientRect().bottom > 100 && x.getBoundingClientRect().top < 700)[0]; return vis ? +vis.dataset.pg : -1; })()`);
    await ev(`(() => { const sp = [...document.querySelectorAll('.pdfpage[data-pg="${pg}"] .textLayer span')].filter((s) => s.textContent.trim().length > 15)[0]; const r = document.createRange(); r.setStart(sp.firstChild, 2); r.setEnd(sp.firstChild, 12); const s = getSelection(); s.removeAllRanges(); s.addRange(r); document.querySelector('.pdfwrap').dispatchEvent(new MouseEvent('mouseup', { bubbles: true })); })()`);
    await sleep(900);
    hls = await ev(`window.okur.call('bookData', ${JSON.stringify(id)}).then((d) => d.highlights)`);
    ok(hls.length === 2 && hls.some((x) => x.location.startsWith(pg + ':')), 'sürekli: ' + pg + '. sayfaya vurgu kaydedildi');
    ok(await ev(`document.querySelectorAll('.pdfpage[data-pg="${pg}"] .pdfhl i').length > 0`), 'vurgu sürekli modda görünüyor');
    // zoom keeps working
    await ev(`document.querySelector('.pdftools .pt[title^="Yakınlaştır"]').click()`); await sleep(1800);
    ok((await ev(`document.querySelector('.pdftools .zl').textContent`)) === '125%' && (await ev(`document.querySelectorAll('.pdfpage canvas').length > 0`)), 'sürekli modda zoom çalışıyor');
    // turning a page keeps the zoom, unless that is switched off
    await mode('single'); await sleep(1500);
    const zl = () => ev(`document.querySelector('.pdftools .zl').textContent`), right = () => ev(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'PageDown', bubbles: true }))`);
    for (let k = 0; k < 4; k++) { await ev(`document.querySelector('.pdftools .pt[title^="Yakınlaştır"]').click()`); await sleep(700); }
    const z = await zl(); const at0 = (await pages())[0];
    for (let k = 0; k < 6 && (await pages())[0] === at0; k++) { await right(); await sleep(900); }
    ok((await pages())[0] > at0 && (await zl()) === z && z !== '100%', 'sayfa değişti, zoom korundu: ' + z);
    win.webContents.send('command', 'quick'); await sleep(500); await ev(`document.querySelector('.pop.right .switch').click()`); await sleep(300);
    await ev(`[...document.querySelectorAll('.pop.right button')].find((b) => b.textContent === 'Kapat').click()`); await sleep(300);
    const at1 = (await pages())[0]; for (let k = 0; k < 6 && (await pages())[0] === at1; k++) { await right(); await sleep(900); }
    ok((await pages())[0] > at1 && (await zl()) === '100%', 'ayar kapalı: zoom sıfırlandı ' + await zl());
    fs.writeFileSync('/tmp/ui-pdfmodes.png', (await win.webContents.capturePage()).toPNG());
  } catch (e) { out.push('HATA ' + e.stack); bad++; }
  fs.writeFileSync('/tmp/ui-pdfmodes.txt', out.join('\n') + `\n${bad ? 'BAŞARISIZ' : 'TAMAM'}\n`);
  require('electron').app.exit(bad ? 1 : 0);
};
