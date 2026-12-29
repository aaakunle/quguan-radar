(function () {
  var out = { qr: '', expired: false, verify: false, snippet: '' };
  try {
    var sels = ['#douyin_login_comp_scan_code_qrcode img', 'img[aria-label="二维码"]', '[id*="qrcode"] img', '[class*="qrcode"] img', 'img[src^="data:image"]'];
    for (var k = 0; k < sels.length && !out.qr; k++) {
      var els = document.querySelectorAll(sels[k]);
      for (var i = 0; i < els.length && i < 12; i++) {
        var el = els[i];
        var r = el.getBoundingClientRect();
        if (r.width >= 90 && r.height >= 90 && r.width <= 520 && r.height <= 520) {
          var src = el.currentSrc || el.src || el.getAttribute('src') || '';
          if (src.indexOf('data:image') === 0 && src.length > 800) { out.qr = src; break; }
        }
      }
    }
    var t = (document.body ? document.body.innerText : '').slice(0, 3000);
    out.snippet = t.replace(/\s+/g, ' ').slice(0, 100);
    out.expired = /二维码.{0,6}(失效|过期)|已过期/.test(t);
    out.verify = /请完成下列验证|验证后继续|拖动滑块|按住左边按钮|安全验证/.test(t);
  } catch (e) {}
  return JSON.stringify(out);
})();
