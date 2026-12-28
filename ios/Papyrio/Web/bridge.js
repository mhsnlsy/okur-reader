/* iPhone bridge: events of reader.js go to Swift. */
(function () {
  window.OkurBridge = { onEvent: function (json) { window.webkit.messageHandlers.okur.postMessage(json); } };
  // Safari only sends clicks on plain text to handlers that sit on an ancestor below the body
  document.getElementById('mr-view').addEventListener('click', function () {});
  // ... and none at all for the margins around the text, so a touch there is passed on as a click by hand
  var at = null, outside = function (t) { return t === document.documentElement || t === document.body; };
  document.addEventListener('touchstart', function (e) { var t = e.touches[0]; at = e.touches.length === 1 && outside(e.target) ? { x: t.clientX, y: t.clientY, t: Date.now() } : null; }, { passive: true });
  document.addEventListener('touchend', function (e) {
    var t = e.changedTouches[0], a = at; at = null;
    if (a && Math.hypot(t.clientX - a.x, t.clientY - a.y) < 10 && Date.now() - a.t < 500) document.body.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, detail: 1, clientX: t.clientX, clientY: t.clientY }));
  }, { passive: true });
  document.addEventListener('click', function (e) { if (e.isTrusted && outside(e.target)) e.stopImmediatePropagation(); }, true);
})();
