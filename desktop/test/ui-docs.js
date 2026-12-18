// Electron smoke test: imports every document format, opens each one in the reader and checks the rendered page.
const fs = require('fs');
const out = '/tmp/shots-docs'; fs.mkdirSync(out, { recursive: true });
module.exports = async ({ win, api, lib, app }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = (c) => win.webContents.executeJavaScript(c);
  const res = [];
  try {
    win.setSize(1180, 820);
    const dir = '/home/claude/ereader/samples/docs/';
    const files = ['ornek.docx', 'ornek.doc', 'ornek.rtf', 'ornek.html', 'ornek.txt', 'word-stilleri.docx'];
    const r = await api.importPaths(files.map((f) => dir + f));
    res.push('import ' + JSON.stringify(r));
    for (const b of lib.state.books) api.updateBook(b.id, { title: `Kitap${b.id}x` });
    for (const b of lib.state.books) {
      await ev('location.reload()'); await sleep(1200);
      const info = await api.openBook(b.id);
      await ev(`(async()=>{ const c=[...document.querySelectorAll('.card')].find(x=>x.textContent.includes('Kitap'+${b.id}+'x')); if(c) c.click(); })()`);
      await sleep(2200);
      await ev(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowRight',bubbles:true}))`); await sleep(900);
      const frames = await ev(`(()=>{ const f=document.querySelector('iframe'); try { return f.contentDocument.body.innerText.slice(0,120); } catch(e){ return 'ERR '+e.message; } })()`);
      const img = await win.webContents.capturePage();
      fs.writeFileSync(`${out}/${b.fileType}-${b.id}.png`, img.toPNG());
      res.push(`${b.fileType} ${b.fileName} toc=${info.toc.length} chapters=${info.chapters.length} text=${JSON.stringify(frames)}`);
      await ev(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`); await sleep(300);
      await api.closeBook(info.token);
    }
  } catch (e) { res.push('TEST ERROR ' + e.stack); }
  fs.writeFileSync('/tmp/ui-docs.txt', res.join('\n'));
  app.quit();
};
