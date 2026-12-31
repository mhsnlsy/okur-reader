'use strict';
const { T, plural } = require('../engine/lang');
// The plain-text "vurgular ve notlar" file: highlights grouped by colour, each followed by its note.
// Built on demand from the library data, so it is never stale and never a library item.
const NAMES = [['#FFD54F', T('Sarı', 'Yellow', 'Amarillo')], ['#81C784', T('Yeşil', 'Green', 'Verde')], ['#64B5F6', T('Mavi', 'Blue', 'Azul')], ['#F48FB1', T('Pembe', 'Pink', 'Rosa')]];

function order(h) {
  const p = String(h.location).split('@')[0].split(':').map(Number);
  return [Number.isFinite(p[0]) ? p[0] : 0, Number.isFinite(p[1]) ? p[1] : 0];
}
const date = (t) => new Date(t).toLocaleDateString(T('tr-TR', 'en-US', 'es-ES'), { day: 'numeric', month: 'long', year: 'numeric' });

function build(book, list, now = Date.now()) {
  const out = [];
  out.push(T('VURGULAR VE NOTLAR', 'HIGHLIGHTS AND NOTES', 'RESALTADOS Y NOTAS'), T('Kitap: ', 'Book: ', 'Libro: ') + book.title);
  if (book.author) out.push(T('Yazar: ', 'Author: ', 'Autor: ') + book.author);
  out.push(T('Tarih: ', 'Date: ', 'Fecha: ') + date(now), T(`Toplam: ${list.length} vurgu, ${list.filter((h) => (h.note || '').trim()).length} not`, `Total: ${plural(list.length, 'highlight')}, ${plural(list.filter((h) => (h.note || '').trim()).length, 'note')}`, `Total: ${plural(list.length, 'resaltado', 'resaltados')}, ${plural(list.filter((h) => (h.note || '').trim()).length, 'nota', 'notas')}`));
  if (!list.length) { out.push('', T('Henüz vurgu yok.', 'No highlights yet.', 'Todavía no hay resaltados.'), ''); return out.join('\n'); }
  const known = new Set(NAMES.map((n) => n[0].toLowerCase()));
  const groups = [...NAMES.map(([c, n]) => [n, list.filter((h) => String(h.color).toLowerCase() === c.toLowerCase())]), [T('Diğer renkler', 'Other colors', 'Otros colores'), list.filter((h) => !known.has(String(h.color).toLowerCase()))]];
  for (const [name, items] of groups) {
    if (!items.length) continue;
    items.sort((a, b) => order(a)[0] - order(b)[0] || order(a)[1] - order(b)[1]);
    out.push('', '==============================', `${name} (${items.length})`, '==============================');
    items.forEach((h, i) => {
      out.push('', `${i + 1}. “${String(h.selectedText).replace(/\s+/g, ' ').trim()}”`);
      if (String(h.location).includes('@')) out.push(T(`   Sayfa ${order(h)[0] + 1}`, `   Page ${order(h)[0] + 1}`, `   Página ${order(h)[0] + 1}`));
      if ((h.note || '').trim()) out.push(T('   Not: ', '   Note: ', '   Nota: ') + h.note.trim().replace(/\n/g, '\n        '));
    });
  }
  out.push('');
  return out.join('\n');
}
const fileName = (book) => ((book.title || T('Kitap', 'Book', 'Libro')) + T(' - vurgular ve notlar.txt', ' - highlights and notes.txt', ' - resaltados y notas.txt')).replace(/[^\p{L}\p{N} ._-]/gu, '').trim();

module.exports = { build, fileName };
