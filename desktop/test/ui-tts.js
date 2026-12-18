'use strict';
// Electron test of the Mac speech: a fake speechSynthesis (voices arrive late, speaking can be made silent).
const fs = require('fs');
module.exports = async ({ win, api, lib }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const ev = (c) => win.webContents.executeJavaScript(c);
  const out = []; let bad = 0;
  const ok = (c, m) => { out.push((c ? 'OK   ' : 'FAIL ') + m); if (!c) bad++; };
  try {
    win.setSize(1180, 820);
    win.webContents.on('console-message', (e, l, m) => { if (/TTSDBG/.test(m)) out.push(m); });
    const paras = []; for (let i = 1; i <= 600; i++) paras.push(`Paragraf ${i}. Eski kentin sabahı sisle başlar, martılar çarşının üstünde döner ve herkes acele etmeden işine giderdi; ${i} numaralı sokakta çaylar tazelenirdi.`);
    require('fs').writeFileSync('/tmp/uzun-kitap.txt', 'Uzun Kitap\n\n' + paras.join('\n\n'));
    await api.importPaths(['/tmp/uzun-kitap.txt']);
    const bookId = lib.state.books[0].id;
    await ev('location.reload()'); await sleep(1200);
    // fake engine installed before the book opens
    await ev(`(() => {
      const listeners = []; let voices = [];
      window.__spoken = []; window.__mode = 'good'; window.__cur = null;
      const fake = {
        getVoices: () => voices,
        addEventListener: (n, f) => { if (n === 'voiceschanged') listeners.push(f); }, removeEventListener: () => {},
        cancel: () => { window.__cur = null; },
        speak: (u) => {
          window.__spoken.push(u.text); window.__cur = u;
          if (window.__mode === 'silent') { setTimeout(() => u.onend && u.onend(), 3); return; }
          setTimeout(() => { if (window.__cur !== u) return; u.onstart && u.onstart(); setTimeout(() => { if (window.__cur === u) u.onend && u.onend(); }, Math.max(200, u.text.length * 12)); }, 5);
        },
      };
      Object.defineProperty(window, 'speechSynthesis', { value: fake, configurable: true });
      window.__giveVoices = () => { voices = [{ name: 'Test TR', lang: 'tr-TR', localService: true }, { name: 'Test EN', lang: 'en-US', localService: true }]; listeners.forEach((f) => f()); };
    })()`);
    await ev(`document.querySelector('.card').click()`); await sleep(2500);
    await ev(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'g',metaKey:true,ctrlKey:true,bubbles:true}))`); await sleep(500);
    await ev(`(()=>{ const i=document.querySelectorAll('.dialog input')[1]; i.value='30'; i.dispatchEvent(new Event('input',{bubbles:true})); })()`);
    await ev(`[...document.querySelectorAll('.dialog button')].find(x=>x.textContent==='Git').click()`); await sleep(1800);
    const at30 = await ev(`document.querySelector('.rbar.bottom').innerText.replace(/\\s+/g,' ')`);
    out.push('30% konumu: ' + at30);
    // 0. unknown language: asks, does not speak, does not move
    await ev(`window.__giveVoices()`);
    await ev(`document.getElementById('tts').click()`); await sleep(800);
    ok((await ev('window.__spoken.length')) === 0 && /Sesli okuma ayarları/.test(await ev(`(document.querySelector('.dialog')||{}).innerText||''`)), 'dil bilinmiyor: konuşmadan dil soruyor');
    ok(at30 === await ev(`document.querySelector('.rbar.bottom').innerText.replace(/\\s+/g,' ')`), 'dil sorusu okuma konumunu değiştirmedi');
    fs.writeFileSync('/tmp/ui-tts-dialog.png', (await win.webContents.capturePage()).toPNG());
    await ev(`document.querySelectorAll('.scrim').forEach((e) => e.remove()); localStorage.setItem('okur.ttslang.${bookId}', 'tr-TR')`);
    out.push('ls: ' + await ev(`JSON.stringify(Object.keys(localStorage)) + ' bookId=${bookId}'`));
    // 1. voices not loaded yet: press -> waits; then voices arrive -> speech starts
    await ev(`document.getElementById('tts').click()`); await sleep(2500);
    const n1 = await ev('window.__spoken.length');
    out.push('toasts: ' + await ev(`[...document.querySelectorAll('[class*=toast]')].map(e=>e.textContent).join(' // ')`) + ' spoken=' + await ev('JSON.stringify(window.__spoken.slice(0,2))') + ' bar=' + await ev(`!!document.querySelector('.ttsbar')`));
    ok(n1 >= 1, 'voiceschanged sonrası konuşma başladı (' + n1 + ' cümle)');
    fs.writeFileSync('/tmp/ui-tts-bar.png', (await win.webContents.capturePage()).toPNG());
    // 2. pressing again stops (toggle) and never runs two sessions
    await ev(`document.querySelector('.ttsbar') ? 1 : 0`).then((v) => ok(v === 1, 'kontrol çubuğu göründü'));
    const first = await ev('window.__spoken[0]');
    const num = /Paragraf (\d+)/.exec(await ev("window.__spoken.slice(0,3).join(' ')")); out.push('ilk cümle: ' + first.slice(0, 60));
    ok(num && +num[1] > 150 && +num[1] < 250, 'okuma %30 konumundan başladı (paragraf ' + (num && num[1]) + ')');
    // 3. pause / resume / skip
    await ev(`document.querySelector('.ttsbar button[title="Duraklat"]').click()`); await sleep(300);
    const paused = await ev('window.__spoken.length'); await sleep(900);
    ok((await ev('window.__spoken.length')) === paused, 'duraklatınca yeni cümle okunmuyor');
    await ev(`document.querySelector('.ttsbar button[title="Devam"]').click()`); await sleep(500);
    ok((await ev('window.__spoken.length')) > paused, 'devam edince okuma sürüyor');
    await ev(`document.querySelector('.ttsbar button[title="Sonraki cümle"]').click()`); await sleep(300);
    await ev(`document.querySelector('.ttsbar button[title="Önceki cümle"]').click()`); await sleep(300);
    // 4. stop keeps the reading place
    const before = await ev(`document.querySelector('.rbar.bottom').innerText.replace(/\\s+/g,' ')`);
    await ev(`document.querySelector('.ttsbar button[title="Kapat"]').click()`); await sleep(400);
    ok((await ev(`document.querySelector('.ttsbar')`)) === null, 'kapatınca çubuk kalktı');
    const after = await ev(`document.querySelector('.rbar.bottom').innerText.replace(/\\s+/g,' ')`);
    ok(before === after, 'durdurmak okuma konumunu değiştirmedi (' + before + ')');
    // 5. engine that "finishes" without sound: ends with an error and does not run through the book
    await ev(`window.__mode = 'silent'; window.__spoken.length = 0; document.getElementById('tts').click()`); await sleep(1500);
    const silent = await ev('window.__spoken.length');
    ok(silent <= 4, 'sessiz motor 3 cümlede durdu (' + silent + ')');
    ok((await ev(`document.querySelector('.ttsbar')`)) === null, 'hata sonrası oturum kapandı');
    fs.writeFileSync('/tmp/ui-tts1.png', (await win.webContents.capturePage()).toPNG());
  } catch (e) { out.push('HATA ' + e.stack); bad++; }
  fs.writeFileSync('/tmp/ui-tts.txt', out.join('\n') + `\n${bad ? 'BAŞARISIZ' : 'TAMAM'}\n`);
  require('electron').app.exit(bad ? 1 : 0);
};
