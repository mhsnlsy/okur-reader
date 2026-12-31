'use strict';
// Port of MobiBook.kt: DRM free Mobipocket reader. PalmDB container, PalmDOC and HUFF/CDIC
// decompression, EXTH metadata, NCX index, MOBI 6 markup and KF8 (skeleton/fragment) markup.
const { T } = require('./lang');
const fs = require('fs');
const D = require('./dom');
const { mimeOf, DrmError, BadBookError } = require('./paths');

const NONE = 0xFFFFFFFF;
const MAX_TEXT = 48 * 1024 * 1024;
const CHUNK = 60000;
const MAX_FILE = 150 * 1024 * 1024;

const u16 = (b, o) => (b[o] << 8) | b[o + 1];
const u32 = (b, o) => b[o] * 16777216 + ((b[o + 1] << 16) | (b[o + 2] << 8) | b[o + 3]);
const tag4 = (b, o) => b.toString('latin1', o, o + 4);
const pad = (n, w) => String(n).padStart(w, '0');

/** Big endian base-128 integer terminated by a set high bit: [value, bytes used]. */
function varint(b, off) {
  let v = 0, i = off;
  while (i < b.length) {
    const c = b[i++];
    v = v * 128 + (c & 0x7F);
    if (c & 0x80) break;
  }
  return [v, i - off];
}

function trailingSize(data, flags) {
  let size = data.length;
  let f = flags >> 1;
  while (f !== 0) {
    if ((f & 1) && size > 0) {
      let bit = 0, result = 0, p = size;
      while (p > 0) {
        const v = data[--p];
        result |= (v & 0x7F) << bit;
        bit += 7;
        if ((v & 0x80) || bit >= 28) break;
      }
      size -= Math.min(Math.max(result, 0), size);
    }
    f >>= 1;
  }
  if ((flags & 1) && size > 0) size -= Math.min((data[size - 1] & 3) + 1, size);
  return data.length - size;
}

function palmDoc(src) {
  let out = Buffer.alloc(8192), n = 0, i = 0;
  const put = (b) => { if (n === out.length) { const o = Buffer.alloc(n * 2); out.copy(o); out = o; } out[n++] = b; };
  while (i < src.length) {
    const c = src[i++];
    if (c >= 1 && c <= 8) { for (let k = 0; k < c; k++) if (i < src.length) put(src[i++]); }
    else if (c < 0x80) put(c);
    else if (c >= 0xC0) { put(0x20); put(c ^ 0x80); }
    else if (i < src.length) {
      const pair = (c << 8) | src[i++];
      const dist = (pair >> 3) & 0x7FF;
      const len = (pair & 7) + 3;
      if (dist >= 1 && dist <= n) for (let k = 0; k < len; k++) put(out[n - dist]);
    }
  }
  return out.subarray(0, n);
}

class Huff {
  constructor(book, first, count) {
    this.codeLen = new Array(256).fill(0);
    this.term = new Array(256).fill(false);
    this.maxTop = new Array(256).fill(0);
    this.minCode = new Array(33).fill(0);
    this.maxCode = new Array(33).fill(0);
    this.dict = [];
    this.expanded = [];
    const h = book.record(first);
    if (tag4(h, 0) !== 'HUFF') throw new Error('HUFF yok');
    const o1 = u32(h, 8), o2 = u32(h, 12);
    for (let i = 0; i < 256; i++) {
      const v = u32(h, o1 + i * 4);
      const len = v & 0x1F;
      this.codeLen[i] = len;
      this.term[i] = (v & 0x80) !== 0;
      this.maxTop[i] = (Math.floor(v / 256) + 1) * Math.pow(2, 32 - len) - 1;
    }
    for (let len = 1; len <= 32; len++) {
      this.minCode[len] = u32(h, o2 + (len - 1) * 8) * Math.pow(2, 32 - len);
      this.maxCode[len] = (u32(h, o2 + (len - 1) * 8 + 4) + 1) * Math.pow(2, 32 - len) - 1;
    }
    for (let r = 1; r < count; r++) {
      const c = book.record(first + r);
      if (tag4(c, 0) !== 'CDIC') throw new Error('CDIC yok');
      const phrases = u32(c, 8), bits = u32(c, 12);
      const n = Math.min(Math.pow(2, bits), phrases - this.dict.length);
      for (let i = 0; i < n; i++) {
        const off = u16(c, 16 + i * 2);
        const blen = u16(c, 16 + off);
        this.dict.push(c.subarray(18 + off, 18 + off + (blen & 0x7FFF)));
        this.expanded.push((blen & 0x8000) !== 0);
      }
    }
  }

  unpack(src, depth = 0) {
    if (depth >= 32) throw new Error(T('bozuk sözlük', 'damaged dictionary', 'diccionario dañado'));
    const total = src.length * 8;
    const buf = Buffer.alloc(src.length + 8);
    src.copy(buf);
    let bitPos = 0;
    const chunks = [];
    let outSize = 0;
    for (;;) {
      const i = bitPos >> 3, s = bitPos & 7;
      const v = ((buf[i] << 24) | (buf[i + 1] << 16) | (buf[i + 2] << 8) | buf[i + 3]) >>> 0;
      const code = s === 0 ? v : (((v << s) | (buf[i + 4] >>> (8 - s))) >>> 0);
      const top = code >>> 24;
      let len = this.codeLen[top];
      if (len === 0) throw new Error(T('bozuk Huffman tablosu', 'damaged Huffman table', 'tabla Huffman dañada'));
      let max = this.maxTop[top];
      if (!this.term[top]) {
        while (code < this.minCode[len]) len++;
        max = this.maxCode[len];
      }
      bitPos += len;
      if (bitPos > total) break;
      const r = Math.floor((max - code) / Math.pow(2, 32 - len));
      if (!this.expanded[r]) {
        this.dict[r] = this.unpack(this.dict[r], depth + 1);
        this.expanded[r] = true;
      }
      chunks.push(this.dict[r]);
      outSize += this.dict[r].length;
      if (outSize >= 1 << 22) throw new Error(T('bozuk kayıt', 'damaged record', 'registro dañado'));
    }
    return Buffer.concat(chunks);
  }
}

class MobiBook {
  constructor(data) {
    this.data = data;
    this.files = new Map();
    this.mimes = new Map();
    this.chapters = []; this.toc = []; this.coverPath = null; this.xhtml = false; this.meta = null;
    this.records = [];
    this.firstImage = -1;
    this.utf8 = true;
  }
  read(path) { return this.files.get(path) || null; }
  mime(path) { return this.mimes.get(path) || mimeOf(path); }
  close() { this.files.clear(); }
  str(buf, start, end) { return buf.toString(this.utf8 ? 'utf8' : 'latin1', start, end); }
  decode(buf) { return this.utf8 ? buf.toString('utf8') : new TextDecoder('windows-1252').decode(buf); }

  record(i) {
    if (!(i >= 0 && i < this.records.length - 1)) throw new Error(T(`kayıt yok: ${i}`, `no record: ${i}`, `falta el registro ${i}`));
    return this.data.subarray(this.records[i], this.records[i + 1]);
  }

  load() {
    const data = this.data;
    if (data.length <= 80) throw new Error(T('dosya çok kısa', 'the file is too short', 'el archivo es demasiado corto'));
    const type = data.toString('latin1', 60, 68);
    if (type !== 'BOOKMOBI' && type !== 'TEXtREAd') throw new Error(T('MOBI imzası yok', 'no MOBI signature', 'falta la firma MOBI'));
    const n = u16(data, 76);
    if (!(n > 0 && 78 + n * 8 <= data.length)) throw new Error(T('kayıt tablosu bozuk', 'damaged record table', 'tabla de registros dañada'));
    this.records = [];
    for (let i = 0; i <= n; i++) this.records.push(i < n ? u32(data, 78 + i * 8) : data.length);
    for (let i = 0; i < n; i++) if (!(this.records[i] >= 0 && this.records[i] <= this.records[i + 1])) throw new Error(T('kayıt tablosu bozuk', 'damaged record table', 'tabla de registros dañada'));

    const r0 = this.record(0);
    const compression = u16(r0, 0);
    const textLength = u32(r0, 4);
    const textRecords = u16(r0, 8);
    if (u16(r0, 12) !== 0) throw new DrmError();
    const isMobi = r0.length > 24 && tag4(r0, 16) === 'MOBI';
    const headerLen = isMobi ? u32(r0, 20) : 0;
    const field = (off) => (off + 4 <= r0.length && off < 16 + headerLen ? u32(r0, off) : NONE);
    const encoding = isMobi ? u32(r0, 28) : 1252;
    this.utf8 = encoding === 65001;
    const version = isMobi ? field(36) : 1;

    const exth = new Map();
    if (isMobi && field(128) !== NONE && (field(128) & 0x40) !== 0) {
      let p = 16 + headerLen;
      if (p + 12 <= r0.length && tag4(r0, p) === 'EXTH') {
        const count = u32(r0, p + 8);
        p += 12;
        for (let k = 0; k < count; k++) {
          if (p + 8 > r0.length) break;
          const t = u32(r0, p), len = u32(r0, p + 4);
          if (len < 8 || p + len > r0.length) break;
          if (!exth.has(t)) exth.set(t, []);
          exth.get(t).push(r0.subarray(p + 8, p + len));
          p += len;
        }
      }
    }
    const first = (t) => { const a = exth.get(t); return a && a.length ? this.decode(a[0]).trim() : ''; };

    let title = first(503);
    if (!title && isMobi) {
      const off = field(84), len = field(88);
      if (off > 0 && len > 0 && off + len <= r0.length) title = this.decode(r0.subarray(off, off + len));
    }
    if (!title) title = data.toString('latin1', 0, 32).replace(/\u0000+$/, '').replace(/_/g, ' ');
    const desc = first(103);
    this.meta = {
      title,
      author: (exth.get(100) || []).map((b) => this.decode(b).trim()).join(', '),
      language: first(524),
      publisher: first(101),
      description: desc ? D.text(D.parseHtml(desc).root()[0]) : '',
      date: first(106),
      identifier: first(104),
      subjects: (exth.get(105) || []).map((b) => this.decode(b)),
      rights: first(109),
      format: version >= 8 ? 'MOBI (KF8)' : 'MOBI',
    };

    // ---- text ----
    const trailing = headerLen >= 0xE4 && r0.length >= 244 && version >= 5 ? u16(r0, 242) : 0;
    const huff = compression === 17480 ? new Huff(this, field(112), field(116)) : null;
    if (!(compression === 1 || compression === 2 || huff)) throw new Error(T(`desteklenmeyen sıkıştırma ${compression}`, `unsupported compression ${compression}`, `compresión no compatible ${compression}`));
    const parts = [];
    let size = 0;
    for (let i = 1; i <= textRecords; i++) {
      let rec = this.record(i);
      rec = rec.subarray(0, rec.length - trailingSize(rec, trailing));
      const piece = compression === 1 ? rec : compression === 2 ? palmDoc(rec) : huff.unpack(rec);
      parts.push(piece);
      size += piece.length;
      if (size > MAX_TEXT) throw new Error(T('metin çok büyük', 'the text is too large', 'el texto es demasiado grande'));
    }
    let raw = Buffer.concat(parts);
    if (textLength > 0 && textLength < raw.length) raw = raw.subarray(0, textLength);

    this.firstImage = isMobi ? field(108) : -1;
    const ncxIndex = headerLen >= 0xE8 && field(244) !== NONE ? field(244) : -1;
    const e201 = exth.get(201);
    const cover = e201 && e201.length ? u32(e201[0], 0) : -1;
    if (cover >= 0 && this.firstImage > 0) { const p = this.image(this.firstImage + cover); if (p) this.coverPath = p; }

    if (version >= 8) this.loadKf8(raw, r0, ncxIndex); else this.loadMobi6(raw, ncxIndex);
    if (!this.chapters.length) throw new Error(T('metin bulunamadı', 'no text found', 'no se encontró texto'));
  }

  /** Registers the image stored in record rec and returns its virtual path. */
  image(rec) {
    if (rec < 0 || rec >= this.records.length - 1) return null;
    const b = this.record(rec);
    if (b.length < 8) return null;
    let ext, mime;
    if (b[0] === 0xFF && b[1] === 0xD8) { ext = 'jpg'; mime = 'image/jpeg'; }
    else if (b[0] === 0x89 && b[1] === 0x50) { ext = 'png'; mime = 'image/png'; }
    else if (b[0] === 0x47 && b[1] === 0x49) { ext = 'gif'; mime = 'image/gif'; }
    else if (b[0] === 0x42 && b[1] === 0x4D) { ext = 'bmp'; mime = 'image/bmp'; }
    else return null;
    const path = `img/${rec}.${ext}`;
    this.files.set(path, Buffer.from(b));
    this.mimes.set(path, mime);
    return path;
  }

  // ---------------- MOBI 6 ----------------

  loadMobi6(raw, ncxIndex) {
    const ascii = raw.toString('latin1'); // 1 char == 1 byte, so indices are file positions
    let ncx = null;
    if (ncxIndex >= 0) { try { ncx = this.index(ncxIndex); } catch (e) { ncx = null; } }
    const targetSet = new Set();
    for (const m of ascii.matchAll(/filepos=["']?0*(\d+)/gi)) {
      const v = parseInt(m[1], 10);
      if (!Number.isNaN(v) && v < raw.length) targetSet.add(v);
    }
    if (ncx) for (const e of ncx.entries) { const t = e.tags.get(1); if (t && t.length && t[0] < raw.length) targetSet.add(t[0]); }
    const targets = [...targetSet].sort((a, b) => a - b);

    // Insert anchors at the referenced byte positions, never inside a tag or a UTF-8 sequence.
    const out = [];
    let last = 0;
    for (const t of targets) {
      let p = t;
      const from = Math.max(p - 1, 0);
      const lt = ascii.lastIndexOf('<', from);
      const gt = ascii.lastIndexOf('>', from);
      if (p > 0 && lt > gt) p = lt;
      while (this.utf8 && p >= 1 && p < raw.length && (raw[p] & 0xC0) === 0x80) p--;
      p = Math.max(p, last);
      out.push(raw.subarray(last, p));
      out.push(Buffer.from(`<a id="fp${t}"></a>`));
      last = p;
    }
    out.push(raw.subarray(last));
    let html = this.decode(Buffer.concat(out)).replace(/\u0000/g, '');
    html = html.replace(/filepos=["']?0*(\d+)["']?/gi, (_, d) => `href="#fp${d}"`);

    let bi = html.indexOf('<body');
    let body = bi < 0 ? html : html.slice(bi + 5);
    if (bi >= 0) { const gt = body.indexOf('>'); if (gt >= 0) body = body.slice(gt + 1); }
    const end = body.lastIndexOf('</body>');
    if (end >= 0) body = body.slice(0, end);
    let parts = body.split(/<\s*mbp:pagebreak[^>]*>/i)
      .filter((p) => /<img/i.test(p) || p.replace(/<[^>]*>/g, '').trim() !== '');
    if (!parts.length) parts = [body];
    parts = parts.flatMap((p) => this.splitLarge(p));

    const names = parts.map((_, i) => `c${pad(i, 4)}.html`);
    const anchorFile = new Map();
    parts.forEach((part, i) => { for (const m of part.matchAll(/<a id="(fp\d+)"><\/a>/g)) anchorFile.set(m[1], names[i]); });
    const headings = [];
    const css = (v) => (/\d$/.test(v) ? `${v}px` : v);
    parts.forEach((part, i) => {
      const $ = D.parseFragment(part);
      $('a[href^="#fp"]').each((_, a) => {
        const id = $(a).attr('href').slice(1);
        if (anchorFile.has(id)) $(a).attr('href', `${anchorFile.get(id)}#${id}`);
      });
      $('img[recindex]').each((_, img) => {
        const idx = parseInt($(img).attr('recindex'), 10);
        const path = !Number.isNaN(idx) && this.firstImage > 0 ? this.image(this.firstImage + idx - 1) : null;
        if (path) { $(img).attr('src', path); $(img).removeAttr('recindex'); } else $(img).remove();
      });
      // Mobipocket uses width = first line indent and height = space before.
      $('p[width], p[height], div[width], div[height]').each((_, p) => {
        const el = $(p);
        let style = el.attr('style') || '';
        if (el.attr('width') !== undefined) style += `;text-indent:${css(el.attr('width'))}`;
        if (el.attr('height') !== undefined) style += `;margin-top:${css(el.attr('height'))}`;
        el.attr('style', style.replace(/^;+|;+$/g, ''));
        el.removeAttr('width'); el.removeAttr('height');
      });
      const h = $('h1, h2, h3').first();
      const ht = h.length ? h.text().replace(/\s+/g, ' ').trim() : '';
      if (ht) headings.push({ title: ht, href: names[i], depth: 0 });
      this.files.set(names[i], Buffer.from(`<html><head><meta charset="utf-8"></head><body>${$.html()}</body></html>`, 'utf8'));
    });
    this.chapters = names;

    let entries = [];
    if (ncx) {
      for (const e of ncx.entries) {
        const pos = (e.tags.get(1) || [])[0];
        if (pos === undefined) continue;
        const file = anchorFile.get(`fp${pos}`);
        if (!file) continue;
        const l = e.tags.get(3);
        const label = l && l.length ? ncx.string(l[0]) : '';
        const d = e.tags.get(4);
        entries.push({ title: label.trim() ? label : T('Bölüm', 'Chapter', 'Capítulo'), href: `${file}#fp${pos}`, depth: d && d.length ? d[0] : 0 });
      }
    }
    if (!entries.length) entries = headings;
    if (!entries.length) entries = names.map((f, i) => ({ title: T(`Bölüm ${i + 1}`, `Chapter ${i + 1}`, `Capítulo ${i + 1}`), href: f, depth: 0 }));
    this.toc = entries;
  }

  /** Very long sections (books without page breaks) are cut at paragraph ends so they render quickly. */
  splitLarge(part) {
    if (part.length <= CHUNK * 2) return [part];
    const out = [];
    let from = 0;
    while (part.length - from > CHUNK * 2) {
      let cut = part.indexOf('</p>', from + CHUNK);
      if (cut < 0) break;
      cut += 4;
      out.push(part.slice(from, cut));
      from = cut;
    }
    out.push(part.slice(from));
    return out;
  }

  // ---------------- KF8 ----------------

  loadKf8(raw, r0, ncxIndex) {
    this.xhtml = true;
    const fragIdx = u32(r0, 248), skelIdx = u32(r0, 252);
    const flows = [];
    const fdst = u32(r0, 192);
    if (fdst !== NONE) {
      const f = this.record(fdst);
      if (f.length >= 12 && tag4(f, 0) === 'FDST') {
        const count = u32(f, 8);
        for (let i = 0; i < count; i++) {
          const s = u32(f, 12 + i * 8), e = u32(f, 16 + i * 8);
          flows.push(raw.subarray(Math.min(Math.max(s, 0), raw.length), Math.min(Math.max(e, 0), raw.length)));
        }
      }
    }
    if (!flows.length) flows.push(raw);
    const text = flows[0];
    const skels = this.index(skelIdx).entries;
    const frags = this.index(fragIdx).entries;

    const fragList = [], names = [], docBytes = [], docs = [];
    let next = 0;
    skels.forEach((skel, n) => {
      const count = skel.tags.get(1)[0];
      const start = skel.tags.get(6)[0], length = skel.tags.get(6)[1];
      let doc = Buffer.from(text.subarray(start, start + length));
      let base = start + length;
      for (let k = 0; k < count; k++) {
        const f = frags[next++];
        const insert = parseInt(f.label, 10);
        const len = f.tags.get(6)[1];
        const at = Math.min(Math.max(insert - start, 0), doc.length);
        const piece = text.subarray(base, base + len);
        doc = Buffer.concat([doc.subarray(0, at), piece, doc.subarray(at)]);
        base += len;
        fragList.push({ insert, file: n, start: at, length: len });
      }
      names.push(`c${pad(n, 4)}.html`);
      docBytes.push(doc);
      docs.push(this.decode(doc));
    });

    /** kindle:pos:fid:FFFF:off:OOOO -> "file#id" */
    const target = (fid, off) => {
      const f = fragList[fid];
      if (!f) return names[0];
      const bytes = docBytes[f.file];
      const pos = Math.min(Math.max(f.start + off, 0), bytes.length);
      let gt = -1;
      for (let i = pos; i < bytes.length; i++) if (bytes[i] === 0x3E) { gt = i; break; }
      const end = gt < 0 ? pos : gt + 1;
      const head = this.decode(bytes.subarray(0, end));
      let id = null;
      for (const m of head.matchAll(/\sid="([^"]+)"/g)) id = m[1];
      return id === null || pos <= 0 ? names[f.file] : `${names[f.file]}#${id}`;
    };

    const embed = /kindle:embed:([0-9A-V]+)(\?mime=[^"')]*)?/g;
    const flow = /kindle:flow:([0-9A-V]+)(\?mime=[^"')]*)?/g;
    const posLink = /kindle:pos:fid:([0-9A-V]+):off:([0-9A-V]+)/g;
    const embedPath = (m) => this.image(this.firstImage + parseInt(m, 32) - 1) || 'missing';
    for (let i = 1; i < flows.length; i++) {
      const s = this.decode(flows[i]).replace(embed, (_, a) => embedPath(a));
      this.files.set(`flow${i}.css`, Buffer.from(s, 'utf8'));
      this.mimes.set(`flow${i}.css`, 'text/css');
    }
    docs.forEach((d, i) => {
      const s = d.replace(posLink, (_, a, b) => target(parseInt(a, 32), parseInt(b, 32)))
        .replace(embed, (_, a) => embedPath(a))
        .replace(flow, (_, a) => `flow${parseInt(a, 32)}.css`);
      this.files.set(names[i], Buffer.from(s, 'utf8'));
    });
    this.chapters = names;

    let ncx = null;
    if (ncxIndex >= 0) { try { ncx = this.index(ncxIndex); } catch (e) { ncx = null; } }
    let entries = [];
    if (ncx) {
      for (const e of ncx.entries) {
        const pos = e.tags.get(6);
        if (!pos) continue;
        const l = e.tags.get(3);
        const label = l && l.length ? ncx.string(l[0]) : '';
        const d = e.tags.get(4);
        entries.push({ title: label.trim() ? label : T('Bölüm', 'Chapter', 'Capítulo'), href: target(pos[0], pos.length > 1 ? pos[1] : 0), depth: d && d.length ? d[0] : 0 });
      }
    }
    if (!entries.length) entries = names.map((f, i) => ({ title: T(`Bölüm ${i + 1}`, `Chapter ${i + 1}`, `Capítulo ${i + 1}`), href: f, depth: 0 }));
    this.toc = entries;
  }

  // ---------------- INDX ----------------

  index(first) {
    const main = this.record(first);
    if (tag4(main, 0) !== 'INDX') throw new Error('INDX yok');
    const headerLen = u32(main, 4);
    const count = u32(main, 24);
    const cncxCount = u32(main, 52);
    if (tag4(main, headerLen) !== 'TAGX') throw new Error('TAGX yok');
    const tagxLen = u32(main, headerLen + 4);
    const controlBytes = u32(main, headerLen + 8);
    const table = [];
    for (let i = headerLen + 12; i < headerLen + tagxLen; i += 4) table.push([main[i], main[i + 1], main[i + 2], main[i + 3]]);
    const entries = [];
    for (let r = 1; r <= count; r++) {
      const rec = this.record(first + r);
      const idxt = u32(rec, 20);
      const n = u32(rec, 24);
      const offsets = [];
      for (let i = 0; i <= n; i++) offsets.push(i < n ? u16(rec, idxt + 4 + i * 2) : idxt);
      for (let i = 0; i < n; i++) {
        const start = offsets[i];
        const labelLen = rec[start];
        const label = rec.toString('latin1', start + 1, start + 1 + labelLen);
        let control = start + 1 + labelLen;
        let p = control + controlBytes;
        const pending = [];
        for (const [tag, per, mask, endFlag] of table) {
          if (endFlag === 1) { control++; continue; }
          let value = rec[control] & mask;
          if (value === 0) continue;
          if (value === mask && bitCount(mask) > 1) {
            const [v, used] = varint(rec, p); p += used;
            pending.push({ tag, count: null, bytes: v, per });
          } else {
            let m = mask;
            while ((m & 1) === 0) { m >>= 1; value >>= 1; }
            pending.push({ tag, count: value, bytes: null, per });
          }
        }
        const tags = new Map();
        for (const x of pending) {
          const values = [];
          if (x.count !== null) {
            for (let k = 0; k < x.count * x.per; k++) { const [v, used] = varint(rec, p); p += used; values.push(v); }
          } else {
            let consumed = 0;
            while (consumed < x.bytes) { const [v, used] = varint(rec, p); p += used; consumed += used; values.push(v); }
          }
          tags.set(x.tag, values);
        }
        entries.push({ label, tags });
      }
    }
    const strings = [];
    for (let i = 0; i < cncxCount; i++) strings.push(this.record(first + count + 1 + i));
    const self = this;
    return {
      entries,
      string(offset) {
        const rec = strings[Math.floor(offset / 65536)];
        if (!rec) return '';
        let p = offset % 65536;
        const [len, used] = varint(rec, p);
        p += used;
        return self.decode(rec.subarray(p, p + Math.min(Math.max(len, 0), rec.length - p)));
      },
    };
  }
}

function bitCount(x) { let n = 0; while (x) { n += x & 1; x >>= 1; } return n; }

function open(file) {
  const size = fs.statSync(file).size;
  if (size > MAX_FILE) throw new BadBookError(T('MOBI dosyası çok büyük', 'The MOBI file is too large', 'El archivo MOBI es demasiado grande'));
  try {
    const b = new MobiBook(fs.readFileSync(file));
    b.load();
    return b;
  } catch (e) {
    if (e instanceof DrmError) throw e;
    throw new BadBookError(T(`MOBI dosyası bozuk veya desteklenmiyor: ${e.message}`, `The MOBI file is damaged or not supported: ${e.message}`, `El archivo MOBI está dañado o no es compatible: ${e.message}`), e);
  }
}

module.exports = { open, palmDoc };
