(function () {
  var Q = window.__qg;
  if (!Q || Q.__rh) return;

  var st = Q.__rh = { running: false, finished: false, total: 0, done: 0, ok: 0, fail: 0 };

  Q.rhState = function () {
    return { running: st.running, finished: st.finished, total: st.total, done: st.done, ok: st.ok, fail: st.fail };
  };

  function pickAvatar(x) {
    try {
      var th = x.avatar_thumb || x.avatar_168x168 || x.avatar_medium || x.avatar_larger;
      if (th && th.url_list && th.url_list.length) return String(th.url_list[0] || '');
    } catch (e) {}
    return '';
  }

  /** 合并上次快照中已补全的隐藏账号资料，避免每次同步重复请求 */
  Q.__rhMerge = function (known) {
    if (!known || !known.length) return;
    for (var i = 0; i < known.length; i++) {
      var k = known[i];
      if (!k || !k.uid) continue;
      var f = Q.fans['u:' + String(k.uid)];
      if (!f || !f.hidden || f.nickname) continue;
      if (k.nickname) f.nickname = String(k.nickname);
      if (k.uniqueId) f.uniqueId = String(k.uniqueId);
      if (k.secUid) f.secUid = String(k.secUid);
      if (k.avatar) f.avatar = String(k.avatar);
      if (f.nickname) f.resolved = true;
    }
  };

  function fetchOne(uid) {
    return new Promise(function (resolve) {
      var ctrl = null, tm = null;
      try { ctrl = new AbortController(); } catch (e) {}
      if (ctrl) tm = setTimeout(function () { try { ctrl.abort(); } catch (e) {} }, 8000);
      var url = '/aweme/v1/web/user/profile/other/?device_platform=webapp&aid=6383&channel=channel_pc_web'
        + '&user_id=' + encodeURIComponent(uid) + '&source=channel_pc_web';
      var opt = { credentials: 'include' };
      if (ctrl) opt.signal = ctrl.signal;
      fetch(url, opt).then(function (r) { return r.text(); }).then(function (t) {
        if (tm) clearTimeout(tm);
        var j = null;
        try { j = JSON.parse(t); } catch (e) {}
        resolve(j && j.user ? j.user : null);
      }).catch(function () {
        if (tm) clearTimeout(tm);
        resolve(null);
      });
    });
  }

  /**
   * 依次为「平台隐藏、只有 uid」的粉丝调用页面同源资料接口补全：
   *   /aweme/v1/web/user/profile/other/?...&user_id=<uid>
   * 成功则写入 nickname / uniqueId / secUid / avatar / resolved=true；
   * 失败（账号已注销、被封禁、接口报错等）保持原样，下次同步再尝试。
   */
  Q.resolveHidden = function (knownJson) {
    if (st.running) return;
    var known = null;
    try { known = typeof knownJson === 'string' ? JSON.parse(knownJson) : knownJson; } catch (e) {}
    Q.__rhMerge(known);

    var keys = [];
    for (var k in Q.fans) {
      if (!Object.prototype.hasOwnProperty.call(Q.fans, k)) continue;
      var f = Q.fans[k];
      if (f && f.hidden && f.uid && !f.nickname && !f.resolved) keys.push(k);
    }
    st.running = true;
    st.finished = false;
    st.total = keys.length;
    st.done = 0;
    st.ok = 0;
    st.fail = 0;
    if (!keys.length) {
      st.running = false;
      st.finished = true;
      return;
    }

    (function next(i) {
      if (i >= keys.length) {
        st.running = false;
        st.finished = true;
        if (Q.__recount) Q.__recount();
        return;
      }
      var f = Q.fans[keys[i]];
      if (!f) {
        st.done++;
        setTimeout(function () { next(i + 1); }, 30);
        return;
      }
      fetchOne(String(f.uid)).then(function (x) {
        if (x && (x.nickname || x.unique_id)) {
          if (x.nickname) f.nickname = String(x.nickname);
          var uniq = x.unique_id || x.short_id || '';
          if (uniq && String(uniq) !== '0') f.uniqueId = String(uniq);
          if (x.sec_uid) f.secUid = String(x.sec_uid);
          var av = pickAvatar(x);
          if (av) f.avatar = av;
          f.resolved = true;
          st.ok++;
        } else {
          st.fail++;
        }
        st.done++;
        setTimeout(function () { next(i + 1); }, 180);
      });
    })(0);
  };
})();
