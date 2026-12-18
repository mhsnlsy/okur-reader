module.exports = async ({ win, api, lib, app }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = (c) => win.webContents.executeJavaScript(c);
  win.webContents.on('console-message', (e, l, m) => console.log('[console]', m));
  const dir = '/home/claude/ereader/samples/';
  await api.importPaths([dir + 'test-epub3.epub']);
  await ev("location.reload()"); await sleep(1500);
  await ev(`document.querySelector('.card').click()`); await sleep(2500);
  console.log(await ev(`[...document.querySelectorAll('.rbar.top button')].map(b=>b.title).join('|')`));
  try { await ev(`document.querySelectorAll('.rbar.top button')[3].click()`); } catch (e) { console.log('ERR', e.message); }
  await sleep(600);
  console.log(await ev(`document.querySelector('.sidepanel') ? document.querySelector('.sidepanel').innerText.slice(0,300) : 'no panel'`));
  app.quit();
};
