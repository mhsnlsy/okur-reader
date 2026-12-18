module.exports = async ({ win, api, lib, app }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = (c) => win.webContents.executeJavaScript(c).catch((e) => { console.log('EV FAIL', c.slice(0, 70), e.message); });
  win.setSize(1180, 820);
  await api.importPaths(['/home/claude/ereader/samples/test.pdf']);
  await ev('location.reload()'); await sleep(1500);
  await ev(`document.querySelector('.card').click()`); await sleep(2500);
  console.log('INFO', JSON.stringify(await ev(`(() => { const h = document.querySelector('.pdfpage'), t = document.querySelector('.textLayer'); const s = [...t.querySelectorAll('span')].slice(0,3).map(x => ({ t: x.textContent.slice(0,20), st: x.getAttribute('style'), r: JSON.stringify(x.getBoundingClientRect()) })); return { h: JSON.stringify(h.getBoundingClientRect()), tl: t.getAttribute('style'), css: getComputedStyle(t).getPropertyValue('--total-scale-factor'), s }; })()`)));
  app.quit();
};
