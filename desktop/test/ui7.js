const fs = require('fs');
module.exports = async ({ win, api, lib, app }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = (c) => win.webContents.executeJavaScript(c).catch((e) => { console.log('EV FAIL', c.slice(0, 70), e.message); });
  const shot = async (n) => fs.writeFileSync('/tmp/shots/' + n + '.png', (await win.webContents.capturePage()).toPNG());
  win.setSize(1180, 820);
  await api.importPaths(['/home/claude/ereader/samples/test.pdf']);
  await ev('location.reload()'); await sleep(1500);
  await ev(`document.querySelector('.card').click()`); await sleep(2500);
  console.log('SPANS', await ev(`document.querySelectorAll('.textLayer span').length`));
  await ev(`(() => { const sp = [...document.querySelectorAll('.textLayer span')].filter(s => s.textContent.trim().length > 15); const a = sp[0], b = sp[1] || sp[0]; const r = document.createRange(); r.setStart(a.firstChild, 2); r.setEnd(b.firstChild, Math.min(10, b.firstChild.length)); const s = getSelection(); s.removeAllRanges(); s.addRange(r); document.querySelector('.pdfwrap').dispatchEvent(new MouseEvent('mouseup', {bubbles: true})); })()`);
  await sleep(400);
  await shot('60-pdf-sel');
  await ev(`document.querySelector('.selbar .dot').click()`); await sleep(500);
  await shot('61-pdf-hl');
  console.log('HL', JSON.stringify(lib.state.highlights.map((h) => ({ loc: h.location.slice(0, 80), text: h.selectedText, color: h.color }))));
  app.quit();
};
