'use strict';

const fs = require('fs');
const path = require('path');

const DATA_DIR = process.env.DOUYIN_DATA_DIR || path.join(__dirname, '..', 'data');
const STATE_FILE = path.join(DATA_DIR, 'state.json');
const MAX_SNAPSHOTS = 15;
const MAX_CHANGES = 3000;

let cache = null;
let writeTimer = null;
let writing = false;

function ensureDir() {
  fs.mkdirSync(DATA_DIR, { recursive: true });
}

function defaultState() {
  return {
    version: 1,
    mode: 'live',
    user: null,
    loginAt: null,
    snapshots: [],
    changes: [],
    lastSyncAt: null,
    lastError: null
  };
}

function load() {
  if (cache) return cache;
  ensureDir();
  if (fs.existsSync(STATE_FILE)) {
    try {
      const raw = JSON.parse(fs.readFileSync(STATE_FILE, 'utf8'));
      cache = Object.assign(defaultState(), raw);
    } catch (e) {
      cache = defaultState();
    }
  } else {
    cache = defaultState();
  }
  return cache;
}

function persistNow() {
  if (!cache) return;
  ensureDir();
  const tmp = STATE_FILE + '.tmp';
  try {
    fs.writeFileSync(tmp, JSON.stringify(cache), 'utf8');
    fs.renameSync(tmp, STATE_FILE);
  } catch (e) {
    // Windows 下 rename 偶尔因占用失败，降级直接写
    try {
      fs.writeFileSync(STATE_FILE, JSON.stringify(cache), 'utf8');
    } catch (_) {}
  }
  writing = false;
}

function save(immediate) {
  if (immediate) {
    if (writeTimer) {
      clearTimeout(writeTimer);
      writeTimer = null;
    }
    persistNow();
    return;
  }
  if (writeTimer) return;
  writeTimer = setTimeout(() => {
    writeTimer = null;
    persistNow();
  }, 150);
}

function genId(prefix) {
  return `${prefix}_${Date.now().toString(36)}${Math.random().toString(36).slice(2, 7)}`;
}

function keyOf(fan) {
  if (fan.secUid) return `sec:${fan.secUid}`;
  if (fan.uid) return `uid:${fan.uid}`;
  if (fan.uniqueId) return `uid:${fan.uniqueId}`;
  return `nick:${fan.nickname || ''}`;
}

function slimFan(fan) {
  return {
    secUid: fan.secUid || '',
    uid: fan.uid ? String(fan.uid) : '',
    nickname: fan.nickname || '',
    uniqueId: fan.uniqueId || '',
    avatarUrl: fan.avatarUrl || '',
    signature: fan.signature || ''
  };
}

/**
 * 写入一份新快照，并与上一份快照对比，产出取关 / 新粉变更记录
 */
function saveSnapshot(fans, opts = {}) {
  const state = load();
  const takenAt = opts.takenAt || new Date().toISOString();

  const dedup = new Map();
  for (const raw of fans) {
    const f = slimFan(raw);
    const k = keyOf(f);
    if (!dedup.has(k)) dedup.set(k, f);
  }
  const snap = {
    id: genId('snap'),
    takenAt,
    count: dedup.size,
    source: opts.source || 'sync',
    fans: [...dedup.values()]
  };

  const prev = state.snapshots.length ? state.snapshots[state.snapshots.length - 1] : null;

  state.snapshots.push(snap);
  if (state.snapshots.length > MAX_SNAPSHOTS) {
    state.snapshots.splice(0, state.snapshots.length - MAX_SNAPSHOTS);
  }

  let unfollowed = [];
  let followed = [];

  if (prev && prev.id !== snap.id) {
    const prevMap = new Map(prev.fans.map((f) => [keyOf(f), f]));
    const currMap = new Map(dedup);

    for (const [k, f] of prevMap) {
      if (!currMap.has(k)) unfollowed.push(f);
    }
    for (const [k, f] of currMap) {
      if (!prevMap.has(k)) followed.push(f);
    }

    const existing = new Set(state.changes.map((c) => c.dedupeKey));
    const push = (type, list, lastSeenAt) => {
      for (const f of list) {
        const dedupeKey = `${prev.id}>${snap.id}|${type}|${keyOf(f)}`;
        if (existing.has(dedupeKey)) continue;
        existing.add(dedupeKey);
        state.changes.push({
          id: genId('chg'),
          type,
          key: keyOf(f),
          secUid: f.secUid || '',
          uid: f.uid || '',
          nickname: f.nickname || '',
          uniqueId: f.uniqueId || '',
          avatarUrl: f.avatarUrl || '',
          detectedAt: takenAt,
          lastSeenAt,
          prevSnapshotId: prev.id,
          snapshotId: snap.id,
          dedupeKey,
          star: false,
          ack: false
        });
      }
    };
    push('unfollow', unfollowed, prev.takenAt);
    push('follow', followed, '');

    if (state.changes.length > MAX_CHANGES) {
      state.changes.splice(0, state.changes.length - MAX_CHANGES);
    }
  }

  state.lastSyncAt = takenAt;
  state.lastError = null;
  save(true);

  return {
    snapshot: { id: snap.id, takenAt: snap.takenAt, count: snap.count, source: snap.source },
    hasBaseline: !!prev,
    unfollowed,
    followed
  };
}

function listChanges({ type = 'unfollow', filter = 'all', query = '', limit = 500 } = {}) {
  const state = load();
  const q = String(query || '').trim().toLowerCase();
  let list = state.changes.filter((c) => c.type === type);
  if (filter === 'unread') list = list.filter((c) => !c.ack);
  if (filter === 'starred') list = list.filter((c) => c.star);
  if (q) {
    list = list.filter(
      (c) => c.nickname.toLowerCase().includes(q) || c.uniqueId.toLowerCase().includes(q) || c.secUid.toLowerCase().includes(q)
    );
  }
  list.sort((a, b) => (a.detectedAt < b.detectedAt ? 1 : a.detectedAt > b.detectedAt ? -1 : 0));
  const total = list.length;
  return { total, items: limit > 0 ? list.slice(0, limit) : list };
}

function getChange(id) {
  return load().changes.find((c) => c.id === id) || null;
}

function updateChange(id, patch) {
  const c = getChange(id);
  if (!c) return null;
  if (typeof patch.star === 'boolean') c.star = patch.star;
  if (typeof patch.ack === 'boolean') c.ack = patch.ack;
  save();
  return c;
}

function ackAll(type) {
  const state = load();
  let n = 0;
  for (const c of state.changes) {
    if (c.type === type && !c.ack) {
      c.ack = true;
      n++;
    }
  }
  save();
  return n;
}

function latestSnapshot() {
  const s = load().snapshots;
  return s.length ? s[s.length - 1] : null;
}

function stats() {
  const state = load();
  const latest = latestSnapshot();
  const unfollowAll = state.changes.filter((c) => c.type === 'unfollow');
  const followAll = state.changes.filter((c) => c.type === 'follow');
  const userKey = state.user && (state.user.secUid || state.user.uid || state.user.uniqueId);
  const ownKey = userKey ? `sec:${userKey}` : '';

  return {
    fanCount: latest ? latest.count : 0,
    snapshotCount: state.snapshots.length,
    unfollowTotal: unfollowAll.length,
    unfollowUnread: unfollowAll.filter((c) => !c.ack).length,
    unfollowStarred: unfollowAll.filter((c) => c.star).length,
    followTotal: followAll.length,
    followUnread: followAll.filter((c) => !c.ack).length,
    lastSyncAt: state.lastSyncAt,
    firstSyncAt: state.snapshots.length ? state.snapshots[0].takenAt : null,
    history: state.snapshots.map((s) => ({ id: s.id, takenAt: s.takenAt, count: s.count, source: s.source || 'sync' })),
    ownKey
  };
}

function setUser(user) {
  const state = load();
  state.user = user;
  state.loginAt = user ? new Date().toISOString() : null;
  save(true);
}

function clearAll(keepUser) {
  const state = load();
  const user = keepUser ? state.user : null;
  const loginAt = keepUser ? state.loginAt : null;
  cache = Object.assign(defaultState(), { mode: state.mode, user, loginAt });
  save(true);
}

function exportChangesCsv(type = 'unfollow') {
  const { items } = listChanges({ type, limit: 0 });
  const esc = (v) => `"${String(v == null ? '' : v).replace(/"/g, '""')}"`;
  const header = ['昵称', '抖音号', 'sec_uid', '检测到时间', '上次仍在时间', '已读', '星标', '主页链接'];
  const rows = items.map((c) =>
    [
      c.nickname,
      c.uniqueId,
      c.secUid,
      fmtTime(c.detectedAt),
      c.lastSeenAt ? fmtTime(c.lastSeenAt) : '',
      c.ack ? '是' : '否',
      c.star ? '是' : '否',
      c.secUid ? `https://www.douyin.com/user/${c.secUid}` : ''
    ]
      .map(esc)
      .join(',')
  );
  return '\ufeff' + [header.map(esc).join(','), ...rows].join('\r\n');
}

function exportFansCsv() {
  const latest = latestSnapshot();
  const fans = latest ? latest.fans : [];
  const esc = (v) => `"${String(v == null ? '' : v).replace(/"/g, '""')}"`;
  const header = ['昵称', '抖音号', 'sec_uid', '签名', '主页链接'];
  const rows = fans.map((f) =>
    [f.nickname, f.uniqueId, f.secUid, f.signature, f.secUid ? `https://www.douyin.com/user/${f.secUid}` : ''].map(esc).join(',')
  );
  return '\ufeff' + [header.map(esc).join(','), ...rows].join('\r\n');
}

function fmtTime(iso) {
  if (!iso) return '';
  const d = new Date(iso);
  if (isNaN(d.getTime())) return String(iso);
  const p = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`;
}

function setMode(mode) {
  load().mode = mode;
}

function getMode() {
  return load().mode;
}

module.exports = {
  DATA_DIR,
  load,
  save,
  genId,
  keyOf,
  saveSnapshot,
  listChanges,
  getChange,
  updateChange,
  ackAll,
  latestSnapshot,
  stats,
  setUser,
  clearAll,
  exportChangesCsv,
  exportFansCsv,
  setMode,
  getMode
};
