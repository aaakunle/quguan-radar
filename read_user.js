(function () {
  var o = { href: location.href, nickname: '', uniqueId: '', secUid: '' };
  try {
    var i, k;
    var sels = ['[data-e2e="user-name"]', 'h1', '[class*="nickname"]', '[class*="user-name"]'];
    for (k = 0; k < sels.length && !o.nickname; k++) {
      var els = document.querySelectorAll(sels[k]);
      for (i = 0; i < els.length && i < 5; i++) {
        var t = (els[i].innerText || '').trim();
        if (t && t.length <= 24 && t.indexOf('\n') < 0) { o.nickname = t; break; }
      }
    }
    var m = location.href.match(/\/user\/([A-Za-z0-9_\-.]+)/);
    if (m) o.secUid = m[1];
    var body = (document.body ? document.body.innerText : '').slice(0, 5000);
    var idx = body.indexOf('抖音号');
    if (idx >= 0) {
      var mm = body.slice(idx, idx + 48).match(/抖音号[:：]?\s*([A-Za-z0-9_.\-]+)/);
      if (mm) o.uniqueId = mm[1];
    }
  } catch (e) {}
  return JSON.stringify(o);
})();
