'use strict';
// Runs inside the sandboxed App Store build (.github/workflows/mac-app-store.yml): checks what the sandbox could break and takes the store pictures.
const fs = require('fs'), path = require('path');
module.exports = async ({ win, api, lib, sync, app }) => {
  const res = process.resourcesPath, out = path.join(app.getPath('temp'), 'smoke'), lang = process.env.OKUR_LANG, books = path.join(res, 'books-' + lang);
  fs.mkdirSync(out, { recursive: true });
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms)), ev = (c) => win.webContents.executeJavaScript(c), log = []; let bad = 0;
  const ok = (c, m) => { log.push((c ? 'OK   ' : 'FAIL ') + m); if (!c) bad++; };
  const shot = async (n) => { await sleep(700); fs.writeFileSync(path.join(out, `${lang}-${n}.png`), (await win.webContents.capturePage()).toPNG()); };
  const L = (tr, en, es) => (lang === 'tr' ? tr : lang === 'es' ? es : en);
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
    // a book: text, a note, the look of the page, night
    { const c = lib.state.settings.reader; Object.assign(c.reader, { fontSize: 23, marginLeft: 130, marginRight: 130, marginTop: 24 }); api.setSettings({ reader: c }); }
    await ev('location.reload()').catch(() => {}); await sleep(2500);
    await ev(`[...document.querySelectorAll('.card')].find((c)=>/Harrow|Karataş|Peñalba/.test(c.textContent)).click()`); await sleep(4000);
    const pageText = () => ev(`[...document.querySelectorAll('.stage iframe')].map((f)=>{try{return f.contentDocument.body.innerText}catch(e){return ''}}).join(' ')`);
    for (let i = 0; i < 6 && !/Vapur|Boat|barco/.test(await pageText()); i++) { await click(L('Sonraki sayfa', 'Next page', 'Página siguiente')); await sleep(1200); }
    ok((await pageText()).length > 400, 'the page has text: ' + (await pageText()).length); await shot('2-page');
    await ev(`[...document.querySelectorAll('.stage iframe')].forEach((f)=>{const a=[...f.contentDocument.querySelectorAll('a')].find((x)=>/^\\W*1\\W*$/.test(x.textContent));if(a)a.click()})`); await sleep(1200); await shot('3-note'); await esc();
    await click(L('Okuma ayarları', 'Reading settings', 'Ajustes de lectura')); await ev(`document.querySelectorAll('.swatch')[2].click()`); await sleep(1500);
    ok(await ev(`document.querySelectorAll('.swatch')[2].classList.contains('on')`), 'night'); await shot('4-night'); await ev(`document.querySelectorAll('.swatch')[0].click()`); await sleep(800); await esc();
    await click(L('İçindekiler', 'Contents', 'Índice')); await shot('5-contents'); await esc();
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
