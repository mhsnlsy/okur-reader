module.exports = async ({ lib: A, sync: sa, app }) => {
  const out = [];
  const ok = (c, m) => out.push((c ? 'PASS ' : 'FAIL ') + m);
  A.state.sync.folder = '/tmp/pulled/xshared-out'; A.state.sync.files = true;
  const res = await sa.run();
  const a = A.state.books[0];
  ok(a.location === '4:9', 'position from phone: ' + a.location);
  ok(a.readingStatus === 'FINISHED', 'status from phone: ' + a.readingStatus);
  ok(A.state.bookmarks.length === 1 && A.state.bookmarks[0].title === 'telefon yer imi', 'bookmarks: ' + JSON.stringify(A.state.bookmarks.map((x) => x.title)));
  ok(A.state.highlights.length === 2 && A.state.highlights.some((h) => h.note === 'telefon notu'), 'highlights from phone: ' + A.state.highlights.length);
  ok(A.state.settings.reader.reader.theme === 'NIGHT', 'theme kept');
  console.log(out.join('\n'), '\n', res.text);
  app.quit();
};
