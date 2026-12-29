(function () {
  var out = [];
  var seen = {};
  try {
    var as = document.querySelectorAll('a[href*="/user/"]');
    for (var i = 0; i < as.length; i++) {
      var a = as[i];
      var href = a.getAttribute('href') || '';
      var m = href.match(/\/user\/([A-Za-z0-9_\-.]+)/);
      if (!m) continue;
      var sec = m[1];
      if (sec.indexOf('MS4wLjAB') !== 0 || seen[sec]) continue;
      seen[sec] = 1;

      var txt = (a.innerText || a.textContent || '').replace(/\s+/g, ' ').trim();
      var nickname = txt;
      var uniqueId = '';
      var idx = txt.indexOf('抖音号');
      if (idx >= 0) {
        nickname = txt.slice(0, idx).trim();
        var mm = txt.slice(idx, idx + 40).match(/抖音号[:：]?\s*([A-Za-z0-9_.\-]+)/);
        if (mm) uniqueId = mm[1];
      }
      if (!nickname) nickname = a.getAttribute('aria-label') || '';
      out.push({ secUid: sec, uid: '', nickname: nickname, uniqueId: uniqueId });
    }
  } catch (e) {}
  return JSON.stringify(out);
})();
