"""Clicks every link of notes.epub in a browser, as a reader would, and checks what opens. The measured hints are kept in
engine/src/test/resources/notes.json, with which the Kotlin twin of the rules is tested. Usage: python3 test/notes_test.py core.js"""
import json, os, shutil, sys, tempfile
HERE = os.path.dirname(os.path.abspath(__file__)); ROOT = os.path.abspath(os.path.join(HERE, '../../..'))
sys.path.insert(0, os.path.join(ROOT, 'tools')); sys.argv = [sys.argv[0], sys.argv[1]]
import make_notes_sample as S
from playwright.sync_api import sync_playwright
src = open(os.path.join(HERE, 'core_test.py'), encoding='utf8').read().split('with sync_playwright() as pw:')[0]
exec(src)
fails = 0; out = []
with sync_playwright() as pw:
    b = pw.chromium.launch(); page = b.new_page()
    page.on('pageerror', lambda e: print('[pageerror]', str(e)[:500]))
    page.expose_function('__ask', answer)
    page.add_init_script('window.prompt=(m)=>{const x=new XMLHttpRequest();x.open("POST","/__native",false);x.send(m.slice(8));return x.responseText;};window.webkit={messageHandlers:{papyrio:{postMessage:(s)=>window.__ask(s)}}};')
    page.route('**/*', serve); page.goto('http://core.local/'); page.wait_for_function('globalThis.papyrioReady===true')
    def call(name, *args):
        r = json.loads(page.evaluate('([n,a])=>papyrio(n,a)', [name, json.dumps(args)]))
        if 'error' in r: raise Exception(r['error'])
        return r['value']
    f = os.path.join(TMP, 'notes.epub'); shutil.copy(os.path.join(ROOT, 'app/src/androidTest/assets/notes.epub'), f)
    o = call('openBook', call('importPaths', [f])['added'][0]); ch = o['chapters']
    ctx = b.new_context(viewport=dict(width=375, height=640), has_touch=True, is_mobile=True)
    def view(c):
        p = ctx.new_page(); html = call('resource', o['token'], ch[c])['text']
        def give(route):
            u = route.request.url.split('book.local')[1]
            if u.startswith('/_reader/bridge'): return route.fulfill(body='window.OkurBridge={onEvent:j=>(window.__ev=window.__ev||[]).push(JSON.parse(j))}', content_type='text/javascript')
            if u.startswith('/_reader/'): return route.fulfill(path=os.path.join(ROOT, 'desktop/assets/reader', u[9:]))
            if u.endswith('html'): return route.fulfill(body=html, content_type='text/html; charset=utf-8')
            if u.endswith('s.css'): return route.fulfill(body='.kucuk{font-size:.7em;vertical-align:super}', content_type='text/css')
            route.fulfill(status=404)
        p.route('**/*', give); p.goto('http://book.local/' + ch[c]); p.wait_for_function('(window.__ev||[]).some(e=>e.type=="loaded")'); p.evaluate('MR.start({})'); return p
    def test(c, p, id, want):
        global fails
        p.evaluate('window.__ev=[]'); p.evaluate('id=>document.getElementById(id).click()', id)
        e = p.evaluate('window.__ev')[0]; r = call('resolveLink', o['token'], c, e['href'], e['hint']); got = r['note']
        ok = got == want; fails += not ok; print('ok  ' if ok else 'FAIL', id, repr(got), '' if ok else ('want', want, e['hint']))
        out.append({'id': id, 'from': ch[c], 'href': e['href'], 'hint': e['hint'], 'note': want})
    p1 = view(0); p3 = view(2)
    for id, _, want in S.CASES: test(0, p1, id, want)
    for file, id in S.CASES_BACK: c = 0 if 'bir' in file else 2; test(c, p1 if c == 0 else p3, id, None)
    # a finger beside the small number
    p1.evaluate('window.__ev=[]'); box = p1.evaluate('(()=>{const r=document.getElementById("a2").getBoundingClientRect();return [r.right+6,r.top-5]})()')
    p1.touchscreen.tap(*box); p1.wait_for_timeout(400); ev = p1.evaluate('window.__ev'); ok = ev and ev[0].get('href') == 'notlar.xhtml#n2'; fails += not ok; print('ok  ' if ok else 'FAIL', 'near touch', '' if ok else ev)
    p1.evaluate('window.__ev=[]'); p1.touchscreen.tap(188, 560); p1.wait_for_timeout(400); ev = p1.evaluate('window.__ev'); ok = ev and ev[0]['type'] == 'tap'; fails += not ok; print('ok  ' if ok else 'FAIL', 'plain touch', '' if ok else ev)
    # read aloud: the page (Android, Mac) and the sleeping core (iPhone) say the same, without the note numbers
    for c in range(len(ch)):
        dom = view(c).evaluate('MR.sentences(0)'); own = call('sentences', o['token'], c); ok = len(dom) > 0 and dom == own; fails += not ok
        print('ok  ' if ok else 'FAIL', 'spoken', ch[c], '' if ok else [x for x in zip(dom, own) if x[0] != x[1]][:2])
    said = ' '.join(x['t'] for x in call('sentences', o['token'], 0)); ok = 'Cümle 3. Cümle 4. Cümle 5.' in said and 'Cümle 14 45.' in said; fails += not ok; print('ok  ' if ok else 'FAIL', 'note numbers are silent', '' if ok else said[:300])
    b.close()
os.makedirs(os.path.join(ROOT, 'engine/src/test/resources'), exist_ok=True)
json.dump(out, open(os.path.join(ROOT, 'engine/src/test/resources/notes.json'), 'w', encoding='utf8'), ensure_ascii=False, indent=1)
print('failures:', fails); sys.exit(1 if fails else 0)
