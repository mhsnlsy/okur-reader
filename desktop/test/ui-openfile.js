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
    // the app stays alive with its window closed (macOS): a file from Finder must bring a window back
    const { BrowserWindow } = require('electron');
    app.removeAllListeners('window-all-closed');
    win.close(); await sleep(800);
    ok(BrowserWindow.getAllWindows().length === 0, 'pencere kapandı, uygulama yaşıyor');
    fs.writeFileSync('/tmp/finder-ikinci.txt', 'Ikinci Finder\n\nMetin metin metin.\n');
    app.emit('open-file', { preventDefault() {} }, '/tmp/finder-ikinci.txt');
    await sleep(4000);
    const w2 = BrowserWindow.getAllWindows()[0];
    ok(!!w2, 'yeni pencere açıldı');
    const t2 = w2 ? await w2.webContents.executeJavaScript(`(document.querySelector('.rbar.top') || {}).innerText || ''`) : '';
    ok(/ikinci/i.test(t2), 'pencere kapalıyken gelen dosya açıldı: ' + t2.replace(/\s+/g, ' '));
  } catch (e) { out.push('HATA ' + e.stack); bad++; }
  fs.writeFileSync('/tmp/ui-open.txt', out.join('\n') + `\n${bad ? 'BAŞARISIZ' : 'TAMAM'}\n`);
  require('electron').app.exit(bad ? 1 : 0);
};
