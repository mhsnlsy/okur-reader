'use strict';
// The places of the books, for the Mac and the iPhone app. Port of BookPlaces.kt: a book is searched once, in the background, and the result is
// kept in places/<fingerprint>.json. Only the names that look like places are sent, one by one, to Wikidata and OpenStreetMap; the text stays here.
// Nothing is asked before the reader has agreed to that on the first opening of a map (settings.mapNote).
const fs = require('fs');
const path = require('path');
const P = require('../engine/places');

/** Raised together with BookPlaces.VERSION on Android when the finder improves enough to search every book again. */
const VERSION = 6;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const limit = (promise, ms) => { let t; return Promise.race([promise, new Promise((_, no) => { t = setTimeout(() => no(new Error('no answer')), ms); })]).finally(() => clearTimeout(t)); };
const first = (p) => p.mentions.split(';')[0];
const pair = (l) => { const x = String(l || '').split(':').map(Number); return [x[0] || 0, x[1] || 0]; };
/** Is location a before b? Works without the book at hand, so the sync can use it. */
const before = (a, b) => { const [c, o] = pair(a), [d, e] = pair(b); return c < d || (c === d && o < e); };
const edited = (p) => p.at || (p.user || p.hidden ? 1 : 0);

class BookPlaces {
  constructor(lib, agent) {
    this.lib = lib; this.agent = agent; this.dir = path.join(lib.dir, 'places'); this.cache = new Map(); this.running = null; this.serial = 0;
    fs.mkdirSync(this.dir, { recursive: true });
  }
  file(fp) { return path.join(this.dir, `${fp}.json`); }
  answersFile(fp) { return path.join(this.dir, `${fp}.answers.json`); }
  /** { v, state: "running" | "done" | "offline", at, list }; null when the book was never searched. */
  record(fp) {
    if (!this.cache.has(fp)) { let r = null; try { if (fs.existsSync(this.file(fp))) r = JSON.parse(fs.readFileSync(this.file(fp), 'utf8')); } catch (e) { /* a damaged file is searched for again */ } this.cache.set(fp, r); }
    return this.cache.get(fp);
  }
  save(fp, r) {
    this.cache.set(fp, r);
    try { fs.writeFileSync(this.file(fp) + '.tmp', JSON.stringify(r)); fs.renameSync(this.file(fp) + '.tmp', this.file(fp)); } catch (e) { console.error('places not written', e.message); }
  }
  forget(fp) {
    if (this.running && this.running.fp === fp) this.stop();
    this.cache.delete(fp);
    for (const f of [this.file(fp), this.answersFile(fp)]) try { if (fs.existsSync(f)) fs.unlinkSync(f); } catch (e) { /* ignore */ }
  }
  get allowed() { return !!this.lib.state.settings.mapNote; }

  // ---------- the search ----------
  stop() { this.serial++; this.running = null; }
  start(book, index) {
    const fp = book.fingerprint;
    if (!this.allowed || (this.running && this.running.fp === fp)) return this.job;
    this.stop();
    const id = this.serial; this.running = { fp, part: 0 };
    const old = this.record(fp) || { list: [] };
    this.save(fp, { ...old, v: VERSION, state: 'running', at: Date.now() });
    return (this.job = this.scan(book, index, id).catch((e) => {
      if (e instanceof P.Stopped || this.serial !== id) return;
      console.error('places', e && e.stack);
      this.save(fp, { ...this.record(fp), v: VERSION, state: 'offline', at: Date.now() });
    }).finally(() => { if (this.serial === id) this.running = null; }));
  }
  /** Goes on with a search that was begun and not finished; never begins one. */
  resume(book, index) { const r = this.record(book.fingerprint); if (r && r.v && (r.state !== 'done' || r.v < VERSION)) this.start(book, index); }
  /** The first look at the map: begins the search unless there is a finished one. */
  open(book, index) { const r = this.record(book.fingerprint); if (!r || !r.v) this.start(book, index); else this.resume(book, index); }

  async scan(book, index, id) {
    const fp = book.fingerprint; let answers = {}, fresh = 0;
    try { if (fs.existsSync(this.answersFile(fp))) answers = JSON.parse(fs.readFileSync(this.answersFile(fp), 'utf8')); } catch (e) { answers = {}; }
    const keep = () => { try { fs.writeFileSync(this.answersFile(fp), JSON.stringify(answers)); } catch (e) { /* only saves time */ } };
    const over = (tag, source) => async (name, language, near) => {
      const k = `${tag}|${language}|${name}|${near ? near.map((x) => x.toFixed(1)).join() : ''}`;
      if (!answers[k]) { answers[k] = await source(name, language, near); if (++fresh % 25 === 0) keep(); }
      return answers[k];
    };
    const letters = index.texts.reduce((n, t) => n + (t.match(/[ığşİĞŞ]/g) || []).length, 0);
    const turkishBook = /^tr/i.test(book.language || '') || (!(book.language || '').trim() && letters > index.total / 200);
    await sleep(0);
    const rows = (list) => list.map((p) => ({ key: p.key, name: p.name, kind: p.kind, lat: p.lat, lon: p.lon, status: p.status, about: p.about, mentions: p.mentions.map((m) => `${m.chapter}:${m.start}`).join(';') }));
    const resolver = new P.Resolver({
      wiki: over('wd', P.wikidata(this.http(350))), street: over('osm', P.fallback(P.photon(this.http(700)), P.nominatim(this.http(1200)))), turkishBook, starts: index.starts,
      progress: (done, total) => { if (this.serial === id) this.running.part = total ? done / total : 0; }, stopped: () => this.serial !== id,
      partly: (list) => { if (list.length && this.serial === id) this.replace(fp, rows(list), { v: VERSION, state: 'running', at: Date.now() }); },
    });
    let found;
    try { found = await resolver.resolve(P.find(index.texts)); } finally { if (fresh && !(this.serial === id && found && !resolver.unanswered)) keep(); }
    if (this.serial !== id) return;
    const state = resolver.unanswered ? 'offline' : 'done';
    this.replace(fp, rows(found), { v: VERSION, state, at: Date.now() });
    if (state === 'done') try { fs.unlinkSync(this.answersFile(fp)); } catch (e) { /* there was none */ }
  }
  /** New results; what the reader changed or removed stays as it is. */
  replace(fp, found, head) {
    const old = (this.record(fp) || { list: [] }).list, mine = old.filter((p) => p.user || p.hidden), keys = new Set(mine.map((p) => p.key));
    const at = new Map(old.filter((p) => p.at).map((p) => [p.key, p.at]));   // "put back" is a change of the reader too
    this.save(fp, { ...head, list: mine.concat(found.filter((p) => !keys.has(p.key)).map((p) => (at.has(p.key) ? { ...p, at: at.get(p.key) } : p))) });
  }

  http(pause) {
    let last = 0;
    return async (url) => {
      const wait = last + pause - Date.now();
      if (wait > 0) await sleep(wait);
      last = Date.now();   // one question at a time, and no more than one per pause
      for (let attempt = 0; attempt < 2; attempt++) {
        const r = await limit(fetch(url, { headers: { 'user-agent': this.agent } }), 25000);
        if (r.ok) return limit(r.text(), 25000);
        // asked to slow down: wait as told, once
        if ((r.status === 429 || r.status === 503) && attempt === 0 && pause) await sleep(Math.min(60, Math.max(1, parseInt(r.headers.get('retry-after'), 10) || 10)) * 1000);
        else throw new Error('HTTP ' + r.status);
      }
      throw new Error('no answer');
    };
  }

  // ---------- reading ----------
  /** A page from `from` to `to` was read; `turns` counts the pages turned since the last jump. */
  read(book, index, from, to, turns) {
    const reach = P.reachNext(index.starts, book.reach || '', from, to, turns);
    if (reach !== (book.reach || '')) { book.reach = reach; this.lib.save(); }
  }
  /** Everything the map screen shows. Counts and names stop where the reader is, unless the whole book is asked for. */
  view(book, index, toc, all) {
    const fp = book.fingerprint, r = this.record(fp), run = this.running && this.running.fp === fp ? this.running : null, reach = book.reach || '';
    const seen = (l) => all || P.covers(index.starts, reach, l);
    const places = ((r && r.list) || []).filter((p) => !p.hidden && seen(first(p))).sort((a, b) => P.where(index.starts, first(a)) - P.where(index.starts, first(b))).map((p) => {
      const [c, o] = pair(first(p)), heading = toc.filter((t) => !before(first(p), t.location)).pop();
      return { id: p.key, name: p.name, kind: P.kindLabel(p.kind), lat: p.lat, lon: p.lon, status: p.status, count: p.mentions.split(';').filter(seen).length, location: first(p), chapter: heading ? heading.title : '',
        sentence: P.sentence(index.texts[c] || '', o, o + p.name.length) };
    });
    return { note: !this.allowed, state: r ? r.state || '' : '', part: run ? run.part : -1, places };
  }

  // ---------- the reader's own changes ----------
  /** Looks a name up for the reader, who then picks the right one. */
  async lookUp(name, near) {
    const ask = (p) => p.then((v) => v, () => null);
    const [wiki, osm] = await Promise.all([ask(P.wikidata(this.http(0))(name, globalThis.PAPYRIO_LANG || 'tr')), ask(P.fallback(P.photon(this.http(0)), P.nominatim(this.http(0)))(name, 'en', near))]);
    if (!wiki && !osm) throw new Error('offline');
    const seen = new Set();
    return [...(wiki || []).filter(P.placed).sort((a, b) => b.fame - a.fame).slice(0, 6), ...(osm || []).slice(0, 6)].filter((o) => { const k = `${o.lat.toFixed(3)},${o.lon.toFixed(3)}`; return !seen.has(k) && seen.add(k); })
      .map((o) => ({ name: o.name, about: [P.kindLabel(o.kind), o.about].filter(Boolean).join(' · '), detail: o.about, kind: o.kind, lat: o.lat, lon: o.lon }));
  }
  change(fp, k, patch) {
    const r = this.record(fp); if (!r) return;
    this.save(fp, { ...r, list: r.list.map((p) => (p.key === k ? { ...p, ...patch, at: Date.now() } : p)) });
  }
  hide(book, k) { this.change(book.fingerprint, k, { hidden: true }); }
  restore(book, k) { this.change(book.fingerprint, k, { hidden: false }); }
  /** o: { name, lat, lon, about, kind }; id is empty for a new place, which stands where the book first names it, or at `here` when it never does. */
  put(book, index, id, o, here) {
    const fp = book.fingerprint, name = o.name.trim(), k = id || P.key(name) || name, r = this.record(fp) || { list: [] };
    const patch = { name, lat: o.lat, lon: o.lon, about: o.about || '', status: 'SURE', user: true, hidden: false };
    if (o.kind) patch.kind = o.kind;
    if (r.list.some((p) => p.key === k)) { this.save(fp, r); this.change(fp, k, patch); return k; }
    const hits = index.search(name).filter((h) => h.start === 0 || !/\p{L}/u.test(index.texts[h.chapter][h.start - 1]));
    const mentions = hits.length ? hits.map((h) => `${h.chapter}:${h.start}`).join(';') : pair(here).join(':');
    this.save(fp, { ...r, list: r.list.concat({ key: k, kind: 'PLACE', ...patch, mentions, at: Date.now() }) });
    return k;
  }

  // ---------- sync: the same fields as in Sync.kt ----------
  /** What this device tells the others about a book. */
  share(fp) {
    const r = this.record(fp); if (!r) return undefined;
    const edits = {};
    for (const p of r.list) if (edited(p)) edits[p.key] = { name: p.name, kind: p.kind, lat: p.lat, lon: p.lon, status: p.status, about: p.about, mentions: p.mentions, user: !!p.user, hidden: !!p.hidden, at: edited(p) };
    const out = { edits };
    if (r.state === 'done') Object.assign(out, { v: r.v, found: r.list.filter((p) => !p.user && !p.hidden).map((p) => [p.key, p.name, p.kind, p.lat, p.lon, p.status, p.about, p.mentions]) });
    return out;
  }
  /** Takes over what other devices found and changed; returns how many of the reader's changes were new here. */
  merge(book, entries) {
    for (const e of entries) if (e.reach && (!book.reach || before(book.reach, e.reach))) book.reach = e.reach;
    const list = entries.map((e) => e.places).filter(Boolean), fp = book.fingerprint; let n = 0;
    if (!list.length || (this.running && this.running.fp === fp)) return 0;
    const best = list.filter((p) => p.found).reduce((a, p) => (!a || p.v > a.v ? p : a), null), own = this.record(fp);
    if (best && (!own || own.state !== 'done' || best.v > own.v)) {
      this.replace(fp, best.found.map(([key, name, kind, lat, lon, status, about, mentions]) => ({ key, name, kind, lat, lon, status, about, mentions })), { v: best.v, state: 'done', at: Date.now() });
      try { if (fs.existsSync(this.answersFile(fp))) fs.unlinkSync(this.answersFile(fp)); } catch (e) { /* ignore */ }
    }
    const newest = new Map();
    for (const p of list) for (const [k, e] of Object.entries(p.edits || {})) if (!newest.has(k) || e.at > newest.get(k).at) newest.set(k, e);
    if (!newest.size) return 0;
    const r = this.record(fp) || { list: [] }, now = new Map(r.list.map((p) => [p.key, p]));
    for (const [k, e] of newest) if (e.at > (now.has(k) ? edited(now.get(k)) : 0)) { now.set(k, { key: k, ...e }); n++; }
    if (n) this.save(fp, { ...r, list: [...now.values()] });
    return n;
  }
}

/** The calls of both apps' interfaces. `token` names the open book; sessions hold { id, book, index }. */
function mapApi(places, lib, sessions) {
  const at = (token) => { const s = sessions.get(token), b = s && lib.book(s.id); return b ? { s, b } : null; };
  const toc = (s) => (s.headings = s.headings || s.book.toc.map((e) => { const r = s.index.resolve(e.href); return r ? { title: e.title, location: `${r[0]}:${r[1]}` } : null; }).filter(Boolean));
  const act = (fn) => (token, ...a) => { const x = at(token); return x ? fn(x, ...a) : null; };
  return {
    pageRead: act(({ s, b }, from, to, turns) => places.read(b, s.index, from, to, turns)),
    /** The state of the map; the first call begins the search once the reader has agreed to it. */
    mapView: act(({ s, b }, all) => { if (places.allowed && !s.asked) { s.asked = true; places.open(b, s.index); } return places.view(b, s.index, toc(s), !!all); }),
    mapAllow: act(() => { lib.state.settings.mapNote = true; lib.changed('settings'); }),
    mapAgain: act(({ s, b }) => { places.start(b, s.index); }),
    mapHide: act(({ b }, id) => { places.hide(b, id); }),
    mapRestore: act(({ b }, id) => { places.restore(b, id); }),
    mapPut: act(({ s, b }, id, o, here) => places.put(b, s.index, id, o, here)),
    mapLook: (name, near) => places.lookUp(name, near),
  };
}

module.exports = { BookPlaces, mapApi, VERSION };
