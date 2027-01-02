'use strict';
// Which text of a chapter is read aloud, and where its sentences end.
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
module.exports = { speechCuts, noteMark, startsWithMark, besideWord, namedNote };
