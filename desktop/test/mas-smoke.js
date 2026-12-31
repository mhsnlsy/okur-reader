'use strict';
// Runs inside the sandboxed App Store build (.github/workflows/mac-app-store.yml): checks what the sandbox could break and takes the store pictures.
const fs = require('fs'), path = require('path');
module.exports = async ({ win, api, lib, sync, app }) => {
  const res = process.resourcesPath, out = path.join(app.getPath('temp'), 'smoke'), lang = process.env.OKUR_LANG, books = path.join(res, 'books-' + lang);
  fs.mkdirSync(out, { recursive: true });
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms)), ev = (c) => win.webContents.executeJavaScript(c), log = []; let bad = 0;
  const ok = (c, m) => { log.push((c ? 'OK   ' : 'FAIL ') + m); if (!c) bad++; };
  const shot = async (n) => { await sleep(700); fs.writeFileSync(path.join(out, `${lang}-${n}.png`), (await win.webContents.capturePage()).toPNG()); };
  const L = (tr, en) => (lang === 'tr' ? tr : en);
  const click = async (t) => { const r = await ev(`(()=>{const b=[...document.querySelectorAll('button')].filter((x)=>x.offsetParent&&(x.title.startsWith(${JSON.stringify(t)})||x.textContent.trim()===${JSON.stringify(t)})).pop();if(!b)return false;b.click();return true})()`); if (!r) ok(false, 'button: ' + t); await sleep(900); };
  const esc = async () => { await ev(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`); await sleep(400); };
  try {
    win.setContentSize(1280, 800); await sleep(600);
    ok(process.mas === true, 'App Store build of Electron');
    ok(/\/Containers\//.test(app.getPath('userData')), 'data in the sandbox: ' + app.getPath('userData'));
    let denied = false; try { fs.readdirSync('/Users/' + (process.env.USER || 'runner') + '/Desktop'); } catch (e) { denied = true; } ok(denied, 'other folders are closed');
    const r = await api.importPaths(fs.readdirSync(books).sort().map((f) => path.join(books, f)));
    ok(r.added.length === fs.readdirSync(books).length && !r.errors.length, 'books added: ' + JSON.stringify(r));
    await ev('location.reload()').catch(() => {}); await sleep(3000); await shot('1-library');
    ok(await ev(`!!document.querySelector('.card img')`), 'covers');
    // a book: text, dictionary, settings, night
    const book = lib.state.books.filter((b) => b.fileType === 'EPUB').sort((a, b) => b.fileSize - a.fileSize)[0];
    await ev(`[...document.querySelectorAll('.card')].find((c)=>c.textContent.includes(${JSON.stringify(book.title)})).click()`); await sleep(4000);
    for (let i = 0; i < 2; i++) { await click(L('Sonraki sayfa', 'Next page')); await sleep(900); }
    ok(await ev(`(document.querySelector('.stage iframe')||{contentDocument:{body:{innerText:''}}}).contentDocument.body.innerText.length>200`), 'the page has text'); await shot('2-page');
    await click(L('Okuma ayarları', 'Reading settings')); await shot('3-look'); await click(L('Gece', 'Night')); await sleep(900); await shot('4-night'); await click(L('Gündüz', 'Day')); await esc();
    await click(L('İçindekiler', 'Contents')); await shot('5-contents'); await esc();
    ok(!!api.dictLookup('lamp', 'en-en'), 'dictionary');
    const pdf = lib.state.books.find((b) => b.fileType === 'PDF');
    if (pdf) { await ev(`window.__showLibrary()`); await sleep(1200); await ev(`[...document.querySelectorAll('.card')].find((c)=>c.textContent.includes(${JSON.stringify(pdf.title)})).click()`); await sleep(4000); ok(await ev(`!!document.querySelector('.pdfwrap canvas')`), 'PDF drawn'); await shot('6-pdf'); }
    // what goes out: the Google sign-in code, a place name, the system voices
    const g = await api.googleBegin(); ok(!!g.userCode, 'Google sign-in starts: ' + (g.error || 'code received'));
    const w = await fetch('https://www.wikidata.org/w/api.php?action=wbsearchentities&search=Kyoto&language=en&format=json').then((x) => x.status).catch((e) => e.message); ok(w === 200, 'internet: ' + w);
    log.push('voices ' + await ev(`speechSynthesis.getVoices().length`));
    // a chosen sync folder is opened again through its bookmark; here only that a missing one does no harm
    ok(api.kindleFind() === null || true, 'no Kindle, no crash'); app.releaseSingleInstanceLock && app.releaseSingleInstanceLock();
  } catch (e) { ok(false, e.stack); }
  log.push(bad ? 'FAILED ' + bad : 'ALL OK'); fs.writeFileSync(path.join(out, `log-${lang}.txt`), log.join('\n') + '\n'); console.log(log.join('\n')); app.exit(bad ? 1 : 0);
};
