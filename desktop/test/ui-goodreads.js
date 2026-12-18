'use strict';
// Electron smoke test: the in-page shelf reader on a fixture page that follows the Goodreads table layout, plus the comparison and the UI.
const { BrowserWindow } = require('electron');
const fs = require('fs');
const GR = require('../src/main/goodreads');
const out = []; let bad = 0;
const ok = (c, m) => { out.push((c ? 'OK   ' : 'FAIL ') + m); if (!c) bad++; };
const row = (id, t, st = 'really liked it') => `<tr id="review_9${id}" class="bookalike review">
<td class="field cover"><div class="value"><a href="/book/show/${id}"><img src="https://i.gr-assets.com/images/S/c/${id}._SX50_.jpg"></a></div></td>
<td class="field title"><div class="value"><a href="/book/show/${id}-x" title="${t}">${t} <span>(Seri, #1)</span></a></div></td>
<td class="field author"><div class="value"><a href="/author/show/1">Atılgan, Yusuf</a> *</div></td>
<td class="field isbn"><div class="value">9750719387</div></td><td class="field isbn13"><div class="value">9789750719387</div></td>
<td class="field num_pages"><div class="value">321 pp</div></td><td class="field avg_rating"><div class="value">4.23</div></td>
<td class="field date_pub"><div class="value">Jan 01, 2000</div></td>
<td class="field rating"><div class="value"><span class="staticStars" title="${st}"></span></div></td>
<td class="field date_read"><div class="value"><span class="date_read_value">Mar 04, 2023</span></div></td>
<td class="field date_added"><div class="value"><span title="Feb 27, 2023">Feb 27, 2023</span></div></td></tr>`;
const page = (rows) => `<html><head><title>Books</title></head><body><table id="books"><tbody id="booksBody">${rows}</tbody></table></body></html>`;
module.exports = async ({ win }) => {
  try {
    const bw = new BrowserWindow({ show: false });
    const run = async (html, shelf) => { await bw.loadURL('data:text/html;charset=utf-8,' + encodeURIComponent(html)); return bw.webContents.executeJavaScript(`(${GR.extractInPage.toString()})(${JSON.stringify(shelf)})`); };
    let r = await run(page(row(11, 'Aylak Adam') + row(12, 'Yılanı Öldürseler', 'it was ok')), 'read');
    ok(r.kind === 'rows' && r.items.length === 2, 'iki kitap okundu');
    const b = r.items[0];
    ok(b.title === 'Aylak Adam' && b.author === 'Yusuf Atılgan' && b.isbn13 === '9789750719387' && b.my === 4 && b.pages === 321 && b.avg === 4.23, 'alanlar doğru');
    ok(r.items[1].my === 2, 'puan eşlemesi');
    ok(b.cover === 'https://i.gr-assets.com/images/S/c/11.jpg' && b.readAt > b.addedAt && b.addedAt > 0 && b.shelf === 'read', 'kapak, tarihler, raf');
    ok((await run(page(''), 'to-read')).kind === 'empty', 'boş raf');
    ok((await run('<html><head><title>Sign in</title></head><body><form action="/user/sign_in"></form></body></html>', 'read')).kind === 'signin', 'giriş sayfası');
    ok((await run('<html><body><p>başka</p></body></html>', 'read')).kind === 'unknown', 'tanınmayan sayfa');
    bw.destroy();
    const A = (id, shelf, my = 0) => ({ bookId: id, title: 'K' + id, author: 'A', isbn: '', isbn13: '', cover: '', avg: 0, my, shelf, readAt: 0, addedAt: 0, pages: 0, published: '', link: '' });
    const all = new Set(GR.SHELVES);
    let p = GR.plan([A(1, 'to-read'), A(2, 'read', 3), A(3, 'currently-reading'), A(4, 'read')], [A(1, 'currently-reading'), A(2, 'read', 5), A(5, 'to-read'), A(4, 'read')], all);
    ok(p.added === 1 && p.updated === 2 && p.removed.length === 1 && p.removed[0] === 3, 'yeni / değişen / çıkan');
    p = GR.plan([A(1, 'to-read'), A(2, 'read')], [A(2, 'read')], new Set(['read']));
    ok(p.removed.length === 0 && p.added + p.updated === 0, 'okunamayan raf silinmez');
    p = GR.plan([], [A(1, 'read'), A(1, 'to-read')], all);
    ok(p.added === 1 && p.upserts.length === 1, 'kopya yok');
    // UI
    const ev = (c) => win.webContents.executeJavaScript(c);
    ok(await ev(`!!document.querySelector('button[title="Goodreads kütüphanesi"]')`), 'ana ekranda Goodreads düğmesi');
    await ev(`document.querySelector('button[title="Ayarlar"]').click()`);
    await new Promise((r2) => setTimeout(r2, 600));
    const txt = await ev(`document.querySelector('.dialog').innerText`);
    ok(/Goodreads/.test(txt) && /Giriş yap/.test(txt), 'ayarlarda Goodreads girişi');
  } catch (e) { out.push('HATA ' + e.stack); bad++; }
  fs.writeFileSync('/tmp/ui-goodreads.txt', out.join('\n') + `\n${bad ? 'BAŞARISIZ' : 'TAMAM'}\n`);
  require('electron').app.exit(bad ? 1 : 0);
};
