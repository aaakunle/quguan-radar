(function () {
  try {
    var nodes = document.querySelectorAll('button, a, div[role="button"], div, span, p');
    for (var i = 0; i < nodes.length; i++) {
      var el = nodes[i];
      if (el.children && el.children.length > 2) continue;
      var t = (el.textContent || '').replace(/\s+/g, '');
      if (t !== '登录' && t !== '立即登录' && t !== '登录/注册') continue;
      var r = el.getBoundingClientRect();
      if (r.width > 0 && r.width < 220 && r.height > 0 && r.height < 80) { el.click(); return '1'; }
    }
  } catch (e) {}
  return '0';
})();
