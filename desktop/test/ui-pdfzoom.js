'use strict';
// Electron smoke test: PDF zoom with pinch (ctrl+wheel), buttons, keys and the menu commands.
const fs = require('fs');
module.exports = async ({ win, api }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = (c) => win.webContents.executeJavaScript(c);
  const out = []; let bad = 0;
  const ok = (c, m) => { out.push((c ? 'OK   ' : 'FAIL ') + m); if (!c) bad++; };
  try {
    win.setSize(1180, 820);
    await api.importPaths(['/home/claude/ereader/samples/test.pdf']);
    await ev('location.reload()'); await sleep(1200);
    await ev(`document.querySelector('.card').click()`); await sleep(3000);
    const info = () => ev(`(() => { const p = document.querySelector('.pdfpage'), w = document.querySelector('.pdfwrap'); return { pw: Math.round(p.getBoundingClientRect().width), label: document.querySelector('.pdftools .zl').textContent, sx: w.scrollWidth > w.clientWidth + 2, cw: document.querySelector('.pdfpage canvas').width }; })()`);
    const base = await info();
    ok(base.label === '100%' && base.pw > 100, 'başlangıç %100, sayfa çizildi');
    // pinch out: ctrl+wheel with negative deltaY, as the trackpad sends it
    await ev(`(() => { for (let i = 0; i < 12; i++) document.querySelector('.pdfwrap').dispatchEvent(new WheelEvent('wheel', { deltaY: -20, ctrlKey: true, clientX: 600, clientY: 300, bubbles: true, cancelable: true })); })()`);
    await sleep(1500);
    const z1 = await info();
    ok(parseInt(z1.label) > 150 && z1.pw > base.pw * 1.5, 'pinch ile yakınlaştı (' + z1.label + ')');
    ok(z1.sx, 'yakınlaşınca yatay kaydırma var');
    ok(z1.cw > base.cw * 1.4, 'sayfa yeniden, keskin çizildi');
    // trackpad two-finger scroll must scroll, not turn the page
    const before = await ev(`document.querySelector('.rbar.bottom').innerText.replace(/\\s+/g,' ')`);
    await ev(`document.querySelector('.pdfwrap').scrollTop = 0`);
    await ev(`document.querySelector('.pdfwrap').dispatchEvent(new WheelEvent('wheel', { deltaY: 30, bubbles: true, cancelable: true }))`);
    await sleep(300);
    ok((await ev(`document.querySelector('.rbar.bottom').innerText.replace(/\\s+/g,' ')`)) === before, 'yakınken tekerlek sayfa çevirmiyor');
    // sideways scrolling at the bottom edge, and momentum right after scrolling, must not turn the page
    const bar = () => ev(`document.querySelector('.rbar.bottom').innerText.replace(/\\s+/g,' ')`);
    const W = (dx, dy) => ev(`document.querySelector('.pdfwrap').dispatchEvent(new WheelEvent('wheel', { deltaX: ${dx}, deltaY: ${dy}, bubbles: true, cancelable: true }))`);
    await ev(`(() => { const w = document.querySelector('.pdfwrap'); w.scrollTop = w.scrollHeight; })()`);
    for (let i = 0; i < 12; i++) { await W(60, 25); await sleep(20); }
    await sleep(300);
    ok((await bar()) === before, 'alt kenarda yana kaydırma sayfa çevirmiyor');
    await ev(`(() => { const w = document.querySelector('.pdfwrap'); w.scrollTop = w.scrollHeight - w.clientHeight - 300; })()`);
    await W(0, 20); await sleep(30);
    await ev(`(() => { const w = document.querySelector('.pdfwrap'); w.scrollTop = w.scrollHeight; })()`);
    await ev(`(async () => { for (let i = 0; i < 20; i++) { document.querySelector('.pdfwrap').dispatchEvent(new WheelEvent('wheel', { deltaY: 40, bubbles: true, cancelable: true })); await new Promise((r) => setTimeout(r, 16)); } })()`);
    await sleep(300);
    ok((await bar()) === before, 'kaydırma ivmesi sayfa çevirmiyor');
    await sleep(600);
    for (let i = 0; i < 8; i++) { await W(0, 40); await sleep(20); }
    await sleep(1500);
    ok((await bar()) !== before, 'dinlendikten sonra bilinçli itme sayfayı çeviriyor');
    await ev(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowLeft', bubbles: true }))`); await sleep(1500);
    // fit button
    await ev(`document.querySelector('.pdftools .zl').click()`); await sleep(4000);
    const z2 = await info();
    ok(z2.label === '100%' && Math.abs(z2.pw - base.pw) < 3, 'sığdır düğmesi ' + JSON.stringify([base, z2]));
    // + button and keys
    await ev(`[...document.querySelectorAll('.pdftools .pt')].find((b) => b.title.startsWith('Yakınlaştır')).click()`); await sleep(1200);
    ok((await info()).label === '125%', '+ düğmesi %125');
    await ev(`document.dispatchEvent(new KeyboardEvent('keydown', { key: '=', metaKey: true, ctrlKey: true, bubbles: true }))`); await sleep(1200);
    ok((await info()).label === '156%', '⌘+ ile %156');
    await ev(`document.dispatchEvent(new KeyboardEvent('keydown', { key: '0', metaKey: true, ctrlKey: true, bubbles: true }))`); await sleep(1500);
    ok((await info()).label === '100%', '⌘0 sığdırır');
    // zoom survives a page turn
    await ev(`[...document.querySelectorAll('.pdftools .pt')].find((b) => b.title.startsWith('Yakınlaştır')).click()`); await sleep(1200);
    await ev(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true }))`); await sleep(1500);
    ok((await info()).label === '125%', 'sayfa çevirince zoom korunur');
    fs.writeFileSync('/tmp/ui-pdfzoom.png', (await win.webContents.capturePage()).toPNG());
  } catch (e) { out.push('HATA ' + e.stack); bad++; }
  fs.writeFileSync('/tmp/ui-pdfzoom.txt', out.join('\n') + `\n${bad ? 'BAŞARISIZ' : 'TAMAM'}\n`);
  require('electron').app.exit(bad ? 1 : 0);
};
