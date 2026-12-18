// Electron smoke test: the "Sayfaya veya yüzdeye git" dialog (page and percent fields).
const fs = require('fs');
const out = '/tmp/shots-goto'; fs.mkdirSync(out, { recursive: true });
module.exports = async ({ win, api, lib, app }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = (c) => win.webContents.executeJavaScript(c);
  const res = [];
  try {
    win.setSize(1180, 820);
    const paras = []; for (let i = 1; i <= 600; i++) paras.push(`Paragraf ${i}. Eski kentin sabahı sisle başlar, martılar çarşının üstünde döner ve herkes acele etmeden işine giderdi; ${i} numaralı sokakta çaylar tazelenirdi.`);
    fs.writeFileSync('/tmp/uzun-kitap.txt', 'Uzun Kitap\n\n' + paras.join('\n\n'));
    await api.importPaths(['/tmp/uzun-kitap.txt']);
    const b = lib.state.books[0];
    await ev('location.reload()'); await sleep(1200);
    await ev(`(()=>{ const c=document.querySelector('.card'); c.click(); })()`); await sleep(3500);
    const label = () => ev(`document.querySelector('.rbar.bottom').innerText.replace(/\\s+/g,' ')`);
    res.push('start: ' + await label());
    res.push('status: ' + await ev(`document.querySelector('.status') ? document.querySelector('.status').innerText.replace(/\\s+/g,' ') : 'YOK'`));
    await ev(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'g',metaKey:true,ctrlKey:true,bubbles:true}))`); await sleep(500);
    res.push('dialog: ' + await ev(`document.querySelector('.dialog') ? document.querySelector('.dialog').innerText.replace(/\\s+/g,' ') : 'YOK'`));
    fs.writeFileSync(out + '/dialog.png', (await win.webContents.capturePage()).toPNG());
    await ev(`(()=>{ const i=document.querySelectorAll('.dialog input')[1]; i.value='50'; i.dispatchEvent(new Event('input',{bubbles:true})); })()`);
    res.push('page field after typing 50%: ' + await ev(`document.querySelectorAll('.dialog input')[0].value`));
    await ev(`[...document.querySelectorAll('.dialog button')].find(x=>x.textContent==='Git').click()`); await sleep(1800);
    res.push('after: ' + await label());
    fs.writeFileSync(out + '/after.png', (await win.webContents.capturePage()).toPNG());
    // page based
    await ev(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'g',metaKey:true,ctrlKey:true,bubbles:true}))`); await sleep(400);
    const total = await ev(`document.querySelectorAll('.dialog input')[0].max`);
    await ev(`(()=>{ const i=document.querySelectorAll('.dialog input')[0]; i.value='10'; i.dispatchEvent(new Event('input',{bubbles:true})); })()`);
    res.push(`pct field after page 10 of ${total}: ` + await ev(`document.querySelectorAll('.dialog input')[1].value`));
    await ev(`[...document.querySelectorAll('.dialog button')].find(x=>x.textContent==='Git').click()`); await sleep(1500);
    res.push('after page: ' + await label());
    // click on the page label opens it too
    await ev(`document.querySelector('.rbar.bottom .seekrow span:last-child').click()`); await sleep(400);
    res.push('label click opens dialog: ' + await ev(`!!document.querySelector('.dialog')`));
  } catch (e) { res.push('TEST ERROR ' + e.stack); }
  fs.writeFileSync('/tmp/ui-goto.txt', res.join('\n'));
  app.quit();
};
