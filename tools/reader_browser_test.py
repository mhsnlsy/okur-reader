#!/usr/bin/env python3
"""Runs the real reader.js and generated CSS in Chromium (the engine behind Android WebView).
Run after `./gradlew :engine:test`."""
import json, os, sys, zipfile, mimetypes
from playwright.sync_api import sync_playwright

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
WEB = os.path.join(ROOT, "engine/build/web")
ASSETS = os.path.join(ROOT, "app/src/main/assets")
FIX = json.load(open(os.path.join(WEB, "fixture.json")))
ZIP = zipfile.ZipFile(os.path.join(ROOT, "samples/test-epub3.epub"))
results = []

def check(name, ok, info=""):
    results.append(ok)
    print(("PASS " if ok else "FAIL ") + name + ("" if ok else f"  -> {info}"))

def route(r):
    path = r.request.url.split("okur.local/", 1)[1].split("?")[0]
    if "/__c" in path:
        return r.fulfill(body=open(os.path.join(WEB, path.split("__")[1]), "rb").read(), content_type="text/html; charset=utf-8")
    if path.startswith("_reader/"):
        data = open(os.path.join(ASSETS, "reader", path[8:]), "rb").read()
    elif path.startswith("_fonts/"):
        data = open(os.path.join(ASSETS, "fonts", path[7:]), "rb").read()
    elif path in ZIP.namelist():
        data = ZIP.read(path)
    else:
        return r.fulfill(status=404, body="")
    r.fulfill(body=data, content_type=mimetypes.guess_type(path)[0] or "application/octet-stream")

def open_chapter(pg, i, pos=None):
    pg.goto(f"https://okur.local/OEBPS/text/__c{i}.html")
    pg.wait_for_function("(window.__events||[]).some(e=>e.type==='loaded')")
    pg.evaluate("p => MR.start(p)", pos or {})

def style(pg, css):
    pg.evaluate("c => MR.setStyle(c)", css)
    pg.wait_for_timeout(40)

PROPS = ["fontFamily", "fontSize", "fontStyle", "fontWeight", "color", "backgroundColor", "textAlign", "marginTop", "paddingTop", "lineHeight"]
SNAP = """() => [...document.querySelectorAll('#mr-flow *')].map(e => { const s = getComputedStyle(e);
  return { tag: e.tagName.toLowerCase(), mr: (e.getAttribute('data-mr')||'').split(' '),
    anc: (()=>{const a=[];for(let p=e.parentElement;p;p=p.parentElement)a.push(...(p.getAttribute('data-mr')||'').split(' '));return a})(),
    v: %s.map(k => s[k]) }; })""" % json.dumps(PROPS)

with sync_playwright() as p:
    browser = p.chromium.launch()
    ctx = browser.new_context(viewport={"width": 390, "height": 760}, device_scale_factor=2, has_touch=True)
    ctx.route("https://okur.local/**", route)
    pg = ctx.new_page()
    errors = []
    pg.on("pageerror", lambda e: errors.append(str(e)))

    # ---- text identity between Kotlin and the DOM ----
    for i in range(5):
        open_chapter(pg, i)
        js = pg.evaluate("MR.text()")
        check(f"text offsets identical, chapter {i}", js == FIX["texts"][i], f"{len(js)} vs {len(FIX['texts'][i])}")

    # ---- pagination ----
    open_chapter(pg, 3)
    st = pg.evaluate("MR.state()")
    check("long chapter has several pages", st["pages"] > 3, st)
    offs = [0]
    while pg.evaluate("MR.next()"):
        offs.append(pg.evaluate("MR.state().offset"))
    check("page offsets strictly increase", all(a < b for a, b in zip(offs, offs[1:])), offs)
    check("next() walks every page", len(offs) == st["pages"], (len(offs), st["pages"]))
    check("next() stops at chapter end", pg.evaluate("MR.next()") is False)
    pg.evaluate("MR.goPage(2)"); o = pg.evaluate("MR.state().offset")
    pg.evaluate("MR.goPage(0)"); pg.evaluate(f"MR.goOffset({o})")
    check("goOffset returns to the same page", pg.evaluate("MR.state().page") == 2)
    visible = """o => { let n=0, r=document.createRange(); const w=document.createTreeWalker(document.getElementById('mr-flow'),4); let t;
      while((t=w.nextNode())){ for(let i=0;i<t.data.length;i++){ if(t.data[i]==='\\u00ad') continue; if(n===o){ r.setStart(t,i); r.setEnd(t,i+1); const b=r.getBoundingClientRect(); return b.left>=0 && b.right<=innerWidth+1; } n++; } } return false }"""
    for css_name in ("typo", "margins"):
        style(pg, FIX["variants"][css_name])
        check(f"reading position stays on screen after '{css_name}' change", pg.evaluate(visible, o),
              (o, pg.evaluate("MR.state()"), pg.evaluate(visible.replace("return b.left>=0 && b.right<=innerWidth+1;", "return [b.left,b.right,b.top,t.data.substr(i-10,20)];"), o)))
    style(pg, FIX["base"])
    pg.set_viewport_size({"width": 760, "height": 390}); pg.wait_for_timeout(300)
    check("reading position survives rotation", pg.evaluate(visible, o), pg.evaluate("MR.state()"))
    pg.set_viewport_size({"width": 390, "height": 760}); pg.wait_for_timeout(300)

    # ---- margins ----
    open_chapter(pg, 3)
    style(pg, FIX["variants"]["margins"])
    pg.evaluate("MR.goPage(1)")
    box = pg.evaluate("""() => { let l=1e9,r=0,t=1e9,b=0; const rg=document.createRange(); const w=document.createTreeWalker(document.getElementById('mr-flow'),4); let n;
      while((n=w.nextNode())){ rg.selectNodeContents(n); for(const q of rg.getClientRects()){ if(q.right<=0||q.left>=innerWidth||q.width<2) continue; l=Math.min(l,q.left); r=Math.max(r,q.right); t=Math.min(t,q.top); b=Math.max(b,q.bottom);} } return {l,r,t,b,w:innerWidth,h:innerHeight}; }""")
    check("left margin 50px", abs(box["l"] - 50) < 3, box)
    check("right margin 10px", 7 <= box["w"] - box["r"] < 30, box)
    check("top margin 70px", 68 <= box["t"] < 100, box)
    check("bottom margin 40px", box["h"] - box["b"] >= 38, box)

    # ---- typography ----
    open_chapter(pg, 2)
    get = lambda sel, prop: pg.evaluate("([s,k]) => getComputedStyle(document.querySelector(s))[k]", [sel, prop])
    P = "#mr-flow [data-mr~=regular]"
    check("default font is bundled Literata", "Literata" in get(P, "fontFamily"))
    pg.wait_for_timeout(200)
    check("Literata actually loaded", pg.evaluate("[...document.fonts].some(f=>f.family.includes('Literata')&&f.status==='loaded')"))
    style(pg, FIX["variants"]["typo"])
    for label, prop, want in [("font family", "fontFamily", "Lora"), ("font size", "fontSize", "26px"), ("line spacing", "lineHeight", "52px"),
                              ("paragraph spacing", "marginBottom", "39px"), ("first line indent", "textIndent", "78px"),
                              ("alignment right", "textAlign", "right"), ("font style italic", "fontStyle", "italic"), ("font weight bold", "fontWeight", "700"),
                              ("hyphenation off", "hyphens", "manual")]:
        got = get(P, prop)
        check(label, want in got, got)
    for name, want in (("center", "center"), ("left", "left"), ("base", "justify")):
        style(pg, FIX["variants"].get(name, FIX["base"]))
        check(f"alignment {want}", get(P, "textAlign") == want, get(P, "textAlign"))
    check("hyphenation on", get(P, "hyphens") == "auto")

    # ---- themes and colors ----
    open_chapter(pg, 1)
    for name, bg, fg in (("base", "rgb(255, 255, 255)", "rgb(28, 27, 31)"), ("sepia", "rgb(245, 236, 217)", "rgb(74, 59, 42)"), ("night", "rgb(18, 19, 22)", "rgb(201, 199, 194)")):
        style(pg, FIX["variants"].get(name, FIX["base"]))
        check(f"theme {name} background", get("html", "backgroundColor") == bg, get("html", "backgroundColor"))
        check(f"theme {name} text", get("#duz", "color") == fg, get("#duz", "color"))
    style(pg, FIX["variants"]["colors"])
    check("custom background", get("html", "backgroundColor") == "rgb(16, 32, 48)")
    check("custom link color", get("#dis", "color") == "rgb(255, 136, 0)", get("#dis", "color"))
    pg.click("#dis")
    style(pg, FIX["variants"]["colors"])
    check("visited link color", get("#dis", "color") == "rgb(0, 170, 255)", get("#dis", "color"))
    check("link tap reported, not followed", pg.evaluate("__events.some(e=>e.type==='link'&&e.external)"))
    pg.click("#nr")
    check("footnote opens in place", pg.evaluate("__events.some(e=>e.type==='footnote'&&e.text.includes('Birinci dipnotun'))"))
    style(pg, FIX["base"])
    check("book CSS applied (day, override)", get("#renkli", "color") == "rgb(192, 0, 0)", get("#renkli", "color"))

    # ---- every text style, one at a time ----
    for token, css in FIX["types"].items():
        matched_any, applied, leaked = False, [], []
        for ch in range(5):
            open_chapter(pg, ch)
            before = pg.evaluate(SNAP)
            style(pg, css)
            after = pg.evaluate(SNAP)
            for a, b in zip(before, after):
                if token in b["mr"]:
                    matched_any = True
                    d = dict(zip(PROPS, b["v"]))
                    want = [d["color"] == "rgb(255, 0, 255)", d["backgroundColor"] == "rgb(0, 255, 0)", "monospace" in d["fontFamily"],
                            d["fontStyle"] == "italic", d["fontWeight"] == "700", d["textAlign"] == "right"]
                    if token != "image":
                        want.append(d["fontSize"] != dict(zip(PROPS, a["v"]))["fontSize"])
                    applied.append(all(want))
                elif token not in b["anc"] and a["v"] != b["v"]:
                    leaked.append((b["tag"], b["mr"], [(k, x, y) for k, x, y in zip(PROPS, a["v"], b["v"]) if x != y]))
        # an element that also carries a more specific type keeps that type's rules; with one type set all must match
        check(f"style {token}: applied to {len(applied)} element(s), nothing else changed",
              matched_any and all(applied) and not leaked, f"matched={matched_any} applied={applied} leaked={leaked[:2]}")

    # ---- marks do not move text ----
    open_chapter(pg, 3)
    text = pg.evaluate("MR.text()")
    pg.evaluate("MR.setMarks({highlights:[{id:7,start:30,end:400,color:'#FFEB3B',note:'n'}],search:[500,520]})")
    check("highlight drawn", pg.evaluate("document.querySelectorAll('mr-h.mr-hl').length") >= 1)
    check("highlighted text is exactly the range", pg.evaluate("[...document.querySelectorAll('mr-h.mr-hl')].map(e=>e.textContent).join('').replace(/\\u00ad/g,'').length") == 370)
    check("offsets unchanged by highlights", pg.evaluate("MR.text()") == text)
    sent = pg.evaluate("MR.sentences(0)")
    check("sentences for speech", len(sent) > 20 and all(text[s["s"]] == s["t"][0] for s in sent[:20]), sent[:3])

    # ---- touch ----
    open_chapter(pg, 3)
    pg.touchscreen.tap(360, 400)
    check("tap reported with position", pg.evaluate("__events.some(e=>e.type==='tap'&&e.x>0.8)"))
    check("no script errors", not errors, errors[:3])
    browser.close()

print(f"\n{sum(results)}/{len(results)} passed")
sys.exit(0 if all(results) else 1)
