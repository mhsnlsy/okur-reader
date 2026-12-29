"""Runs the bundled core in a real browser with a Python stand-in for the Swift side. Usage: python3 test/core_test.py core.js"""
import base64, hashlib, json, mimetypes, os, re, shutil, sys, tempfile, time, urllib.parse
from playwright.sync_api import sync_playwright

HERE = os.path.dirname(os.path.abspath(__file__)); ROOT = os.path.abspath(os.path.join(HERE, '../../..'))
CORE = sys.argv[1]; SAMPLES = os.path.join(ROOT, 'app/src/androidTest/assets')
DATA = tempfile.mkdtemp(); TMP = tempfile.mkdtemp()
drive = {}; requests = []; events = []

def native(m):
    op = m['op']; p = m.get('path')
    if op == 'env': return dict(data=DATA, tmp=TMP, dict=os.path.join(ROOT, 'desktop/assets/dict'), device='Test iPhone')
    if op == 'exists': return os.path.exists(p)
    if op == 'readText': return open(p, encoding='utf8', newline='').read()
    if op == 'read64':
        b = open(p, 'rb').read()
        return base64.b64encode(b[m['offset']:m['offset'] + m['length']] if 'offset' in m else b).decode()
    if op == 'writeText': return open(p, 'w', encoding='utf8', newline='').write(m['text'])
    if op == 'write64': return open(p, 'wb').write(base64.b64decode(m['data']))
    if op == 'stat': s = os.stat(p); return dict(size=s.st_size, mtime=s.st_mtime * 1000, dir=os.path.isdir(p))
    if op == 'rename': return os.replace(m['from'], m['to'])
    if op == 'copy': shutil.copyfile(m['from'], m['to']); return
    if op == 'unlink': return shutil.rmtree(p) if os.path.isdir(p) else os.unlink(p)
    if op == 'mkdir': return os.makedirs(p, exist_ok=True)
    if op == 'readdir': return os.listdir(p)
    if op == 'sha1': return hashlib.sha1(open(p, 'rb').read()).hexdigest()
    if op == 'saveCover': open(p, 'wb').write(base64.b64decode(m['data'])); return True
    if op == 'describePdf': return dict(pages=3, title='', author='')
    if op == 'pdfCover': return False
    if op == 'changed': events.append(m['what']); return
    if op == 'http': return http(m)
    if op == 'upload': b = open(p, 'rb').read(); i = 'f%d' % len(drive); drive[i] = [m['url'].split('#')[1], b]; return dict(status=200, headers={}, text=json.dumps(dict(id=i, name=drive[i][0])))
    if op == 'download': i = m['url'].split('/files/')[1].split('?')[0]; open(p, 'wb').write(drive[i][1]); return
    raise Exception('unknown op ' + op)

folder = dict(name='Okur Sync')   # left by an older version
def http(m):
    """A tiny Google Drive."""
    u, body = m['url'], m['body']; requests.append(m['method'] + ' ' + u.split('?')[0])
    ok = lambda o, h={}: dict(status=200, headers=h, text=json.dumps(o))
    if '/token' in u: return ok(dict(access_token='t', expires_in=3600, refresh_token='r'))
    if 'userinfo' in u: return ok(dict(email='a@b.c'))
    q = urllib.parse.unquote_plus(u)
    if 'alt=media' in u: return dict(status=200, headers={}, text=drive[u.split('/files/')[1].split('?')[0]][1].decode())
    if m['method'] == 'GET' and "mimeType='application/vnd" in q: return ok(dict(files=[dict(id='folder', name=folder['name'])]))
    if m['method'] == 'GET': return ok(dict(files=[dict(id=k, name=v[0]) for k, v in drive.items()]))
    if 'uploadType=resumable' in u: return ok({}, {'Location': 'https://up.load/#' + json.loads(body)['name']})
    if 'uploadType=multipart' in u:
        parts = body.split('\r\n\r\n'); name = json.loads(parts[1].split('\r\n')[0])['name']; i = 'f%d' % len(drive); drive[i] = [name, parts[2].split('\r\n--')[0].encode()]; return ok(dict(id=i, name=name))
    if m['method'] == 'PATCH' and '/files/folder?' in u and '/upload/' not in u: folder.update(json.loads(body)); return ok({})
    if m['method'] == 'PATCH': drive[u.split('/files/')[1].split('?')[0]][1] = body.encode(); return ok({})
    raise Exception('http ' + u)

def answer(raw):
    try: return json.dumps(dict(value=native(json.loads(raw))))
    except Exception as e: return json.dumps(dict(error=str(e)))

def serve(route):
    path = urllib.parse.unquote(urllib.parse.urlparse(route.request.url).path)
    if path == '/': return route.fulfill(body='<!doctype html><meta charset=utf-8><script src="/core.js"></script>', content_type='text/html')
    if path == '/__native': return route.fulfill(body=answer(route.request.post_data), content_type='text/plain; charset=utf-8')
    f = CORE if path == '/core.js' else path[3:] if path.startswith('/fs/') else None
    if not f or not os.path.isfile(f): return route.fulfill(status=404)
    route.fulfill(body=open(f, 'rb').read(), content_type=mimetypes.guess_type(f)[0] or 'application/octet-stream')

fails = 0
def check(name, cond, extra=''):
    global fails
    if not cond: fails += 1
    print(('ok   ' if cond else 'FAIL ') + name, extra if not cond else '')

with sync_playwright() as pw:
    b = pw.chromium.launch(); ctx = b.new_context()
    def start(lang='tr'):
        page = ctx.new_page()
        page.on('console', lambda m: print('  [js]', m.text[:600]) if m.type == 'error' else None); page.on('pageerror', lambda e: print('  [pageerror]', str(e)[:800]))
        # Chromium cuts long prompt texts, so the synchronous channel is a blocking request here; WKWebView uses the real prompt
        page.expose_function('__ask', answer)
        page.add_init_script(f"window.PAPYRIO_LANG = '{lang}'")
        page.add_init_script('window.prompt=(m)=>{const x=new XMLHttpRequest();x.open("POST","/__native",false);x.send(m.slice(8));return x.responseText;};window.webkit={messageHandlers:{papyrio:{postMessage:(s)=>window.__ask(s)}}};')
        page.route('**/*', serve); page.goto('http://core.local/'); page.wait_for_function('globalThis.papyrioReady===true', timeout=15000)
        return page
    page = start()
    def call(name, *args):
        r = json.loads(page.evaluate('([n,a])=>papyrio(n,a)', [name, json.dumps(args)]))
        if 'error' in r: raise Exception(name + ': ' + r['error'])
        return r['value']
    files = {}
    for n in ['test-epub3.epub', 'test-epub2.epub', 'test-kf8.mobi', 'test-mobi6.mobi', 'broken.epub', 'drm.mobi', 'test.pdf']: files[n] = os.path.join(TMP, n); shutil.copy(os.path.join(SAMPLES, n), files[n])
    files['not.txt'] = os.path.join(TMP, 'not.txt'); open(files['not.txt'], 'w', encoding='cp1254').write('Şişli\n\nGüneş doğdu, ığdır.\n' * 40)
    r = call('importPaths', list(files.values()))
    check('import', len(r['added']) == 6 and len(r['errors']) == 2, r)
    r = call('importPaths', [files['test-epub3.epub']]); check('duplicate found', len(r['duplicates']) == 1, r)
    s = call('snapshot'); check('snapshot', len(s['books']) == 6 and s['settings']['reader']['reader']['theme'] == 'DAY')
    for bk in s['books']:
        t0 = time.time(); o = call('openBook', bk['id'])
        if bk['fileType'] == 'PDF': check('pdf opens', o['file'].endswith('.pdf')); continue
        res = call('resource', o['token'], o['chapters'][0])
        check(f"open {bk['fileType']} {bk['fileName']}", 'mr-flow' in res['text'] and '/_reader/bridge.js' in res['text'] and len(o['starts']) == len(o['chapters']) + 1, res['mime'])
        if bk['fileName'] == 'not.txt': check('windows-1254 text', 'ğ' in res['text'].replace('\u00ad', '') and 'Iğdır'.lower()[1:] in res['text'].replace('\u00ad', ''))
        call('closeBook', o['token'])
    ep = next(x for x in s['books'] if x['fileName'] == 'test-epub3.epub'); o = call('openBook', ep['id'])
    check('toc', len(o['toc']) > 1, o['toc'])
    hits = call('search', o['token'], 'istanbul'); check('search answers', isinstance(hits, list), hits)
    sent = call('sentences', o['token'], 1); check('sentences', len(sent) > 2 and all(0 <= x['s'] < x['e'] <= o['lengths'][1] for x in sent), sent[:3])
    cfg = s['settings']['reader']; cfg['reader']['theme'] = 'NIGHT'; css = call('setReader', o['token'], cfg); check('setReader css', '#121316' in css['css'] and 'Literata' in css['fonts'])
    call('savePosition', ep['id'], '1:40', 0.25, 4, 16); call('addHighlight', dict(bookId=ep['id'], selectedText='x', location='1:2:9', color='#FFD54F', note='not')); call('addBookmark', ep['id'], '1:40', 'im')
    d = call('bookData', ep['id']); check('annotations', len(d['highlights']) == 1 and len(d['bookmarks']) == 1)
    e = call('dictLookup', 'running', 'en-tr'); check('dictionary', e and e['lines'], e)
    check('notebook', call('vocabAdd', 'running', 'koşma', ep['id']) and len(call('vocabList')) == 1)
    check('highlight text', 'Not: not' in call('highlightsText', ep['id'])['text'])
    # sync with another device that speaks the Mac's format
    r = call('googlePoll', dict(deviceCode='d', expiresAt=time.time() * 1000 + 1e6, interval=5000)); check('google sign-in', r['email'] == 'a@b.c', r)
    fp = ep['fingerprint']; now = int(time.time() * 1000)
    other = dict(version=1, device=dict(id='mac-1', name='Mac', platform='mac'), updated=now, books={fp: dict(title='', type='EPUB', added=1, location='2:5', progress=.6, page=9, pages=16, posAt=now + 5000, status='READING', statusAt=now + 5000, bookmarks={}, highlights={'9-aa': dict(text='mac', location='0:1:4', color='#81C784', note='', created=9, modified=0)})}, shelves={'Roman': dict(books=[fp], at=now)}, look=None, history=[[fp, 5, 60000, '0:0']])
    drive['m'] = ['devices__mac-1.json', json.dumps(other).encode()]
    print('  ', call('syncRun'))
    s = call('snapshot'); bk = next(x for x in s['books'] if x['id'] == ep['id'])
    check('position arrives', bk['location'] == '2:5' and bk['progress'] == .6, bk['location'])
    check('highlight and collection arrive', len(call('bookData', ep['id'])['highlights']) == 2 and s['shelves'][0]['name'] == 'Roman')
    names = [v[0] for v in drive.values()]; check('book files uploaded', sum(n.startswith('books__') for n in names) == 6, names)
    check('own device file', any(n.startswith('devices__ios-') for n in names))
    # a removed book on another device's list comes back from Drive on a fresh phone
    call('removeBook', ep['id']); check('remove', len(call('snapshot')['books']) == 5); call('flush'); page.close()
    page = start(); s = call('snapshot'); check('state survives a restart', len(s['books']) == 5 and s['sync']['signedIn'] and s['settings']['reader']['reader']['theme'] == 'NIGHT')
    page.close(); shutil.rmtree(DATA); os.makedirs(DATA); page = start()
    call('googlePoll', dict(deviceCode='d', expiresAt=time.time() * 1000 + 1e6, interval=5000)); print('  ', call('syncRun')); s = call('snapshot')
    check('a new phone downloads the library', len(s['books']) == 6 and not any(len(x['title']) == 40 for x in s['books']), [x['title'] for x in s['books']])
    check('old Drive folder renamed, content kept', folder['name'] == 'Papyrio Sync' and len(drive) > 0, folder)
    # on a phone in another language than Turkish every text of the core is English
    call('syncRun'); page.close(); page = start('en'); s = call('snapshot'); turkish = re.compile('[çğışöüÇĞİŞÖÜ]')
    check('dictionary names in English', s['dicts'][0]['label'] == 'English → Turkish' and not any(turkish.search(x['label']) for x in s['dicts']), s['dicts'])
    ep = next(x for x in s['books'] if x['fileType'] == 'EPUB'); call('addHighlight', dict(bookId=ep['id'], selectedText='x', location='1:2:9', color='#FFD54F', note=''))
    t = call('highlightsText', ep['id']); check('highlight text in English', t['text'].startswith('HIGHLIGHTS AND NOTES\nBook: ') and 'Total: ' in t['text'] and '\nYellow (' in t['text'] and t['name'].endswith('highlights and notes.txt'), t)
    m = call('syncRun'); m = json.dumps(m, ensure_ascii=False); check('sync message in English', 'device' in m or 'No other' in m or 'position' in m, m)
    r = call('importPaths', [files['drm.mobi'], files['broken.epub']]); check('errors in English', len(r['errors']) == 2 and 'DRM-protected' in str(r['errors']) and not turkish.search(str(r['errors'])), r['errors'])
    page.close()
    b.close()
print('failures:', fails); sys.exit(1 if fails else 0)
