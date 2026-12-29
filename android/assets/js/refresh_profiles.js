(function () {
  // 按 UID 批量刷新粉丝资料：在已登录的抖音页面内请求
  //   /aweme/v1/web/user/profile/other/?...&user_id=<uid>
  // 拿到最新 昵称 / 抖音号 / 头像 / sec_uid，供「导入后刷新」「导出前刷新」「刷新资料」使用。
  // 独立于 hook.js 的 window.__qg，命名空间为 window.__rf。
  if (window.__rf && window.__rf.__installed) return;

  var R = window.__rf = {
    __installed: true,
    running: false,
    finished: false,
    total: 0,
    done: 0,
    ok: 0,
    fail: 0,
    out: {}
  };

  function pickAvatar(x) {
    try {
      var th = x.avatar_thumb || x.avatar_168x168 || x.avatar_medium || x.avatar_larger || null;
      if (th && Array.isArray(th.url_list) && th.url_list.length) {
        var u = String(th.url_list[0] || '');
        if (/^https?:\/\//.test(u)) return u;
      }
    } catch (e) {}
    return '';
  }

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

  /** 开始刷新。list 可为 [{uid}] 数组或 JSON 字符串。返回 'started' / 'empty' / 'busy' */
  R.start = function (list) {
    if (R.running) return 'busy';
    var arr = [];
    try { arr = typeof list === 'string' ? JSON.parse(list) : (list || []); } catch (e) { arr = []; }
    if (!Array.isArray(arr)) arr = [];
    R.running = true;
    R.finished = false;
    R.total = arr.length;
    R.done = 0;
    R.ok = 0;
    R.fail = 0;
    R.out = {};
    if (!arr.length) {
      R.running = false;
      R.finished = true;
      return 'empty';
    }
    (function next(i) {
      if (i >= arr.length) {
        R.running = false;
        R.finished = true;
        return;
      }
      var item = arr[i] || {};
      var uid = String(item.uid || '');
      if (!uid) {
        R.done++;
        R.fail++;
        setTimeout(function () { next(i + 1); }, 20);
        return;
      }
      fetchOne(uid).then(function (x) {
        if (x && (x.nickname || x.unique_id || x.sec_uid)) {
          var uniqRaw = x.unique_id;
          var uniq = '';
          if (uniqRaw !== undefined && uniqRaw !== null && String(uniqRaw) !== '' && String(uniqRaw) !== '0') {
            uniq = String(uniqRaw);
          } else if (x.short_id !== undefined && x.short_id !== null && String(x.short_id) !== '' && String(x.short_id) !== '0') {
            uniq = String(x.short_id);
          }
          R.out[uid] = {
            nickname: String(x.nickname || ''),
            uniqueId: uniq,
            secUid: String(x.sec_uid || ''),
            avatar: pickAvatar(x)
          };
          R.ok++;
        } else {
          R.fail++;
        }
        R.done++;
        setTimeout(function () { next(i + 1); }, 150);
      });
    })(0);
    return 'started';
  };

  R.state = function () {
    return JSON.stringify({
      running: R.running, finished: R.finished, total: R.total,
      done: R.done, ok: R.ok, fail: R.fail
    });
  };

  R.result = function () {
    return JSON.stringify(R.out || {});
  };
})();
