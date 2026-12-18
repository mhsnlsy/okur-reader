'use strict';
// The plain-text "vurgular ve notlar" file: highlights grouped by colour, each followed by its note.
// Built on demand from the library data, so it is never stale and never a library item.
const NAMES = [['#FFD54F', 'Sarı'], ['#81C784', 'Yeşil'], ['#64B5F6', 'Mavi'], ['#F48FB1', 'Pembe']];

function order(h) {
  const p = String(h.location).split('@')[0].split(':').map(Number);
  return [Number.isFinite(p[0]) ? p[0] : 0, Number.isFinite(p[1]) ? p[1] : 0];
}
const date = (t) => new Date(t).toLocaleDateString('tr-TR', { day: 'numeric', month: 'long', year: 'numeric' });

function build(book, list, now = Date.now()) {
  const out = [];
  out.push('VURGULAR VE NOTLAR', 'Kitap: ' + book.title);
  if (book.author) out.push('Yazar: ' + book.author);
  out.push('Tarih: ' + date(now), `Toplam: ${list.length} vurgu, ${list.filter((h) => (h.note || '').trim()).length} not`);
  if (!list.length) { out.push('', 'Henüz vurgu yok.', ''); return out.join('\n'); }
  const known = new Set(NAMES.map((n) => n[0].toLowerCase()));
  const groups = [...NAMES.map(([c, n]) => [n, list.filter((h) => String(h.color).toLowerCase() === c.toLowerCase())]), ['Diğer renkler', list.filter((h) => !known.has(String(h.color).toLowerCase()))]];
  for (const [name, items] of groups) {
    if (!items.length) continue;
    items.sort((a, b) => order(a)[0] - order(b)[0] || order(a)[1] - order(b)[1]);
    out.push('', '==============================', `${name} (${items.length})`, '==============================');
    items.forEach((h, i) => {
      out.push('', `${i + 1}. “${String(h.selectedText).replace(/\s+/g, ' ').trim()}”`);
      if (String(h.location).includes('@')) out.push(`   Sayfa ${order(h)[0] + 1}`);
      if ((h.note || '').trim()) out.push('   Not: ' + h.note.trim().replace(/\n/g, '\n        '));
    });
  }
  out.push('');
  return out.join('\n');
}
const fileName = (book) => ((book.title || 'Kitap') + ' - vurgular ve notlar.txt').replace(/[^\p{L}\p{N} ._-]/gu, '').trim();

module.exports = { build, fileName };
