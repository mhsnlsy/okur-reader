'use strict';
const fs = require('fs');
module.exports = async ({ win, app }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = (c) => win.webContents.executeJavaScript(c);
  const out = []; let bad = 0; const ok = (c, m) => { out.push((c ? 'OK   ' : 'FAIL ') + m); if (!c) bad++; };
  try {
    fs.writeFileSync('/tmp/finder-acilan.txt', 'Finder Kitabi\n\n' + Array.from({ length: 40 }, (_, i) => `Paragraf ${i + 1}. Bu kitap Finder'dan açıldı.`).join('\n\n'));
    await sleep(800);
    app.emit('open-file', { preventDefault() {} }, '/tmp/finder-acilan.txt');
    await sleep(2500);
    ok(await ev(`!!document.querySelector('.stage iframe, .pdfwrap')`), 'Finder\'dan gelen dosya okuyucuda açıldı');
    ok(/finder/i.test(await ev(`document.querySelector('.rbar.top').innerText`)), 'doğru kitap: ' + (await ev(`document.querySelector('.rbar.top').innerText`)).replace(/\s+/g, ' '));
  } catch (e) { out.push('HATA ' + e.stack); bad++; }
  fs.writeFileSync('/tmp/ui-open.txt', out.join('\n') + `\n${bad ? 'BAŞARISIZ' : 'TAMAM'}\n`);
  require('electron').app.exit(bad ? 1 : 0);
};
