'use strict';
// Port of engine/.../places (PlaceNames, PlaceFinder, PlaceSources, PlaceResolver, Reach, Sentences). The word lists come from
// places-words.js, which is made from the Kotlin ones; test/places.test.js holds both engines to the same results.
const W = require('./places-words');
const { fold } = require('./textindex');
const { T } = require('./lang');

const f32 = Math.fround;   // the Kotlin side counts evidence in 32 bit numbers
const words = (s) => s.split(' ').map(fold);
const setOf = (s) => new Set(words(s));
const upper = (c) => /^\p{Lu}$/u.test(c);
const lowerOnly = (c) => /^\p{Ll}$/u.test(c);
const VENUES = new Set(W.venues);
const isVenue = (k) => VENUES.has(k);
const english = (k) => W.kinds[k][0];
const kindLabel = (k) => { const x = W.kinds[k] || W.kinds.PLACE; return T(x[1], x[2], x[3]); };

// ---------------------------------------------------------------- names
const keys = new Map();
function key(s) {
  let k = keys.get(s);
  if (k !== undefined) return k;
  k = fold(s).replace(/ş/g, 'sh').replace(/ç/g, 'ch').replace(/ğ/g, 'g').normalize('NFD').replace(/\p{M}+/gu, '')
    .replace(/c(?!h)/g, 'j').replace(/ou/g, 'o').replace(/oo/g, 'o').replace(/oh/g, 'o').replace(/uu/g, 'u').replace(/w/g, 'v').replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
  if (keys.size > 20000) keys.clear();
  keys.set(s, k);
  return k;
}
const ROMAN = { ş: 'sh', Ş: 'Sh', ç: 'ch', Ç: 'Ch', ı: 'i', İ: 'I', ğ: 'g', Ğ: 'G', ö: 'o', Ö: 'O', ü: 'u', Ü: 'U' };
function romanize(s) {
  if (!/[şŞçÇıcCğĞöÖüÜİ]/.test(s)) return null;
  let out = '';
  for (let i = 0; i < s.length; i++) {
    const c = s[i];
    out += ROMAN[c] || (c === 'c' ? (s[i + 1] === 'h' ? 'c' : 'j') : c === 'C' ? (s[i + 1] === 'h' ? 'C' : 'J') : c);
  }
  return out === s ? null : out;
}
const vToW = (s) => s.replace(/v/g, 'w').replace(/V/g, 'W');
function variants(s) {
  const r = romanize(s) || s, out = new Set(), w = vToW(r);
  if (w !== r) out.add(w);
  if (/[şŞ]/.test(s)) { const x = romanize(s.replace(/ş/g, 'ç').replace(/Ş/g, 'Ç')); if (x) out.add(vToW(x)); }
  return [...out].filter((x) => x !== s && x !== r);
}
const TURKISH = new Map(Object.entries(W.turkish).map(([w, k]) => [fold(w), k]));
const ENGLISH = new Map(Object.entries(W.english));
const DOUBTFUL = setOf(W.doubtful);
const LEADING = new Map(Object.entries(W.leading));
const GENERAL = new Set([...TURKISH.keys(), ...ENGLISH.keys(), ...W.general.split(' ')].map(key));
const extends_ = (name, base) => name.length > base.length + 1 && name.startsWith(base + ' ') && GENERAL.has(name.slice(base.length + 1));
const CASE = /^(n(in|un|ün|da|de|dan|den|a|e|i|u|ü|daki|deki|ca|ce)|yla|yle|ydi|ydu|ydü|dir|dur|dür|y?s[ae])?$/;
function cueAfter(word, suffix) {
  const f = fold(word), capital = upper(word[0]);
  if (ENGLISH.has(f) && capital) return { kind: ENGLISH.get(f), word };
  if (TURKISH.has(f) && (capital || !DOUBTFUL.has(f))) return { kind: TURKISH.get(f), word };
  if (suffix) return null;
  for (let cut = 1; cut <= 5; cut++) {
    const stem = f.slice(0, Math.max(0, f.length - cut)), kind = TURKISH.get(stem);
    if (kind && (capital || !DOUBTFUL.has(stem)) && CASE.test(f.slice(stem.length))) return { kind, word: word.slice(0, word.length - cut) };
  }
  return null;
}
const cueBefore = (word) => LEADING.get(word.toLowerCase().replace(/\.+$/, '')) || null;
const HEAD = new RegExp(W.HEAD), OTHER = new RegExp(W.OTHER, 'i'), SOMEBODY = new RegExp(W.SOMEBODY, 'i'), LAND = new RegExp(W.LAND, 'i');
function kindIn(about) {
  const d = ' ' + about.toLowerCase() + ' ';
  for (const [list, kind] of W.kindOf) if (list.some((w) => d.includes(w)) || (kind === 'LANDMARK' && d.includes('port ') && !d.includes('city') && !d.includes('town'))) return kind;
  return 'PLACE';
}
/** "city in Cambridgeshire" is a city and no bridge: what stands before "in" or "of" says what it is, the rest only where. */
function kindOf(about) {
  const head = HEAD.exec(about), kind = head ? kindIn(head[1]) : 'PLACE';
  return kind !== 'PLACE' ? kind : kindIn(about);
}
/** A spot on the earth by its description; battles, paintings, languages and companies have a point as well. */
const isLand = (about, kind) => !OTHER.test((HEAD.exec(about) || [0, about])[1]) && (kind !== 'PLACE' || LAND.test(about));
const isSomebody = (about) => SOMEBODY.test(about);
const KNOWN = new Set(W.known.split(' ').map(key));

// ---------------------------------------------------------------- finding names in the text
const loud = (s) => s.length > 2 && ![...s].some(lowerOnly);
class Candidate {
  constructor(k, base, name, kind, cueWord) { Object.assign(this, { key: k, base, name, kind, cueWord, mentions: [], lone: 0, place: 0, person: 0, never: false }); }
  /** A heading writes a name in capitals; the spelling of the running text is the one to show and to ask for. */
  respell(b, n) { if (this.base !== b && loud(this.base) && !loud(b)) { this.base = b; this.name = n; } }
  get isWord() { return !this.kind && this.place === 0 && this.lone === this.mentions.length && !KNOWN.has(key(this.base)); }
  get isPerson() { return !this.kind && (this.never || (this.person >= 1.5 && this.person > f32(this.place * f32(1.2)))); }
}
const WORD = /((?:Mc|Mac(?=\p{Lu}))?\p{L}(?:[\p{Ll}\p{M}\p{Nd}]+|[\p{Lu}\p{Nd}]+(?!\p{Ll}))?)(?:['’‘ʼ`´](\p{Ll}+))?/gu;
const full = (s) => new RegExp('^(?:' + s + ')$');
const LOCAL = full('[dt][ae](y?d[iuü].*|ym.*|n|s[iuü].*)?'), WITHIN = full('[dt][ae]k[iu].*'), FROM = full('[dt][ae]n.*'), TO = full('y?[ae]');
const OF_PLACE = full('l[iuü](y?d.*|lar.*|ler.*|k.*)?'), FROM_THERE = /^(.+)l[iuü](y[iuü]?[dms].*|d[iuü]r.*|lar.*|ler.*|s[iuü]n.*)?$/;
const WITH = full('(y?l[ae]|gil.*)'), OF = full('n?[iuü]n');
const [GO, LEAVE, BESIDE, SPEAK, SAID] = ['GO', 'LEAVE', 'BESIDE', 'SPEAK', 'SAID'].map((n) => words(W[n]));
const [BODY, TITLES, TITLES_AFTER, BEGINNINGS, STOP] = ['BODY', 'TITLES', 'TITLES_AFTER', 'BEGINNINGS', 'STOP'].map((n) => setOf(W[n]));
const NEVER = new Set(W.NEVER.split(' ').map(key));
const SIDES = new Set(W.SIDES.split(' ').map(key));
const JOIN = new Set(W.JOIN.split(' '));
const starts = (w, stems) => stems.some((s) => w.startsWith(s));
const BREAKS = /[.!?…:\n"“”«»—–•*]/;

class Finder {
  constructor(texts) { this.texts = texts; this.capitalInside = new Set(); this.small = new Set(BEGINNINGS); this.smallCount = new Map(); this.authors = new Set(); this.found = new Map(); }
  find() {
    const chapters = this.texts.map((t) => this.words(t));
    for (const list of chapters) for (const w of list) { if (!w.capital) { this.small.add(w.folded); this.smallCount.set(w.folded, (this.smallCount.get(w.folded) || 0) + 1); } else if (!w.first && !loud(w.base)) this.capitalInside.add(w.folded); }
    chapters.forEach((list) => this.findAuthors(list));
    chapters.forEach((list, c) => this.scan(c, list));
    const found = this.found, people = new Set();
    for (const x of found.values()) if (!x.kind) {
      const last = x.base.slice(x.base.lastIndexOf(' ') + 1), f = fold(x.base);
      x.never = last !== x.base ? NEVER.has(key(last)) && x.place < 2
        : NEVER.has(x.key) || SIDES.has(x.key) || (!KNOWN.has(key(x.base)) && ((this.authors.has(f) && x.place < 2) || ((this.smallCount.get(f) || 0) >= x.mentions.length && x.place < 2)));
    }
    for (const x of found.values()) if (x.isPerson && (!x.never || x.person >= 1.5)) x.key.split(' ').forEach((k) => people.add(k));
    for (const x of [...found.values()]) {
      if (!x.base.includes(' ')) continue;
      const parts = x.base.split(' '), first = parts[0], left = parts.slice(1);
      while (left.length && !upper(left[0][0] || '')) left.shift();
      const rest = left.join(' ');
      if (!rest) continue;
      const tail = x.cueWord ? '|' + x.kind : '';
      const alone = found.get(key(first)), named = found.get(key(rest) + tail) || found.get(key(rest));
      if (!(people.has(key(first)) || (!x.cueWord && NEVER.has(key(first)) && !NEVER.has(key(rest))) || ((alone ? alone.place === 0 : !x.cueWord && !this.capitalInside.has(fold(first))) && named && !named.isPerson))) continue;
      if (x.cueWord || x.place >= 1 || (named && !named.isPerson)) {
        found.delete(x.key);
        const k = key(rest) + tail;
        const y = this.put(k, () => new Candidate(k, rest, x.cueWord ? rest + ' ' + x.cueWord : rest, x.kind, x.cueWord));
        y.mentions.push(...x.mentions.map((m) => ({ ...m, start: m.start + x.base.length - rest.length })));
        y.mentions.sort((a, b) => a.chapter - b.chapter || a.start - b.start);
        y.place = f32(y.place + x.place); y.person = f32(y.person + x.person); y.lone += x.lone;
      } else x.person = f32(x.person + 3);
    }
    return [...found.values()];
  }
  /** The names of authors: "Uzunçarşılı, İ. H.", "H. İnalcık". */
  findAuthors(list) {
    const initial = (k) => !!list[k] && list[k].capital && list[k].base.length <= 2 && (!list[k + 1] || list[k + 1].gap.startsWith('.'));
    list.forEach((x, i) => {
      if (!x.capital || x.base.length < 3 || x.suffix || KNOWN.has(key(x.base))) return;
      const next = list[i + 1];
      const listed = next && next.capital && next.gap.startsWith(',') && !next.gap.includes('\n') && (initial(i + 1) || FROM_THERE.test(x.folded));
      if (listed || (x.gap === '. ' && initial(i - 1))) this.authors.add(x.folded);
    });
  }
  put(k, make) { let x = this.found.get(k); if (!x) this.found.set(k, (x = make())); return x; }
  words(t) {
    const out = []; let last = 0;
    for (const m of t.matchAll(WORD)) {
      const gap = t.slice(last, m.index), prev = out[out.length - 1];
      const first = !prev || gap === '' || (BREAKS.test(gap) && !(gap === '. ' && prev.base.length <= 2 && prev.capital));
      const suffix = fold(m[2] || '');
      out.push({ start: m.index, end: m.index + m[1].length, base: m[1], suffix, first, gap, capital: upper(m[1][0]), folded: fold(m[1]), possessive: suffix === 's' });
      last = m.index + m[0].length;
    }
    return out;
  }
  scan(chapter, w) {
    const { small, capitalInside } = this;
    let i = 0;
    while (i < w.length) {
      if (!w[i].capital || w[i].base.length < 2) { i++; continue; }
      let j = i;
      while (j + 1 < w.length && (!w[j].suffix || (w[j].possessive && w[j + 1].capital))) {
        const n = w[j + 1];
        if (n.gap !== ' ' && n.gap !== '-' && n.gap !== '\u00A0') break;
        if (n.capital) { j++; continue; }
        let k = j + 1;
        while (k < w.length && k < j + 3 && JOIN.has(w[k].base) && w[k].gap === ' ') k++;
        if (k > j + 1 && k < w.length && w[k].capital && w[k].gap === ' ') { j = k; continue; }
        break;
      }
      let from = i, to = j;
      while (from <= j && (!w[from].capital || STOP.has(w[from].folded) || (w[from].first && !(from + 1 === j && w[j].capital && cueAfter(w[j].base, w[j].suffix)) && !w[from].suffix && small.has(w[from].folded) && !capitalInside.has(w[from].folded)))) from++;
      while (to >= from && STOP.has(w[to].folded)) to--;
      if (from <= to) this.add(chapter, w, from, to);
      i = j + 1;
    }
  }
  add(chapter, w, from, to) {
    // "Sokollu Mehmed Paşa Edirne'ye gitti": only what stands behind the title is the place
    if (w[to].suffix && !NEVER.has(key(w[to].base)) && !cueAfter(w[to].base, w[to].suffix)) while (from < to && NEVER.has(key(w[from].base))) from++;
    if (to - from > 5) return;
    const { small, capitalInside } = this;
    let end = to, nameEnd = to, cue = to > from ? cueAfter(w[to].base, w[to].suffix) : null;
    const next = w[to + 1] && w[to + 1].gap === ' ' ? w[to + 1] : null;
    if (cue) nameEnd = to - 1;
    else if (next && !w[to].suffix && !next.capital) { cue = cueAfter(next.base, next.suffix); if (cue) end = to + 1; }
    const lead = !cue && to > from ? cueBefore(w[from].base) : null;
    const word = (k) => (k < nameEnd && w[k].possessive ? w[k].base + "'s" : w[k].base);
    let base = word(from);
    for (let k = from + 1; k <= nameEnd; k++) base += (w[k].gap === '-' ? '-' : ' ') + word(k);
    if (base.length < 2) return;
    const lonely = from === to && !cue && !w[from].suffix && !KNOWN.has(key(base)), bare = from === to && !cue && !w[from].suffix, f = w[from].folded;
    if (lonely) {
      const m = FROM_THERE.exec(f);
      if (m && this.authors.has(f)) return;
      if (m && !NEVER.has(key(base)) && !NEVER.has(key(base.slice(0, m[1].length)))) {
        const stem = base.slice(0, m[1].length);
        if (stem.length >= 4 && !small.has(fold(stem)) && !small.has(f)) {
          const k = key(stem), x = this.put(k, () => new Candidate(k, stem, stem, null, ''));
          x.mentions.push({ chapter, start: w[from].start, end: w[from].start + stem.length }); x.place = f32(x.place + 1);
          return;
        }
      }
    }
    const name = cue ? base + w[end].gap + cue.word : base;
    const k = key(base) + (cue ? '|' + cue.kind : '');
    const lone = bare && w[from].first && !capitalInside.has(f);
    if (lone && small.has(f)) return;
    const x = this.put(k, () => new Candidate(k, base, name, cue ? cue.kind : lead, cue ? cue.word : ''));
    x.respell(base, name);
    x.mentions.push({ chapter, start: w[from].start, end: w[end].end });
    if (lone) { x.person = f32(x.person + f32(0.2)); x.lone++; }
    this.weigh(x, w, from, end);
  }
  weigh(x, w, from, to) {
    const s = w[to].suffix, near = (k) => (w[k] ? w[k].folded : '');
    const after = [near(to + 1), near(to + 2), near(to + 3)], same = !!w[to + 1] && !w[to + 1].first;
    const place = (n) => { x.place = f32(x.place + f32(n)); }, person = (n) => { x.person = f32(x.person + f32(n)); };
    if (LOCAL.test(s)) place(2);
    else if (WITHIN.test(s)) place(3);
    else if (FROM.test(s)) place(after.some((a) => starts(a, LEAVE)) ? 1.5 : 0.5);
    else if (TO.test(s)) place(after.some((a) => starts(a, GO)) ? 1.5 : 0.2);
    else if (OF_PLACE.test(s)) place(2);
    else if (WITH.test(s)) person(1);
    else if (OF.test(s)) { if (after.slice(0, 2).some((a) => BODY.has(a))) person(1.5); }
    else if (!s && same && after.slice(0, 2).some((a) => starts(a, SPEAK))) person(1.5);
    else if (s === 's' && BODY.has(after[0])) person(1.5);
    if (starts(after[0], BESIDE)) place(2);
    if (TITLES_AFTER.has(after[0])) person(3);
    const before = near(from - 1);
    if (TITLES.has(before)) person(3);
    if (starts(before, SAID) && !w[from].gap.trim() && !starts(after[0], BESIDE)) person(1.5);
    if (w[from].gap === ' ') {
      if (before === 'in') place(2);
      else if (['near', 'around', 'through', 'toward', 'towards', 'outside', 'across'].includes(before)) place(1);
      else if (['to', 'from', 'at'].includes(before)) place(0.5);
    }
  }
}
const find = (texts) => new Finder(texts).find();

// ---------------------------------------------------------------- the services; only a name is ever sent
const NOWHERE = 999;
const placed = (o) => o.lat !== NOWHERE;
const enc = (s) => encodeURIComponent(s).replace(/%20/g, '+').replace(/[!'()~]/g, (c) => '%' + c.charCodeAt(0).toString(16).toUpperCase());
const parse = (s) => { try { return JSON.parse(s); } catch (e) { throw new Error('unexpected answer'); } };
const uniq = (a) => [...new Set(a)];

const wikidata = (get) => async (name, language) => {
  const o = parse(await get('https://www.wikidata.org/w/api.php?action=query&format=json&formatversion=2&generator=wbsearch&gwbssearch=' + enc(name)
    + `&gwbslanguage=${language}&gwbslimit=20&prop=coordinates%7Cpageprops%7Centityterms&ppprop=wb-sitelinks&wbetterms=label%7Calias%7Cdescription&wbetlanguage=en&colimit=max`));
  if (o.error) throw new Error(JSON.stringify(o.error).slice(0, 200));
  return ((o.query && o.query.pages) || []).map((p) => {
    const at = (p.coordinates || []).find((c) => (c.globe || 'earth') === 'earth'), t = p.entityterms || {};
    const label = t.label || [], shown = p.displaytext, about = (t.description || [])[0] || '', own = (shown ? [shown] : []).concat(label);
    const main = own.find((n) => key(n) === key(name));
    return { id: 'wd:' + p.title, name: main || shown || label[0] || name, names: uniq(own.concat(t.alias || [])), lat: at ? at.lat : NOWHERE, lon: at ? at.lon : NOWHERE, about, fame: parseInt((p.pageprops || {})['wb-sitelinks'], 10) || 0, kind: kindOf(about) };
  });
};
function osm(tag) {
  if (tag.startsWith('highway bus_stop')) return 'bus stop';
  if (tag.startsWith('highway')) return 'street';
  if (tag.startsWith('railway') || tag.startsWith('public_transport')) return 'station';
  if (tag.startsWith('shop')) return 'shop';
  if (tag.startsWith('natural water') || tag.startsWith('waterway')) return 'river';
  return tag;
}
const photon = (get) => async (name, language, near) => {
  const o = parse(await get(`https://photon.komoot.io/api/?q=${enc(name)}&limit=10&lang=en` + (near ? `&lat=${near[0]}&lon=${near[1]}&zoom=12` : '')));
  return (o.features || []).filter((f) => f.properties && f.properties.name && f.geometry).map((f) => {
    const p = f.properties, c = f.geometry.coordinates;
    return { id: `osm:${p.osm_type}${p.osm_id}`, name: p.name, names: [p.name], lat: c[1], lon: c[0], about: uniq([p.street, p.district, p.city, p.country].filter(Boolean)).join(', '), fame: 0, kind: kindOf(osm(`${p.osm_key || ''} ${p.osm_value || ''}`)) };
  });
};
const nominatim = (get) => async (name, language, near) => {
  const box = near ? `&viewbox=${near[1] - 0.6},${near[0] + 0.5},${near[1] + 0.6},${near[0] - 0.5}` : '';
  const a = parse(await get(`https://nominatim.openstreetmap.org/search?format=jsonv2&namedetails=1&limit=10&accept-language=en&q=${enc(name)}${box}`));
  return a.map((p) => {
    const names = Object.entries(p.namedetails || {}).filter(([k]) => k.startsWith('name') || k.startsWith('alt_name') || k === 'short_name').map((x) => x[1]);
    const label = p.name || names[0];
    return label ? { id: `osm:${String(p.osm_type || '').slice(0, 1).toUpperCase()}${p.osm_id}`, name: label, names: uniq([label, ...names]), lat: Number(p.lat), lon: Number(p.lon), about: String(p.display_name || '').split(', ').slice(1).slice(-4).join(', '), fame: 0, kind: kindOf(osm(`${p.category || ''} ${p.type || ''}`)) } : null;
  }).filter(Boolean);
};
/** Tries the first service; when it cannot be reached, the second one answers. */
function fallback(first, second) {
  let failures = 0;
  return async (...a) => {
    if (failures < 3) try { const r = await first(...a); failures = 0; return r; } catch (e) { failures++; }
    return second(...a);
  };
}

// ---------------------------------------------------------------- from names to points
const NATURAL = new Set(W.NATURAL), SIGNS = new Set(W.SIGNS.split(' ').map(key));
const TOWNLY = new Set(['DISTRICT', 'CITY', 'STATION']);
const GROUND = new Set(['CITY', 'DISTRICT', 'COUNTRY', 'ISLAND']);
const PAIRS = [['LANDMARK', 'PARK'], ['LANDMARK', 'WORSHIP'], ['LANDMARK', 'STREET'], ['SHOP', 'CAFE'], ['LANDMARK', 'CULTURE'], ['MOUNTAIN', 'PARK']];
const fits = (a, b) => a === b || (GROUND.has(a) && GROUND.has(b)) || PAIRS.some(([x, y]) => (a === x && b === y) || (a === y && b === x));
function km(aLat, aLon, bLat, bLon) {
  const r = Math.PI / 180;
  const v = Math.sin((bLat - aLat) * r / 2) ** 2 + Math.cos(aLat * r) * Math.cos(bLat * r) * Math.sin((bLon - aLon) * r / 2) ** 2;
  return 12742 * Math.asin(Math.sqrt(Math.min(1, Math.max(0, v))));
}
const by = (f) => (a, b) => f(b) - f(a);   // largest first; sorting is stable
const best = (list, f) => list.reduce((a, x) => (a === null || f(x) > f(a) ? x : a), null);
const least = (list) => (list.length ? Math.min(...list) : null);
const RANK = { SURE: 0, APPROX: 1, UNKNOWN: 2 };
const MAX = 450, FEW = 100, FAME = 1.6;
class Stopped extends Error {}

class Resolver {
  /** wiki, street: async (name, language, near) => options; they throw when there is no answer at all. */
  constructor({ wiki, street, turkishBook, starts: at, progress = () => {}, stopped = () => false, partly = () => {} }) { Object.assign(this, { partly, wiki, street, turkishBook, starts: at, progress, stopped, unanswered: 0, anchors: [], homes: [] }); }
  check() { if (this.stopped()) throw new Stopped('stopped'); }
  variants(s) { return this.turkishBook ? variants(s) : []; }

  async resolve(all) {
    const weight = (c) => (c.kind ? 3 : 0) + c.place + Math.log(1 + c.mentions.length);
    const wanted = all.filter((c) => !c.isPerson && !c.isWord && !isVenue(c.kind) && (c.kind || c.person < 1 || c.place > c.person)).sort(by(weight)).slice(0, MAX)
      .filter((c, i) => i < FEW || c.kind || c.place >= 0.5 || c.mentions.length > 1 || KNOWN.has(key(c.base)));
    const total = wanted.length + Math.floor(wanted.length / 4), asked = [];
    for (const c of wanted) { this.check(); this.progress(asked.length, total); asked.push(await this.ask(c)); if (asked.length % 20 === 0) this.partly(this.certain(asked)); }
    for (let i = 0; i < asked.length; i++) if (asked[i].failed) { this.check(); asked[i] = await this.ask(asked[i].c); }
    this.unanswered += asked.filter((a) => a.failed).length;
    this.settle(asked);
    const out = [], weak = new Map(), twins = new Map(); let open = [];
    for (const a of asked) {
      const p = this.choose(a);
      if (!p) { open.push(a); continue; }
      const o = a.options.find((x) => x.id === p.sourceId);
      if (this.elsewhere(a.c, o)) { twins.set(a, p); open.push(a); continue; }
      const confirmed = a.c.cueWord && o.fame >= 15 && this.closeness(a.c, o) > 0;
      if (o.fame < 60 && !confirmed && o.kind !== 'COUNTRY' && this.closeness(a.c, o, true) === 0 && this.anchors.length) { weak.set(a, [p, o]); open.push(a); } else out.push(p);
    }
    open = open.filter((a) => weak.has(a) || twins.has(a) || !this.notAPlace(a));
    const local = open.filter((a) => weak.has(a) || twins.has(a) || a.c.kind || (a.c.place >= 2 && a.c.person < 0.5 && !this.seldom(a.c) && !this.isSign(a.c) && !a.options.some((o) => !placed(o) && a.exact.has(o.id) && isSomebody(o.about)))).sort(by((a) => a.c.mentions.length));
    for (let i = 0; i < local.length; i++) {
      const a = local[i], w = weak.get(a);
      this.check(); this.progress(wanted.length + Math.floor(i * (total - wanted.length) / Math.max(1, local.length)), total);
      const s = await this.onStreet(a.c);
      const twin = twins.get(a), here = twin && this.near(a.c)[0];
      // the quarter of that name among the streets the text is about, not the province far away
      if (twin) out.push(s.lat !== null && TOWNLY.has(s.kind) && km(here.lat, here.lon, s.lat, s.lon) < 25 ? s : twin);
      else if (s.lat !== null) out.push(s);
      else if (w && !a.c.cueWord && (w[1].fame >= 15 || f32(a.c.place - a.c.person) >= 1 && this.closeness(a.c, w[1]) > 0)) out.push({ ...w[0], status: 'APPROX' });
      else if (a.c.kind || a.c.place >= 2 || w) out.push(s);
    }
    return this.merge(this.misprints(out));
  }

  settle(asked) {
    this.anchors = asked.map((a) => this.anchor(a)).filter(Boolean);
    const sum = Math.max(1, this.anchors.reduce((n, a) => n + a.weight, 0));
    this.homes = this.anchors.filter((a) => this.anchors.filter((b) => km(b.lat, b.lon, a.lat, a.lon) < 60).reduce((n, b) => n + b.weight, 0) >= sum * 0.15);
  }
  /** What can be said before everything has been asked. */
  certain(asked) {
    this.settle(asked);
    if (this.anchors.length < 3) return [];
    return this.merge(asked.map((a) => {
      const p = this.choose(a); if (!p || p.status !== 'SURE') return null;
      const o = a.options.find((x) => x.id === p.sourceId);
      return !this.elsewhere(a.c, o) && (o.fame >= 60 || this.closeness(a.c, o, true) > 0) ? p : null;
    }).filter(Boolean));
  }
  /** The anchors named close to a name, the nearest in the text first; the name itself is no witness. */
  near(c) {
    const here = this.at(c);
    return this.anchors.filter((a) => a.at[0] !== here[0]).map((a) => [a, least(a.at.map((x) => least(here.map((y) => Math.abs(x - y)))))]).filter((x) => x[1] >= 1 && x[1] <= 600).sort((x, y) => x[1] - y[1]).map((x) => x[0]);
  }
  /** "Aksaray" between Fatih and Beyazıt: the text is in one town, and the famous namesake lies far from it. */
  elsewhere(c, o) {
    if (c.cueWord || !GROUND.has(o.kind) || o.kind === 'COUNTRY' || o.fame >= 150) return false;
    const two = this.near(c).slice(0, 2);
    return two.length === 2 && km(two[0].lat, two[0].lon, two[1].lat, two[1].lon) <= 30 && two.every((a) => km(a.lat, a.lon, o.lat, o.lon) > 100);
  }
  /** A palace is described as the museum it is today; asked for as a palace, it is one. */
  shown(c, o) { return !isVenue(o.kind) || (c.kind === 'LANDMARK' && !!c.cueWord && (o.kind === 'CULTURE' || o.kind === 'WORSHIP')); }

  spellings(c) {
    const roman = romanize(c.base), kind = c.cueWord ? c.kind : null, ground = kind === 'DISTRICT' || kind === 'CITY';
    const list = !kind ? [c.base, roman] : [c.name, roman && `${roman} ${c.cueWord}`, !english(kind) || !this.turkishBook ? null : kind === 'MOUNTAIN' ? `Mount ${roman || c.base}` : `${roman || c.base} ${english(kind)}`, ground ? roman || c.base : null];
    const other = this.variants(c.base).map((v) => (!kind || ground ? v : kind === 'MOUNTAIN' ? `Mount ${v}` : `${v} ${english(kind) || c.cueWord}`));
    return uniq(list.concat(other).filter(Boolean));
  }
  async ask(c) {
    const seen = new Map(), exact = new Set(), language = this.turkishBook ? 'tr' : 'en';
    const bases = uniq([c.base, ...this.variants(c.base)].map(key)).map((b) => [b, b.split(' ')]);
    let failed = false; const list = this.spellings(c);
    for (let i = 0; i < list.length; i++) {
      let got;
      try { got = await this.wiki(list[i], language); } catch (e) { try { got = await this.wiki(list[i], language); } catch (x) { failed = true; continue; } }
      const k = key(list[i]);
      for (const o of got) {
        if (!seen.has(o.id)) seen.set(o.id, o);
        const names = o.names.map(key);
        if (names.includes(k) || (c.cueWord && fits(c.kind, o.kind) && bases.some(([b, parts]) => names.some((n) => { if (n === b) return true; const np = n.split(' '); return np.length <= parts.length + 1 && parts.every((x) => np.includes(x)); })))) exact.add(o.id);
      }
      const hit = [...seen.values()].filter((o) => placed(o) && exact.has(o.id));
      if (hit.length && (i > 0 || hit.some((o) => o.fame > 3))) break;
    }
    return { c, options: [...seen.values()], exact, failed: failed && !exact.size };
  }

  at(c) { return c.at || (c.at = c.mentions.map((m) => this.starts[m.chapter] + m.start)); }
  beside(c, reach) { const here = this.at(c); return this.anchors.map((a) => ({ a, d: least(a.at.flatMap((x) => here.map((y) => Math.abs(x - y))).filter((d) => d >= 1 && d <= reach)) })).filter((x) => x.d !== null); }
  anchor(a) {
    const e = a.options.filter((o) => placed(o) && !isVenue(o.kind) && a.exact.has(o.id)).sort(by((o) => o.fame)), b = e[0];
    if (!b) return null;
    const bare = !a.c.cueWord && a.c.place < 1;
    if (b.fame < 5 || (bare && b.fame < 60)) return null;
    if (bare && a.options.some((o) => !placed(o) && a.exact.has(o.id) && o.fame > b.fame)) return null;
    const rival = e.find((o) => km(o.lat, o.lon, b.lat, b.lon) > 40);
    if ((rival && b.fame < rival.fame * 3) || b.kind === 'COUNTRY') return null;
    return { at: this.at(a.c), lat: b.lat, lon: b.lon, weight: a.c.mentions.length };
  }
  closeness(c, o, onlyNear = false) {
    const d = (list) => least(list.map((a) => km(a.lat, a.lon, o.lat, o.lon))), first = this.at(c)[0];
    const next = this.near(c).slice(0, 3), around = next.length ? 2 * next.filter((a) => km(a.lat, a.lon, o.lat, o.lon) < 60).length / next.length : 0;
    const score = (x, near, far) => (x === null ? 0 : x < 60 ? near : x < 400 && !onlyNear ? far : 0);
    return score(d(this.beside(c, 1500).map((x) => x.a).filter((a) => a.at[0] !== first)), 3, 1.5) + score(d(this.homes.filter((h) => h.at[0] !== first)), 2, 1) + around;
  }
  notAPlace(a) {
    if (a.c.cueWord) return false;
    const exact = a.options.filter((o) => a.exact.has(o.id)), places = exact.filter(placed), others = exact.filter((o) => !placed(o));
    if (places.length && places.every((o) => isVenue(o.kind))) return true;
    if (!others.length) return false;
    const other = Math.max(...others.map((o) => o.fame));
    return other >= 10 && other > 2 * Math.max(0, ...places.map((o) => o.fame)) && !places.some((o) => this.closeness(a.c, o, true) > 0);
  }
  /** "TV", "MS", "CAF": signs that somewhere are the code of a country. */
  isSign(c) { return c.base.length <= 2 || (c.base.length <= 4 && ![...c.base].some(lowerOnly) && !SIGNS.has(key(c.base))); }
  /** Named again and again, and hardly ever as a place. */
  seldom(c) { return !c.base.includes(' ') && c.mentions.length >= 5 && c.place < f32(c.mentions.length * 0.25); }
  /**
   * The map would rather miss a place than show one that is none. A bare name needs more than a village that is called so: the book has to speak
   * of it as of a place, and the world must not know something else by it. None of this depends on a list of names, so it holds for any book.
   */
  doubted(a, o, evidence, close, near) {
    const c = a.c, known = KNOWN.has(key(c.base));
    const told = (evidence >= 2 && close >= 3) || (evidence >= 3 && o.fame >= 60) || (evidence >= 1 && known);
    // a square, a station or a street is called so after somebody; by the bare name that somebody is meant
    if (!NATURAL.has(o.kind) && !told) return true;
    if (o.kind === 'COUNTRY' || o.fame >= 150) return false;
    const others = a.options.filter((x) => !placed(x) && a.exact.has(x.id)), other = Math.max(0, ...others.map((x) => x.fame));
    const meant = told || (evidence >= 1 && close >= 3);
    if (o.fame < 60 && !meant && others.some((x) => x.fame >= o.fame && isSomebody(x.about))) return true;
    if (!meant && other > o.fame) return true;
    if (evidence <= 0 && close < 2 && other * 4 > o.fame) return true;
    // nothing in the book points there, neither the words around the name nor the other places
    if (evidence <= 0 && near === 0 && o.fame < 120 && !known) return true;
    return o.fame < 60 && this.seldom(c);
  }
  choose(a) {
    const c = a.c;
    if (this.notAPlace(a)) return null;
    if (!c.cueWord && this.isSign(c)) return null;
    const cued = !!c.cueWord, more = this.variants(c.base), bases = [c.base, ...more].map(key);
    const longer = new Set(cued ? [] : a.options.filter((o) => placed(o) && !a.exact.has(o.id) && o.names.some((n) => bases.some((b) => extends_(key(n), b))) && this.closeness(c, o) >= 1.5).map((o) => o.id));
    const ranked = a.options.filter((o) => placed(o) && this.shown(c, o) && isLand(o.about, o.kind) && (a.exact.has(o.id) || longer.has(o.id)) && (!cued || o.kind === 'PLACE' || fits(c.kind, o.kind))).map((o) => {
      let s = FAME * Math.log(1 + o.fame) + this.closeness(c, o) - (longer.has(o.id) ? 2 : 0);
      s += c.kind ? (fits(c.kind, o.kind) ? 2 : -1.5) : GROUND.has(o.kind) ? 1 : o.kind === 'PLACE' ? -0.5 : 0;
      return [o, s];
    }).sort((x, y) => y[1] - x[1]);
    if (!ranked.length) return null;
    // the Black Sea, not a quarter called "Karadeniz": what the whole world knows by a name is meant by it
    const famous = ranked.findIndex(([o]) => o.fame >= 150 && NATURAL.has(o.kind) && a.exact.has(o.id));
    if (!cued && famous > 0 && ranked[0][0].fame * 5 < ranked[famous][0].fame) ranked.unshift(ranked.splice(famous, 1)[0]);
    const [b, score] = ranked[0], rival = ranked.find(([o]) => km(o.lat, o.lon, b.lat, b.lon) > 30), near = this.closeness(c, b), close = this.closeness(c, b, true), evidence = f32(c.place - c.person);
    const nowhere = a.options.filter((o) => !placed(o) && a.exact.has(o.id));
    if (cued && nowhere.some((o) => o.kind !== 'PLACE' && fits(c.kind, o.kind) && o.fame > b.fame * 2)) return null;
    if (cued && near === 0 && b.fame < 10) return null;
    if (!cued && evidence < 1 && b.fame < 15 && close < 2) return null;
    if (!cued && evidence < 0.5 && b.fame < 40 && close < 2) return null;
    if (!cued && evidence < 0.5 && !longer.has(b.id) && key(b.name) !== key(c.base) && !more.some((v) => key(v) === key(b.name))) return null;
    if (!cued && this.doubted(a, b, evidence, close, near)) return null;
    if (!cued && evidence < 1 && near < 2 && nowhere.some((o) => o.fame > b.fame)) return null;
    const clear = !rival || score - rival[1] >= 1.2, trusted = near >= 1 || b.fame >= 25;
    return this.place(c, b, !longer.has(b.id) && clear && trusted && (cued || evidence >= f32(0.4) || b.fame >= 60 || near >= 2) ? 'SURE' : 'APPROX');
  }
  async onStreet(c) {
    const unknown = { key: c.key, name: c.name, kind: c.kind || 'PLACE', lat: null, lon: null, status: 'UNKNOWN', about: '', sourceId: '', mentions: c.mentions };
    const around = [], first = this.at(c)[0];
    for (const a of [...this.beside(c, 3000).sort((x, y) => x.d - y.d).map((x) => x.a), ...this.homes.filter((x) => x.at[0] !== first).sort(by((x) => x.weight))]) if (around.length < 3 && !around.some((x) => km(x.lat, x.lon, a.lat, a.lon) < 60)) around.push(a);
    const roman = romanize(c.base) || c.base, more = this.variants(c.base), same = [c.base, ...more].map(key);
    const asks = uniq([c.cueWord && this.turkishBook && english(c.kind) && c.kind !== 'CAFE' ? `${roman} ${english(c.kind)}` : c.name, roman, ...more]);
    const bag = (k) => uniq(k.split(' ')).sort().join(' '), mine = bag(key(c.name));
    let fair = null;
    for (const spot of around) for (const q of asks) {
      let list;
      try { list = await this.street(q, 'en', [spot.lat, spot.lon]); } catch (e) { this.unanswered++; return unknown; }
      const whole = (o) => o.names.some((n) => { const k = key(n); return same.includes(k) || k === key(q) || bag(k) === mine; });
      const part = (o) => c.kind && o.names.some((n) => same.some((s) => ` ${key(n)} `.includes(` ${s} `)));
      const good = list.filter((o) => this.shown(c, o) && (whole(o) || part(o)) && (c.kind ? fits(c.kind, o.kind) : (NATURAL.has(o.kind) && o.kind !== 'PLACE') || (o.kind === 'STATION' && key(o.name) === key(c.base) && c.place < 2)));
      const b = best(good, (o) => -km(o.lat, o.lon, spot.lat, spot.lon));
      if (!b) continue;
      const d = km(b.lat, b.lon, spot.lat, spot.lon);
      if (d < 25 && whole(b) && c.kind) return this.place(c, b, 'SURE');
      if (d < 60 && !fair && (whole(b) || spot === around[0])) fair = b;
    }
    return fair ? this.place(c, fair, 'APPROX') : unknown;
  }
  place(c, o, status) { return { key: c.key, name: c.name, kind: c.cueWord ? c.kind : o.kind === 'PLACE' ? c.kind || o.kind : o.kind, lat: o.lat, lon: o.lon, status, about: o.about, sourceId: o.id, mentions: c.mentions }; }

  misprints(list) {
    const split = (k) => { const i = k.indexOf('|'); return i < 0 ? [k, ''] : [k.slice(0, i), k.slice(i + 1)]; };
    return list.map((p) => {
      const [k, t] = split(p.key);
      if (p.lat !== null || k.length < 6) return p;
      const meant = best(list.filter((q) => q.lat !== null && q.mentions.length > p.mentions.length && split(q.key)[1] === t && oneLetterApart(k, split(q.key)[0])), (q) => q.mentions.length);
      return meant ? { ...meant, mentions: p.mentions } : p;
    });
  }
  merge(list) {
    const groups = new Map();
    for (const p of list) { const id = p.sourceId || p.key; if (!groups.has(id)) groups.set(id, []); groups.get(id).push(p); }
    const order = (a, b) => a.chapter - b.chapter || a.start - b.start;
    return [...groups.values()].map((g) => {
      const p = best(g, (x) => x.mentions.length), seen = new Set();
      const mentions = g.flatMap((x) => x.mentions).filter((m) => { const k = `${m.chapter}:${m.start}:${m.end}`; return !seen.has(k) && seen.add(k); }).sort(order);
      return { ...p, status: g.reduce((s, x) => (RANK[x.status] < RANK[s] ? x.status : s), 'UNKNOWN'), mentions };
    }).sort((a, b) => order(a.mentions[0], b.mentions[0]));
  }
}
function oneLetterApart(a, b) {
  if (Math.abs(a.length - b.length) > 1 || a === b || a[0] !== b[0]) return false;
  let i = 0; while (i < Math.min(a.length, b.length) && a[i] === b[i]) i++;
  let x = a.length, y = b.length;
  while (x > i && y > i && a[x - 1] === b[y - 1]) { x--; y--; }
  return x - i <= 1 && y - i <= 1;
}

// ---------------------------------------------------------------- how far the book has been read
const TURNS = 5;
function where(at, location) {
  const p = String(location || '').split(':'), c = parseInt(p[0], 10);
  return Number.isNaN(c) ? -1 : at[Math.min(Math.max(c, 0), at.length - 2)] + (parseInt(p[1], 10) || 0);
}
/** The new end of what has been read, on a page from `from` to `to`. A jump ahead reveals nothing until some pages were turned there. */
function reachNext(at, reach, from, to, turnsSinceJump) {
  if (!reach) return to;
  if (where(at, to) <= where(at, reach)) return reach;
  return where(at, from) <= where(at, reach) + 5 || turnsSinceJump >= TURNS ? to : reach;
}
const covers = (at, reach, location) => !!reach && where(at, location) < where(at, reach);

/** The sentence around a mention, short enough for a card. */
function sentence(text, start, end, limit = 170) {
  const stop = (i) => text[i] === '\n' || (/[.!?…]/.test(text[i]) && (i + 1 >= text.length || /\s/.test(text[i + 1]) || upper(text[i + 1]) || '"”»’“«—–-'.includes(text[i + 1]))) ||
    (i + 1 < text.length && lowerOnly(text[i]) && upper(text[i + 1]));
  let a = Math.min(Math.max(start, 0), text.length); while (a > 0 && !stop(a - 1)) a--;
  let b = Math.min(Math.max(end, a), text.length); while (b < text.length && !stop(b)) b++;
  if (b < text.length && text[b] !== '\n') b++;
  let left = false, right = false;
  if (b - a > limit) {
    const pad = Math.floor(Math.max(limit - (end - start), 20) / 2);
    if (start - a > pad) { const i = text.indexOf(' ', start - pad); a = i >= 0 && i < start ? i + 1 : start; left = true; }
    if (b - end > pad) { const i = text.lastIndexOf(' ', Math.min(text.length - 1, end + pad)); b = i > end ? i : end; right = true; }
  }
  return (left ? '…' : '') + text.slice(a, b).replace(/\s+/g, ' ').trim().replace(/^[”" ]+/, '') + (right ? '…' : '');
}

module.exports = { key, romanize, variants, find, wikidata, photon, nominatim, fallback, Resolver, Stopped, km, reachNext, where, covers, sentence, kindLabel, kindOf, TURNS, placed, NOWHERE };
