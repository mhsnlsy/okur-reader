// Electron smoke test: in a PDF a click in the upper fifth shows the bars, also at the edges; below it the edges turn the page.
const fs = require('fs'), path = require('path');
module.exports = async ({ win, api, app }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms)), ev = (c) => win.webContents.executeJavaScript(c), res = [];
  const click = (x, y) => { const [w, h] = win.getContentSize(); for (const type of ['mouseDown', 'mouseUp']) win.webContents.sendInputEvent({ type, x: Math.round(x * w), y: Math.round(y * h), button: 'left', clickCount: 1 }); };
  const page = () => ev(`document.querySelector('.rbar.bottom').innerText.replace(/\\s+/g,' ')`);
  const bars = () => ev(`getComputedStyle(document.querySelector('.rbar.bottom')).opacity + getComputedStyle(document.querySelector('.rbar.bottom')).transform + document.querySelector('.rbar.bottom').className`);
  try {
    win.setSize(1180, 820);
    await api.importPaths([path.join(__dirname, '../../app/src/androidTest/assets/test.pdf')]);
    await api.setSettings({ pdfView: 'single' });
    await ev('location.reload()'); await sleep(1500); await ev(`document.querySelector('.card').click()`); await sleep(4000);
    win.webContents.send('menu', 'viewSingle'); await sleep(1000);
    for (const [x, y] of [[0.1, 0.15], [0.9, 0.15], [0.9, 0.6]]) { const p = await page(), b = await bars(); click(x, y); await sleep(1500); res.push(`${x},${y}: page changed=${p !== (await page())} bars changed=${b !== (await bars())}`); }
  } catch (e) { res.push('TEST ERROR ' + e.stack); }
  fs.writeFileSync('/tmp/ui-pdftop.txt', res.join('\n')); app.quit();
};
