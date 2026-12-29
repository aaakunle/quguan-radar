/* ============================================================
   取关雷达 · 前端逻辑（原生 JS，无依赖）
   ============================================================ */
(() => {
  'use strict';

  const $ = (s, el = document) => el.querySelector(s);
  const $$ = (s, el = document) => Array.from(el.querySelectorAll(s));

  const S = {
    mode: 'live',
    login: { status: 'idle', user: null },
    stats: null,
    task: null,
    recent: [],
    lastError: null,
    view: 'home',
    unfollow: { filter: 'all', q: '', items: [], total: 0 },
    fans: { q: '', items: [], shown: 60 },
    qr: { timer: null, status: 'idle' },
    syncTimer: null,
    busy: false,
    toastTimer: null
  };

  /* ------------------------- 基础工具 ------------------------- */

  const esc = (s) =>
    String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

  const safeUrl = (u) => (/^https?:\/\//i.test(u || '') ? u : '');

  const num = (n) => Number(n || 0).toLocaleString('zh-CN');

  function hashName(s) {
    let h = 0;
    const str = String(s || '?');
    for (let i = 0; i < str.length; i++) h = (h * 31 + str.charCodeAt(i)) >>> 0;
    return h;
  }

  function avatarHtml(name, url, extra = '') {
    const g = 'g' + (hashName(name) % 8);
    const ch = esc((String(name || '?').trim()[0] || '?').toUpperCase());
    const img = safeUrl(url) ? `<img src="${esc(url)}" alt="" loading="lazy" onerror="this.remove()">` : '';
    return `<div class="avatar ${g} ${extra}">${ch}${img}</div>`;
  }

  function fmtRel(iso) {
    if (!iso) return '—';
    const t = new Date(iso).getTime();
    if (isNaN(t)) return '—';
    const diff = Date.now() - t;
    if (diff < 0) return '刚刚';
    if (diff < 60e3) return '刚刚';
    if (diff < 3600e3) return Math.max(1, Math.round(diff / 60e3)) + ' 分钟前';
    if (diff < 86400e3) return Math.floor(diff / 3600e3) + ' 小时前';
    if (diff < 7 * 86400e3) return Math.floor(diff / 86400e3) + ' 天前';
    const d = new Date(t);
    return `${d.getMonth() + 1}月${d.getDate()}日`;
  }

  function fmtDateTime(iso) {
    if (!iso) return '—';
    const d = new Date(iso);
    if (isNaN(d.getTime())) return '—';
    const p = (n) => String(n).padStart(2, '0');
    return `${d.getMonth() + 1}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`;
  }

  async function api(path, opts = {}) {
    const res = await fetch('/api' + path, {
      method: opts.method || 'GET',
      headers: opts.body ? { 'Content-Type': 'application/json' } : undefined,
      body: opts.body ? JSON.stringify(opts.body) : undefined,
      cache: 'no-store'
    });
    let data = null;
    try {
      data = await res.json();
    } catch (_) {}
    if (!res.ok || (data && data.ok === false)) {
      const err = new Error((data && data.error) || `请求失败（${res.status}）`);
      err.data = data;
      err.status = res.status;
      throw err;
    }
    return data || {};
  }

  function toast(msg, ms = 2200) {
    const el = $('#toast');
    el.textContent = msg;
    el.classList.add('show');
    clearTimeout(S.toastTimer);
    S.toastTimer = setTimeout(() => el.classList.remove('show'), ms);
  }

  /* ------------------------- 图标 ------------------------- */

  const ICON = {
    star: (on) =>
      `<svg viewBox="0 0 24 24" class="ico" ${on ? 'fill="currentColor"' : ''}><path d="M12 3.6l2.6 5.3 5.8.8-4.2 4.1 1 5.8-5.2-2.7-5.2 2.7 1-5.8L3.6 9.7l5.8-.8L12 3.6z"/></svg>`,
    check: `<svg viewBox="0 0 24 24" class="ico"><path d="M5 12.5l4.5 4.5L19 7.5"/></svg>`,
    refresh: `<svg viewBox="0 0 24 24" class="ico"><path d="M20 12a8 8 0 1 1-2.3-5.6"/><path d="M20 4v4.5h-4.5"/></svg>`,
    arrow: `<svg viewBox="0 0 24 24" class="ico"><path d="M9 5l7 7-7 7"/></svg>`,
    info: `<svg viewBox="0 0 24 24" class="ico"><circle cx="12" cy="12" r="9"/><path d="M12 11v5"/><circle cx="12" cy="7.6" r=".9" fill="currentColor" stroke="none"/></svg>`,
    users: `<svg viewBox="0 0 24 24" class="ico"><circle cx="9" cy="8" r="3.5"/><path d="M2.5 20c0-3.6 2.9-6 6.5-6s6.5 2.4 6.5 6"/><circle cx="17" cy="9" r="2.8"/><path d="M17 14.6c2.5 0 4.5 1.6 4.5 4"/></svg>`,
    userMinus: `<svg viewBox="0 0 24 24" class="ico"><circle cx="9" cy="8" r="3.5"/><path d="M2.5 20c0-3.6 2.9-6 6.5-6 1.2 0 2.3.2 3.2.6"/><path d="M16.5 15.5h5"/></svg>`,
    search: `<svg viewBox="0 0 24 24" class="ico"><circle cx="11" cy="11" r="6.5"/><path d="m16 16 4.5 4.5"/></svg>`,
    checkCircle: `<svg viewBox="0 0 24 24" class="ico"><circle cx="12" cy="12" r="9"/><path d="M8.5 12.3l2.4 2.4 4.6-5"/></svg>`,
    smile: `<svg viewBox="0 0 24 24" class="ico"><circle cx="12" cy="12" r="9"/><path d="M8.5 14.2c.9 1.2 2 1.8 3.5 1.8s2.6-.6 3.5-1.8"/><circle cx="9" cy="10" r=".9" fill="currentColor" stroke="none"/><circle cx="15" cy="10" r=".9" fill="currentColor" stroke="none"/></svg>`,
    radar: `<svg viewBox="0 0 24 24" class="ico"><circle cx="12" cy="12" r="9"/><circle cx="12" cy="12" r="4.5"/><circle cx="12" cy="12" r=".9" fill="currentColor" stroke="none"/><path d="M12 12l6.4-6.4"/></svg>`,
    download: `<svg viewBox="0 0 24 24" class="ico"><path d="M12 3v12m0 0-4-4m4 4 4-4M4 17v2.5A1.5 1.5 0 0 0 5.5 21h13a1.5 1.5 0 0 0 1.5-1.5V17"/></svg>`,
    trash: `<svg viewBox="0 0 24 24" class="ico"><path d="M4 7h16M9 7V4.8h6V7M6.5 7l.8 12.2A1.5 1.5 0 0 0 8.8 20.6h6.4a1.5 1.5 0 0 0 1.5-1.4L17.5 7"/></svg>`,
    logout: `<svg viewBox="0 0 24 24" class="ico"><path d="M10 4H6.5A1.5 1.5 0 0 0 5 5.5v13A1.5 1.5 0 0 0 6.5 20H10"/><path d="M14.5 8l4 4-4 4M18.5 12H9.5"/></svg>`,
    doc: `<svg viewBox="0 0 24 24" class="ico"><path d="M7 3.5h7l4 4V20a.5.5 0 0 1-.5.5h-10A.5.5 0 0 1 7 20V4a.5.5 0 0 1 .5-.5z"/><path d="M14 3.5V8h4.5"/></svg>`
  };

  /* ------------------------- 登录态 ------------------------- */

  function isLoggedIn() {
    return !!(S.login && S.login.status === 'confirmed' && S.login.user);
  }

  /* ------------------------- 顶部 / 全局装饰 ------------------------- */

  function renderChrome() {
    const badge = $('#mode-badge');
    badge.textContent = S.mode === 'demo' ? '演示模式' : '真实模式';
    badge.classList.toggle('demo', S.mode === 'demo');

    const n = S.stats ? S.stats.unfollowUnread : 0;
    const b = $('#badge-unfollow');
    b.hidden = !n;
    b.textContent = n > 99 ? '99+' : String(n);

    $('#home-sub').textContent = S.mode === 'demo' ? '演示模式 · 合成数据体验完整流程' : '抖音粉丝取关追踪';
  }

  /* ------------------------- 首页 ------------------------- */

  function renderTask(task) {
    const pct = task.total ? Math.min(100, Math.round((task.current / task.total) * 100)) : null;
    return `
      <div class="sync-task">
        <div class="sync-task-head">
          <span class="sync-task-msg">${esc(task.message || '同步中…')}</span>
          <span class="sync-task-pct">${pct != null ? pct + '%' : '…'}</span>
        </div>
        <div class="progress ${pct == null ? 'indeterminate' : ''}"><i style="${pct != null ? `width:${pct}%` : ''}"></i></div>
      </div>`;
  }

  function renderHome() {
    const el = $('#home-body');
    const st = S.stats;
    const task = S.task;
    const running = !!(task && task.running);
    let html = '';

    if (!isLoggedIn()) {
      const logging = ['starting', 'waiting', 'scanned'].includes(S.login && S.login.status);
      if (logging) {
        html += `
        <div class="card hero guest">
          <div class="hero-kicker"><span class="dot-live"></span>等待扫码登录</div>
          <h2 class="hero-title">请在弹窗中扫描二维码</h2>
          <p class="hero-desc">已打开抖音登录页面，用抖音 App 扫一扫即可完成登录。</p>
          <button class="btn" data-act="login">重新显示二维码</button>
        </div>`;
      } else {
        html += `
        <div class="card hero guest">
          <div class="hero-kicker"><span class="dot-live"></span>尚未登录抖音</div>
          <h2 class="hero-title">扫码登录，开始追踪取关</h2>
          <p class="hero-desc">通过电脑端的抖音网页版扫码登录，抓取粉丝列表并与上次快照对比，找出悄悄取关你的账号。</p>
          <button class="btn" data-act="login">扫码登录抖音</button>
        </div>`;
      }
    } else {
      const u = S.login.user;
      html += `
      <div class="card hero logged">
        <div class="acct">
          ${avatarHtml(u.nickname || u.uniqueId || '抖', safeUrl(u.avatarUrl), 'lg ring')}
          <div class="acct-meta">
            <div class="acct-name">${esc(u.nickname || '抖音用户')}</div>
            <div class="acct-id">${u.uniqueId ? '抖音号 ' + esc(u.uniqueId) : '已登录'}</div>
          </div>
          <button class="ghost-btn" data-act="logout">退出</button>
        </div>
        <div id="sync-slot">
          ${running ? renderTask(task) : `
          <button class="btn" data-act="sync" id="sync-btn">
            ${ICON.refresh}<span>${st && st.snapshotCount ? '立即同步粉丝' : '抓取第一份粉丝快照'}</span>
          </button>`}
        </div>
        ${!running && task && task.phase === 'error' ? `<div class="sync-error">上次同步失败：${esc(task.error || '未知错误')}</div>` : ''}
      </div>`;
    }

    // 统计
    if (st) {
      const hasSnap = st.snapshotCount > 0;
      html += `
      <div class="stat-grid">
        <div class="stat">
          <div class="stat-label">当前粉丝</div>
          <div class="stat-value">${hasSnap ? num(st.fanCount) : '—'}</div>
          <div class="stat-sub">${st.lastSyncAt ? '同步于 ' + fmtRel(st.lastSyncAt) : '尚未同步'}</div>
        </div>
        <div class="stat hot ${st.unfollowUnread ? '' : 'calm'}">
          <div class="stat-label">待看取关</div>
          <div class="stat-value sm">${st.unfollowUnread}</div>
          <div class="stat-sub">累计取关 ${st.unfollowTotal}</div>
        </div>
      </div>
      <div class="chips">
        <span class="chip">新粉 <b>${st.followTotal}</b></span>
        <span class="chip amber">星标 <b>${st.unfollowStarred}</b></span>
        <span class="chip">快照 <b>${st.snapshotCount}</b> 份</span>
      </div>`;

      if (hasSnap && st.snapshotCount === 1) {
        html += `<div class="notice">${ICON.info}<div>已建立粉丝基线（${num(st.fanCount)} 位）。下次同步后，就能对比出这期间取关的账号。</div></div>`;
      } else if (!hasSnap && isLoggedIn()) {
        html += `<div class="notice">${ICON.info}<div>还没有粉丝快照。点上方按钮抓取第一份快照；之后每次同步都会与上一次自动对比。</div></div>`;
      }

      if (st.history && st.history.length >= 2) html += trendHtml(st.history);

      if (S.recent && S.recent.length) {
        html += `
        <div class="sec-head">
          <span class="sec-title">最近取关</span>
          <button class="sec-link" data-go="unfollow">全部 ${st.unfollowTotal} ${ICON.arrow}</button>
        </div>
        <div class="card flush">${S.recent.map((c) => unfollowRow(c)).join('')}</div>`;
      }
    }

    el.innerHTML = html;
  }

  function trendHtml(history) {
    const counts = history.map((h) => h.count);
    const min = Math.min(...counts);
    const max = Math.max(...counts);
    const span = Math.max(1, max - min);
    const cols = history
      .map((h) => {
        const pct = 18 + ((h.count - min) / span) * 82;
        return `<div class="trend-col" title="${fmtDateTime(h.takenAt)} · ${h.count} 位"><div class="trend-bar" style="height:${pct.toFixed(1)}%"></div></div>`;
      })
      .join('');
    const delta = counts[counts.length - 1] - counts[0];
    const cls = delta > 0 ? 'up' : delta < 0 ? 'down' : 'flat';
    const txt = delta === 0 ? '持平' : delta > 0 ? `+${delta}` : `${delta}`;
    return `
    <div class="card">
      <div class="trend-head">
        <span class="trend-title">粉丝数变化 · 近 ${history.length} 次快照</span>
        <span class="trend-delta ${cls}">${txt}</span>
      </div>
      <div class="trend-bars">${cols}</div>
      <div class="trend-foot"><span>${fmtDateTime(history[0].takenAt)}</span><span>${fmtDateTime(history[history.length - 1].takenAt)}</span></div>
    </div>`;
  }

  /* ------------------------- 取关列表 ------------------------- */

  function unfollowRow(c) {
    const star = !!c.star;
    const ack = !!c.ack;
    const id = esc(c.id);
    return `
    <div class="row ${ack ? 'read' : ''}" data-row="${id}">
      ${avatarHtml(c.nickname, safeUrl(c.avatarUrl))}
      <div class="row-main">
        <div class="row-title"><span class="row-name">${esc(c.nickname || '未知用户')}</span></div>
        <div class="row-sub">${c.uniqueId ? '抖音号 ' + esc(c.uniqueId) : 'sec_uid ' + esc(String(c.secUid || '').slice(0, 14))}</div>
        <div class="row-meta">取关于 ${fmtRel(c.detectedAt)}${c.lastSeenAt ? ` · 上次 ${fmtDateTime(c.lastSeenAt)}` : ''}</div>
      </div>
      <div class="row-actions">
        <button class="mini-btn star ${star ? 'on' : ''}" data-act="star" data-id="${id}" aria-label="星标" aria-pressed="${star}">${ICON.star(star)}</button>
        <button class="mini-btn check ${ack ? 'on' : ''}" data-act="ack" data-id="${id}" aria-label="已读" aria-pressed="${ack}">${ICON.check}</button>
      </div>
    </div>`;
  }

  function emptyHtml(icon, title, desc, action = '') {
    return `
    <div class="empty">
      <div class="empty-ico">${ICON[icon] || ICON.radar}</div>
      <p class="empty-title">${esc(title)}</p>
      <p class="empty-desc">${esc(desc)}</p>
      ${action}
    </div>`;
  }

  function unfollowEmptyHtml() {
    const st = S.stats || {};
    const f = S.unfollow;
    if (!isLoggedIn()) {
      return emptyHtml('userMinus', '先登录抖音账号', '扫码登录后同步粉丝，就能在这里看到谁取关了你。', '<button class="btn-mini" data-act="login">扫码登录</button>');
    }
    if (!st.snapshotCount) {
      return emptyHtml('radar', '还没有同步过', '抓取第一份粉丝快照建立基线，之后再同步就会自动对比出取关。', '<button class="btn-mini" data-go="home">去同步</button>');
    }
    if (f.q) return emptyHtml('search', '没有找到匹配的账号', '换个关键词试试，支持昵称和抖音号。');
    if (f.filter === 'unread') return emptyHtml('checkCircle', '都看完啦', '没有未读的取关记录了。');
    if (f.filter === 'starred') return emptyHtml('star', '还没有星标记录', '在列表里点星标，把重要的取关账号收藏到这里。');
    return emptyHtml('smile', '一个取关都没有', '最近两次同步之间没有粉丝取关，人缘不错～');
  }

  function renderUnfollow() {
    const body = $('#unfollow-body');
    const f = S.unfollow;

    if (!body.dataset.built) {
      body.innerHTML = `
        <div class="toolbar">
          <div class="seg" id="unfollow-seg">
            <button data-filter="all">全部 <span class="n" data-n="all"></span></button>
            <button data-filter="unread">未读 <span class="n" data-n="unread"></span></button>
            <button data-filter="starred">星标 <span class="n" data-n="starred"></span></button>
          </div>
          <div class="search">
            ${ICON.search}
            <input id="unfollow-q" type="search" placeholder="搜索昵称 / 抖音号" autocomplete="off" enterkeyhint="search" value="${esc(f.q)}" />
          </div>
        </div>
        <div id="unfollow-list"></div>
        <div id="unfollow-foot"></div>`;
      body.dataset.built = '1';

      let timer = null;
      $('#unfollow-q').addEventListener('input', (e) => {
        clearTimeout(timer);
        const v = e.target.value;
        timer = setTimeout(() => {
          S.unfollow.q = v.trim();
          loadChanges();
        }, 280);
      });
    }

    $$('#unfollow-seg button').forEach((b) => b.classList.toggle('on', b.dataset.filter === f.filter));
    syncSegCounts();
    loadChanges();
  }

  function syncSegCounts() {
    const st = S.stats || {};
    const set = (k, v) => {
      const el = document.querySelector(`#unfollow-seg [data-n="${k}"]`);
      if (el) el.textContent = v ? String(v) : '';
    };
    set('all', st.unfollowTotal);
    set('unread', st.unfollowUnread);
    set('starred', st.unfollowStarred);
  }

  async function loadChanges() {
    const list = $('#unfollow-list');
    const foot = $('#unfollow-foot');
    if (!list) return;
    try {
      const p = new URLSearchParams({ type: 'unfollow', filter: S.unfollow.filter, q: S.unfollow.q, limit: '500' });
      const d = await api('/changes?' + p.toString());
      S.unfollow.items = d.items || [];
      S.unfollow.total = d.total || 0;

      if (!S.unfollow.items.length) {
        list.innerHTML = unfollowEmptyHtml();
        foot.innerHTML = '';
        return;
      }
      list.innerHTML = `<div class="card flush">${S.unfollow.items.map(unfollowRow).join('')}</div>`;
      const unread = (S.stats && S.stats.unfollowUnread) || 0;
      foot.innerHTML =
        unread > 0 && S.unfollow.filter !== 'unread'
          ? `<button class="ghost-btn" style="width:100%;height:46px;margin-top:4px" data-act="ack-all">全部标为已读（${unread}）</button>`
          : `<p class="ver">共 ${S.unfollow.total} 条取关记录</p>`;
    } catch (e) {
      list.innerHTML = emptyHtml('radar', '加载失败', e.message || '请稍后重试');
    }
  }

  /* ------------------------- 粉丝列表 ------------------------- */

  function fanRow(f) {
    return `
    <div class="row">
      ${avatarHtml(f.nickname, safeUrl(f.avatarUrl))}
      <div class="row-main">
        <div class="row-title"><span class="row-name">${esc(f.nickname || '未知用户')}</span>${f.isNew ? '<span class="badge-new">新粉</span>' : ''}</div>
        <div class="row-sub">${f.uniqueId ? '抖音号 ' + esc(f.uniqueId) : 'sec_uid ' + esc(String(f.secUid || '').slice(0, 14))}</div>
      </div>
    </div>`;
  }

  function renderFans() {
    const body = $('#fans-body');
    const st = S.stats || {};
    $('#fans-count').textContent = st.fanCount ? num(st.fanCount) : '—';
    $('#fans-sub').textContent = st.lastSyncAt ? `快照于 ${fmtRel(st.lastSyncAt)}${st.snapshotCount ? ` · 第 ${st.snapshotCount} 次` : ''}` : '最近一次快照';

    if (!body.dataset.built) {
      body.innerHTML = `
        <div class="toolbar">
          <div class="search">
            ${ICON.search}
            <input id="fans-q" type="search" placeholder="搜索粉丝昵称 / 抖音号" autocomplete="off" enterkeyhint="search" value="${esc(S.fans.q)}" />
          </div>
        </div>
        <div id="fans-list"></div>
        <div id="fans-foot"></div>`;
      body.dataset.built = '1';

      let timer = null;
      $('#fans-q').addEventListener('input', (e) => {
        clearTimeout(timer);
        const v = e.target.value;
        timer = setTimeout(() => {
          S.fans.q = v.trim();
          S.fans.shown = 60;
          loadFans();
        }, 280);
      });
    }
    loadFans();
  }

  async function loadFans() {
    const list = $('#fans-list');
    const foot = $('#fans-foot');
    if (!list) return;
    const st = S.stats || {};
    if (!st.snapshotCount) {
      list.innerHTML = emptyHtml('users', '还没有粉丝快照', '先去首页点「立即同步粉丝」抓取一次。', '<button class="btn-mini" data-go="home">去同步</button>');
      foot.innerHTML = '';
      return;
    }
    try {
      const q = S.fans.q ? '?q=' + encodeURIComponent(S.fans.q) : '';
      const d = await api('/fans' + q);
      S.fans.items = d.items || [];
      renderFansList();
    } catch (e) {
      list.innerHTML = emptyHtml('users', '加载失败', e.message || '请稍后重试');
      foot.innerHTML = '';
    }
  }

  function renderFansList() {
    const list = $('#fans-list');
    const foot = $('#fans-foot');
    const items = S.fans.items;
    if (!items.length) {
      list.innerHTML = S.fans.q
        ? emptyHtml('search', '没有找到匹配的粉丝', '换个关键词试试，支持昵称和抖音号。')
        : emptyHtml('users', '还没有粉丝数据', '同步一次后这里会出现粉丝列表。');
      foot.innerHTML = '';
      return;
    }
    const shown = items.slice(0, S.fans.shown);
    list.innerHTML = `<div class="card flush">${shown.map(fanRow).join('')}</div>`;
    foot.innerHTML =
      items.length > shown.length
        ? `<button class="ghost-btn" style="width:100%;height:46px;margin-top:4px" data-act="fans-more">加载更多（还有 ${items.length - shown.length} 位）</button>`
        : `<p class="ver">共 ${items.length} 位${S.fans.q ? '匹配的' : ''}粉丝</p>`;
  }

  /* ------------------------- 我的 ------------------------- */

  function menuItem(act, icon, cls, title, sub, extra = '') {
    return `
    <button class="menu-item" data-act="${act}" ${extra}>
      <span class="menu-ico ${cls}">${icon}</span>
      <span class="menu-main"><span class="menu-title">${title}</span><span class="menu-sub">${sub}</span></span>
      ${ICON.arrow}
    </button>`;
  }

  function renderMe() {
    const st = S.stats || {};
    const el = $('#me-body');
    let html = '';

    if (isLoggedIn()) {
      const u = S.login.user;
      html += `
      <div class="card me-card">
        ${avatarHtml(u.nickname || u.uniqueId || '抖', safeUrl(u.avatarUrl), 'lg ring')}
        <div class="acct-meta">
          <div class="acct-name">${esc(u.nickname || '抖音用户')}</div>
          <div class="acct-id">${u.uniqueId ? '抖音号 ' + esc(u.uniqueId) : ''}${st.loginAt ? (u.uniqueId ? ' · ' : '') + fmtRel(st.loginAt) + '登录' : ''}</div>
        </div>
        <span class="badge-new">已登录</span>
      </div>`;
    } else {
      html += `
      <div class="card me-card">
        <div class="avatar lg g5">?</div>
        <div class="acct-meta">
          <div class="acct-name">未登录</div>
          <div class="acct-id">扫码登录后显示抖音账号信息</div>
        </div>
        <button class="ghost-btn" data-act="login">登录</button>
      </div>`;
    }

    html += `
    <div class="sec-head"><span class="sec-title">数据导出</span></div>
    <div class="card menu">
      ${menuItem('export', ICON.download, 'cyan', '导出取关记录', 'CSV 文件，可直接用 Excel 打开', 'data-what="unfollow"')}
      ${menuItem('export', ICON.doc, '', '导出新粉记录', '最近一次同步新增的粉丝', 'data-what="follow"')}
      ${menuItem('export', ICON.users, '', '导出全部粉丝', '最近一份快照中的全部粉丝', 'data-what="fans"')}
    </div>

    <div class="sec-head"><span class="sec-title">原理说明</span></div>
    <div class="card">
      <p class="about-text"><b>怎么找到取关的人？</b><br/>每次同步抓取一遍粉丝列表存为快照，和上一份快照对比：上次还在、这次不在的粉丝，就是这段时间取关你的账号。</p>
      <p class="about-text"><b>为什么要先登录？</b><br/>粉丝列表只有本人可见。扫码登录的是你自己电脑上的抖音网页版，登录态保存在本机浏览器的独立配置目录里。</p>
      <p class="about-text"><b>数据存在哪？</b><br/>全部保存在运行服务的电脑上（项目 data/ 目录），不会上传到任何第三方服务器。</p>
      <p class="about-text"><b>第一次同步为什么没有取关？</b><br/>第一次只是建立基线，没有可对比的历史；从第二次开始才会产出差异。</p>
    </div>

    <div class="sec-head"><span class="sec-title">账号与数据</span></div>
    <div class="card menu">
      ${isLoggedIn() ? menuItem('logout', ICON.logout, '', '退出登录 / 切换账号', '保留历史快照与记录') : ''}
      ${menuItem('reset', ICON.trash, 'red', '清空全部数据', '删除所有快照、取关记录与星标')}
    </div>
    <p class="ver">取关雷达 v1.0.0 · ${S.mode === 'demo' ? '演示模式' : '真实模式'}</p>`;

    el.innerHTML = html;
  }

  /* ------------------------- 确认弹窗 ------------------------- */

  let confirmCb = null;

  function askConfirm(title, text, okText, cb) {
    $('#confirm-title').textContent = title;
    $('#confirm-text').textContent = text;
    $('#confirm-ok').textContent = okText || '确定';
    $('#confirm-mask').hidden = false;
    confirmCb = cb;
  }

  function closeConfirm() {
    $('#confirm-mask').hidden = true;
    confirmCb = null;
  }

  /* ------------------------- 扫码登录弹层 ------------------------- */

  function setQrUI(s) {
    const img = $('#qr-img');
    const loading = $('#qr-loading');
    const cover = $('#qr-cover');
    const line = $('#qr-scan-line');
    const dot = $('#qr-status-dot');
    const txt = $('#qr-status-text');
    const status = s.status || 'starting';

    dot.className = 'dot';

    if (status === 'starting' || (status === 'waiting' && !s.qrDataUrl)) {
      img.hidden = true;
      cover.hidden = true;
      line.hidden = true;
      loading.hidden = false;
      $('#qr-loading-text').textContent = s.message || '正在打开抖音登录页…';
      txt.textContent = '正在准备二维码…';
      dot.classList.add('wait');
      return;
    }

    loading.hidden = true;
    if (s.qrDataUrl) {
      if (img.src !== s.qrDataUrl) img.src = s.qrDataUrl;
      img.hidden = false;
    }

    if (status === 'waiting') {
      cover.hidden = true;
      line.hidden = false;
      txt.textContent = s.message || '请用抖音 App 扫码';
      dot.classList.add('wait');
    } else if (status === 'scanned') {
      cover.hidden = true;
      line.hidden = true;
      txt.textContent = s.message || '已扫码，请在手机上确认登录';
      dot.classList.add('scan');
    } else if (status === 'expired') {
      cover.hidden = false;
      line.hidden = true;
      $('#qr-cover-icon').textContent = '!';
      $('#qr-cover-text').textContent = '二维码已过期';
      txt.textContent = '二维码已过期，请刷新';
      dot.classList.add('err');
    } else if (status === 'error') {
      cover.hidden = false;
      line.hidden = true;
      $('#qr-cover-icon').textContent = '!';
      $('#qr-cover-text').textContent = s.message || '获取二维码失败';
      txt.textContent = s.message || '登录失败';
      dot.classList.add('err');
    }
  }

  function stopQrPolling() {
    if (S.qr.timer) {
      clearInterval(S.qr.timer);
      S.qr.timer = null;
    }
  }

  function closeQr() {
    stopQrPolling();
    $('#qr-mask').hidden = true;
    S.qr.status = 'idle';
  }

  function startQrPolling() {
    stopQrPolling();
    let failures = 0;
    const tick = async () => {
      try {
        const d = await api('/auth/qr');
        failures = 0;
        S.qr.status = d.status;
        if (d.status === 'confirmed') {
          closeQr();
          toast('登录成功');
          await refresh();
          return;
        }
        setQrUI(d);
        if (d.status === 'expired' || d.status === 'error' || d.status === 'idle') {
          stopQrPolling();
        }
      } catch (e) {
        failures++;
        if (failures >= 3) {
          stopQrPolling();
          setQrUI({ status: 'error', message: '与本地服务的连接中断' });
        }
      }
    };
    S.qr.timer = setInterval(tick, 1500);
    tick();
  }

  async function openQr() {
    $('#toast').classList.remove('show');
    $('#qr-mask').hidden = false;
    setQrUI({ status: 'starting', message: '正在启动浏览器…' });
    try {
      const r = await api('/auth/qr', { method: 'POST', body: {} });
      if (r.status === 'confirmed') {
        closeQr();
        await refresh();
        toast('已登录');
        return;
      }
      if (r.status === 'waiting' && r.qrDataUrl) setQrUI(r);
      startQrPolling();
    } catch (e) {
      setQrUI({ status: 'error', message: e.message || '启动登录失败' });
    }
  }

  /* ------------------------- 同步 ------------------------- */

  function stopSyncPolling() {
    if (S.syncTimer) {
      clearInterval(S.syncTimer);
      S.syncTimer = null;
    }
  }

  function updateTaskSlot(task) {
    const slot = $('#sync-slot');
    if (slot) slot.innerHTML = renderTask(task);
  }

  function startSyncPolling() {
    if (S.syncTimer) return;
    const tick = async () => {
      try {
        const d = await api('/sync/status');
        const t = d.task;
        if (!t) return;
        S.task = t;
        if (t.running) {
          if (S.view === 'home') updateTaskSlot(t);
          return;
        }
        stopSyncPolling();
        await refresh();
        if (t.phase === 'done' && t.result) {
          const r = t.result;
          if (!r.hasBaseline) toast(`已建立基线：${r.count} 位粉丝`, 2600);
          else if (r.unfollowed > 0 || r.followed > 0) toast(`同步完成：取关 ${r.unfollowed} 位，新粉 ${r.followed} 位`, 2800);
          else toast('同步完成：粉丝没有变化', 2200);
        } else if (t.phase === 'error') {
          toast('同步失败：' + (t.error || '未知错误'), 3200);
        }
      } catch (_) {
        /* 网络抖动，下次再试 */
      }
    };
    tick();
    S.syncTimer = setInterval(tick, 600);
  }

  async function startSync() {
    if (S.busy) return;
    if (!isLoggedIn()) {
      toast('请先扫码登录');
      openQr();
      return;
    }
    S.busy = true;
    try {
      const r = await api('/sync', { method: 'POST', body: {} });
      if (r.task) {
        S.task = r.task;
        if (S.view === 'home') renderHome();
        startSyncPolling();
      }
    } catch (e) {
      if (e.data && e.data.code === 'NOT_LOGGED_IN') {
        toast('登录已失效，请重新扫码');
        openQr();
      } else {
        toast(e.message || '同步启动失败');
      }
    } finally {
      S.busy = false;
    }
  }

  /* ------------------------- 数据操作 ------------------------- */

  async function toggleStar(id, btn) {
    const next = !btn.classList.contains('on');
    try {
      await api(`/changes/${id}/star`, { method: 'POST', body: { star: next } });
      const it = S.unfollow.items.find((x) => x.id === id) || (S.recent || []).find((x) => x.id === id);
      if (it) it.star = next;
      await refresh();
      if (S.view === 'unfollow') {
        loadChanges();
        syncSegCounts();
      }
    } catch (e) {
      toast(e.message || '操作失败');
    }
  }

  async function toggleAck(id) {
    try {
      await api(`/changes/${id}/ack`, { method: 'POST', body: { ack: true } });
      const it = S.unfollow.items.find((x) => x.id === id) || (S.recent || []).find((x) => x.id === id);
      if (it) it.ack = true;
      await refresh();
      if (S.view === 'unfollow') {
        loadChanges();
        syncSegCounts();
      }
    } catch (e) {
      toast(e.message || '操作失败');
    }
  }

  async function ackAll() {
    try {
      const d = await api('/changes/ack-all', { method: 'POST', body: { type: 'unfollow' } });
      await refresh();
      if (S.view === 'unfollow') {
        loadChanges();
        syncSegCounts();
      }
      toast(`已将 ${d.updated || 0} 条记录标为已读`);
    } catch (e) {
      toast(e.message || '操作失败');
    }
  }

  async function doLogout() {
    try {
      await api('/auth/logout', { method: 'POST' });
      S.task = null;
      await refresh();
      toast('已退出登录');
    } catch (e) {
      toast(e.message || '退出失败');
    }
  }

  async function doReset() {
    try {
      await api('/reset', { method: 'POST' });
      S.unfollow.items = [];
      S.fans.items = [];
      S.unfollow.q = '';
      S.fans.q = '';
      S.recent = [];
      const uq = $('#unfollow-q');
      if (uq) uq.value = '';
      const fq = $('#fans-q');
      if (fq) fq.value = '';
      await refresh();
      if (S.view === 'unfollow') loadChanges();
      if (S.view === 'fans') loadFans();
      toast(S.mode === 'demo' ? '已重置演示数据' : '已清空全部快照与记录');
    } catch (e) {
      toast(e.message || '清空失败');
    }
  }

  /* ------------------------- 视图切换 ------------------------- */

  function switchView(name) {
    if (!['home', 'unfollow', 'fans', 'me'].includes(name)) name = 'home';
    S.view = name;
    $$('.view').forEach((v) => v.classList.toggle('active', v.dataset.view === name));
    $$('.tab').forEach((t) => t.classList.toggle('active', t.dataset.go === name));
    try {
      history.replaceState(null, '', '#' + name);
    } catch (_) {}

    if (name === 'home') renderHome();
    else if (name === 'unfollow') renderUnfollow();
    else if (name === 'fans') renderFans();
    else renderMe();

    const body = $(`#view-${name} .page-body`);
    if (body) body.scrollTop = 0;
  }

  /* ------------------------- 刷新 ------------------------- */

  function applyStatus(d) {
    S.mode = d.mode || S.mode;
    S.login = d.login || S.login;
    S.stats = d.stats || S.stats;
    S.task = d.task || S.task;
    S.recent = d.recentUnfollowed || [];
    S.lastError = d.lastError || null;
  }

  function renderCurrentView() {
    if (S.view === 'home') renderHome();
    else if (S.view === 'unfollow') renderUnfollow();
    else if (S.view === 'fans') renderFans();
    else renderMe();
  }

  async function refresh() {
    try {
      const d = await api('/status');
      applyStatus(d);
      renderChrome();
      renderCurrentView();
      if (d.task && d.task.running) startSyncPolling();
    } catch (e) {
      console.error(e);
    }
  }

  /* ------------------------- 事件 ------------------------- */

  function bind() {
    document.addEventListener('click', async (ev) => {
      const target = ev.target instanceof Element ? ev.target : null;
      if (!target) return;

      // 弹窗遮罩
      if (target.id === 'qr-mask') {
        closeQr();
        return;
      }
      if (target.id === 'confirm-mask') {
        closeConfirm();
        return;
      }

      const goEl = target.closest('[data-go]');
      if (goEl) {
        const name = goEl.dataset.go;
        // 底部 tab 与页面内跳转都走这里
        if (goEl.classList.contains('tab') || goEl.classList.contains('sec-link') || goEl.classList.contains('btn-mini')) {
          switchView(name);
          return;
        }
      }

      const filterEl = target.closest('[data-filter]');
      if (filterEl) {
        S.unfollow.filter = filterEl.dataset.filter;
        $$('#unfollow-seg button').forEach((b) => b.classList.toggle('on', b.dataset.filter === S.unfollow.filter));
        loadChanges();
        return;
      }

      const actEl = target.closest('[data-act]');
      if (!actEl) return;
      const act = actEl.dataset.act;

      if (act === 'login') {
        openQr();
      } else if (act === 'qr-refresh') {
        openQr();
      } else if (act === 'qr-close') {
        closeQr();
      } else if (act === 'sync') {
        startSync();
      } else if (act === 'star') {
        toggleStar(actEl.dataset.id, actEl);
      } else if (act === 'ack') {
        toggleAck(actEl.dataset.id);
      } else if (act === 'ack-all') {
        ackAll();
      } else if (act === 'fans-more') {
        S.fans.shown += 80;
        renderFansList();
      } else if (act === 'export') {
        const what = actEl.dataset.what || 'unfollow';
        window.location.href = '/api/export?what=' + encodeURIComponent(what);
        toast('正在导出 CSV…', 1600);
      } else if (act === 'logout') {
        askConfirm('退出登录', '退出后需要重新扫码才能同步粉丝。本地的历史快照和取关记录会保留。', '退出', doLogout);
      } else if (act === 'reset') {
        askConfirm(
          '清空全部数据',
          '将删除本机保存的所有粉丝快照、取关记录和星标，且无法恢复。登录状态会保留。',
          '清空',
          doReset
        );
      }
    });

    $('#confirm-cancel').addEventListener('click', closeConfirm);
    $('#confirm-ok').addEventListener('click', async () => {
      const cb = confirmCb;
      closeConfirm();
      if (cb) await cb();
    });
  }

  /* ------------------------- 启动 ------------------------- */

  async function init() {
    bind();

    const h = location.hash.replace('#', '');
    S.view = ['home', 'unfollow', 'fans', 'me'].includes(h) ? h : 'home';
    $$('.view').forEach((v) => v.classList.toggle('active', v.dataset.view === S.view));
    $$('.tab').forEach((t) => t.classList.toggle('active', t.dataset.go === S.view));

    await refresh();

    // 初始直接渲染当前视图（refresh 里已做，保证 tab 状态正确）
    if (S.view !== 'home') renderCurrentView();

    if ('serviceWorker' in navigator && location.protocol.startsWith('http')) {
      navigator.serviceWorker.register('/sw.js').catch(() => {});
    }

    // 回到前台时刷新一次
    document.addEventListener('visibilitychange', () => {
      if (document.visibilityState === 'visible' && !S.qr.timer) refresh();
    });
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init);
  else init();
})();
