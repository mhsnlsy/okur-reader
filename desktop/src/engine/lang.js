'use strict';
// Both wordings stand side by side in the code. The iPhone app sets PAPYRIO_LANG before the scripts run; the Mac app does the same from the system language.
const turkish = (globalThis.PAPYRIO_LANG || 'tr') === 'tr';
const T = (tr, en) => (turkish ? tr : en);
const plural = (n, one, many = one + 's') => `${n} ${n === 1 ? one : many}`;
module.exports = { T, plural, turkish };
