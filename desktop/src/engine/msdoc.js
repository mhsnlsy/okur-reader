'use strict';
// Binary Word documents (.doc, Word 97-2003 and Word 6/95): OLE2 container, piece table text, headings from the paragraph styles,
// hyperlink fields and simple tables. No fonts, character formatting or pictures. Port of DocBook.kt.
const { T } = require('./lang');
const fs = require('fs');
const { assemble, esc, emptyMeta, readLimited, runsHtml } = require('./synth');
const { BadBookError } = require('./paths');

const END = 0xFFFFFFFE;
const FREE = 0xFFFFFFFF;

// ---------------------------------------------------------------- OLE2 compound file
class Cfb {
  constructor(buf) {
    if (buf.length < 512 || buf.readUInt32BE(0) !== 0xD0CF11E0 || buf.readUInt32BE(4) !== 0xA1B11AE1) throw new BadBookError(T('Geçerli bir Word belgesi değil', 'Not a valid Word document', 'No es un documento de Word válido'));
    this.buf = buf;
    this.ss = 1 << buf.readUInt16LE(0x1E);
    this.mss = 1 << buf.readUInt16LE(0x20);
    if (this.ss !== 512 && this.ss !== 4096) throw new BadBookError(T('Word belgesi bozuk', 'The Word document is damaged', 'El documento de Word está dañado'));
    this.cutoff = buf.readUInt32LE(0x38);
    const nFat = buf.readUInt32LE(0x2C);
    const dirStart = buf.readUInt32LE(0x30);
    const miniStart = buf.readUInt32LE(0x3C);
    let difat = buf.readUInt32LE(0x44);
    const nDifat = buf.readUInt32LE(0x48);
    const fatSectors = [];
    for (let i = 0; i < 109; i++) { const s = buf.readUInt32LE(0x4C + i * 4); if (s < 0xFFFFFFFA) fatSectors.push(s); }
    for (let k = 0; k < nDifat && difat < 0xFFFFFFFA; k++) {
      const off = this.off(difat);
      const per = this.ss / 4 - 1;
      for (let i = 0; i < per; i++) { if (off + i * 4 + 4 > buf.length) break; const s = buf.readUInt32LE(off + i * 4); if (s < 0xFFFFFFFA) fatSectors.push(s); }
      difat = off + per * 4 + 4 <= buf.length ? buf.readUInt32LE(off + per * 4) : END;
    }
    if (fatSectors.length < 1 || fatSectors.length > Math.max(nFat, 1) + 4) { /* tolerate */ }
    this.fat = [];
    for (const s of fatSectors) {
      const off = this.off(s);
      if (off + this.ss > buf.length) continue;
      for (let i = 0; i < this.ss / 4; i++) this.fat.push(buf.readUInt32LE(off + i * 4));
    }
    // directory
    const dir = this.chain(dirStart);
    this.entries = [];
    for (let o = 0; o + 128 <= dir.length; o += 128) {
      const nameLen = dir.readUInt16LE(o + 64);
      const type = dir[o + 66];
      if (type === 0) continue;
      const name = dir.toString('utf16le', o, o + Math.max(0, Math.min(nameLen - 2, 62)));
      this.entries.push({ name, type, start: dir.readUInt32LE(o + 116), size: dir.readUInt32LE(o + 120) });
    }
    const root = this.entries.find((e) => e.type === 5);
    this.mini = null;
    this.miniFat = [];
    if (root) {
      this.mini = this.chain(root.start).subarray(0, root.size);
      const mf = this.chain(miniStart);
      for (let i = 0; i + 4 <= mf.length; i += 4) this.miniFat.push(mf.readUInt32LE(i));
    }
  }
  off(sector) { return (sector + 1) * this.ss; }
  chain(start) {
    const parts = [];
    let s = start;
    for (let n = 0; s < 0xFFFFFFFA && n < this.fat.length + 2; n++) {
      const o = this.off(s);
      if (o >= this.buf.length) break;
      parts.push(this.buf.subarray(o, Math.min(o + this.ss, this.buf.length)));
      s = this.fat[s] === undefined ? END : this.fat[s];
    }
    return Buffer.concat(parts);
  }
  miniChain(start) {
    const parts = [];
    let s = start;
    for (let n = 0; s < 0xFFFFFFFA && n < this.miniFat.length + 2 && this.mini; n++) {
      const o = s * this.mss;
      if (o >= this.mini.length) break;
      parts.push(this.mini.subarray(o, Math.min(o + this.mss, this.mini.length)));
      s = this.miniFat[s] === undefined ? END : this.miniFat[s];
    }
    return Buffer.concat(parts);
  }
  stream(name) {
    const e = this.entries.find((x) => x.type === 2 && x.name === name);
    if (!e) return null;
    const data = e.size < this.cutoff ? this.miniChain(e.start) : this.chain(e.start);
    return data.subarray(0, e.size);
  }
}

// ---------------------------------------------------------------- property sets (title, author)
function summary(cfb, meta) {
  const s = cfb.stream('\u0005SummaryInformation');
  if (!s || s.length < 48) return;
  try {
    const off = s.readUInt32LE(44);
    const count = s.readUInt32LE(off + 4);
    const props = new Map();
    for (let i = 0; i < Math.min(count, 64); i++) props.set(s.readUInt32LE(off + 8 + i * 8), off + s.readUInt32LE(off + 12 + i * 8));
    let cp = 1252;
    if (props.has(1)) cp = s.readUInt16LE(props.get(1) + 4) || 1252;
    const str = (pid) => {
      const o = props.get(pid);
      if (o === undefined) return '';
      const type = s.readUInt16LE(o);
      const len = s.readUInt32LE(o + 4);
      if (type === 0x1E) {
        const raw = s.subarray(o + 8, o + 8 + len);
        const z = raw.indexOf(0);
        const b = z < 0 ? raw : raw.subarray(0, z);
        try { return new TextDecoder(cp === 65001 ? 'utf-8' : `windows-${cp}`).decode(b).trim(); } catch (e) { return b.toString('latin1').trim(); }
      }
      if (type === 0x1F) return s.toString('utf16le', o + 8, o + 8 + len * 2).replace(/\0.*$/, '').trim();
      return '';
    };
    meta.title = str(2); meta.author = str(4);
    meta.description = str(6);
    const kw = str(5);
    meta.subjects = kw ? kw.split(/[;,]/).map((x) => x.trim()).filter(Boolean) : [];
  } catch (e) { /* metadata is optional */ }
}

// ---------------------------------------------------------------- Word stream
function readClx(word, table, fcClx, lcbClx) {
  let p = fcClx;
  const end = Math.min(fcClx + lcbClx, table.length);
  while (p < end && table[p] === 1) p += 3 + table.readUInt16LE(p + 1);
  if (p >= end || table[p] !== 2) throw new BadBookError(T('Word belgesinin metin tablosu okunamadı', 'The Word document\'s text table couldn\'t be read', 'No se pudo leer la tabla de texto del documento de Word'));
  const lcb = table.readUInt32LE(p + 1);
  const n = Math.floor((lcb - 4) / 12);
  const base = p + 5;
  const pieces = [];
  for (let i = 0; i < n; i++) {
    const cpStart = table.readUInt32LE(base + i * 4);
    const cpEnd = table.readUInt32LE(base + (i + 1) * 4);
    const pcd = base + (n + 1) * 4 + i * 8;
    const fc = table.readUInt32LE(pcd + 2);
    const compressed = (fc & 0x40000000) !== 0;
    pieces.push({ cpStart, cpEnd, byte: compressed ? (fc & 0x3FFFFFFF) >>> 1 : fc, compressed });
  }
  return pieces;
}

function pieceText(word, pieces, ccp) {
  const out = [];
  const dec = new TextDecoder('windows-1252');
  for (const p of pieces) {
    if (p.cpStart >= ccp) break;
    const len = Math.min(p.cpEnd, ccp) - p.cpStart;
    if (len <= 0) continue;
    if (p.compressed) out.push(dec.decode(word.subarray(p.byte, p.byte + len)));
    else out.push(word.toString('utf16le', p.byte, p.byte + len * 2));
  }
  return out.join('');
}

function styleLevels(table, fcStshf, lcbStshf) {
  // returns istd -> heading level (1..9)
  const map = new Map();
  try {
    if (!lcbStshf) return map;
    let p = fcStshf;
    const cbStshi = table.readUInt16LE(p);
    const cstd = table.readUInt16LE(p + 2);
    const cbBase = table.readUInt16LE(p + 4);
    p += 2 + cbStshi;
    const end = Math.min(fcStshf + lcbStshf, table.length);
    for (let i = 0; i < cstd && p + 2 <= end; i++) {
      const cb = table.readUInt16LE(p);
      p += 2;
      if (cb >= 2) {
        const sti = table.readUInt16LE(p) & 0x0FFF;
        if (sti >= 1 && sti <= 9) map.set(i, sti);
        else if (sti === 62) map.set(i, 1); // Title
        else if (cb > cbBase + 2) {
          const n = table.readUInt16LE(p + cbBase);
          if (n < 64 && p + cbBase + 2 + n * 2 <= end) {
            const name = table.toString('utf16le', p + cbBase + 2, p + cbBase + 2 + n * 2).toLowerCase();
            const m = /^(?:heading|ba[sş]l[ıi]k|überschrift|titre)\s*(\d)$/.exec(name);
            if (m) map.set(i, Number(m[1]));
          }
        }
      }
      p += cb;
    }
  } catch (e) { /* headings are optional */ }
  return map;
}

function paragraphStyles(word, table, fcPapx, lcbPapx) {
  // sorted runs {fc, istd}
  const runs = [];
  try {
    if (!lcbPapx) return runs;
    const n = Math.floor((lcbPapx - 4) / 8);
    for (let i = 0; i < n; i++) {
      const pn = table.readUInt32LE(fcPapx + (n + 1) * 4 + i * 4) & 0x3FFFFF;
      const page = pn * 512;
      if (page + 512 > word.length) continue;
      const crun = word[page + 511];
      for (let r = 0; r < crun; r++) {
        const fc = word.readUInt32LE(page + r * 4);
        const bx = word[page + (crun + 1) * 4 + r * 13];
        if (!bx) { runs.push({ fc, istd: 0 }); continue; }
        let o = page + bx * 2;
        let cb = word[o];
        let istdOff;
        if (cb === 0) { cb = word[o + 1]; istdOff = o + 2; } else istdOff = o + 1;
        runs.push({ fc, istd: cb ? word.readUInt16LE(istdOff) : 0 });
      }
    }
    runs.sort((a, b) => a.fc - b.fc);
  } catch (e) { /* headings are optional */ }
  return runs;
}

function convertText(text, levelAt) {
  // levelAt(cp) -> heading level for the paragraph that starts at cp
  const blocks = [];
  let runs = [];
  let paraStart = 0;
  let tbl = null; // {rows, cells, paras}
  let lastWasCellEnd = false;
  const fields = [];
  const top = () => fields[fields.length - 1] || null;
  let href = '';

  const flushTable = () => {
    if (!tbl) return;
    if (tbl.cells.length) { tbl.rows.push(tbl.cells); tbl.cells = []; }
    if (tbl.rows.length) {
      blocks.push({ html: '<table>' + tbl.rows.map((r) => '<tr>' + r.map((c) => `<td>${c}</td>`).join('') + '</tr>').join('') + '</table>', size: tbl.rows.reduce((a, r) => a + r.reduce((b, c) => b + c.replace(/<[^>]*>/g, '').length, 0), 0) });
    }
    tbl = null;
  };
  const take = () => { const r = runs; runs = []; return { html: runsHtml(r), text: r.filter((x) => !x.br).map((x) => x.text).join('') }; };
  const endPara = (cp) => {
    const { html, text } = take();
    const start = paraStart;
    paraStart = cp + 1;
    if (tbl && tbl.open) { if (text.trim()) tbl.paras.push(html); return; }
    flushTable();
    if (!text.trim()) return;
    const lv = levelAt(start);
    if (lv) blocks.push({ html: `<h${Math.min(lv, 6)}>${html}</h${Math.min(lv, 6)}>`, heading: { level: Math.min(lv, 6), text: text.trim().replace(/\s+/g, ' ').slice(0, 160) } });
    else blocks.push({ html: `<p>${html}</p>` });
  };
  const add = (t) => { const f = top(); if (f && f.phase === 0) return; runs.push({ text: t, key: '', href: f && f.href || href }); };

  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i);
    if (c === 0x0D) { endPara(i); lastWasCellEnd = false; }
    else if (c === 0x07) {
      const { html, text: t } = take();
      if (!tbl) tbl = { rows: [], cells: [], paras: [], open: true };
      if (!t.trim() && lastWasCellEnd) { if (tbl.cells.length) { tbl.rows.push(tbl.cells); tbl.cells = []; } tbl.open = false; lastWasCellEnd = false; paraStart = i + 1; continue; }
      tbl.open = true;
      if (t.trim()) tbl.paras.push(html);
      tbl.cells.push(tbl.paras.join('<br/>'));
      tbl.paras = [];
      lastWasCellEnd = true;
      paraStart = i + 1;
    } else {
      lastWasCellEnd = false;
      if (c === 0x13) fields.push({ instr: '', phase: 0, href: '' });
      else if (c === 0x14) { const f = top(); if (f) { f.phase = 1; const m = /HYPERLINK\s+(?:\\[a-z]\s+)*"([^"]+)"/i.exec(f.instr); f.href = m ? m[1] : ''; } }
      else if (c === 0x15) fields.pop();
      else if (top() && top().phase === 0) top().instr += text[i];
      else if (c === 0x0B) runs.push({ text: '', key: '', href: '', br: true });
      else if (c === 0x09) add(' ');
      else if (c === 0x1E) add('‑');
      else if (c < 0x20 || c === 0x7F) { /* picture anchors, footnote marks, optional hyphens, page breaks */ }
      else add(text[i]);
    }
  }
  endPara(text.length);
  flushTable();
  return blocks;
}

function fromBuffer(buf) {
  const cfb = new Cfb(buf);
  const word = cfb.stream('WordDocument');
  if (!word || word.length < 0x200) throw new BadBookError(T('Bu bir Word belgesi değil (WordDocument akışı yok)', 'This isn\'t a Word document (no WordDocument stream)', 'No es un documento de Word (falta WordDocument)'));
  if (word.readUInt16LE(0) !== 0xA5EC) throw new BadBookError(T('Desteklenmeyen Word sürümü', 'Unsupported Word version', 'Versión de Word no compatible'));
  const nFib = word.readUInt16LE(2);
  const flags = word.readUInt16LE(0x0A);
  if (flags & 0x0100) throw new BadBookError(T('Parola korumalı belge açılamıyor', 'Password-protected documents can\'t be opened', 'No se pueden abrir documentos protegidos con contraseña'));
  const meta = emptyMeta('DOC');
  summary(cfb, meta);
  let text;
  let levelAt = () => 0;
  if (nFib >= 0xC1) {
    const table = cfb.stream((flags & 0x0200) ? '1Table' : '0Table');
    if (!table) throw new BadBookError(T('Word belgesinin tablo akışı bulunamadı', 'The Word document\'s table stream is missing', 'Falta la tabla del documento de Word'));
    const ccpText = word.readUInt32LE(0x4C);
    const fcClx = word.readUInt32LE(0x1A2);
    const lcbClx = word.readUInt32LE(0x1A6);
    const pieces = readClx(word, table, fcClx, lcbClx);
    text = pieceText(word, pieces, ccpText);
    const levels = styleLevels(table, word.readUInt32LE(0xA2), word.readUInt32LE(0xA6));
    const runs = paragraphStyles(word, table, word.readUInt32LE(0x102), word.readUInt32LE(0x106));
    if (levels.size && runs.length) {
      const toFc = (cp) => {
        for (const p of pieces) if (cp >= p.cpStart && cp < p.cpEnd) return p.byte + (cp - p.cpStart) * (p.compressed ? 1 : 2);
        return -1;
      };
      levelAt = (cp) => {
        const fc = toFc(cp);
        if (fc < 0) return 0;
        let lo = 0, hi = runs.length - 1, best = -1;
        while (lo <= hi) { const mid = (lo + hi) >> 1; if (runs[mid].fc <= fc) { best = mid; lo = mid + 1; } else hi = mid - 1; }
        return best >= 0 ? levels.get(runs[best].istd) || 0 : 0;
      };
    }
  } else {
    // Word 6 / 95: one run of 8-bit text
    const fcMin = word.readUInt32LE(0x18);
    const fcMac = word.readUInt32LE(0x1C);
    if (fcMac <= fcMin || fcMac > word.length) throw new BadBookError(T('Word 6 belgesi okunamadı', 'The Word 6 document couldn\'t be read', 'No se pudo leer el documento de Word 6'));
    const lid = word.readUInt16LE(6);
    text = new TextDecoder(lid === 0x041F ? 'windows-1254' : 'windows-1252').decode(word.subarray(fcMin, fcMac));
  }
  const blocks = convertText(text, levelAt);
  if (!blocks.length) throw new BadBookError(T('Belgede okunabilir metin bulunamadı', 'No readable text in the document', 'El documento no contiene texto legible'));
  return assemble('DOC', meta, blocks, null, { splitLevel: 1 });
}

function open(file) {
  let buf;
  try { buf = readLimited(fs, file); } catch (e) { if (e instanceof BadBookError) throw e; throw new BadBookError(T('Dosya okunamadı', 'The file couldn\'t be read', 'No se pudo leer el archivo'), e); }
  try { return fromBuffer(buf); } catch (e) { if (e instanceof BadBookError) throw e; throw new BadBookError(T(`DOC okunamadı: ${e.message}`, `The DOC couldn't be read: ${e.message}`, `No se pudo leer el DOC: ${e.message}`), e); }
}

module.exports = { open, fromBuffer, Cfb };
