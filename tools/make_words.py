#!/usr/bin/env python3
"""Builds lexicon.txt (the words, most useful first) and verbs.tsv (every verb form the weaver knows) from tools/words.
Needs: pip install wordfreq (word frequencies, CC BY-SA 4.0)."""
import os, re, sys
from wordfreq import word_frequency, zipf_frequency
import math
HERE = os.path.dirname(os.path.abspath(__file__)); OUT = os.path.join(HERE, '../engine/src/main/resources/')
def rows(f): return [l.split(';') for l in open(os.path.join(HERE, 'words', f)).read().split('\n') if l and l[0] != '#']

# ---------- Spanish verbs ----------
IE = 'querer pensar empezar comenzar cerrar cerrarse despertar despertarse sentarse perder entender encender defender preferir sentir mentir atravesar temblar confesar verter'.split()
UE = 'volver encontrar encontrarse contar mostrar recordar dormir morir mover costar soñar probar volar colgar acostarse devolver resolver llover doler poder demostrar comprobar'.split()
I = 'pedir servir seguir perseguir repetir vestirse elegir reír sonreír medir'.split()
STRONG = {'tener': 'tuv', 'poder': 'pud', 'poner': 'pus', 'saber': 'sup', 'venir': 'vin', 'querer': 'quis', 'hacer': 'hic', 'traer': 'traj', 'decir': 'dij', 'ducir': 'duj'}
FUT = {'tener': 'tendr', 'poner': 'pondr', 'venir': 'vendr', 'salir': 'saldr', 'poder': 'podr', 'querer': 'querr', 'saber': 'sabr', 'hacer': 'har', 'decir': 'dir'}
YO = {'tener': 'tengo', 'poner': 'pongo', 'venir': 'vengo', 'salir': 'salgo', 'hacer': 'hago', 'decir': 'digo', 'traer': 'traigo', 'caer': 'caigo', 'oír': 'oigo', 'saber': 'sé', 'dar': 'doy', 'ver': 'veo'}
PART = {'abrir': 'abierto', 'escribir': 'escrito', 'describir': 'descrito', 'ver': 'visto', 'hacer': 'hecho', 'decir': 'dicho', 'poner': 'puesto', 'volver': 'vuelto', 'morir': 'muerto', 'romper': 'roto', 'descubrir': 'descubierto', 'resolver': 'resuelto'}
REFL = ['me', 'te', 'se', 'nos', 'se']
def tail(table, v):
    for k in sorted(table, key=len, reverse=True):
        if v == k or (len(k) > 3 and v.endswith(k) and k != 'decir'): return v[:len(v) - len(k)], table[k]
    return None
def spanish(full):
    """tense -> five persons (I, you, he, we, they); plus 'inf' and 'part'."""
    first, _, rest = full.partition(' '); rest = ' ' + rest if rest else ''
    refl = first.endswith('se'); v = first[:-2] if refl else first
    st, end = v[:-2], v[-2:].replace('í', 'i')
    o = first
    def change(s, a, b):
        i = s.rfind(a); return s[:i] + b + s[i + 1:]
    if o in IE: sh = change(st, 'e', 'ie')
    elif o in UE: sh = change(st, 'o', 'ue')
    elif o in I: sh = change(st, 'e', 'i')
    elif v == 'jugar': sh = 'jueg'
    elif v in ('enviar', 'confiar', 'guiar', 'vaciar'): sh = st[:-1] + 'í'
    elif v == 'continuar': sh = 'continú'
    elif end == 'ir' and st[-1:] == 'u' and st[-2:] != 'gu': sh = st + 'y'
    elif v == 'oír': sh = 'oy'
    elif v == 'reunir': sh = 'reún'
    else: sh = st
    if v in ('reír', 'sonreír'): sh = st[:-1] + 'í'
    e = {'ar': ['o', 'as', 'a', 'amos', 'an'], 'er': ['o', 'es', 'e', 'emos', 'en'], 'ir': ['o', 'es', 'e', 'imos', 'en']}[end]
    pres = [sh + e[0], sh + e[1], sh + e[2], st + e[3], sh + e[4]]
    if v in ('reír', 'sonreír', 'oír'): pres[3] = st + 'ímos'
    y = tail(YO, v)
    if y: pres[0] = y[0] + y[1]
    elif re.search('[aeiou]c[ei]r$', v) and v not in ('hacer',): pres[0] = st[:-1] + 'zco'
    elif v.endswith('cer'): pres[0] = st[:-1] + 'zo'
    elif v.endswith(('ger', 'gir')): pres[0] = sh[:-1] + 'jo'
    elif v.endswith('guir'): pres[0] = sh[:-1] + 'o'
    if v.endswith('venir') or v.endswith('tener'): pres[1:3] = [change(st, 'e', 'ie') + 'es', change(st, 'e', 'ie') + 'e']; pres[4] = change(st, 'e', 'ie') + 'en'
    if v == 'decir': pres[1:3] = ['dices', 'dice']; pres[4] = 'dicen'
    if v == 'dar': pres = ['doy', 'das', 'da', 'damos', 'dan']
    if v == 'ver': pres = ['veo', 'ves', 've', 'vemos', 'ven']
    if v == 'ir': pres = ['voy', 'vas', 'va', 'vamos', 'van']
    # preterite
    s = tail(STRONG, v)
    if s:
        b = s[0] + s[1]; pret = [b + 'e', b + 'iste', (b[:-1] + 'z' if b.endswith('hic') else b) + 'o', b + 'imos', b + ('eron' if b.endswith('j') else 'ieron')]
    elif v == 'ir': pret = ['fui', 'fuiste', 'fue', 'fuimos', 'fueron']
    elif v in ('dar', 'ver'): pret = [v[0] + x for x in ('i', 'iste', 'io', 'imos', 'ieron')]
    elif end == 'ar':
        y1 = re.sub('[cgz]$', lambda m: {'c': 'qu', 'g': 'gu', 'z': 'c'}[m[0]], st)
        pret = [y1 + 'é', st + 'aste', st + 'ó', st + 'amos', st + 'aron']
    else:
        t = st
        if end == 'ir' and o in I + [x for x in IE if x.endswith('ir')]: t = change(st, 'e', 'i')
        if end == 'ir' and o in UE: t = change(st, 'o', 'u')
        if v in ('reír', 'sonreír'): t = st[:-1]; pret = [st + 'í', st + 'íste', t + 'ió', st + 'ímos', t + 'ieron']
        elif st[-1] in 'aeou' and not v.endswith('guir'):
            a = 'i' if v.endswith('uir') else 'í'
            pret = [st + 'í', st + a + 'ste', st + 'yó', st + a + 'mos', st + 'yeron']
        else: pret = [st + 'í', st + 'iste', t + 'ió', st + 'imos', t + 'ieron']
    if v == 'ir': impf = ['iba', 'ibas', 'iba', 'íbamos', 'iban']
    elif v == 'ver': impf = ['veía', 'veías', 'veía', 'veíamos', 'veían']
    elif end == 'ar': impf = [st + x for x in ('aba', 'abas', 'aba', 'ábamos', 'aban')]
    else: impf = [st + x for x in ('ía', 'ías', 'ía', 'íamos', 'ían')]
    f = tail(FUT, v); fs = f[0] + f[1] if f else v.replace('í', 'i')
    fut = [fs + x for x in ('é', 'ás', 'á', 'emos', 'án')]
    p = tail(PART, v)
    part = p[0] + p[1] if p else st + 'ado' if end == 'ar' else st + ('ído' if st and st[-1] in 'aeo' else 'ido')
    plup = [h + ' ' + part for h in ('había', 'habías', 'había', 'habíamos', 'habían')]
    def w(l): return [(REFL[i] + ' ' if refl else '') + x + rest for i, x in enumerate(l)]
    return {'pres': w(pres), 'pret': w(pret), 'impf': w(impf), 'fut': w(fut), 'plup': w(plup), 'inf': full, 'part': part, 'raw': pres + pret + impf + fut + [part]}

# ---------- Turkish verbs ----------
def harmony(s):
    v = [c for c in s.replace('â', 'a').replace('î', 'i') if c in 'aıoueiöü'][-1]
    back = v in 'aıou'; rnd = v in 'ouöü'
    return ('a' if back else 'e'), ('u' if rnd and back else 'ü' if rnd else 'ı' if back else 'i')
def turkish(stem, soft):
    """(tense, person, negative) -> form"""
    pre, _, s = stem.rpartition(' '); pre = pre + ' ' if pre else ''
    g = soft or s
    out = {}
    def persons(tense, neg, base, kind):
        a, i = harmony(base)
        if kind == 'k': ends = [i + 'm' if base[-1] not in 'aeıiuü' else 'm', i + 'n' if base[-1] not in 'aeıiuü' else 'n', '', 'k', 'l' + a + 'r']; ends[0] = 'm'; ends[1] = 'n'
        out.update({(tense, p, neg): pre + base + x for p, x in enumerate(ends)})
    for neg in (False, True):
        a, i = harmony(s)
        b = s + 'm' + a if neg else s
        a, i = harmony(b); d = 't' if b[-1] in 'fstkçşhp' else 'd'
        persons('pret', neg, b + d + i, 'k')
        # -iyor swallows an open vowel: başla, başlıyor; bekleme, beklemiyor
        q = b if neg else g
        if q in ('de', 'ye'): y = q[0] + 'iyor'
        elif q[-1] in 'ae': r = q[:-1]; y = r + (harmony(r)[1] if [c for c in r if c in 'aıoueiöü'] else i) + 'yor'
        elif q[-1] in 'ıiuü': y = q + 'yor'
        else: y = q + harmony(q)[1] + 'yor'
        for p, x in enumerate(('um', 'sun', '', 'uz', 'lar')): out[('pres', p, neg)] = pre + y + x
        for p, x in enumerate(('dum', 'dun', 'du', 'duk')): out[('impf', p, neg)] = pre + y + x
        out[('impf', 4, neg)] = pre + y + 'lardı'
        a, i = harmony(b); m = b + 'm' + i + 'şt' + i
        for p, x in enumerate(('m', 'n', '', 'k')): out[('plup', p, neg)] = pre + m + x
        out[('plup', 4, neg)] = pre + b + 'm' + i + 'şl' + a + 'rd' + ('ı' if a == 'a' else 'i')
        fb = {'de': 'di', 'ye': 'yi'}.get(q, q); f = fb + ('y' if fb[-1] in 'aeıiuü' else '') + a + 'c' + a
        for p, x in enumerate(('ğım', 'ksın', 'k', 'ğız', 'klar')): out[('fut', p, neg)] = pre + f + (x if a == 'a' else x.replace('ı', 'i').replace('a', 'e'))
    a, _ = harmony(s); out[('inf', 0, False)] = pre + s + 'm' + a + 'k'
    return out

# ---------- English verbs ----------
def english(e):
    p = e.split(','); base = p[0]; h, _, rest = base.partition(' '); rest = ' ' + rest if rest else ''
    def add(w, x):
        if x == 'ed': return w + 'd' if w.endswith('e') else w[:-1] + 'ied' if re.search('[^aeiou]y$', w) else w + 'ed'
        return (w[:-1] if w.endswith('e') and not w.endswith(('ee', 'oe')) else w) + 'ing'
    past = p[1] if len(p) > 1 else add(h, 'ed') + rest
    part = p[2] if len(p) > 2 else past
    ing = p[3] if len(p) > 3 else add(h, 'ing') + rest
    return base, past, part, ing
STATIVE = set('know want understand believe love like hate hope suppose remember need resemble belong exist suffice see hear feel prefer have forget'.split())
def english_cell(e, tense, person, neg):
    base, past, part, ing = english(e); sg = person in (0, 2); n = "n't" if neg else ''
    if base.split()[0] in STATIVE:
        if tense == 'impf': return "didn't " + base if neg else past
        if tense == 'pres': return ("doesn't " if person == 2 else "don't ") + base if neg else {'have': 'has'}.get(base, base + 's') if person == 2 else base
    if base.startswith('be '): 
        if tense == 'pret': return ('was' if sg else 'were') + n + base[2:]
    if tense == 'pret': return "didn't " + base if neg else past
    if tense == 'pres': return ('am not' if neg and person == 0 else 'am' if person == 0 else ('is' if person == 2 else 'are') + n) + ' ' + ing
    if tense == 'impf': return ('was' if sg else 'were') + n + ' ' + ing
    if tense == 'plup': return 'had' + n + ' ' + part
    if tense == 'fut': return ("won't " if neg else 'will ') + base
    return 'to ' + base

def main():
    entries = []; seen = set()
    def add(kind, tr, en, es, extra):
        key = kind + ':' + tr.rstrip('~!').split('/')[0].split(':')[0]
        if key in seen: return print('twice:', key)
        seen.add(key); entries.append([kind, tr, en, es, extra])
    for p in rows('first.txt'): add(p[0], p[1], p[2], p[3], p[4] if len(p) > 4 else '')
    for p in rows('n.txt'): add('N', p[0], p[1], p[2], p[3])
    for p in rows('a.txt'): add('A', p[0], p[1], p[2], '')
    for p in rows('w.txt'): add('W', p[0], p[1], p[2], p[3])
    forms = []; engl = []; rare = []
    for p in rows('v.txt'):
        flags = p[3] if len(p) > 3 else ''
        if 'x' in flags: continue
        stems = p[0].split('/'); es = spanish(p[2]); names = []
        for st in stems:
            s, _, soft = st.partition(':'); t = turkish(s, soft); names.append(t[('inf', 0, False)])
            for (tense, person, neg), f in t.items():
                if s in ('de', 'ye') and tense == 'inf' or f in ('yedi', 'dedik', 'yedik') or 'd' in flags and tense in ('pres', 'impf'): continue
                if tense == 'pret' and neg and person == 3: continue
                cell = es['inf'] if tense == 'inf' else ('no ' if neg else '') + es[tense][person]
                forms.append((f, names[0], tense, cell, english_cell(p[1], tense, person, neg)))
        add('V', '/'.join(names), p[1].split(',')[0], p[2], flags)
        base, past, _, _ = english(p[1]); r = es['pret']
        engl.append((past, base, names[0], r[2], r[0], r[3], r[4], es['inf']))
        for w in es['raw']:
            if zipf_frequency(w, 'es') < 1.2: rare.append(w)
    print('rare Spanish forms to look over:', len(rare), ' '.join(rare))

    # ---------- order: how often the word is used, in all three languages so that look-alikes (este, sobre) do not count twice ----------
    def z(words, lang):
        f = sum(word_frequency(w, lang) for w in set(words)); return max(0.0, math.log10(f) + 9) if f > 0 else 0.0
    es_forms = {p[2]: [x for x in spanish(p[2])['raw']] + [p[2]] for p in rows('v.txt')}
    def score(e):
        kind, tr, en, es, _ = e; one = es.split('/')[0]
        t = [x.split(':')[0] for x in tr.rstrip('~!').split('/')]; n = en.split('/')[0] if kind != 'W' else en.split('/')[0]
        s = z(es_forms[es] if kind == 'V' else {one, one + 's'} if kind in 'NA' and ' ' not in one else [one], 'es')
        g = z([n], 'en'); k = max(z([x], 'tr') for x in t) if kind != 'V' else g
        return .5 * s + .25 * min(g, s + 1) + .25 * min(k, s + 1) - (.45 if kind == 'V' else 0) - (1.2 if ' ' in one else 0) - (.3 if kind == 'A' else 0)
    entries.sort(key=lambda e: (-score(e), e[1]))
    with open(OUT + 'lexicon.txt', 'w') as f:
        f.write('# Written by tools/make_words.py, the most useful word first. kind;Turkish;English;Spanish;gender or flags\n# Order from wordfreq (CC BY-SA 4.0).\n')
        for e in entries: f.write(';'.join(e) + '\n')
    with open(OUT + 'verbs.tsv', 'w') as f:
        for r in forms: f.write('T\t' + '\t'.join(r) + '\n')
        for r in engl: f.write('E\t' + '\t'.join(r) + '\n')
    print(len(entries), 'words,', len(set(e[3] for e in entries)), 'different in Spanish,', len(forms), 'verb forms')
    for a in (0, 60, 250, 600, 1100, 1500): print(a, ' '.join(e[3].split('/')[0].replace(' ', '_') for e in entries[a:a + 45]))
if __name__ == '__main__': main()
