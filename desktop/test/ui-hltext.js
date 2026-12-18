// Electron smoke test: selection bar with translate / web / share, and the highlights text dialog.
const fs = require('fs');
const out = '/tmp/shots-hl'; fs.mkdirSync(out, { recursive: true });
module.exports = async ({ win, api, lib, app }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = (c) => win.webContents.executeJavaScript(c);
  const res = [];
  try {
    win.setSize(1180, 820);
    await api.importPaths(['/tmp/uzun-kitap.txt']);
    const b = lib.state.books[0];
    await api.addHighlight({ bookId: b.id, selectedText: 'Paragraf 3. Eski kentin sabahı', location: '0:300:330', color: '#81C784', note: 'yeşil not' });
    await api.addHighlight({ bookId: b.id, selectedText: 'Paragraf 1 sarı', location: '0:20:40', color: '#FFD54F', note: '' });
    await ev('location.reload()'); await sleep(1200);
    await ev(`document.querySelector('.card').dispatchEvent(new MouseEvent('contextmenu',{bubbles:true,clientX:200,clientY:200}))`); await sleep(300);
    res.push('menu: ' + await ev(`[...document.querySelectorAll('.menu button')].map(x=>x.textContent).join(' | ')`));
    await ev(`[...document.querySelectorAll('.menu button')].find(x=>x.textContent.includes('Vurgu ve notlar')).click()`); await sleep(500);
    res.push('dialog: ' + await ev(`document.querySelector('.dialog pre').innerText.replace(/\\n/g,' ⏎ ')`));
    fs.writeFileSync(out + '/dialog.png', (await win.webContents.capturePage()).toPNG());
    res.push('buttons: ' + await ev(`[...document.querySelectorAll('.dialog button')].map(x=>x.textContent).join(' | ')`));
    await ev(`[...document.querySelectorAll('.dialog button')].find(x=>x.textContent==='Kapat').click()`); await sleep(300);
    await ev(`document.querySelector('.card').click()`); await sleep(3500);
    await ev(`(()=>{ const w=[...document.querySelectorAll('iframe')].map(f=>f.contentWindow).find(x=>x.MR); const d=w.document; const n=d.querySelector('#mr-flow').querySelector('p, div'); const t=[...d.querySelectorAll('#mr-flow *')].find(e=>e.firstChild&&e.firstChild.nodeType===3&&e.firstChild.data.length>40).firstChild; const r=d.createRange(); r.setStart(t,0); r.setEnd(t,30); const s=w.getSelection(); s.removeAllRanges(); s.addRange(r); })()`); await sleep(900);
    res.push('selbar: ' + await ev(`document.querySelector('.selbar') ? [...document.querySelectorAll('.selbar button')].map(x=>x.title||'●').join(' | ') : 'YOK'`));
    fs.writeFileSync(out + '/selbar.png', (await win.webContents.capturePage()).toPNG());
  } catch (e) { res.push('TEST ERROR ' + e.stack); }
  fs.writeFileSync('/tmp/ui-hltext.txt', res.join('\n'));
  app.quit();
};
