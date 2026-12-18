/* Desktop bridge: events of reader.js go to the reader window that hosts this page; keys and trackpad swipes too. */
(function () {
  window.OkurBridge = { onEvent: function (json) { try { window.parent.__okur(json, window); } catch (e) {} } };
  document.addEventListener('keydown', function (e) {
    try { if (window.parent.__okurKey(e, window)) e.preventDefault(); } catch (x) {}
  });
  document.addEventListener('wheel', function (e) {
    try { window.parent.__okurWheel(e, window); } catch (x) {}
  }, { passive: true });
  document.addEventListener('contextmenu', function (e) {
    try { window.parent.__okurContext(e, window); } catch (x) {}
  });
})();
