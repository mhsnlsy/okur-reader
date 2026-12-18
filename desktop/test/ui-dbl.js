'use strict';
const fs = require('fs');
module.exports = async ({ win, api }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = (c) => win.webContents.executeJavaScript(c);
  const out = []; let bad = 0; const ok = (c, m) => { out.push((c ? 'OK   ' : 'FAIL ') + m); if (!c) bad++; };
  try {
    win.setSize(1180, 820);
    const paras = []; for (let i = 1; i <= 300; i++) paras.push(`Paragraf ${i}. Eski kentin sabahı sisle başlar, martılar çarşının üstünde döner ve herkes acele etmeden işine giderdi.`);
    fs.writeFileSync('/tmp/dbl-kitap.txt', 'Dbl Kitap\n\n' + paras.join('\n\n'));
    await api.importPaths(['/tmp/dbl-kitap.txt']);
    await ev('location.reload()'); await sleep(1200);
    await ev(`document.querySelector('.card').click()`); await sleep(3000);
    const label = () => ev(`document.querySelector('.rbar.bottom').innerText.replace(/\\s+/g,' ')`);
    const frameClick = (x, detail) => ev(`(() => { const d = document.querySelector('.stage iframe').contentDocument; const y = innerHeight / 2; const el = d.elementFromPoint(${x}, y) || d.body; for (const t of ['mousedown','mouseup','click']) el.dispatchEvent(new MouseEvent(t, { bubbles: true, clientX: ${x}, clientY: y, detail: ${detail} })); })()`);
    const w = await ev('document.querySelector(".stage iframe").clientWidth');
    const x = Math.floor(w * 0.9);
    const p0 = await label();
    // 20 double clicks at the right edge, with different gaps: never a page turn
    for (const gap of [30, 120, 250, 330]) { for (let i = 0; i < 3; i++) { await frameClick(x, 1); await sleep(gap); await frameClick(x, 2); await sleep(700); } }
    ok(await label() === p0, 'çift tıklamalar sayfayı çevirmedi (' + p0 + ')');
    await ev(`document.querySelector('.navbtn.right').click()`); await sleep(900);
    const p1 = await label(); ok(p1 !== p0, 'sağ ok düğmesi sayfayı çevirdi: ' + p1);
    await ev(`document.querySelector('.navbtn.left').click()`); await sleep(900);
    ok(await label() === p0, 'sol ok düğmesi geri döndü');
    await frameClick(x, 1); await sleep(700);
    ok(await label() === p0, 'kenara tek tıklama sayfayı çevirmez');
  } catch (e) { out.push('HATA ' + e.stack); bad++; }
  fs.writeFileSync('/tmp/ui-dbl.txt', out.join('\n') + `\n${bad ? 'BAŞARISIZ' : 'TAMAM'}\n`);
  require('electron').app.exit(bad ? 1 : 0);
};
