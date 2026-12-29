(function () {
  try {
    var t = (document.body ? document.body.innerText : '').replace(/\s+/g, ' ').slice(0, 260);
    return JSON.stringify({
      href: location.href,
      title: (document.title || '').slice(0, 60),
      ready: document.readyState,
      users: document.querySelectorAll('a[href*="/user/"]').length,
      qg: !!window.__qg,
      fansBox: !!document.querySelector('[data-e2e="user-fans-container"]'),
      text: t
    });
  } catch (e) {
    return JSON.stringify({ href: '', title: '', ready: '', users: 0, qg: false, fansBox: false, text: '', err: String(e) });
  }
})();
