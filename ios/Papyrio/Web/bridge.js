/* iPhone bridge: events of reader.js go to Swift. */
(function () {
  window.OkurBridge = { onEvent: function (json) { window.webkit.messageHandlers.okur.postMessage(json); } };
  // Safari only sends clicks on plain text to handlers that sit on an ancestor below the body
  document.getElementById('mr-view').addEventListener('click', function () {});
})();
