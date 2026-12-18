#!/usr/bin/env python3
"""Builds the offline dictionary files (assets/dict/*.tsv: "headword<TAB>meaning", sorted, homographs separated by " ¶ ").
Sources (see assets/dict/LICENSE-*.txt):
  en-de, en-es, en-fr, en-zh : npm @langle/en-xx (English Wiktionary via kaikki.org, CC BY-SA 4.0)
  en-en                      : Princeton WordNet 3.1 (npm wordnet-db)
  es-en                      : FreeDict spa-eng (GPL) plus the reversed en-es data
Usage: make_dicts.py <dir with unpacked packages: x/langle-en-de-*/package ...> <fd-dictionaries/spa-eng/spa-eng.tei> <outdir>"""
import glob, json, os, re, sys, xml.etree.ElementTree as ET

src, spa, out = sys.argv[1], sys.argv[2], sys.argv[3]
os.makedirs(out, exist_ok=True)

def clean(s):
    s = s or ''
    return re.sub(r'\s+', ' ', s.replace('\t', ' ').replace('\n', ' ')).strip()

def langle(code):
    d = glob.glob(f'{src}/langle-{code}-*/package')[0]
    entries = {}
    for f in sorted(glob.glob(d + '/dict-*.json')) + sorted(glob.glob(d + '/capital*.json')):
        for k, v in json.load(open(f)).items():
            key = clean(k).lower()
            if key not in entries or k == key: entries[key] = v[0]
    return entries

def meaning(senses, max_pos=4, max_per=4):
    groups = {}
    for s in senses:
        pos, tr = s[0], clean(s[1])
        if not tr: continue
        g = groups.setdefault(pos, [])
        if tr not in [x[0] for x in g]: g.append((tr, clean(s[2]) if len(s) > 2 else ''))
    parts = []
    for pos, g in list(groups.items())[:max_pos]:
        items = []
        for tr, gloss in g[:max_per]:
            items.append(f'{tr} ({gloss[:40]})' if gloss and len(g) > 1 else tr)
        parts.append(f'({pos}) ' + '; '.join(items))
    return ' ¶ '.join(parts)

def write(name, rows):
    rows = sorted((k, v) for k, v in rows.items() if k and v and '\t' not in k)
    with open(f'{out}/{name}.tsv', 'w', encoding='utf-8') as f:
        for k, v in rows: f.write(f'{k}\t{v}\n')
    print(name, len(rows), os.path.getsize(f'{out}/{name}.tsv') // 1024, 'KB')

en_es = None
for code in ['de', 'es', 'fr', 'zh']:
    e = langle(f'en-{code}')
    if code == 'es': en_es = e
    write(f'en-{code}', {k: meaning(v) for k, v in e.items()})

# es -> en: FreeDict first, then the reversal of en-es
es_en = {}
ns = '{http://www.tei-c.org/ns/1.0}'
for entry in ET.parse(spa).getroot().iter(ns + 'entry'):
    o = entry.find(f'{ns}form/{ns}orth')
    if o is None or not o.text: continue
    tr = [clean(q.text) for q in entry.iter(ns + 'quote') if q.text]
    if tr: es_en.setdefault(clean(o.text).lower(), []).extend(tr)
fd_keys = set(es_en)
rev = {}
for en, senses in en_es.items():
    if ' ' in en and len(en) > 25: continue
    for s in senses:
        for part in re.split(r'[;,/]', s[1]):
            part = clean(re.sub(r'\(.*?\)', '', part)).lower()
            if 1 < len(part) <= 40 and part not in fd_keys:
                lst = rev.setdefault(part, [])
                if en not in lst: lst.append(en)
for k, lst in rev.items(): es_en.setdefault(k, []).extend(lst[:6])
write('es-en', {k: '; '.join(dict.fromkeys(v[:8])) for k, v in es_en.items()})

# en -> en: WordNet
wn = glob.glob(f'{src}/wordnet-db-*/package/dict')[0]
glosses = {}
for pos in ['noun', 'verb', 'adj', 'adv']:
    for line in open(f'{wn}/data.{pos}', encoding='utf-8'):
        if line.startswith('  '): continue
        head, _, gl = line.partition(' | ')
        off = head.split()[0]
        d = gl.split(';')[0].strip().strip('"')
        glosses[(pos, off)] = d
names = {'noun': 'noun', 'verb': 'verb', 'adj': 'adj', 'adv': 'adv'}
rows = {}
for pos in ['noun', 'verb', 'adj', 'adv']:
    for line in open(f'{wn}/index.{pos}', encoding='utf-8'):
        if line.startswith('  '): continue
        f = line.split()
        lemma, pcnt = f[0].replace('_', ' ').lower(), int(f[3])
        offs = f[6 + pcnt:]
        defs = [glosses[(pos, o)][:110] for o in offs[:2] if (pos, o) in glosses]
        if defs: rows.setdefault(lemma, []).append(f'({names[pos]}) ' + '; '.join(defs))
write('en-en', {k: ' ¶ '.join(v[:2]) for k, v in rows.items()})
