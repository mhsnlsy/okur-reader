'use strict';
// All three wordings stand side by side in the code. The iPhone app sets PAPYRIO_LANG before the scripts run; the Mac app does the same from the system language.
const lang = globalThis.PAPYRIO_LANG || 'tr', turkish = lang === 'tr';
const T = (tr, en, es) => (turkish ? tr : lang === 'es' ? es : en);
const plural = (n, one, many = one + 's') => `${n} ${n === 1 ? one : many}`;
module.exports = { T, plural, turkish };
