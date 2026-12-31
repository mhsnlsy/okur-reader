'use strict';
// Electron smoke test: the Preview-style PDF toolbar: highlight mode, rotate, markup row, text box, save as.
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
    await ev(`document.querySelector('.card').click()`); await sleep(3000);
    const id = await ev(`window.okur.call('snapshot').then((s) => s.books[0].id)`);
    const btn = (t) => `[...document.querySelectorAll('.pdftools .pt')].find((b) => b.title.startsWith(${JSON.stringify(t)}))`;
    ok(await ev(`!!document.querySelector('.pdftools .prow1')`), 'araç çubuğu var');
    for (const t of ['Uzaklaştır', 'Yakınlaştır', 'Vurgu modu', 'Vurgu rengi', 'Sayfayı döndür', 'Markup', 'Kitap bilgisi', 'Paylaş', 'Ara']) ok(await ev(`!!${btn(t)}`), 'düğme: ' + t);
    const dims = () => ev(`(() => { const r = document.querySelector('.pdfpage').getBoundingClientRect(); return [Math.round(r.width), Math.round(r.height)]; })()`);
    const [w0, h0] = await dims();
    // rotate
    await ev(`${btn('Sayfayı döndür')}.click()`); await sleep(1500);
    const [w1, h1] = await dims();
    ok(w1 !== w0 && Math.abs(w1 / h1 - h0 / w0) < 0.05, `döndürme: ${w0}x${h0} → ${w1}x${h1}`);
    await ev(`${btn('Sayfayı döndür')}.click()`); await sleep(800);
    await ev(`${btn('Sayfayı döndür')}.click()`); await sleep(800);
    await ev(`${btn('Sayfayı döndür')}.click()`); await sleep(1500);
    const [w4, h4] = await dims();
    ok(Math.abs(w4 - w0) < 3 && Math.abs(h4 - h0) < 3, 'dört dönüş = başlangıç');
    // highlight mode: selecting text highlights straight away
    await ev(`${btn('Vurgu modu')}.click()`);
    await ev(`(() => { const sp = [...document.querySelectorAll('.textLayer span')].filter((s) => s.textContent.trim().length > 15)[0]; const r = document.createRange(); r.setStart(sp.firstChild, 2); r.setEnd(sp.firstChild, 12); const s = getSelection(); s.removeAllRanges(); s.addRange(r); document.querySelector('.pdfwrap').dispatchEvent(new MouseEvent('mouseup', { bubbles: true })); })()`);
    await sleep(900);
    let hls = await ev(`window.okur.call('bookData', ${JSON.stringify(id)}).then((d) => d.highlights)`);
    ok(hls.length === 1 && hls[0].color === '#FFD54F' && hls[0].location.includes('@'), 'vurgu modu: seçim hemen vurgulandı');
    ok(await ev(`!document.querySelector('.selbar')`), 'seçim çubuğu çıkmadı');
    ok(await ev(`document.querySelectorAll('.pdfhl i').length > 0`), 'vurgu sayfada görünüyor');
    // markup row + text box
    await ev(`${btn('Vurgu modu')}.click()`);
    await ev(`${btn('Markup')}.click()`);
    ok(await ev(`document.querySelector('.prow2').classList.contains('show')`), 'Markup satırı açıldı');
    await ev(`${btn('Metin kutusu')}.click()`);
    await ev(`(() => { const r = document.querySelector('.pdfpage').getBoundingClientRect(); document.querySelector('.pdfwrap').dispatchEvent(new MouseEvent('click', { bubbles: true, clientX: r.left + r.width * 0.3, clientY: r.top + r.height * 0.5 })); })()`);
    await sleep(600);
    ok(await ev(`!!document.querySelector('.dialog textarea')`), 'metin kutusu penceresi');
    await ev(`(() => { const a = document.querySelector('.dialog textarea'); a.value = 'Çğşıİ deneme notu'; })()`);
    await ev(`[...document.querySelectorAll('.dialog footer button')].find((b) => b.textContent === 'Kaydet').click()`); await sleep(900);
    hls = await ev(`window.okur.call('bookData', ${JSON.stringify(id)}).then((d) => d.highlights)`);
    const tb = hls.find((x) => /;t,/.test(x.location));
    ok(!!tb && tb.note === 'Çğşıİ deneme notu', 'metin kutusu kaydedildi: ' + (tb && tb.location));
    ok(await ev(`document.querySelectorAll('.pdftbl .tb').length === 1 && document.querySelector('.pdftbl .tb').textContent.includes('deneme')`), 'metin kutusu sayfada');
    // drag it
    const before = await ev(`document.querySelector('.pdftbl .tbo').offsetLeft`);
    await ev(`(() => { const el = document.querySelector('.pdftbl .tbo'); const r = el.getBoundingClientRect(); el.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, button: 0, clientX: r.left + 5, clientY: r.top + 5 })); document.dispatchEvent(new MouseEvent('mousemove', { bubbles: true, clientX: r.left + 85, clientY: r.top + 45 })); document.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, clientX: r.left + 85, clientY: r.top + 45 })); })()`);
    await sleep(900);
    const after = await ev(`document.querySelector('.pdftbl .tbo').offsetLeft`);
    ok(after > before + 40, `sürükleyip taşıdı (${before} → ${after})`);
    // save as, written to a file the test chooses
    const r = await api.pdfExport(id, 90, '/tmp/ui-export.pdf');
    ok(r && !r.error && r.marks === 1 && r.boxes === 1 && fs.statSync('/tmp/ui-export.pdf').size > 1000, 'PDF olarak kaydet: ' + JSON.stringify(r));
    // a rotated view still stores page-relative rectangles
    await ev(`${btn('Sayfayı döndür')}.click()`); await sleep(1500);
    ok(await ev(`document.querySelectorAll('.pdfhl i').length > 0 && document.querySelectorAll('.pdftbl .tb').length === 1`), 'döndürülmüş sayfada işaretler yerinde');
    await ev(`document.dispatchEvent(new MouseEvent('mousemove', { bubbles: true, clientX: 600, clientY: 4 }))`); await sleep(600);
    fs.writeFileSync('/tmp/ui-pdftools.png', (await win.webContents.capturePage()).toPNG());
  } catch (e) { out.push('HATA ' + e.stack); bad++; }
  fs.writeFileSync('/tmp/ui-pdftools.txt', out.join('\n') + `\n${bad ? 'BAŞARISIZ' : 'TAMAM'}\n`);
  require('electron').app.exit(bad ? 1 : 0);
};
