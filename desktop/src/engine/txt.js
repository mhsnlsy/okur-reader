'use strict';
// Plain text files: encoding detection, paragraph reflow and chapter detection. Port of TxtBook.kt.
const { T } = require('./lang');
const fs = require('fs');
const { assemble, esc, emptyMeta, readLimited } = require('./synth');
const { BadBookError } = require('./paths');

/** Returns the text of a byte buffer: BOMs first, then strict UTF-8, otherwise Windows-1254 (Turkish). */
function decodeText(buf) {
  if (buf.length >= 3 && buf[0] === 0xEF && buf[1] === 0xBB && buf[2] === 0xBF) return buf.toString('utf8', 3);
  if (buf.length >= 2 && buf[0] === 0xFF && buf[1] === 0xFE) return buf.toString('utf16le', 2);
  if (buf.length >= 2 && buf[0] === 0xFE && buf[1] === 0xFF) {
    const sw = Buffer.from(buf.subarray(2));
    sw.swap16();
    return sw.toString('utf16le');
  }
  // UTF-16 without a BOM: many zero bytes in every second position
  if (buf.length >= 4) {
    let even = 0, odd = 0;
    const n = Math.min(buf.length, 2000);
    for (let i = 0; i + 1 < n; i += 2) { if (buf[i] === 0) even++; if (buf[i + 1] === 0) odd++; }
    if (odd > n / 8 && even === 0) return buf.toString('utf16le');
    if (even > n / 8 && odd === 0) { const sw = Buffer.from(buf); sw.swap16(); return sw.toString('utf16le'); }
  }
  try { return new TextDecoder('utf-8', { fatal: true }).decode(buf); } catch (e) { /* not UTF-8 */ }
  try { return new TextDecoder('windows-1254').decode(buf); } catch (e) { return buf.toString('latin1'); }
}

const CHAPTER = /^(b[öo]l[üu]m|k[ıi]s[ıi]m|chapter|part|book|c[iİı]lt|prolog|epilog|prologue|epilogue|b[öo]l[üu]m\s*:)\b/i;
const ROMAN = /^(?=[IVXLCDM]+[.)]?$)[IVXLCDM]{1,8}[.)]?$/;
const LIST = /^\s*([-*•–]|\d+[.)])\s+/;

function isAllCaps(s) {
  const letters = s.replace(/[^\p{L}]/gu, '');
  return letters.length >= 3 && letters === letters.toLocaleUpperCase('tr') && letters !== letters.toLocaleLowerCase('tr');
}

function headingLevel(line) {
  const t = line.trim();
  if (!t || t.length > 80) return 0;
  if (CHAPTER.test(t) && t.length <= 60 && !/[.,;]$/.test(t)) return 1;
  if (ROMAN.test(t)) return 1;
  if (t.length <= 60 && isAllCaps(t) && !/[.,;:!?]$/.test(t)) return 2;
  return 0;
}

function convert(text) {
  const lines = text.replace(/\r\n?/g, '\n').replace(/\u0000/g, '').replace(/\f/g, '\n\n').split('\n');
  // split into blocks separated by blank lines
  const blocks = [];
  let cur = [];
  for (const l of lines) {
    if (l.trim() === '') { if (cur.length) { blocks.push(cur); cur = []; } } else cur.push(l);
  }
  if (cur.length) blocks.push(cur);
  if (!blocks.length) throw new BadBookError(T('Dosyada metin yok', 'The file has no text', 'El archivo no contiene texto'));

  // hard wrapped text: most lines of a block are about as long as the longest line of the file
  const lens = lines.filter((l) => l.trim()).map((l) => l.trim().length).sort((a, b) => a - b);
  const p90 = lens[Math.floor(lens.length * 0.9)] || 0;
  const wrapWidth = p90 >= 45 && p90 <= 120 ? p90 : 0;

  const out = [];
  blocks.forEach((b, bi) => {
    if (b.length === 1) {
      const lv = headingLevel(b[0]);
      const prevBlank = true;
      if (lv && prevBlank) {
        const t = b[0].trim();
        out.push({ html: `<h${lv}>${esc(t)}</h${lv}>`, heading: { level: lv, text: t } });
        return;
      }
    }
    const paras = [];
    let acc = '';
    b.forEach((l, i) => {
      const t = l.trim();
      const joinable = wrapWidth && i > 0 && !LIST.test(l) && !/^\s{2,}/.test(l) && b[i - 1].trim().length >= wrapWidth * 0.72 && !/^\s{2,}/.test(b[i - 1]);
      if (acc && joinable) acc += ' ' + t;
      else { if (acc) paras.push(acc); acc = t; }
    });
    if (acc) paras.push(acc);
    paras.forEach((p) => out.push({ html: `<p>${esc(p.replace(/\s+/g, ' '))}</p>` }));
  });
  return out;
}

function fromBuffer(buf, name) {
  const text = decodeText(buf);
  let nul = 0;
  const sample = text.slice(0, 4000);
  for (let i = 0; i < sample.length; i++) if (sample.charCodeAt(i) === 0) nul++;
  if (nul > sample.length / 100 + 2) throw new BadBookError(T('Bu dosya metin dosyası değil', 'This isn\'t a text file', 'No es un archivo de texto'));
  const blocks = convert(text);
  const meta = emptyMeta('TXT');
  return assemble('TXT', meta, blocks, null, { splitLevel: 1 });
}

function open(file) {
  let buf;
  try { buf = readLimited(fs, file); } catch (e) { if (e instanceof BadBookError) throw e; throw new BadBookError(T('Dosya okunamadı', 'The file couldn\'t be read', 'No se pudo leer el archivo'), e); }
  try { return fromBuffer(buf); } catch (e) { if (e instanceof BadBookError) throw e; throw new BadBookError(T(`Metin okunamadı: ${e.message}`, `The text couldn't be read: ${e.message}`, `No se pudo leer el texto: ${e.message}`), e); }
}

module.exports = { open, fromBuffer, decodeText };
