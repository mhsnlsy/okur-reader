/* Okur paginator: CSS columns, one column per screen page. Positions are character offsets. */
(function () {
  'use strict';
  var view = document.getElementById('mr-view');
  var flow = document.getElementById('mr-flow');
  var page = 0, pages = 1, anchor = 0, started = false;
  var nodes = [], total = 0;
  var SKIP = /[­\r]/g;

  function emit(type, data) {
    var msg = data || {};
    msg.type = type;
    if (window.OkurBridge) window.OkurBridge.onEvent(JSON.stringify(msg));
    else (window.__events = window.__events || []).push(msg);
  }

  // ---------- text index ----------
  function skipped(c) { return c === '­' || c === '\r'; }
  function reindex() {
    nodes = []; total = 0;
    var walker = document.createTreeWalker(flow, NodeFilter.SHOW_TEXT, null);
    var n;
    while ((n = walker.nextNode())) {
      if (n.parentElement && n.parentElement.closest('script,style')) continue;
      var len = n.data.replace(SKIP, '').length;
      nodes.push({ n: n, start: total, len: len });
      total += len;
    }
  }
  function rawIndex(data, logical) {
    var seen = 0;
    for (var i = 0; i < data.length; i++) {
      if (skipped(data[i])) continue;
      if (seen === logical) return i;
      seen++;
    }
    return data.length;
  }
  function nodeAt(off) {
    var lo = 0, hi = nodes.length - 1;
    while (lo < hi) {
      var mid = (lo + hi + 1) >> 1;
      if (nodes[mid].start <= off) lo = mid; else hi = mid - 1;
    }
    return lo;
  }
  function offsetOf(container, index) {
    var i;
    if (container.nodeType === 3) {
      for (i = 0; i < nodes.length; i++) if (nodes[i].n === container) return nodes[i].start + container.data.slice(0, index).replace(SKIP, '').length;
      return 0;
    }
    var ref = container.childNodes[index] || null;
    for (i = 0; i < nodes.length; i++) {
      var n = nodes[i].n;
      if (ref ? (ref === n || ref.contains(n) || (ref.compareDocumentPosition(n) & 4)) : (!container.contains(n) && (container.compareDocumentPosition(n) & 4))) return nodes[i].start;
    }
    return total;
  }

  // ---------- geometry ----------
  function width() { return view.getBoundingClientRect().width || window.innerWidth; }
  function columnOfX(left) {
    var ml = parseFloat(getComputedStyle(flow).marginLeft) || 0;
    var x = left - flow.getBoundingClientRect().left;
    return Math.max(0, Math.floor((x + ml * 0.5 + 1) / width()));
  }
  var range = document.createRange();
  function charColumn(off) {
    // first character at or after off that is actually laid out
    for (var o = off; o < total && o < off + 400; o++) {
      var e = nodes[nodeAt(o)];
      var raw = rawIndex(e.n.data, o - e.start);
      if (raw >= e.n.data.length) continue;
      range.setStart(e.n, raw); range.setEnd(e.n, raw + 1);
      var rects = range.getClientRects();
      for (var i = 0; i < rects.length; i++) if (rects[i].width > 0) return columnOfX(rects[i].left);
    }
    return null;
  }
  function firstOffsetOfPage(p) {
    var lo = 0, hi = total;
    while (lo < hi) {
      var mid = (lo + hi) >> 1;
      var c = charColumn(mid);
      if (c === null || c >= p) hi = mid; else lo = mid + 1;
    }
    return Math.min(lo, Math.max(0, total - 1));
  }
  function count() {
    var end = document.createElement('span');
    end.textContent = '​';
    flow.appendChild(end);
    var r = end.getClientRects();
    var last = r.length ? columnOfX(r[r.length - 1].left) : 0;
    end.remove();
    var gap = parseFloat(getComputedStyle(flow).columnGap) || 0;
    var bySize = Math.round((flow.scrollWidth + gap) / width());
    return Math.max(1, last + 1, bySize);
  }
  function show(p) {
    page = Math.max(0, Math.min(pages - 1, p));
    flow.style.transform = 'translate3d(' + (-page * width()) + 'px,0,0)';
  }
  function report(type) {
    emit(type || 'page', { page: page, pages: pages, offset: anchor, chars: total, visibleEnd: page >= pages - 1 ? total : firstOffsetOfPage(page + 1) });
  }
  function elementById(id) {
    return document.getElementById(id) || document.getElementsByName(id)[0] || null;
  }
  function columnOfElement(el) {
    var r = el.getClientRects();
    if (r.length) return columnOfX(r[0].left);
    var c = charColumn(offsetOf(el.parentNode, Array.prototype.indexOf.call(el.parentNode.childNodes, el)));
    return c === null ? 0 : c;
  }
  function layout() {
    flow.style.transform = 'none';
    pages = count();
  }
  function relayout() {
    if (!started) return;
    layout();
    var c = total ? charColumn(anchor) : 0;
    show(c === null ? pages - 1 : c);
    report();
  }

  // ---------- marks (highlights, search result, spoken sentence) ----------
  function unwrap() {
    var marks = flow.querySelectorAll('mr-h');
    for (var i = 0; i < marks.length; i++) {
      var m = marks[i], parent = m.parentNode;
      while (m.firstChild) parent.insertBefore(m.firstChild, m);
      parent.removeChild(m);
    }
    flow.normalize();
    reindex();
  }
  function wrap(start, end, decorate) {
    if (end <= start || !nodes.length) return;
    var targets = [];
    for (var i = nodeAt(start); i < nodes.length && nodes[i].start < end; i++) {
      var e = nodes[i];
      var a = Math.max(0, start - e.start), b = Math.min(e.len, end - e.start);
      if (b > a) targets.push([e.n, rawIndex(e.n.data, a), rawIndex(e.n.data, b - 1) + 1]);
    }
    targets.forEach(function (t) {
      var n = t[0];
      if (!n.data.slice(t[1], t[2]).trim() && n.parentElement && /^(TABLE|TBODY|TR|UL|OL)$/i.test(n.parentElement.tagName)) return;
      var mid = t[1] > 0 ? n.splitText(t[1]) : n;
      if (t[2] - t[1] < mid.data.length) mid.splitText(t[2] - t[1]);
      var m = document.createElement('mr-h');
      mid.parentNode.insertBefore(m, mid);
      m.appendChild(mid);
      decorate(m);
    });
    reindex();
  }
  var marks = { highlights: [], search: null, tts: null };
  function drawMarks() {
    unwrap();
    marks.highlights.forEach(function (h) {
      wrap(h.start, h.end, function (m) {
        m.className = 'mr-hl' + (h.note ? ' mr-note' : '');
        m.setAttribute('data-id', h.id);
        m.style.setProperty('background-color', h.color + '80', 'important');
      });
    });
    if (marks.search) wrap(marks.search[0], marks.search[1], function (m) { m.className = 'mr-search'; });
    if (marks.tts) wrap(marks.tts[0], marks.tts[1], function (m) { m.className = 'mr-tts'; });
  }

  // ---------- public API used by the app ----------
  var MR = window.MR = {
    start: function (pos) {
      reindex();
      started = true;
      document.body.classList.add('mr-on');
      layout();
      pos = pos || {};
      var target = 0;
      if (pos.anchor && elementById(pos.anchor)) {
        target = columnOfElement(elementById(pos.anchor));
        show(target);
        anchor = total ? firstOffsetOfPage(page) : 0;
      } else if (pos.last) {
        show(pages - 1);
        anchor = total ? firstOffsetOfPage(page) : 0;
      } else {
        anchor = Math.max(0, Math.min(total ? total - 1 : 0, pos.offset || 0));
        var c = total ? charColumn(anchor) : 0;
        show(c === null ? 0 : c);
      }
      report('ready');
    },
    next: function () { return MR.goPage(page + 1); },
    prev: function () { return MR.goPage(page - 1); },
    goPage: function (p) {
      if (p < 0 || p >= pages) return false;
      show(p);
      anchor = total ? firstOffsetOfPage(page) : 0;
      report();
      return true;
    },
    goOffset: function (off) {
      anchor = Math.max(0, Math.min(total - 1, off));
      var c = total ? charColumn(anchor) : 0;
      show(c === null ? 0 : c);
      report();
    },
    goAnchor: function (id) {
      var el = elementById(id);
      if (!el) return false;
      show(columnOfElement(el));
      anchor = total ? firstOffsetOfPage(page) : 0;
      report();
      return true;
    },
    setStyle: function (css, fonts) {
      if (fonts !== undefined && fonts !== null) document.getElementById('mr-fonts').textContent = fonts;
      document.getElementById('mr-user').textContent = css;
      var ready = document.fonts && document.fonts.ready;
      relayout();
      if (ready) ready.then(relayout);
    },
    setMarks: function (m) {
      marks = { highlights: m.highlights || [], search: m.search || null, tts: m.tts || null };
      drawMarks();
      if (started) { layout(); show(page); }
    },
    clearSelection: function () { window.getSelection().removeAllRanges(); },
    /** Sentences from a position to the end of the chapter, for text to speech. Note numbers and the notes themselves are left out. */
    sentences: function (from) {
      var out = [], buf = '', map = [], block = null, quiet = silentParts();
      function flush() {
        speechCuts(buf).forEach(function (c) { out.push({ s: map[c[0]], e: map[c[1] - 1] + 1, t: buf.slice(c[0], c[1]) }); });
        buf = ''; map = [];
      }
      for (var i = nodes.length ? nodeAt(from) : 0; i < nodes.length; i++) {
        var e = nodes[i];
        if (quiet.some(function (q) { return q.contains(e.n); })) continue;
        var b = e.n.parentElement.closest('p,div,li,h1,h2,h3,h4,h5,h6,blockquote,td,dt,dd,pre,section');
        if (b !== block) { flush(); block = b; }
        var clean = e.n.data.replace(SKIP, '');
        for (var k = Math.max(0, from - e.start); k < clean.length; k++) { buf += /\s/.test(clean[k]) ? ' ' : clean[k]; map.push(e.start + k); }
      }
      flush();
      return out;
    },
    state: function () { return { page: page, pages: pages, offset: anchor, chars: total }; },
    text: function () { return nodes.map(function (e) { return e.n.data.replace(SKIP, ''); }).join(''); }
  };

  // ---------- note references ----------
  /** How the link looks on the page; the engine (notes.js, Footnotes.kt) decides with it whether it is a note. */
  function noteHint(a) {
    var type = (a.getAttribute('epub:type') || '') + ' ' + (a.getAttribute('role') || '') + ' ' + (a.getAttribute('class') || '');
    var block = a.parentElement.closest('p,div,li,h1,h2,h3,h4,h5,h6,blockquote,td,dt,dd,pre,section,aside') || flow;
    var r = document.createRange();
    r.setStart(block, 0); r.setEndBefore(a);
    return {
      ref: /noteref|footnote-?ref|fnref|footnote-?anchor/i.test(type), sup: raised(a), label: a.textContent.replace(SKIP, '').trim().slice(0, 40),
      leading: !r.toString().replace(SKIP, '').trim(), inNote: !!a.closest('[data-mr~="footnote"]')
    };
  }
  function raised(a) {
    if (a.closest('sup') || a.querySelector('sup') || /^[\u00B9\u00B2\u00B3\u2070-\u2079]+$/.test(a.textContent.trim())) return true;
    var list = [a].concat(Array.prototype.slice.call(a.querySelectorAll('*'), 0, 6));
    if (a.parentElement !== flow && a.parentElement.textContent.trim() === a.textContent.trim()) list.push(a.parentElement);
    return list.some(function (e) { var v = getComputedStyle(e).verticalAlign; return v === 'super' || v === 'top' || v === 'text-top' || parseFloat(v) > 0; });
  }
  /** A raised number is smaller than a fingertip: a touch right beside it counts as well. */
  function noteNear(x, y) {
    var spots = [[0, -10], [0, 10], [-10, 0], [10, 0], [-8, -8], [8, -8], [-8, 8], [8, 8], [0, 16], [0, -16], [-16, 0], [16, 0]];
    for (var i = 0; i < spots.length; i++) {
      var e = document.elementFromPoint(x + spots[i][0], y + spots[i][1]);
      var a = e && e.closest && e.closest('a[href]');
      if (a && a.textContent.replace(SKIP, '').trim().length <= 6 && (raised(a) || noteHint(a).ref)) return a;
    }
    return null;
  }

  /** What is not read aloud: note numbers in the text, and notes that stand in the same chapter. */
  function silentParts() {
    var BLOCKS = 'p,div,li,blockquote,td,dt,dd,section,aside', out = [];
    flow.querySelectorAll(BLOCKS + ',ol,ul').forEach(function (e) {
      if (namedNote(e.getAttribute('epub:type') || '', e.getAttribute('role') || '', e.getAttribute('class') || '', e.id)) out.push(e);
    });
    flow.querySelectorAll('a[href*="#"]').forEach(function (a) {
      var mark = noteMark(a.textContent);
      if (!mark) return;
      var href = a.getAttribute('href'), id = href.slice(href.indexOf('#') + 1);
      try { id = decodeURIComponent(id); } catch (x) { /* as written */ }
      var target = id && elementById(id), note = target && target.closest(BLOCKS);
      var found = note && !note.contains(a) && (a.compareDocumentPosition(note) & 4) && startsWithMark(note.textContent, mark);
      var hint = noteHint(a), r = document.createRange();
      r.setStart(a.parentElement.closest(BLOCKS + ',h1,h2,h3,h4,h5,h6') || flow, 0); r.setEndBefore(a);
      if (!(hint.ref || hint.sup || (found && !hint.leading) || besideWord(a.textContent, r.toString()))) return;
      var sup = a.closest('sup');
      out.push(sup && noteMark(sup.textContent) ? sup : a);
      if (found) out.push(note);
    });
    return out;
  }

  // ---------- spoken text (the same lines in reader.js of both apps and in desktop/src/engine/spoken.js; SpokenText.kt for PDFs on Android) ----------
  var TITLES = ' Dr Prof Doç Yrd Öğr Av Hz Sn St Mr Mrs Ms Sr Sra Srta Dra Gen Alb Yzb Bnb Tğm Müh Mim Uzm Mah Cad Sok Apt Ltd Alm İng Fr Osm Bkz bkz Bk bk Krş krş Çev çev Haz haz Ed ed Örn örn Dn dn cf ';
  var NUMBERED = ' No no Nr nr Vol vol Fig fig pp ss sf ';
  /** Is a full stop behind [word] part of the word? [next] is the first character of what follows. */
  function shortened(word, next) {
    var digit = /\d/.test(next);
    if (/^[A-Za-zÇĞİÖŞÜçğıöşüÂÎÛâîû](\.[A-Za-zÇĞİÖŞÜçğıöşüÂÎÛâîû])*$/.test(word)) return true;   // A. Hamdi, s. 12, M.Ö. 300
    if (/^[IVX]+$/.test(word) || /^\d{1,2}$/.test(word)) return !digit;                           // II. Abdülhamid, 3. Selim
    return TITLES.indexOf(' ' + word + ' ') >= 0 || (digit && NUMBERED.indexOf(' ' + word + ' ') >= 0);
  }
  /** The sentences of a paragraph as [start, end] pairs. Abbreviations, ordinals and initials do not end a sentence; closing quotes belong to it. */
  function speechCuts(text) {
    var out = [], start = 0, n = text.length, MAX = 600;
    function add(end) {
      while (start < end && /\s/.test(text[start])) start++;
      while (end - start > MAX) { var c = text.lastIndexOf(' ', start + MAX); if (c <= start) c = start + MAX; out.push([start, c]); start = c; while (start < end && /\s/.test(text[start])) start++; }
      var e = end; while (e > start && /\s/.test(text[e - 1])) e--;
      if (e > start) out.push([start, e]);
      start = end;
    }
    for (var i = 0; i < n; i++) {
      if (!/[.!?…]/.test(text[i])) continue;
      var k = i + 1;
      while (k < n && /[.!?…”"’')\]»›]/.test(text[k])) k++;
      if (k < n && !/\s/.test(text[k])) { i = k - 1; continue; }
      var m = k;
      while (m < n && /[\s“"‘'(\[«‹—–\-]/.test(text[m])) m++;
      var next = m < n ? text[m] : '';
      var goesOn = next !== '' && next === next.toLowerCase() && next !== next.toUpperCase();
      if (!goesOn && next && k === i + 1 && text[i] === '.') {
        var w = i; while (w > start && !/\s/.test(text[w - 1])) w--;
        while (/[“"‘'(\[«‹—–\-]/.test(text[w])) w++;
        goesOn = shortened(text.slice(w, i), next);
      }
      if (!goesOn) add(k);
      i = k - 1;
    }
    add(n);
    return out;
  }
  /** "3", "[3]", "(12)", "*": the text of a link to a note. Returns the bare mark, or ''. */
  function noteMark(label) {
    var m = /^[\[({]?\s*(\d{1,4}|[*∗†‡§]{1,4}|[¹²³⁰⁴-⁹]{1,4})\s*[\])}]?$/.exec(label.replace(/[\u00AD\u200B\u2060\uFEFF\r]/g, '').trim());
    return m ? m[1].replace(/[¹²³⁰⁴-⁹]/g, function (c) { return '⁰¹²³⁴⁵⁶⁷⁸⁹'.indexOf(c); }) : '';
  }
  /** A link that reads like a note number without being raised: [5], *, or a figure that touches the word in front of it. [front] is the text before it in the paragraph. */
  function besideWord(label, front) {
    return front.trim() !== '' && (/^\s*[\[({*∗†‡§]/.test(label) || /[^\s\u00A0(\[«“"‘–—\-\/]$/.test(front));
  }
  /** Does the text of a note begin with its mark? */
  function startsWithMark(text, mark) {
    var t = text.replace(/^[\s\u00A0\[({]+/, '');
    return t.slice(0, mark.length) === mark && !/\d/.test(t.charAt(mark.length)) && t.length < 4000;
  }
  /** Notes printed inside the chapter, by what the book calls them. */
  function namedNote(type, role, cls, id) {
    return (' ' + type + ' ' + role.replace(/doc-/g, '') + ' ' + cls + ' ').toLowerCase().split(/\s+/).some(function (x) { return /^(footnotes?|rearnotes?|dipnot(lar)?)$/.test(x); }) || /^_?ftn\d+$/.test(id);
  }
  // ---------- end of spoken text ----------

  // ---------- input ----------
  function hasSelection() { var s = window.getSelection(); return s && !s.isCollapsed && String(s).trim().length > 0; }
  var down = null, hadSelection = false, touched = false;
  document.addEventListener('touchstart', function (ev) {
    hadSelection = hasSelection();
    touched = true;
    down = ev.touches.length === 1 ? { x: ev.touches[0].clientX, y: ev.touches[0].clientY, t: Date.now() } : null;
  }, { passive: true });
  document.addEventListener('touchend', function (ev) {
    if (!down || hadSelection || hasSelection()) return;
    var t = ev.changedTouches[0];
    var dx = t.clientX - down.x, dy = t.clientY - down.y;
    if (Math.abs(dx) > 40 && Math.abs(dx) > Math.abs(dy) * 1.4 && Date.now() - down.t < 900) emit('swipe', { dir: dx < 0 ? 1 : -1 });
    down = null;
  }, { passive: true });

  document.addEventListener('click', function (ev) {
    // the second click of a double click is not a tap; the host drops the page turn the first click started
    if (ev.detail > 1) { emit('dbltap', {}); return; }
    if (hadSelection) { hadSelection = false; MR.clearSelection(); return; }
    if (hasSelection()) return;
    var el = ev.target.nodeType === 1 ? ev.target : ev.target.parentElement;
    var a = el && el.closest('a');
    if (touched && !(a && a.getAttribute('href')) && !(el && el.closest('mr-h.mr-hl'))) a = noteNear(ev.clientX, ev.clientY) || a;
    var href = a && (a.getAttribute('href') || a.getAttribute('xlink:href'));
    if (href) {
      ev.preventDefault();
      var external = /^[a-zA-Z][a-zA-Z0-9+.\-]*:/.test(href);
      a.setAttribute('data-mr-visited', '1');
      emit('link', { href: href, external: external, hint: external ? null : noteHint(a) });
      return;
    }
    var mark = el && el.closest('mr-h.mr-hl');
    if (mark) { emit('highlight', { id: Number(mark.getAttribute('data-id')) }); return; }
    // the second click of a double click is not a tap; the host drops the page turn the first click started
    var w = el && el.closest('[data-pd]');
    if (w) { emit('word', { ids: w.getAttribute('data-pd'), text: w.textContent.replace(SKIP, ''), original: w.getAttribute('data-t') }); return; }
    emit('tap', { x: ev.clientX / window.innerWidth, y: ev.clientY / window.innerHeight });
  });

  var selTimer = null, selOpen = false;
  document.addEventListener('selectionchange', function () {
    clearTimeout(selTimer);
    selTimer = setTimeout(function () {
      if (!hasSelection()) { if (selOpen) { selOpen = false; emit('selectionClear'); } return; }
      var s = window.getSelection(), r = s.getRangeAt(0);
      if (!flow.contains(r.commonAncestorContainer)) return;
      var box = r.getBoundingClientRect();
      selOpen = true;
      emit('selection', {
        text: String(s).replace(SKIP, ''),
        start: offsetOf(r.startContainer, r.startOffset),
        end: offsetOf(r.endContainer, r.endOffset),
        top: box.top / window.innerHeight, bottom: box.bottom / window.innerHeight
      });
    }, 250);
  });

  var resizeTimer = null;
  window.addEventListener('resize', function () { clearTimeout(resizeTimer); resizeTimer = setTimeout(relayout, 80); });

  // Start once images and fonts are in, so that page boundaries are final.
  var announced = false;
  function loaded() {
    if (announced) return;
    announced = true;
    (document.fonts ? document.fonts.ready : Promise.resolve()).then(function () { emit('loaded'); });
  }
  if (document.readyState === 'complete') loaded();
  else { window.addEventListener('load', loaded); setTimeout(loaded, 4000); }
})();
