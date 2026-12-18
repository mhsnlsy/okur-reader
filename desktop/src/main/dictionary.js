'use strict';
// Offline English -> Turkish dictionary (FreeDict eng-tur, GPL). Port of the Android DictionaryCore: same lookup rules.
const fs = require('fs');

class Dictionary {
  constructor(file) {
    this.keys = []; this.values = [];
    if (!file || !fs.existsSync(file)) return;
    for (const line of fs.readFileSync(file, 'utf8').split('\n')) {
      const t = line.indexOf('\t');
      if (t > 0) { this.keys.push(line.slice(0, t)); this.values.push(line.slice(t + 1)); }
    }
    this.map = new Map(this.keys.map((k, i) => [k, this.values[i]]));
  }
  get size() { return this.keys.length; }
  find(w) { return this.map ? this.map.get(w) : undefined; }
  static clean(raw) {
    return String(raw || '').toLowerCase().replace(/[’‘]/g, "'").replace(/^[^\p{L}]+|[^\p{L}.]+$/gu, '').replace(/\s+/g, ' ').trim().replace(/\.+$/, '');
  }
  static candidates(w0) {
    let w = w0;
    if (w.endsWith("'s")) w = w.slice(0, -2); else if (w.endsWith("s'")) w = w.slice(0, -1);
    const out = new Set([w]);
    const undouble = (x) => { if (x.length > 2 && x[x.length - 1] === x[x.length - 2] && !'aeiou'.includes(x[x.length - 1])) out.add(x.slice(0, -1)); };
    if (w.endsWith('ies') && w.length > 4) out.add(w.slice(0, -3) + 'y');
    else if (w.endsWith('ied') && w.length > 4) out.add(w.slice(0, -3) + 'y');
    else if (w.endsWith('ves')) { out.add(w.slice(0, -3) + 'f'); out.add(w.slice(0, -3) + 'fe'); }
    else if (w.endsWith('ily') && w.length > 4) out.add(w.slice(0, -3) + 'y');
    const rules = [['ing', ['', 'e']], ['ed', ['', 'e']], ['es', ['', 'e']], ['s', ['']], ['ly', ['', 'le']], ['er', ['', 'e']], ['est', ['', 'e']], ['ness', ['']], ['less', ['']], ['ful', ['']], ['d', ['']]];
    for (const [suffix, adds] of rules) {
      if (w.endsWith(suffix) && w.length > suffix.length + 2) {
        const stem = w.slice(0, -suffix.length);
        for (const a of adds) out.add(stem + a);
        undouble(stem);
      }
    }
    return [...out];
  }
  lookupWord(w, depth = 0) {
    for (const c of Dictionary.candidates(w)) {
      const m = this.find(c);
      if (m === undefined) continue;
      // "ran: (bak.) run." points to another entry
      const r = /^\(bak\.\)\s*([\p{L}' -]+)\.?$/u.exec(m.trim());
      if (r && depth < 2) { const e = this.lookupWord(r[1].trim().toLowerCase(), depth + 1); if (e) return e; }
      return { headword: c, meaning: m };
    }
    return null;
  }
  lookup(raw) {
    const text = Dictionary.clean(raw);
    if (!text || text.length > 60) return null;
    if (!text.includes(' ')) { const e = this.lookupWord(text); if (e) return e; }
    const exact = this.find(text);
    if (exact !== undefined) return { headword: text, meaning: exact };
    const words = text.split(/[ -]/).filter(Boolean);
    if (words.length === 1) return this.lookupWord(words[0]);
    if (words.length > 3) return null;
    const found = words.map((w) => [w, this.lookupWord(w)]).filter(([, e]) => e);
    if (!found.length) return null;
    return { headword: text, meaning: found.map(([w, e]) => `${w}: ${e.meaning.split(' ¶ ')[0]}`).join('\n') };
  }
  static lines(meaning) { return String(meaning).split(/ ¶ |\n/).map((x) => x.trim()).filter(Boolean); }
  static shorten(meaning) {
    let m = String(meaning).split(' ¶ ')[0].trim();
    const stripped = m.replace(/^(\([^)]*\)\s*)+(?=\S)/, '');
    m = stripped || String(meaning).split(' ¶ ')[0];
    if (m.includes('\n')) return m.split('\n').map((x) => x.split(';')[0].trim()).join(' · ').slice(0, 110);
    const first = m.split(';')[0].trim().replace(/[.,]+$/, '');
    return (first.length > 8 ? first : m).slice(0, 90);
  }
}
module.exports = { Dictionary };
