const fs = require('fs');
const out = '/tmp/shots'; fs.mkdirSync(out, { recursive: true });
module.exports = async ({ win, api, lib, app }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const shot = async (n) => { const img = await win.webContents.capturePage(); fs.writeFileSync(`${out}/${n}.png`, img.toPNG()); };
  const ev = (c) => win.webContents.executeJavaScript(c).catch((e) => { console.log('EV FAIL:', c.slice(0, 90)); });
  const key = (k, extra = '') => ev(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'${k}',bubbles:true${extra}}))`);
  try {
    win.setSize(1180, 820);
    const dir = '/home/claude/ereader/samples/';
    await api.importPaths([dir + 'test-epub3.epub', dir + 'test-kf8.mobi']);
    await ev("location.reload()"); await sleep(1500);
    await ev(`[...document.querySelectorAll('.card')].find(c=>c.textContent.includes('Test Kitabı')).click()`); await sleep(3000);
    await shot('10-epub');
    console.log('status', await ev(`document.querySelector('.status').textContent`));
    for (let i = 0; i < 3; i++) { await key('ArrowRight'); await sleep(700); }
    console.log('after 3 turns', await ev(`document.querySelector('.status').textContent`), await ev(`document.querySelector('.seekrow').textContent`));
    await shot('11-turned');
    // selection and highlight
    await ev(`(()=>{const w=document.querySelector('.stage iframe:last-child').contentWindow;const p=w.document.querySelector('#mr-flow p');const r=w.document.createRange();r.setStart(p.firstChild,0);r.setEnd(p.firstChild,Math.min(30,p.firstChild.length));const s=w.getSelection();s.removeAllRanges();s.addRange(r);})()`);
    await sleep(900);
    await shot('12-selection');
    await ev(`document.querySelector('.selbar .dot').click()`); await sleep(900);
    await shot('13-highlight');
    console.log('highlights', lib.state.highlights.length, JSON.stringify(lib.state.highlights[0]));
    await ev(`document.querySelector('button[title="Yer imi ekle (⌘B)"]').click()`); await sleep(600);
    console.log('bookmarks', lib.state.bookmarks.length);
    // contents
    await ev(`document.querySelector('button[title^="İçindekiler"]').click()`); await sleep(600);
    await shot('14-contents');
    await ev(`document.querySelectorAll('.sidepanel .tabs button')[2].click()`); await sleep(300);
    await shot('15-notes');
    await key('Escape'); await sleep(300);
    // search
    await ev(`document.querySelector('button[title^="Ara"]').click()`); await sleep(400);
    await ev(`(()=>{const i=document.querySelector('.sidepanel input');i.value='istanbul';i.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));})()`); await sleep(900);
    await shot('16-search');
    await ev(`document.querySelectorAll('.sidepanel .hit')[2].click()`); await sleep(1500);
    await shot('17-searchjump');
    // night theme + advanced
    await ev(`document.querySelector('button[title^="Okuma ayarları"]').click()`); await sleep(300);
    await ev(`document.querySelectorAll('.swatch')[2].click()`); await sleep(900);
    await shot('18-night');
    await ev(`[...document.querySelectorAll('.pop button')].find(b=>b.textContent.startsWith('Gelişmiş')).click()`); await sleep(500);
    await ev(`[...document.querySelectorAll('.dialog .tabs button')].find(b=>b.textContent==='Metin stilleri').click()`); await sleep(400);
    await ev(`document.querySelectorAll('.dialog .listbox > div')[24].click()`); await sleep(300);
    await shot('19-styles');
  } catch (e) { console.log('TEST ERROR', e); }
  app.quit();
};
