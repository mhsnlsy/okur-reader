'use strict';
// The two ways to reach Swift: `sync` blocks (window.prompt is the only synchronous channel of a WKWebView), `ask` returns a promise.
function sync(op, args) {
  const raw = window.prompt('papyrio:' + JSON.stringify(Object.assign({ op }, args)));
  if (raw === null || raw === undefined) throw new Error('native call failed: ' + op);
  const r = JSON.parse(raw);
  if (r.error) { const e = new Error(r.error); if (r.code) e.code = r.code; throw e; }
  return r.value;
}
async function ask(op, args) {
  const raw = await window.webkit.messageHandlers.papyrio.postMessage(JSON.stringify(Object.assign({ op }, args)));
  const r = JSON.parse(raw);
  if (r.error) throw new Error(r.error);
  return r.value;
}
module.exports = { sync, ask };
