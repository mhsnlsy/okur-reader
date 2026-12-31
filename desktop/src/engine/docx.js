'use strict';
// Word documents (.docx, Office Open XML): headings, character formatting, lists, tables, hyperlinks and pictures. Port of DocxBook.kt.
const { T } = require('./lang');
const AdmZip = require('adm-zip');
const D = require('./dom');
const { assemble, esc, emptyMeta, runsHtml, fmtKey } = require('./synth');
const { BadBookError } = require('./paths');

const MAX_ENTRY = 60 * 1024 * 1024;
const IMAGE_EXT = new Set(['png', 'jpg', 'jpeg', 'gif', 'webp', 'svg', 'bmp']);

const loc = (e) => D.local(e);
const kids = (e) => D.children(e);
const child = (e, name) => kids(e).find((k) => loc(k) === name) || null;
const A = (e, name) => {
  if (!e || !e.attribs) return '';
  for (const k of Object.keys(e.attribs)) if (k === name || k.endsWith(':' + name)) return e.attribs[k];
  return '';
};
/** Toggle property such as <w:b/> or <w:b w:val="0"/>: undefined when absent. */
function toggle(rpr, name) {
  const e = rpr && child(rpr, name);
  if (!e) return undefined;
  const v = A(e, 'val').toLowerCase();
  return !(v === '0' || v === 'false' || v === 'off' || v === 'none');
}

function xmlOf(zip, path) {
  const e = zip.getEntry(path);
  if (!e || e.isDirectory || e.header.size > MAX_ENTRY) return null;
  try { return D.parseXml(zip.readFile(e).toString('utf8')).root()[0]; } catch (err) { return null; }
}
const allOf = (root, name) => D.allElements(root).filter((e) => loc(e) === name);

function normalize(base, target) {
  const parts = target.startsWith('/') ? [] : base.split('/').slice(0, -1);
  for (const p of target.replace(/^\//, '').split('/')) { if (p === '..') parts.pop(); else if (p && p !== '.') parts.push(p); }
  return parts.join('/');
}

function parse(zip) {
  const doc = xmlOf(zip, 'word/document.xml');
  if (!doc) throw new BadBookError(T('Geçerli bir DOCX dosyası değil (word/document.xml yok)', 'Not a valid DOCX file (no word/document.xml)', 'No es un archivo DOCX válido (falta word/document.xml)'));
  const body = allOf(doc, 'body')[0];
  if (!body) throw new BadBookError(T('DOCX gövdesi bulunamadı', 'The DOCX has no body', 'El DOCX no tiene contenido'));

  // relationships
  const rels = new Map();
  const relRoot = xmlOf(zip, 'word/_rels/document.xml.rels');
  if (relRoot) for (const r of allOf(relRoot, 'relationship')) rels.set(A(r, 'Id'), { target: A(r, 'Target'), mode: A(r, 'TargetMode'), type: A(r, 'Type') });

  // styles
  const styles = new Map();
  let defaultLang = '';
  const stRoot = xmlOf(zip, 'word/styles.xml');
  if (stRoot) {
    for (const s of allOf(stRoot, 'style')) {
      const ppr = child(s, 'ppr');
      const rpr = child(s, 'rpr');
      const np = ppr && child(ppr, 'numpr');
      const ol = ppr && child(ppr, 'outlinelvl');
      styles.set(A(s, 'styleId'), {
        name: (A(child(s, 'name'), 'val') || '').toLowerCase(), basedOn: A(child(s, 'basedon'), 'val'), type: A(s, 'type'),
        outline: ol ? parseInt(A(ol, 'val'), 10) : undefined,
        num: np ? { id: A(child(np, 'numid'), 'val'), lvl: A(child(np, 'ilvl'), 'val') } : null,
        b: toggle(rpr, 'b'), i: toggle(rpr, 'i'), u: toggle(rpr, 'u'), s: toggle(rpr, 'strike'),
      });
    }
    const lang = allOf(stRoot, 'lang')[0];
    if (lang) defaultLang = A(lang, 'val');
  }
  const chain = (id) => { const out = []; let cur = id; for (let k = 0; k < 12 && cur && styles.has(cur); k++) { out.push(styles.get(cur)); cur = styles.get(cur).basedOn; } return out; };
  const headingOfStyle = (id) => {
    for (const s of chain(id)) {
      const m = /^(?:heading|ba[sş]l[ıi]k|überschrift|titre|t[ií]tulo|rubrik)\s*(\d)$/.exec(s.name);
      if (m) return Number(m[1]);
      if (/^(title|konu ba[sş]l[ıi][ğg][ıi]|titel|titre)$/.test(s.name)) return 1;
      if (s.outline !== undefined && !Number.isNaN(s.outline) && s.outline >= 0 && s.outline <= 8) return s.outline + 1;
    }
    return 0;
  };
  const numOfStyle = (id) => { for (const s of chain(id)) if (s.num && s.num.id) return s.num; return null; };
  const fmtOfStyle = (id) => {
    const f = {};
    for (const s of chain(id).reverse()) for (const k of ['b', 'i', 'u', 's']) if (s[k] !== undefined) f[k] = s[k];
    return f;
  };

  // numbering
  const abstract = new Map();
  const nums = new Map();
  const numRoot = xmlOf(zip, 'word/numbering.xml');
  if (numRoot) {
    for (const a of allOf(numRoot, 'abstractnum')) {
      const lv = new Map();
      for (const l of kids(a).filter((x) => loc(x) === 'lvl')) lv.set(A(l, 'ilvl'), A(child(l, 'numfmt'), 'val'));
      abstract.set(A(a, 'abstractNumId'), lv);
    }
    for (const n of allOf(numRoot, 'num')) nums.set(A(n, 'numId'), A(child(n, 'abstractnumid'), 'val'));
  }
  const listKind = (numId, lvl) => {
    const fmt = (abstract.get(nums.get(numId)) || new Map()).get(String(lvl)) || '';
    if (!fmt || fmt === 'bullet' || fmt === 'none') return { tag: 'ul', type: '' };
    const type = { lowerLetter: 'a', upperLetter: 'A', lowerRoman: 'i', upperRoman: 'I' }[fmt] || '';
    return { tag: 'ol', type };
  };

  // metadata
  const meta = emptyMeta('DOCX');
  const core = xmlOf(zip, 'docProps/core.xml');
  if (core) {
    const t = (n) => { const e = D.allElements(core).find((x) => loc(x) === n); return e ? D.text(e) : ''; };
    meta.title = t('title'); meta.author = t('creator'); meta.description = t('description') || t('subject');
    meta.language = t('language'); meta.date = (t('created') || '').slice(0, 10);
    const kw = t('keywords');
    meta.subjects = kw ? kw.split(/[;,]/).map((x) => x.trim()).filter(Boolean) : [];
  }
  if (!meta.language) meta.language = defaultLang;

  // pictures
  const resources = new Map();
  const imageNames = new Map();
  let imgSeq = 0;
  const image = (rid) => {
    const r = rels.get(rid);
    if (!r || r.mode === 'External') return null;
    const path = normalize('word/document.xml', r.target);
    if (imageNames.has(path)) return imageNames.get(path);
    const ext = path.slice(path.lastIndexOf('.') + 1).toLowerCase();
    if (!IMAGE_EXT.has(ext)) return null;
    const e = zip.getEntry(path);
    if (!e || e.header.size > MAX_ENTRY) return null;
    const name = `img${String(++imgSeq).padStart(4, '0')}.${ext === 'jpeg' ? 'jpg' : ext}`;
    resources.set(name, zip.readFile(e));
    imageNames.set(path, name);
    return name;
  };

  // ---- paragraphs ----
  function runFormat(rpr, base) {
    const f = { ...base };
    if (rpr) {
      const st = child(rpr, 'rstyle');
      if (st) Object.assign(f, fmtOfStyle(A(st, 'val')));
      for (const [k, n] of [['b', 'b'], ['i', 'i'], ['u', 'u'], ['s', 'strike']]) { const v = toggle(rpr, n); if (v !== undefined) f[k] = v; }
      if (toggle(rpr, 'dstrike')) f.s = true;
      const va = child(rpr, 'vertalign');
      f.sup = !!va && A(va, 'val') === 'superscript';
      f.sub = !!va && A(va, 'val') === 'subscript';
      f.hidden = toggle(rpr, 'vanish') === true;
    }
    return f;
  }

  function inlineRuns(p, base) {
    const runs = [];
    let field = null; // {instr, phase, href}
    const fields = [];
    let href = '';
    const push = (text, f) => { runs.push({ text, key: fmtKey({ b: f.b, i: f.i, u: f.u, s: f.s, sup: f.sup, sub: f.sub }), href: field && field.href || href }); };
    const walk = (node, inheritedHref) => {
      for (const k of kids(node)) {
        switch (loc(k)) {
          case 'r': run(k); break;
          case 'hyperlink': {
            const rid = A(k, 'id');
            const r = rid && rels.get(rid);
            const prev = href;
            href = r && r.mode === 'External' ? r.target : '';
            if (!href && A(k, 'anchor')) href = '';
            walk(k);
            href = prev;
            break;
          }
          case 'fldsimple': {
            const m = /HYPERLINK\s+"([^"]+)"/i.exec(A(k, 'instr'));
            const prev = href;
            if (m) href = m[1];
            walk(k);
            href = prev;
            break;
          }
          case 'ins': case 'smarttag': case 'sdt': case 'sdtcontent': case 'customxml': case 'sdtcontent ': walk(k); break;
          case 'alternatecontent': { const c = child(k, 'choice') || child(k, 'fallback'); if (c) walk(c); break; }
          default: break;
        }
      }
    };
    const run = (r) => {
      const f = runFormat(child(r, 'rpr'), base);
      for (const c of kids(r)) {
        switch (loc(c)) {
          case 'fldchar': {
            const t = A(c, 'fldCharType');
            if (t === 'begin') { field = { instr: '', phase: 'instr', href: '' }; fields.push(field); }
            else if (t === 'separate' && field) {
              field.phase = 'result';
              const m = /HYPERLINK\s+(?:\\[a-z]\s+)*"([^"]+)"/i.exec(field.instr);
              field.href = m ? m[1] : '';
            } else if (t === 'end') { fields.pop(); field = fields[fields.length - 1] || null; }
            break;
          }
          case 'instrtext': if (field) field.instr += D.textOf(c); break;
          case 't': if (!(field && field.phase === 'instr') && !f.hidden) push(D.textOf(c), f); break;
          case 'tab': if (!f.hidden) push(' ', f); break;
          case 'br': case 'cr': {
            if (A(c, 'type') === 'page' && loc(c) === 'br') break;
            runs.push({ text: '', key: '', href: '', br: true });
            break;
          }
          case 'nobreakhyphen': push('‑', f); break;
          case 'sym': break;
          case 'drawing': {
            const blip = D.allElements(c).find((e) => loc(e) === 'blip');
            const name = blip && image(A(blip, 'embed'));
            if (name) runs.push({ text: '', key: '', href: '', raw: `<img src="${name}" alt=""/>` });
            break;
          }
          case 'pict': {
            const im = D.allElements(c).find((e) => loc(e) === 'imagedata');
            const name = im && image(A(im, 'id'));
            if (name) runs.push({ text: '', key: '', href: '', raw: `<img src="${name}" alt=""/>` });
            break;
          }
          case 'alternatecontent': {
            const ch = child(c, 'choice') || child(c, 'fallback');
            if (ch) for (const d of kids(ch)) { if (loc(d) === 'drawing') { const blip = D.allElements(d).find((e) => loc(e) === 'blip'); const name = blip && image(A(blip, 'embed')); if (name) runs.push({ text: '', key: '', href: '', raw: `<img src="${name}" alt=""/>` }); } }
            break;
          }
          default: break;
        }
      }
    };
    walk(p);
    return runs;
  }

  const counters = new Map();
  /** One paragraph -> {html, heading, text}. */
  function paragraph(p, inCell) {
    const ppr = child(p, 'ppr');
    const styleId = ppr && child(ppr, 'pstyle') ? A(child(ppr, 'pstyle'), 'val') : '';
    let level = headingOfStyle(styleId);
    const ol = ppr && child(ppr, 'outlinelvl');
    if (ol) { const v = parseInt(A(ol, 'val'), 10); level = v >= 0 && v <= 8 ? v + 1 : 0; }
    if (inCell) level = 0;
    const runs = inlineRuns(p, level ? {} : fmtOfStyle(styleId));
    const text = runs.filter((r) => !r.br && !r.raw).map((r) => r.text).join('');
    const hasImg = runs.some((r) => r.raw);
    const inner = runsHtml(runs);
    const jc = ppr && child(ppr, 'jc') ? A(child(ppr, 'jc'), 'val') : '';
    const align = { center: 'center', right: 'right', end: 'right', both: 'justify', distribute: 'justify' }[jc] || '';
    const style = align ? ` style="text-align:${align}"` : '';
    // lists
    let num = ppr && child(ppr, 'numpr') ? { id: A(child(child(ppr, 'numpr'), 'numid'), 'val'), lvl: A(child(child(ppr, 'numpr'), 'ilvl'), 'val') || '0' } : null;
    if (num && !num.id) num = null;
    if (!num && !level) { const sn = numOfStyle(styleId); if (sn) num = { id: sn.id, lvl: sn.lvl || '0' }; }
    if (num && num.id !== '0' && !level) {
      const lvl = parseInt(num.lvl || '0', 10) || 0;
      const kind = listKind(num.id, lvl);
      let cnt = counters.get(num.id) || [];
      cnt = cnt.slice(0, lvl + 1);
      while (cnt.length <= lvl) cnt.push(0);
      cnt[lvl]++;
      counters.set(num.id, cnt);
      if (!text.trim() && !hasImg) return null;
      const margin = lvl ? ` style="margin-left:${lvl * 1.5}em"` : '';
      const start = kind.tag === 'ol' && cnt[lvl] > 1 ? ` start="${cnt[lvl]}"` : '';
      const type = kind.type ? ` type="${kind.type}"` : '';
      return { html: `<${kind.tag}${start}${type}${margin}><li>${inner}</li></${kind.tag}>`, text, list: true };
    }
    if (!text.trim() && !hasImg) return null;
    if (level) {
      const lv = Math.min(level, 6);
      return { html: `<h${lv}${style}>${inner}</h${lv}>`, heading: { level: lv, text: text.trim().replace(/\s+/g, ' ').slice(0, 160) }, text };
    }
    return { html: `<p${style}>${inner}</p>`, text };
  }

  // ---- tables ----
  function table(tbl) {
    const rows = [];
    const open = new Map(); // column -> cell that continues vertically
    for (const tr of kids(tbl).filter((x) => loc(x) === 'tr')) {
      const cells = [];
      let col = 0;
      for (const tc of kids(tr).filter((x) => loc(x) === 'tc')) {
        const pr = child(tc, 'tcpr');
        const span = pr && child(pr, 'gridspan') ? parseInt(A(child(pr, 'gridspan'), 'val'), 10) || 1 : 1;
        const vm = pr && child(pr, 'vmerge');
        if (vm && A(vm, 'val') !== 'restart') {
          const top = open.get(col);
          if (top) top.rowspan++;
          col += span;
          continue;
        }
        const cell = { html: container(tc, true), span, rowspan: 1 };
        if (vm) open.set(col, cell); else open.delete(col);
        cells.push(cell);
        col += span;
      }
      rows.push(cells);
    }
    const html = '<table>' + rows.map((r) => '<tr>' + r.map((c) => `<td${c.span > 1 ? ` colspan="${c.span}"` : ''}${c.rowspan > 1 ? ` rowspan="${c.rowspan}"` : ''}>${c.html}</td>`).join('') + '</tr>').join('') + '</table>';
    const size = rows.reduce((a, r) => a + r.reduce((b, c) => b + c.html.replace(/<[^>]*>/g, '').length, 0), 0);
    return { html, size };
  }

  /** Children of a body, cell or content control as html (cells) or as blocks. */
  function container(node, asHtml) {
    const out = [];
    const walk = (n) => {
      for (const k of kids(n)) {
        switch (loc(k)) {
          case 'p': { const r = paragraph(k, asHtml); if (r) out.push(r); break; }
          case 'tbl': { const t = table(k); out.push({ html: t.html, size: t.size }); break; }
          case 'sdt': { const c = child(k, 'sdtcontent'); if (c) walk(c); break; }
          case 'customxml': case 'ins': case 'smarttag': walk(k); break;
          default: break;
        }
      }
    };
    walk(node);
    return asHtml ? out.map((b) => b.html).join('') : out;
  }

  const blocks = container(body, false);
  return { blocks, resources, meta };
}

function fromZip(zip) {
  const { blocks, resources, meta } = parse(zip);
  if (!blocks.length && !resources.size) throw new BadBookError(T('Belgede okunabilir metin bulunamadı', 'No readable text in the document', 'El documento no contiene texto legible'));
  return assemble('DOCX', meta, blocks, resources, { splitLevel: 1 });
}

function open(file) {
  let zip;
  try { zip = new AdmZip(file); } catch (e) { throw new BadBookError(T('Dosya bozuk: DOCX arşivi açılamadı', 'Damaged file: the DOCX archive couldn\'t be opened', 'Archivo dañado: no se pudo abrir el DOCX'), e); }
  if (zip.getEntry('EncryptedPackage')) throw new BadBookError(T('Parola korumalı belge açılamıyor', 'Password-protected documents can\'t be opened', 'No se pueden abrir documentos protegidos con contraseña'));
  try { return fromZip(zip); } catch (e) { if (e instanceof BadBookError) throw e; throw new BadBookError(T(`DOCX okunamadı: ${e.message}`, `The DOCX couldn't be read: ${e.message}`, `No se pudo leer el DOCX: ${e.message}`), e); }
}

module.exports = { open, fromZip };
