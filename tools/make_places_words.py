"""Writes desktop/src/engine/places-words.js from the word lists of the Kotlin finder, so that both engines use the same words."""
import json, os, re
root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
K = os.path.join(root, 'engine/src/main/kotlin/app/okur/engine/places/')
names, finder, known = (open(K + f, encoding='utf-8').read() for f in ('PlaceNames.kt', 'PlaceFinder.kt', 'KnownPlaces.kt'))
joined = lambda s: ''.join(re.findall(r'"((?:[^"\\]|\\.)*)"', s))
def kinds(block): return {w: k for k, ws in re.findall(r'of\(PlaceKind\.(\w+), "([^"]+)"\)', block) for w in ws.split(' ')}
tr = names[names.index('private val turkish'):names.index('private val doubtful')]
en = names[names.index('private val english'):names.index('private val leading')]
out = {
    'kinds': {k: [e, t, n, s] for k, e, t, n, s in re.findall(r'(\w+)\("([^"]*)", \{ tr\("([^"]+)", "([^"]+)", "([^"]+)"\) \}\)', names)},
    'venues': re.search(r'isVenue get\(\) = this in setOf\(([^)]+)\)', names)[1].split(', '),
    'turkish': kinds(tr), 'english': kinds(en),
    'doubtful': re.search(r'private val doubtful = "([^"]+)"', names)[1],
    'leading': dict(re.findall(r'"(\S+)" to PlaceKind\.(\w+)', names[names.index('private val leading'):names.index('private val general')])),
    'general': re.search(r'english\.keys \+ "([^"]+)"', names)[1],
    'kindOf': [[re.findall(r'"([^"]+)"', a), k] for a, k in re.findall(r'has\(((?:"[^"]+"(?:, )?)+)\) -> PlaceKind\.(\w+)', names)],
    'known': joined(known[known.index('private val names'):known.index('.split')]),
}
for n in ('GO', 'LEAVE', 'BESIDE', 'SPEAK', 'SAID'): out[n] = re.search(r'val %s = stems\("([^"]+)"\)' % n, finder)[1]
for n in ('SIDES', 'BODY', 'TITLES', 'TITLES_AFTER'): out[n] = re.search(r'val %s = set\("([^"]+)"\)' % n, finder)[1]
for n in ('HEAD', 'OTHER', 'SOMEBODY', 'LAND'): out[n] = re.search(r'private val %s = Regex\("""(.+?)"""[,)]' % n, names)[1]
resolver = open(K + 'PlaceResolver.kt', encoding='utf-8').read()
out['SIGNS'] = re.search(r'val SIGNS = "([^"]+)"', resolver)[1]
out['NATURAL'] = re.findall(r'PlaceKind\.(\w+)', re.search(r'val NATURAL = setOf\(([^\n]+)\)', resolver)[1])
out['NEVER'] = re.search(r'val NEVER = \("([^"]+)"\)', finder)[1]
for n in ('BEGINNINGS', 'STOP'):
    a = finder.index('val %s = set(' % n); out[n] = joined(finder[a:finder.index('")\n', a) + 1])
out['JOIN'] = ' '.join(re.findall(r'"(\w+)"', re.search(r'val JOIN = setOf\(([^)]+)\)', finder)[1]))
assert all(out.values()) and len(out['kindOf']) >= 17 and len(out['kinds']) == 18, 'a word list was not found'
body = "'use strict';\n// Made by tools/make_places_words.py from the Kotlin finder. Do not edit: change the Kotlin lists and run the script.\nmodule.exports = " + json.dumps(out, ensure_ascii=False, indent=1) + ';\n'
open(os.path.join(root, 'desktop/src/engine/places-words.js'), 'w', encoding='utf-8').write(body)
