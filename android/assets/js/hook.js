(function () {
  var Q = window.__qg;
  if (Q && Q.__installed) return;
  Q = window.__qg = { __installed: true, fans: {}, count: 0, hidden: 0, hasMore: true, ended: false, total: null, hits: 0, urls: [] };

  Q.__note = function (u) {
    try {
      u = String(u || '');
      if (!/follow|fans|relation/i.test(u)) return;
      Q.urls.push(u.replace(/^https?:\/\/[^/]+/, '').slice(0, 110));
      if (Q.urls.length > 14) Q.urls.shift();
    } catch (e) {}
  };

  Q.__recount = function () {
    var all = 0, hid = 0;
    for (var k in Q.fans) {
      if (!Object.prototype.hasOwnProperty.call(Q.fans, k)) continue;
      all++;
      if (Q.fans[k].hidden) hid++;
    }
    Q.count = all;
    Q.hidden = hid;
  };

  /**
   * 加入一位粉丝。以 uid 为主键（可见粉丝与平台隐藏粉丝共用同一个 uid 空间）：
   * - hidden=true：来自响应 store_page.sink_risk_uids 的「被平台下沉、不公开展示」的粉丝（只有 uid）
   * - hidden=false：来自 followers 数组的公开粉丝
   * 同一账号若同时出现/状态切换，可见信息优先并取消 hidden 标记。
   */
  Q.__toFan = function (u, hidden) {
    if (!u || typeof u !== 'object') return null;
    var s = u.sec_uid || u.secUid || u.sec_user_id || '';
    var uid = (u.uid !== undefined && u.uid !== null) ? String(u.uid)
      : ((u.user_id !== undefined && u.user_id !== null) ? String(u.user_id) : '');
    if (!s && !uid) return null;
    var key = uid ? ('u:' + uid) : ('s:' + s);
    var cur = Q.fans[key];
    if (cur) {
      if (!hidden) {
        if (s) cur.secUid = String(s);
        var nn = u.nickname || u.nick_name || '';
        if (nn) cur.nickname = String(nn);
        var un = u.unique_id || u.uniqueId || u.short_id || u.shortId || '';
        if (un) cur.uniqueId = String(un);
        var av0 = Q.__avatar(u);
        if (av0) cur.avatar = av0;
        cur.hidden = false;
      }
      return null;
    }
    var uniq = u.unique_id || u.uniqueId || u.short_id || u.shortId || '';
    Q.fans[key] = {
      secUid: String(s),
      uid: uid,
      nickname: String(u.nickname || u.nick_name || ''),
      uniqueId: String(uniq),
      avatar: hidden ? '' : Q.__avatar(u),
      hidden: !!hidden
    };
    return key;
  };

  /** 头像 URL：avatar_thumb.url_list[0]（缺省依次尝试其它尺寸） */
  Q.__avatar = function (u) {
    try {
      var th = u.avatar_thumb || u.avatar_168x168 || u.avatar_medium || u.avatar_larger || null;
      if (th && Array.isArray(th.url_list) && th.url_list.length) {
        var url = String(th.url_list[0] || '');
        if (/^https?:\/\//.test(url)) return url;
      }
    } catch (e) {}
    return '';
  };

  /**
   * 抖音接口把一批粉丝标为「下沉风险」不放进 followers 数组（列表里看不到、total 仍计入），
   * 只把 uid 放在 store_page.sink_risk_uids 里。这些 uid 可能超过 JS 安全整数，必须从响应原文按文本提取。
   */
  Q.__sink = function (rawText) {
    var t = String(rawText || '');
    var pos = t.indexOf('sink_risk_uids');
    if (pos < 0) return;
    var a = t.indexOf('[', pos);
    if (a < 0) return;
    var b = t.indexOf(']', a);
    if (b < 0 || b - a > 20000) return;
    var seg = t.slice(a + 1, b);
    if (!/^[0-9,\s]+$/.test(seg)) return;
    var parts = seg.split(',');
    for (var i = 0; i < parts.length; i++) {
      var uid = parts[i].replace(/[^0-9]/g, '');
      if (uid.length >= 5) Q.__toFan({ uid: uid }, true);
    }
  };

  Q.__handle = function (j, rawText) {
    if (!j || typeof j !== 'object') return;
    try {
      if (j.has_more !== undefined && j.has_more !== null) {
        Q.hasMore = (j.has_more === 1 || j.has_more === true || j.has_more === '1');
        if (!Q.hasMore) Q.ended = true; // 列表已到最后一页（“暂时没有更多了”）
      }
      // total 是平台口径的粉丝总数（含被隐藏的粉丝）；注意首页那次 source_type=2 的请求 total=0 不能覆盖它
      if (j.total !== undefined && j.total !== null) {
        var tt = Number(j.total) || 0;
        if (tt > 0) Q.total = tt;
      }
      var arr = null;
      var keys = ['followers', 'follower_list', 'follow_list', 'users', 'user_list', 'list', 'data', 'items', 'result'];
      for (var i = 0; i < keys.length && !arr; i++) {
        if (Array.isArray(j[keys[i]])) arr = j[keys[i]];
      }
      if (arr) {
        for (var k = 0; k < arr.length; k++) Q.__toFan(arr[k], false);
      }
      Q.__sink(rawText);
      Q.__recount();
    } catch (e) {}
  };

  Q.__isFollowerList = function (u) {
    u = String(u || '');
    if (u.indexOf('follower') < 0 && u.indexOf('fans') < 0) return false;
    if (u.indexOf('following') >= 0) return false;
    if (u.indexOf('list') < 0) return false;
    return true;
  };

  try {
    var XO = XMLHttpRequest.prototype.open;
    var XS = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.open = function (m, u) {
      try { this.__qg_url = String(u || ''); } catch (e) {}
      return XO.apply(this, arguments);
    };
    XMLHttpRequest.prototype.send = function () {
      try {
        var xhr = this;
        xhr.addEventListener('load', function () {
          try {
            var u = String(xhr.__qg_url || '');
            Q.__note(u);
            if (Q.__isFollowerList(u)) {
              var raw = '';
              var j = null;
              try { raw = xhr.responseText; } catch (e1) { raw = ''; }
              try { j = raw ? JSON.parse(raw) : (xhr.response || null); } catch (e2) { j = null; }
              if (j && typeof j === 'object') {
                Q.hits++;
                Q.__handle(j, raw);
              }
            }
          } catch (e) {}
        });
      } catch (e) {}
      return XS.apply(this, arguments);
    };
  } catch (e) {}

  try {
    if (window.fetch) {
      var OF = window.fetch;
      window.fetch = function (input, init) {
        var url = '';
        try { url = (typeof input === 'string') ? input : ((input && input.url) || ''); } catch (e) {}
        var p = OF.apply(this, arguments);
        try {
          Q.__note(url);
          if (Q.__isFollowerList(url)) {
            p.then(function (res) {
              try {
                res.clone().text().then(function (t) {
                  try {
                    var j = JSON.parse(t);
                    Q.hits++;
                    Q.__handle(j, t);
                  } catch (e) {}
                }).catch(function () {});
              } catch (e) {}
            }).catch(function () {});
          }
        } catch (e) {}
        return p;
      };
    }
  } catch (e) {}

  Q.snapshot = function () {
    var out = [];
    for (var k in Q.fans) {
      if (Object.prototype.hasOwnProperty.call(Q.fans, k)) out.push(Q.fans[k]);
    }
    return JSON.stringify({
      count: Q.count, hidden: Q.hidden || 0, hasMore: Q.hasMore, ended: !!Q.ended, total: Q.total,
      hits: Q.hits || 0, urls: Q.urls || [], fans: out
    });
  };
})();
