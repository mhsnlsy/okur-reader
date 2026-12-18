'use strict';
// Turkish syllabification is regular, so soft hyphens can be placed without a dictionary.
const VOWELS = 'aeıioöuüâîûAEIİOÖUÜÂÎÛ';
const SOFT = '­';

function word(w) {
  if (w.length < 5) return w;
  const vowels = [];
  for (let i = 0; i < w.length; i++) if (VOWELS.includes(w[i])) vowels.push(i);
  if (vowels.length < 2) return w;
  const cuts = new Set();
  for (let i = 1; i < vowels.length; i++) {
    const a = vowels[i - 1], b = vowels[i];
    const cut = b - a === 1 ? b : b - 1;
    if (cut >= 2 && w.length - cut >= 2) cuts.add(cut);
  }
  if (!cuts.size) return w;
  let out = '';
  for (let i = 0; i < w.length; i++) { if (cuts.has(i)) out += SOFT; out += w[i]; }
  return out;
}
function text(t) { return t.replace(/\p{L}{5,}/gu, word); }

module.exports = { SOFT, word, text };
