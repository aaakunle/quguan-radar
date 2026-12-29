'use strict';

/**
 * API 级自检（演示模式）：
 * 校验 同步 → 快照 → 取关对比 → 筛选/搜索 → 星标/已读 → 导出 → 重置 的完整链路
 * 用法：先启动服务（npm run demo），再执行 node scripts/api-check.js
 */

const BASE = process.env.BASE_URL || 'http://localhost:3000';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function j(path, opts = {}) {
  const res = await fetch(BASE + '/api' + path, {
    method: opts.method || 'GET',
    headers: opts.body ? { 'Content-Type': 'application/json' } : undefined,
    body: opts.body ? JSON.stringify(opts.body) : undefined
  });
  let body = null;
  try {
    body = await res.json();
  } catch (_) {}
  return { status: res.status, body };
}

async function main() {
  const fails = [];
  const ok = (cond, msg) => {
    console.log((cond ? '  ✓ ' : '  ✗ ') + msg);
    if (!cond) fails.push(msg);
  };

  const s0 = await j('/status');
  ok(s0.body.mode === 'demo', 'mode = demo');
  ok(s0.body.login.status === 'confirmed', '已登录（演示）');
  ok(s0.body.stats.snapshotCount >= 3, '初始快照数 >= 3（实际 ' + s0.body.stats.snapshotCount + '）');

  const before = s0.body.stats;

  // ---- 同步 ----
  const r1 = await j('/sync', { method: 'POST', body: {} });
  ok(r1.body.started === true, 'POST /sync 已启动');
  let t = null;
  for (let i = 0; i < 80; i++) {
    await sleep(150);
    t = (await j('/sync/status')).body.task;
    if (t && !t.running) break;
  }
  ok(t && t.phase === 'done', '同步完成: ' + (t && t.message));
  ok(t && t.result && t.result.unfollowed >= 1 && t.result.unfollowed <= 3, '本次取关 1~3 位: ' + JSON.stringify(t.result));

  const s1 = await j('/status');
  ok(s1.body.stats.snapshotCount === before.snapshotCount + 1, '快照数 +1');
  ok(s1.body.stats.unfollowTotal === before.unfollowTotal + t.result.unfollowed, '累计取关 = 原累计 + 本次取关');
  ok(
    s1.body.stats.fanCount === before.fanCount - t.result.unfollowed + t.result.followed,
    '粉丝数变化 = 原粉丝 - 取关 + 新粉'
  );
  ok(s1.body.stats.followTotal === before.followTotal + t.result.followed, '累计新粉同步增加');

  // ---- 列表 / 筛选 / 搜索 ----
  const ch = await j('/changes?type=unfollow&filter=all&limit=500');
  ok(ch.body.items.length === Math.min(500, ch.body.total), '取关列表条数正确 (' + ch.body.total + ')');

  const unread = await j('/changes?type=unfollow&filter=unread&limit=500');
  ok(unread.body.total === s1.body.stats.unfollowUnread, '未读筛选数量与统计一致');

  const starred0 = await j('/changes?type=unfollow&filter=starred');
  ok(starred0.body.total === s1.body.stats.unfollowStarred, '星标筛选数量与统计一致');

  const latest = ch.body.items.find((x) => x.detectedAt === s1.body.stats.lastSyncAt);
  ok(!!latest, '最新一次同步产生的取关记录存在');
  const kw = encodeURIComponent((latest.nickname || 'x').slice(0, 2));
  const searched = await j('/changes?type=unfollow&filter=all&q=' + kw);
  ok(
    searched.body.items.length > 0 && searched.body.items.every((x) => (x.nickname + x.uniqueId).includes(decodeURIComponent(kw))),
    '搜索过滤生效（关键词：' + decodeURIComponent(kw) + '）'
  );
  const none = await j('/changes?type=unfollow&filter=all&q=' + encodeURIComponent('__no_such_user__'));
  ok(none.body.items.length === 0, '无匹配时返回空列表');

  // ---- 星标 / 已读 ----
  const st1 = await j('/changes/' + latest.id + '/star', { method: 'POST', body: { star: true } });
  ok(st1.body.item && st1.body.item.star === true, '星标成功');
  const starred1 = await j('/changes?type=unfollow&filter=starred');
  ok(starred1.body.items.some((x) => x.id === latest.id), '星标筛选包含该条');

  const ack1 = await j('/changes/' + latest.id + '/ack', { method: 'POST', body: { ack: true } });
  ok(ack1.body.item && ack1.body.item.ack === true, '标记已读成功');

  const all = await j('/changes/ack-all', { method: 'POST', body: { type: 'unfollow' } });
  ok(all.body.updated > 0, '全部已读更新 ' + all.body.updated + ' 条');
  const s2 = await j('/status');
  ok(s2.body.stats.unfollowUnread === 0, '未读归零');
  ok(s2.body.recentUnfollowed.length === 0, '首页"最近取关"同步清空');

  // ---- 粉丝 ----
  const fans = await j('/fans');
  ok(fans.body.items.length === s2.body.stats.fanCount, '粉丝列表条数 = 当前粉丝数');
  if (t.result.followed > 0) ok(fans.body.items.some((x) => x.isNew), '新粉带 isNew 标记');
  const fq = await j('/fans?q=' + encodeURIComponent('__no_such_fan__'));
  ok(fq.body.items.length === 0, '粉丝搜索无结果');

  // ---- 导出 ----
  const csvRes = await fetch(BASE + '/api/export?what=unfollow');
  const csvBuf = Buffer.from(await csvRes.arrayBuffer());
  const csv = csvBuf.toString('utf8');
  ok(csvBuf[0] === 0xef && csvBuf[1] === 0xbb && csvBuf[2] === 0xbf, 'CSV 带 UTF-8 BOM（Excel 可直接打开）');
  ok(csv.includes('昵称') && csv.includes('sec_uid'), 'CSV 表头正确');
  ok((csvRes.headers.get('content-disposition') || '').includes('attachment'), 'CSV 以附件形式下载');
  const csvFans = Buffer.from(await (await fetch(BASE + '/api/export?what=fans')).arrayBuffer()).toString('utf8');
  ok(csvFans.split('\r\n').length === s2.body.stats.fanCount + 1, '粉丝 CSV 行数 = 粉丝数 + 表头');

  // ---- 异常路径 ----
  const nf = await j('/changes/does-not-exist/ack', { method: 'POST', body: {} });
  ok(nf.status === 404, '不存在的记录返回 404');
  const badApi = await fetch(BASE + '/api/not-a-real-endpoint');
  ok(badApi.status === 404, '未知 API 返回 404');
  const badPage = await fetch(BASE + '/some/spa/route');
  ok(badPage.status === 200 && (await badPage.text()).includes('取关雷达'), '前端路由回退到 index.html');

  // ---- 重置 ----
  const rst = await j('/reset', { method: 'POST', body: {} });
  ok(rst.body.ok === true, '重置成功');
  const s3 = await j('/status');
  ok(s3.body.stats.snapshotCount === 3, '重置后演示数据重新生成（3 份快照）');
  ok(s3.body.stats.unfollowUnread > 0, '重置后有未读取关');

  console.log(fails.length ? `\n✗ ${fails.length} 项失败` : '\n✓ 全部通过');
  process.exit(fails.length ? 1 : 0);
}

main().catch((e) => {
  console.error('api-check 异常:', e);
  process.exit(1);
});
