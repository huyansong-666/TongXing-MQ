#!/usr/bin/env node
/**
 * 同行社区端到端冒烟脚本。
 *
 * 覆盖链路：
 *   注册/登录 → 发帖（草稿/元数据/发布） → 关注 → 点赞 → 评论 → 回复
 *   → 通知（关注/点赞/评论） → 热度榜 → 分类 → 搜索 → Outbox 状态
 *
 * 前置：MySQL / Redis / Elasticsearch / MiniMQ broker / 社区应用均已启动。
 * 用法：node scripts/e2e-smoke.mjs
 */

const BASE = process.env.BASE_URL || 'http://127.0.0.1:18080';

const second = process.env.TRIP_LOCAL_SECOND;
if(second && ![BASE,second].every(url=>/^http:\/\/127\.0\.0\.1:[0-9]+$/.test(url)))throw new Error('local mode is loopback only');
let turn=0;
let passed = 0;
let failed = 0;

function ok(name, detail = '') {
  passed++;
  console.log(`  ✅ ${name}${detail ? ' — ' + detail : ''}`);
}

function bad(name, detail = '') {
  failed++;
  console.error(`  ❌ ${name}${detail ? ' — ' + detail : ''}`);
}

function check(condition, name, detail = '') {
  if (condition) {
    ok(name, detail);
  } else {
    bad(name, detail);
  }
}

async function api(path, { method = 'GET', token, body, raw = false } = {}) {
  const headers = {};
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (token) headers['Authorization'] = `Bearer ${token}`;
  const res = await fetch((second && turn++%2 ? second : BASE) + path, {
    signal: AbortSignal.timeout(15000),
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    data = text;
  }
  if (!res.ok) {
    const err = new Error(`${method} ${path} -> ${res.status}: ${text.slice(0, 300)}`);
    err.status = res.status;
    err.data = data;
    throw err;
  }
  return raw ? text : data;
}

async function register(phone) {
  const codeRes = await api('/api/v1/auth/send-code', {
    method: 'POST',
    body: { scene: 'REGISTER', identifierType: 'PHONE', identifier: phone },
  });
  if (!codeRes?.devCode) {
    throw new Error('devCode 为空：确认 auth.verification.dev-echo=true');
  }
  return api('/api/v1/auth/register', {
    method: 'POST',
    body: {
      identifierType: 'PHONE',
      identifier: phone,
      code: codeRes.devCode,
      password: 'Test12345',
      agreeTerms: true,
    },
  });
}

function uniquePhone(offset) {
  const tail = String(Date.now()).slice(-7) + String(offset);
  return '139' + tail.padStart(8, '0').slice(-8);
}

async function verifyBooking(host, user) {
  const base = '/api/v1/outings';
  const post = (url, token, body) => api(url, { token, method: 'POST', body });
  const {id} = await post(base, host, {
    title: '同行联调·限额徒步', place: '测试集合点', details: '本地自动测试',
    opensAt: 0, startsAt: Date.now()+300000, capacity: 1
  });
  const path = base+'/'+id;
  const reserve = () => post(path+'/reserve', user);
  const {ticket} = await reserve();
  if (!ticket) throw new Error('未生成票据');
  const mine = async () => (await api(base+'?mine=true', {token:user})).find(x => x.id===id);
  try {
    check((await reserve()).ticket===ticket,'重复报名返回相同凭证');
    await new Promise(r=>setTimeout(r,1100));
    const burst=await Promise.allSettled(Array.from({length:8},reserve));
    const duplicates=burst.filter(r=>r.status==='fulfilled' && r.value.ticket===ticket);
    const limited=burst.filter(r=>r.status==='rejected' && r.reason.status===400 &&
        r.reason.data?.message?.includes('操作频繁'));
    check(duplicates.length===5 && limited.length===3,'共享 Redis 账号限流',
          '通过 '+duplicates.length+' 次，限制 '+limited.length+' 次');
    for(let n=0;n<50 && (await mine())?.state!=='HELD';n++)
      await new Promise(r=>setTimeout(r,300));
    if ((await mine())?.state!=='HELD') throw new Error('报名消息未进入预留状态');
    await post(path+'/'+ticket+'/confirm',user);
    check((await mine())?.state==='CONFIRMED','异步预留后确认');
  } finally {
    await post(path+'/'+ticket+'/cancel',user);
  }
  const released=(await api(base,{token:host})).find(x=>x.id===id);
  check(released?.available===1,'取消后归还唯一名额');
}

async function checkFeedChange(id, owner, viewer) {
  async function verify(visible, label) {
    let streak=0;
    for(let i=0;i<36;i++){
      const page=await api('/api/v1/knowposts/feed?page=1&size=10',{token:viewer});
      const count=page.items.filter(item=>String(item.id)===String(id)).length;
      if(count>1) throw new Error('同一游记在一页中重复');
      streak=(count===Number(visible))?streak+1:0;
      if(streak===4){ok(label);return;}
      await new Promise(r=>setTimeout(r,200));
    }
    bad(label,'刷新后页面状态未收敛');
  }
  await verify(true,'另一账号能读取公开游记');
  const visibility=visible=>api('/api/v1/knowposts/'+id+'/visibility',{
    method:'PATCH',token:owner,body:{visible}
  });
  await visibility('private');
  try { await verify(false,'转为私密后从公开 Feed 消失'); }
  finally { await visibility('public'); }
  await verify(true,'恢复公开后 Feed 重新可见且无重复');
}

async function main() {
  console.log(`\n🔎 同行社区 E2E 冒烟（${BASE}）\n`);

  // ---------------------------------------------------------------- 1. 注册
  const phoneA = uniquePhone(0);
  const phoneB = uniquePhone(1);
  const a = await register(phoneA);
  ok('用户 A 注册', `id=${a.user.id}, phone=${phoneA}`);
  const b = await register(phoneB);
  ok('用户 B 注册', `id=${b.user.id}, phone=${phoneB}`);
  const tokenA = a.token.accessToken;
  const tokenB = b.token.accessToken;
  await verifyBooking(tokenA,tokenB);

  // ---------------------------------------------------------- 2. 系统消息
  const welcome = await api('/api/v1/notifications?page=1&size=10', { token: tokenA });
  check(welcome.total >= 1 && welcome.items.some((n) => n.type === 'SYSTEM'),
    '注册后收到系统欢迎消息', `total=${welcome.total}`);

  // ---------------------------------------------------------------- 3. 发帖
  const draft = await api('/api/v1/knowposts/drafts', { method: 'POST', token: tokenA });
  const postId = draft.id;
  ok('创建草稿', `postId=${postId}`);

  await api(`/api/v1/knowposts/${postId}`, {
    method: 'PATCH',
    token: tokenA,
    body: {
      title: 'MiniMQ 实战：Outbox 如何保证消息不丢',
      tagId: 1,
      tags: ['Java', 'MiniMQ', 'Outbox'],
      imgUrls: ['https://img.example.com/minimq.png'],
      visible: 'public',
      description: '从本地消息表到至少一次投递，拆解一条可靠异步链路。',
    },
  });
  ok('更新知文元数据');

  await api(`/api/v1/knowposts/${postId}/publish`, { method: 'POST', token: tokenA });
  ok('发布知文');

  const detail = await api(`/api/v1/knowposts/detail/${postId}`);
  check(detail.title.includes('Outbox'), '详情可读', detail.title);

  // --------------------------------------------------------------- 4. 关注
  const followed = await api(`/api/v1/relation/follow?toUserId=${a.user.id}`, {
    method: 'POST',
    token: tokenB,
  });
  check(followed === true, 'B 关注 A');

  // --------------------------------------------------------------- 5. 点赞
  const like = await api('/api/v1/action/like', {
    method: 'POST',
    token: tokenB,
    body: { entityType: 'knowpost', entityId: postId },
  });
  check(like.changed === true, 'B 点赞知文（状态翻转）');
  const likeAgain = await api('/api/v1/action/like', {
    method: 'POST',
    token: tokenB,
    body: { entityType: 'knowpost', entityId: postId },
  });
  check(likeAgain.changed === false, '重复点赞幂等（changed=false）');

  // --------------------------------------------------------------- 6. 评论
  const commentRes = await api(`/api/v1/knowposts/${postId}/comments`, {
    method: 'POST',
    token: tokenB,
    body: { content: 'Outbox 这段讲得很清楚，想问下重试上限怎么定？' },
  });
  const commentId = commentRes.id;
  check(!!commentId, 'B 发表评论', `commentId=${commentId}`);

  const replyRes = await api(`/api/v1/knowposts/${postId}/comments`, {
    method: 'POST',
    token: tokenA,
    body: { content: '按 broker 的最长重试窗口来定，这里取 8 次 / 60s 上限。', parentId: commentId },
  });
  check(!!replyRes.id, 'A 回复评论', `replyId=${replyRes.id}`);

  const comments = await api(`/api/v1/knowposts/${postId}/comments?page=1&size=10`);
  check(comments.total >= 1 && comments.items[0].replyCount >= 1,
    '评论分页与回复数正确', `total=${comments.total}, replyCount=${comments.items[0].replyCount}`);

  // --------------------------------------------------- 7. 等待异步链路收敛
  console.log('\n  ⏳ 等待 Outbox → MiniMQ → 消费者收敛（4s）...');
  await new Promise((r) => setTimeout(r, 4000));

  // --------------------------------------------------------------- 8. 通知
  const notifications = await api('/api/v1/notifications?page=1&size=20', { token: tokenA });
  const types = new Set(notifications.items.map((n) => n.type));
  check(types.has('FOLLOW'), 'A 收到关注通知');
  check(types.has('LIKE'), 'A 收到点赞通知');
  check(types.has('COMMENT'), 'A 收到评论通知');
  check(notifications.unreadCount >= 4, '未读数正确', `unread=${notifications.unreadCount}`);

  const bNotifications = await api('/api/v1/notifications?page=1&size=20', { token: tokenB });
  check(bNotifications.items.some((n) => n.type === 'COMMENT' && n.content.includes('回复')),
    'B 收到回复通知');

  // 标记已读
  const readRes = await api('/api/v1/notifications/read', {
    method: 'POST',
    token: tokenA,
    body: { all: true },
  });
  check(readRes.updated >= 1, '全部标记已读', `updated=${readRes.updated}`);
  const unreadAfter = await api('/api/v1/notifications/unread-count', { token: tokenA });
  check(unreadAfter.count === 0, '未读数归零');

  // ------------------------------------------------------------- 9. 热度榜
  await api('/api/v1/admin/rank/rebuild?days=30&limit=1000', { method: 'POST', token: tokenA });
  const rank = await api('/api/v1/rank/hot?limit=10');
  const ranked = rank.find((item) => item.postId === String(postId));
  check(!!ranked, '新帖进入热度榜', ranked ? `heat=${ranked.heat}` : '未找到');

  // ------------------------------------------------------------- 10. 分类
  const categories = await api('/api/v1/categories');
  check(categories.length >= 6, '分类列表可用', `count=${categories.length}`);
  const categoryPosts = await api('/api/v1/categories/1/knowposts?page=1&size=10');
  check(categoryPosts.items.some((item) => item.postId === String(postId)),
    '按分类可查到新帖');

  // ------------------------------------------------------------- 11. 搜索
  if(second) console.log('SKIP Elasticsearch in isolated two-instance test');
  else {
  let search = null;
  try {
    for (let attempt=0;attempt<20;attempt++){
      search = await api('/api/v1/search?q=MiniMQ&size=10');
      if (search.items?.some(item => String(item.id) === String(postId))) break;
      await new Promise(r=>setTimeout(r,500));
    }
  } catch (e) {
    bad('ES 搜索接口', e.message);
  }
  if (search) {
    check(Array.isArray(search.items) && search.items.some((item) => String(item.id) === String(postId)),
      'ES 全文检索命中新帖', `hits=${search.items?.length ?? 0}`);
  }

  }
  // --------------------------------------------------------- 12. Outbox 状态
  const outbox = await api('/api/v1/admin/outbox/stats', { token: tokenA });
  check((outbox.pending ?? 0) === 0 && (outbox.failed ?? 0) === 0,
    'Outbox 无积压/无失败', `pending=${outbox.pending}, sent=${outbox.sent}, failed=${outbox.failed}`);

  // --------------------------------------------------------- 13. 计数核对
  await new Promise((r) => setTimeout(r, 1500));
  const counters = await api(`/api/v1/counter/knowpost/${postId}`, { token: tokenA });
  check(Number(counters.counts?.like) === 1, '点赞计数最终一致（=1）', `like=${counters.counts?.like}`);

  await checkFeedChange(postId,tokenA,tokenB);
  console.log(`\n📊 结果：${passed} 通过，${failed} 失败\n`);
  if (failed > 0) {
    process.exitCode = 1;
  }
}

main().catch((e) => {
  console.error('\n💥 冒烟脚本异常：', e.message);
  process.exitCode = 1;
});
