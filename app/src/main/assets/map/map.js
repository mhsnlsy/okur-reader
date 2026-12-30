/* The map of a book. One page for every platform, like reader/reader.js: the app gives it places, it reports touches.
   Map: MapLibre; background: OpenFreeMap (OpenStreetMap data). Events go to OkurBridge.onEvent as JSON. */
(function () {
  'use strict';
  var map = null, ready = false, places = [], selected = null, wantFit = false, colors = {}, failed = false, style = null, whole = false;

  function emit(type, data) {
    var m = data || {}; m.type = type;
    if (window.OkurBridge) window.OkurBridge.onEvent(JSON.stringify(m));
    else if (window.parent !== window && window.parent.__okurMap) window.parent.__okurMap(m);   // the Mac app shows the page in a frame
    else (window.__events = window.__events || []).push(m);
  }
  function features() {
    return { type: 'FeatureCollection', features: places.map(function (p) {
      return { type: 'Feature', id: p.id, geometry: { type: 'Point', coordinates: [p.lon, p.lat] },
        properties: { id: p.id, name: p.name, sure: p.sure ? 1 : 0, rank: -p.count, on: p.id === selected ? 1 : 0 } };
    }) };
  }
  function draw() {
    if (!ready) return;
    var s = map.getSource('book');
    if (s) { s.setData(features()); return; }
    map.addSource('book', { type: 'geojson', data: features() });
    map.addLayer({ id: 'book-dots', type: 'circle', source: 'book', paint: {
      'circle-radius': ['case', ['==', ['get', 'on'], 1], 9, 6],
      // a hollow dot is a place whose spot is only approximate
      'circle-color': ['case', ['==', ['get', 'sure'], 1], colors.accent, colors.paper],
      'circle-stroke-color': ['case', ['==', ['get', 'sure'], 1], colors.paper, colors.accent], 'circle-stroke-width': 2 } });
    // names step aside, and the less important ones wait for a closer look, so they never lie over each other
    map.addLayer({ id: 'book-names', type: 'symbol', source: 'book', layout: {
      'text-field': ['get', 'name'], 'text-font': ['Noto Sans Bold'], 'text-size': 14, 'text-max-width': 9, 'text-padding': 4,
      'text-variable-anchor': ['top', 'bottom', 'left', 'right', 'top-left', 'top-right', 'bottom-left', 'bottom-right'], 'text-radial-offset': 0.8, 'text-justify': 'auto',
      'symbol-sort-key': ['case', ['==', ['get', 'on'], 1], -100000, ['get', 'rank']] },
      paint: { 'text-color': colors.ink, 'text-halo-color': colors.paper, 'text-halo-width': 1.8 } });
  }
  /** The names of the map itself step back, so that the names of the book are read first. */
  function quiet() {
    map.getStyle().layers.forEach(function (l) { if (l.type === 'symbol') { map.setPaintProperty(l.id, 'text-opacity', 0.5); map.setPaintProperty(l.id, 'icon-opacity', 0.5); } });
  }
  function fit(quick) {
    if (!places.length) return;
    // a few far away places must not make the rest unreadable: the view keeps to the region that holds nearly all, unless the whole book is asked for
    var b = new maplibregl.LngLatBounds();
    focus().forEach(function (p) { b.extend([p.lon, p.lat]); });
    map.fitBounds(b, { padding: { top: 60, bottom: 60, left: 50, right: 50 }, maxZoom: 14, duration: quick ? 0 : 500 });
  }
  function focus() {
    if (places.length < 6) return places;
    var best = places, most = 0;
    places.forEach(function (c) {
      var near = places.filter(function (p) { return Math.abs(p.lat - c.lat) < 6 && Math.abs(p.lon - c.lon) < 8; });
      if (near.length > most) { most = near.length; best = near; }
    });
    return !whole && most >= places.length * 0.8 ? best : places;
  }
  function near(point) {
    var r = 18, f = map.queryRenderedFeatures([[point.x - r, point.y - r], [point.x + r, point.y + r]], { layers: ['book-dots', 'book-names'] });
    var best = null, d = 1e9;
    f.forEach(function (x) {
      var q = map.project(x.geometry.coordinates), e = Math.hypot(q.x - point.x, q.y - point.y);
      if (e < d) { d = e; best = x; }
    });
    return best;
  }

  window.PM = {
    init: function (o) {
      colors = o.colors;
      document.documentElement.style.setProperty('--paper', colors.paper);
      document.documentElement.style.setProperty('--accent', colors.accent);
      if (o.warm) document.getElementById('map').className = 'dim';
      style = o.style || 'https://tiles.openfreemap.org/styles/' + (o.dark ? 'dark' : 'positron');
      try {
        map = new maplibregl.Map({ container: 'map', style: style,
          center: [20, 30], zoom: 1, attributionControl: { compact: true }, dragRotate: false, pitchWithRotate: false, fadeDuration: 100 });
      } catch (e) { emit('failed', { why: String(e) }); return; }
      map.touchZoomRotate.disableRotation();
      map.on('style.load', function () { ready = true; failed = false; quiet(); draw(); if (wantFit) { wantFit = false; fit(true); } emit('ready'); });
      map.on('error', function (e) { console.log('map: ' + (e && e.error && e.error.message)); if (!ready && !failed) { failed = true; emit('failed', { why: String(e && e.error && e.error.message) }); } });
      // neither a map nor an error after a while: say so
      setTimeout(function () { if (!ready && !failed) { failed = true; emit('failed', { why: 'timeout' }); } }, 25000);
      map.on('click', function (e) {
        if (!ready || document.body.classList.contains('pick')) return;
        var f = near(e.point);
        emit('place', { id: f ? f.properties.id : 0 });
      });
    },
    places: function (list, refit, all) { places = list; whole = !!all; draw(); if (refit) { if (ready) fit(false); else wantFit = true; } },
    select: function (id, go) {
      selected = id || null; draw();
      var p = go && places.filter(function (x) { return x.id === id; })[0];
      if (p && ready) map.easeTo({ center: [p.lon, p.lat], zoom: Math.max(map.getZoom(), 11), duration: 500, offset: [0, -90] });
    },
    fit: function () { fit(false); },
    pick: function (on, lat, lon) {
      document.body.classList.toggle('pick', !!on);
      if (on && lat != null && ready) map.jumpTo({ center: [lon, lat], zoom: Math.max(map.getZoom(), 13) });
    },
    center: function () { var c = map.getCenter(); return JSON.stringify([c.lat, c.lng]); },
    /** For tests: which names are drawn right now, with their boxes. */
    drawn: function () { return JSON.stringify(ready ? map.queryRenderedFeatures({ layers: ['book-names'] }).map(function (f) { return f.properties.name; }) : []); },
    again: function () { if (!ready && map) { failed = false; map.setStyle(style, { diff: false }); } }
  };
  emit('loaded');
})();
