'use strict';
// http-deck 웹 UI. 빌드 단계 없는 순수 JavaScript.

const LABEL = { pass: '● 통과', fail: '✕ 실패', error: '⚠ 오류', skipped: '– 건너뜀', running: '◌ 실행 중' };
const MARK = { 'new-fail': '▼ 새 실패', recovered: '▲ 복구' };
const LS = {
  get(k, d) { try { const v = localStorage.getItem('httpdeck.' + k); return v == null ? d : JSON.parse(v); } catch (e) { return d; } },
  set(k, v) { try { localStorage.setItem('httpdeck.' + k, JSON.stringify(v)); } catch (e) { /* 무시 */ } },
};

const S = {
  root: '', tree: null, tags: [], errors: [], count: 0, last: {},
  envs: [], envInfo: null, env: null,
  selTags: new Set(LS.get('tags', [])),
  expanded: new Set(LS.get('expanded', [])),
  expandedInit: LS.get('expandedInit', false),
  checked: new Set(),
  search: '',
  statusFilter: null,
  focusKey: null,
  openKey: null,
  run: null,            // 지금 보는 실행 (GET /api/runs/{id})
  runCache: {},         // id → 실행
  polling: null,
  nodes: new Map(),     // key → {node, parent, depth}
  reqs: [],             // 트리 순서의 요청 노드
  tab: 'pane-nav',
  disconnected: false,
};

const $ = (id) => document.getElementById(id);
const esc = (s) => String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const keyOf = (n) => (n.type === 'request' ? 'r:' + n.id : (n.type === 'file' ? 'f:' : 'd:') + n.path);

// ---------- 서버 통신 ----------
async function api(method, path, body) {
  let res;
  try {
    res = await fetch(path, {
      method,
      headers: body === undefined ? {} : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch (e) {
    setDisconnected(true);
    throw new Error('서버에 연결할 수 없습니다');
  }
  setDisconnected(false);
  const data = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(data.error || ('HTTP ' + res.status));
  return data;
}

function setDisconnected(v) {
  if (S.disconnected === v) return;
  S.disconnected = v;
  $('conn-banner').hidden = !v;
}

async function ping() {
  try {
    const r = await fetch('/api/ping', { cache: 'no-store' });
    setDisconnected(!r.ok);
  } catch (e) {
    setDisconnected(true);
  }
}

function toast(msg) {
  const bb = $('bottombar');
  const p = document.createElement('span');
  p.className = 'warn';
  p.textContent = msg;
  bb.appendChild(p);
  setTimeout(() => p.remove(), 6000);
}

// ---------- 초기화 ----------
async function init() {
  const envInfo = await api('GET', '/api/envs');
  S.envInfo = envInfo;
  S.envs = envInfo.envs;
  const saved = LS.get('env', null);
  S.env = S.envs.includes(saved) ? saved : (envInfo.default || S.envs[0] || null);
  renderEnv();
  await loadTree();
  await loadLatestRun();
  renderAll();
}

async function loadTree(reload) {
  const q = S.env ? '?env=' + encodeURIComponent(S.env) : '';
  const t = await api(reload ? 'POST' : 'GET', (reload ? '/api/reload' : '/api/tree') + q);
  S.root = t.root; S.tree = t.tree; S.tags = t.tags; S.errors = t.errors; S.count = t.count; S.last = t.last || {};
  indexTree();
  for (const tag of [...S.selTags]) if (!S.tags.includes(tag)) S.selTags.delete(tag);
  for (const k of [...S.checked]) if (!S.nodes.has(k)) S.checked.delete(k);
  if (!S.expandedInit) {
    for (const [k, v] of S.nodes) if (v.node.type !== 'request') S.expanded.add(k);
    S.expandedInit = true;
    LS.set('expandedInit', true);
    LS.set('expanded', [...S.expanded]);
  }
  if (S.openKey && !S.nodes.has(S.openKey)) S.openKey = null;
}

function indexTree() {
  S.nodes = new Map();
  S.reqs = [];
  const walk = (n, parent, depth) => {
    const k = keyOf(n);
    S.nodes.set(k, { node: n, parent, depth });
    if (n.type === 'request') S.reqs.push(n);
    (n.children || []).forEach((c) => walk(c, k, depth + 1));
  };
  if (S.tree) (S.tree.children || []).forEach((c) => walk(c, null, 0));
}

async function loadLatestRun() {
  const { runs } = await api('GET', '/api/runs');
  const r = runs.find((x) => x.env === S.env) || null;
  if (r) await showRun(r.id, false);
  else S.run = null;
}

async function fetchRun(id) {
  const run = await api('GET', '/api/runs/' + id);
  if (run.status !== 'running') S.runCache[id] = run;
  return run;
}

async function showRun(id, render = true) {
  S.run = S.runCache[id] || await fetchRun(id);
  if (S.run.status === 'running') startPolling(id);
  if (render) renderAll();
}

// ---------- 필터와 결과 조회 ----------
function runResult(id) {
  if (!S.run || !S.run.results) return null;
  for (let i = S.run.results.length - 1; i >= 0; i--) if (S.run.results[i].requestId === id) return S.run.results[i];
  return null;
}

/** 트리 표시용 상태: 지금 실행 → 같은 환경의 마지막 결과 순. */
function statusOf(id) {
  const r = runResult(id);
  if (r) return { status: r.status, mark: S.run.compare && S.run.compare[id], current: true };
  if (S.run && S.run.status === 'running' && S.run.current && runningIds().has(id)) return { status: 'running' };
  const l = S.last[id];
  if (l) return { status: l.status, current: false };
  return null;
}

function runningIds() {
  return S.runningSet || new Set();
}

function matchesFilters(n) {
  if (S.selTags.size && !n.tags.some((t) => S.selTags.has(t))) return false;
  if (S.search) {
    const q = S.search.toLowerCase();
    if (!(n.name.toLowerCase().includes(q) || n.method.toLowerCase().includes(q) || n.url.toLowerCase().includes(q))) return false;
  }
  if (S.statusFilter) {
    const r = runResult(n.id);
    if (!r || r.status !== S.statusFilter) return false;
  }
  return true;
}

function visibleReqs() { return S.reqs.filter(matchesFilters); }

function descReqs(n) {
  if (n.type === 'request') return [n];
  const out = [];
  (n.children || []).forEach((c) => out.push(...descReqs(c)));
  return out;
}

function checkedIds() {
  return S.reqs.filter((r) => S.checked.has('r:' + r.id)).map((r) => r.id);
}

// ---------- 렌더링 ----------
function renderAll() {
  renderEnv();
  renderTags();
  renderTree();
  renderRunButton();
  renderDetail();
  renderBottom();
  renderTabs();
}

function renderEnv() {
  const sel = $('env-select');
  const hint = $('env-hint');
  sel.innerHTML = '';
  if (!S.envs.length) {
    const o = document.createElement('option');
    o.textContent = '환경 없음';
    o.value = '';
    sel.appendChild(o);
    sel.disabled = true;
    hint.hidden = false;
    const files = (S.envInfo && S.envInfo.files) || ['http-client.env.json', 'http-client.private.env.json'];
    hint.innerHTML = '환경 파일이 없습니다. <code>' + esc(S.root || (S.envInfo && S.envInfo.root) || '') + '</code> 에 <code>' + esc(files[0]) +
      '</code> (비밀값은 <code>' + esc(files[1]) + '</code>)을 만드세요.';
  } else {
    sel.disabled = false;
    for (const e of S.envs) {
      const o = document.createElement('option');
      o.value = e; o.textContent = e;
      if (e === S.env) o.selected = true;
      sel.appendChild(o);
    }
    const errs = (S.envInfo && S.envInfo.errors) || [];
    hint.hidden = !errs.length;
    hint.textContent = errs.length ? '환경 파일 오류: ' + errs.join(' / ') : '';
  }
}

function renderTags() {
  const box = $('tag-filter');
  box.innerHTML = '';
  if (!S.tags.length) { box.innerHTML = '<span class="muted">태그 없음</span>'; return; }
  for (const t of S.tags) {
    const b = document.createElement('button');
    b.type = 'button';
    b.className = 'tag-chip';
    b.textContent = t;
    b.setAttribute('aria-pressed', S.selTags.has(t) ? 'true' : 'false');
    b.onclick = () => {
      if (S.selTags.has(t)) S.selTags.delete(t); else S.selTags.add(t);
      LS.set('tags', [...S.selTags]);
      renderTags(); renderTree(); renderRunButton();
    };
    box.appendChild(b);
  }
}

function statusBadge(st, big) {
  if (!st) return '';
  return '<span class="st ' + st + (big ? ' big' : '') + '">' + LABEL[st] + '</span>';
}

function markBadge(m) {
  return m ? '<span class="mark ' + m + '">' + MARK[m] + '</span>' : '';
}

/** 화면에 보이는 행 목록(펼침 상태 반영). */
function visibleRows() {
  const rows = [];
  const filtering = S.selTags.size || S.search || S.statusFilter;
  const walk = (n, depth) => {
    if (n.type === 'request') {
      if (matchesFilters(n)) rows.push({ n, depth });
      return;
    }
    const reqs = descReqs(n);
    const vis = reqs.filter(matchesFilters);
    if (filtering && !vis.length) return;
    rows.push({ n, depth });
    if (S.expanded.has(keyOf(n)) || filtering) (n.children || []).forEach((c) => walk(c, depth + 1));
  };
  if (S.tree) (S.tree.children || []).forEach((c) => walk(c, 0));
  return rows;
}

function renderTree() {
  const box = $('tree');
  const sf = $('status-filter');
  if (S.statusFilter) {
    sf.hidden = false;
    sf.innerHTML = '<span>' + LABEL[S.statusFilter] + ' 요청만 보는 중</span>';
    const b = document.createElement('button');
    b.type = 'button'; b.className = 'link'; b.textContent = '전체 보기';
    b.onclick = () => { S.statusFilter = null; renderTree(); renderBottom(); renderRunButton(); };
    sf.appendChild(b);
  } else {
    sf.hidden = true;
  }

  if (!S.count) {
    box.innerHTML = '<div class="empty"><p class="path">' + esc(S.root) + '</p><p><code>.http</code> 파일이 없습니다</p>' +
      '<p class="muted">이 폴더(하위 폴더 포함)에 <code>.http</code> 파일을 두고 “다시 읽기”를 누르세요.</p></div>';
    return;
  }
  const rows = visibleRows();
  if (!rows.length) {
    box.innerHTML = '<div class="empty">조건에 맞는 요청이 없습니다</div>';
    return;
  }
  if (!S.focusKey || !rows.some((r) => keyOf(r.n) === S.focusKey)) S.focusKey = keyOf(rows[0].n);
  // 실행 중 진행 상황으로 트리를 다시 그려도 키보드 포커스를 잃지 않게 합니다.
  const hadFocus = box.contains(document.activeElement);
  const frag = document.createDocumentFragment();
  for (const { n, depth } of rows) frag.appendChild(renderRow(n, depth));
  box.innerHTML = '';
  box.appendChild(frag);
  if (hadFocus) focusRow(false);
}

function renderRow(n, depth) {
  const k = keyOf(n);
  const row = document.createElement('div');
  row.className = 'row' + (k === S.focusKey ? ' focused' : '');
  row.setAttribute('role', 'treeitem');
  row.setAttribute('aria-level', String(depth + 1));
  row.dataset.key = k;
  row.id = 'node-' + btoa(unescape(encodeURIComponent(k))).replace(/[^A-Za-z0-9]/g, '');
  row.tabIndex = k === S.focusKey ? 0 : -1;
  row.style.paddingLeft = (4 + depth * 16) + 'px';
  if (k === S.openKey) row.setAttribute('aria-selected', 'true');

  const container = n.type !== 'request';
  const tw = document.createElement('span');
  tw.className = 'twisty';
  if (container) {
    const open = S.expanded.has(k) || S.selTags.size || S.search || S.statusFilter;
    row.setAttribute('aria-expanded', open ? 'true' : 'false');
    tw.textContent = open ? '▾' : '▸';
    tw.onclick = (e) => { e.stopPropagation(); toggleExpand(k); };
  }
  row.appendChild(tw);

  const cb = document.createElement('input');
  cb.type = 'checkbox';
  cb.tabIndex = -1;
  const reqs = container ? descReqs(n).filter(matchesFilters) : [n];
  const nChecked = reqs.filter((r) => S.checked.has('r:' + r.id)).length;
  cb.checked = reqs.length > 0 && nChecked === reqs.length;
  cb.indeterminate = nChecked > 0 && nChecked < reqs.length;
  row.setAttribute('aria-checked', cb.indeterminate ? 'mixed' : String(cb.checked));
  cb.setAttribute('aria-label', n.name + ' 선택');
  cb.onclick = (e) => { e.stopPropagation(); S.focusKey = k; toggleCheck(k); };
  row.appendChild(cb);

  if (container) {
    const ic = document.createElement('span');
    ic.className = 'icon';
    ic.textContent = n.type === 'folder' ? '📁' : '📄';
    ic.setAttribute('aria-hidden', 'true');
    row.appendChild(ic);
  } else {
    const m = document.createElement('span');
    m.className = 'method';
    m.textContent = n.method;
    row.appendChild(m);
  }
  const name = document.createElement('span');
  name.className = 'name';
  name.textContent = n.name;
  name.title = n.type === 'request' ? n.method + ' ' + n.url : n.path;
  name.onclick = () => { S.focusKey = k; openDetail(k); };
  row.appendChild(name);

  if (container) {
    const cnt = document.createElement('span');
    cnt.className = 'count';
    cnt.textContent = reqs.length;
    row.appendChild(cnt);
    const bad = descReqs(n).some((r) => r.error);
    if (bad) row.insertAdjacentHTML('beforeend', '<span class="st parse" title="파싱 오류가 있습니다">⚠ 파싱 오류</span>');
  } else {
    if (n.error) row.insertAdjacentHTML('beforeend', '<span class="st parse" title="' + esc(n.file + ':' + n.errorLine + ' ' + n.error) + '">⚠ 파싱 오류</span>');
    else if (n.unsupported) row.insertAdjacentHTML('beforeend', '<span class="st skipped">미지원</span>');
    const st = statusOf(n.id);
    if (st) {
      row.insertAdjacentHTML('beforeend', statusBadge(st.status) + (st.mark ? markBadge(st.mark) : ''));
      if (!st.current && st.status !== 'running') row.lastElementChild.style.opacity = '.6';
    }
  }
  row.addEventListener('click', () => { S.focusKey = k; focusRow(false); });
  return row;
}

function focusRow(scroll = true) {
  const box = $('tree');
  for (const el of box.querySelectorAll('.row')) {
    const on = el.dataset.key === S.focusKey;
    el.classList.toggle('focused', on);
    el.tabIndex = on ? 0 : -1;
    if (on) {
      el.focus({ preventScroll: !scroll });
      if (scroll) el.scrollIntoView({ block: 'nearest' });
    }
  }
}

function toggleExpand(k, force) {
  const open = force === undefined ? !S.expanded.has(k) : force;
  if (open) S.expanded.add(k); else S.expanded.delete(k);
  LS.set('expanded', [...S.expanded]);
  renderTree();
  focusRow(false);
}

function toggleCheck(k) {
  const { node } = S.nodes.get(k);
  const reqs = node.type === 'request' ? [node] : descReqs(node).filter(matchesFilters);
  const all = reqs.every((r) => S.checked.has('r:' + r.id));
  for (const r of reqs) { if (all) S.checked.delete('r:' + r.id); else S.checked.add('r:' + r.id); }
  renderTree();
  renderRunButton();
  focusRow(false);
}

function onTreeKey(e) {
  const rows = visibleRows();
  if (!rows.length) return;
  let i = rows.findIndex((r) => keyOf(r.n) === S.focusKey);
  if (i < 0) i = 0;
  const cur = rows[i];
  const k = keyOf(cur.n);
  const container = cur.n.type !== 'request';
  const filtering = S.selTags.size || S.search || S.statusFilter;
  switch (e.key) {
    case 'ArrowDown': i = Math.min(rows.length - 1, i + 1); break;
    case 'ArrowUp': i = Math.max(0, i - 1); break;
    case 'Home': i = 0; break;
    case 'End': i = rows.length - 1; break;
    case 'ArrowRight':
      if (container && !S.expanded.has(k) && !filtering) { toggleExpand(k, true); e.preventDefault(); return; }
      if (container && i + 1 < rows.length) i++;
      break;
    case 'ArrowLeft':
      if (container && S.expanded.has(k) && !filtering) { toggleExpand(k, false); e.preventDefault(); return; }
      {
        const p = S.nodes.get(k).parent;
        if (p) { const pi = rows.findIndex((r) => keyOf(r.n) === p); if (pi >= 0) i = pi; }
      }
      break;
    case ' ': case 'Spacebar':
      e.preventDefault();
      toggleCheck(k);
      return;
    case 'Enter':
      e.preventDefault();
      openDetail(k);
      return;
    default: return;
  }
  e.preventDefault();
  S.focusKey = keyOf(rows[i].n);
  focusRow(true);
}

// ---------- 실행 버튼 ----------
function runTargets() {
  const checked = checkedIds();
  if (checked.length) return { ids: checked, scope: describeSelection(checked), label: '선택한 ' + checked.length + '개 실행' };
  const vis = visibleReqs().map((r) => r.id);
  const parts = [];
  if (S.selTags.size) parts.push('태그: ' + [...S.selTags].join(', '));
  if (S.search) parts.push('검색: "' + S.search + '"');
  if (S.statusFilter) parts.push('상태: ' + LABEL[S.statusFilter]);
  return { ids: vis, scope: parts.length ? parts.join(' · ') : '전체', label: '보이는 요청 모두 실행 (' + vis.length + '개)' };
}

function describeSelection(ids) {
  const set = new Set(ids);
  if (ids.length === S.reqs.length) return '전체';
  if (ids.length === 1) { const r = S.reqs.find((x) => x.id === ids[0]); return '요청: ' + (r ? r.name : ids[0]); }
  for (const [, v] of S.nodes) {
    if (v.node.type === 'request') continue;
    const d = descReqs(v.node).map((r) => r.id);
    if (d.length === ids.length && d.every((x) => set.has(x))) return (v.node.type === 'file' ? '파일: ' : '폴더: ') + v.node.path;
  }
  return '선택 ' + ids.length + '개';
}

function isRunning() { return S.run && S.run.status === 'running'; }

function renderRunButton() {
  const b = $('run-btn');
  if (isRunning()) {
    b.textContent = '■ 중지';
    b.classList.add('stop');
    b.disabled = false;
    return;
  }
  b.classList.remove('stop');
  const t = runTargets();
  b.textContent = '▶ ' + t.label;
  b.disabled = !t.ids.length;
}

async function onRunClick() {
  if (isRunning()) {
    try { await api('POST', '/api/runs/' + S.run.id + '/stop'); } catch (e) { toast(e.message); }
    return;
  }
  const t = runTargets();
  if (!t.ids.length) return;
  await startRun(t.ids, t.scope);
}

async function startRun(ids, scope) {
  try {
    const { runId } = await api('POST', '/api/runs', { env: S.env, selection: ids, scope });
    beginRun(runId, ids);
  } catch (e) {
    toast('실행할 수 없습니다: ' + e.message);
  }
}

function beginRun(runId, ids) {
  S.statusFilter = null;
  S.runningSet = new Set(ids);
  S.run = { id: runId, status: 'running', results: [], total: ids.length, completed: 0, counts: {}, compare: {} };
  renderAll();
  startPolling(runId);
}

function startPolling(id) {
  if (S.polling) clearTimeout(S.polling);
  const tick = async () => {
    try {
      const run = await api('GET', '/api/runs/' + id);
      if (!S.run || S.run.id !== id) return;
      S.run = run;
      S.runningSet = new Set(run.results.map((r) => r.requestId).concat([...(S.runningSet || [])]));
      if (run.status === 'running') {
        renderTree(); renderBottom(); renderRunButton(); renderDetail(true);
        S.polling = setTimeout(tick, 300);
      } else {
        S.polling = null;
        S.runCache[id] = run;
        S.runningSet = null;
        const t = await api('GET', '/api/tree' + (S.env ? '?env=' + encodeURIComponent(S.env) : ''));
        S.last = t.last || {};
        renderAll();
      }
    } catch (e) {
      S.polling = setTimeout(tick, 1500);
    }
  };
  S.polling = setTimeout(tick, 200);
}

async function rerunFailed() {
  if (!S.run) return;
  try {
    const { runId, ids } = await api('POST', '/api/runs/' + S.run.id + '/rerun-failed');
    beginRun(runId, ids);
  } catch (e) {
    toast(e.message);
  }
}

// ---------- 아래쪽 막대 ----------
function renderBottom() {
  const bb = $('bottombar');
  bb.innerHTML = '';
  const r = S.run;
  if (!r) { bb.innerHTML = '<span class="muted">아직 실행하지 않았습니다</span>'; return; }
  if (r.status === 'running') {
    const done = r.completed || 0, total = r.total || 0;
    bb.innerHTML = '<progress max="' + total + '" value="' + done + '" aria-label="실행 진행"></progress>' +
      '<b>' + done + ' / ' + total + '</b>' +
      '<span>실행 중: ' + esc(r.current || '준비 중') + '</span>';
    return;
  }
  const c = r.counts || {};
  const lead = document.createElement('span');
  lead.className = 'muted';
  lead.textContent = (r.status === 'stopped' ? '중지된 실행' : '마지막 실행') + (r.env ? ' (' + r.env + ')' : '') + ':';
  bb.appendChild(lead);
  const parts = [['pass', '통과'], ['fail', '실패'], ['error', '오류'], ['skipped', '건너뜀']];
  parts.forEach(([st, label], i) => {
    const b = document.createElement('button');
    b.type = 'button';
    b.className = 'sum-btn st ' + st;
    b.textContent = LABEL[st].split(' ')[0] + ' ' + label + ' ' + (c[st] || 0);
    b.title = label + ' 요청만 트리에 보기';
    b.setAttribute('aria-pressed', S.statusFilter === st ? 'true' : 'false');
    b.onclick = () => {
      S.statusFilter = S.statusFilter === st ? null : st;
      renderTree(); renderBottom(); renderRunButton();
      focusRow(false);
    };
    bb.appendChild(b);
    if (i < parts.length - 1) bb.appendChild(document.createTextNode('·'));
  });
  bb.appendChild(document.createTextNode('· ' + ((r.durationMs || 0) / 1000).toFixed(1) + '초'));
  if ((c.fail || 0) + (c.error || 0) > 0) {
    const b = document.createElement('button');
    b.type = 'button';
    b.className = 'primary';
    b.textContent = '↻ 실패만 다시 실행';
    b.onclick = rerunFailed;
    bb.appendChild(b);
  }
  const when = document.createElement('span');
  when.className = 'muted';
  when.textContent = fmtTime(r.startedAt) + ' · ' + (r.scope || '');
  bb.appendChild(when);
}

function fmtTime(iso) {
  if (!iso) return '';
  const d = new Date(iso);
  const p = (x) => String(x).padStart(2, '0');
  return d.getFullYear() + '-' + p(d.getMonth() + 1) + '-' + p(d.getDate()) + ' ' + p(d.getHours()) + ':' + p(d.getMinutes()) + ':' + p(d.getSeconds());
}

// ---------- 상세 ----------
async function openDetail(k) {
  S.openKey = k;
  S.focusKey = k;
  renderTree();
  focusRow(false);
  await renderDetail();
  if (window.matchMedia('(max-width: 899px)').matches) {
    const n = S.nodes.get(k).node;
    setTab(n.type === 'request' && statusOf(n.id) ? 'pane-res' : 'pane-req');
  }
}

let detailSeq = 0;
async function renderDetail(progressOnly) {
  const req = $('pane-req');
  const res = $('pane-res');
  if (!S.openKey || !S.nodes.has(S.openKey)) {
    if (progressOnly) return;
    req.innerHTML = S.count ? '<div class="empty">트리에서 요청 이름을 누르거나 Enter 로 상세를 여세요</div>'
      : '<div class="empty"><p class="path">' + esc(S.root) + '</p><p><code>.http</code> 파일이 없습니다</p></div>';
    res.innerHTML = '<div class="empty">아직 실행하지 않았습니다</div>';
    return;
  }
  const { node } = S.nodes.get(S.openKey);
  if (node.type !== 'request') {
    if (progressOnly) return;
    renderContainer(node, req);
    renderContainerResult(node, res);
    return;
  }
  if (!progressOnly) {
    const seq = ++detailSeq;
    req.innerHTML = '<div class="muted">불러오는 중…</div>';
    try {
      const d = await api('GET', '/api/requests/' + encodeURIComponent(node.id) + (S.env ? '?env=' + encodeURIComponent(S.env) : ''));
      if (seq !== detailSeq) return;
      renderRequest(d, req);
    } catch (e) {
      req.innerHTML = '<div class="errbox">' + esc(e.message) + '</div>';
    }
  }
  await renderResult(node, res, progressOnly);
}

function renderContainer(n, el) {
  const reqs = descReqs(n);
  const errs = reqs.filter((r) => r.error);
  let h = '<h2>' + (n.type === 'folder' ? '📁 ' : '📄 ') + esc(n.name) + '</h2>';
  h += '<p class="muted mono">' + esc(n.path || '/') + '</p>';
  h += '<p>요청 ' + reqs.length + '개</p>';
  h += '<div class="actions"><button type="button" class="primary" id="unit-run">▶ 이 ' + (n.type === 'folder' ? '폴더' : '파일') + ' 실행 (' + reqs.length + '개)</button></div>';
  if (errs.length) {
    h += '<h3>파싱 오류</h3>';
    for (const r of errs) h += '<div class="errbox">⚠ <span class="mono">' + esc(r.file + ':' + r.errorLine) + '</span> — ' + esc(r.error) + '</div>';
  }
  el.innerHTML = h;
  $('unit-run').onclick = () => {
    if (isRunning()) return toast('이미 실행 중입니다');
    startRun(reqs.map((r) => r.id), (n.type === 'folder' ? '폴더: ' : '파일: ') + (n.path || '/'));
  };
  $('unit-run').disabled = isRunning();
}

function renderContainerResult(n, el) {
  const reqs = descReqs(n);
  const rows = reqs.map((r) => ({ r, st: statusOf(r.id) })).filter((x) => x.st);
  if (!rows.length) { el.innerHTML = '<div class="empty">아직 실행하지 않았습니다</div>'; return; }
  let h = '<h2>결과 요약</h2><table class="asr"><tr><th>상태</th><th>요청</th></tr>';
  for (const { r, st } of rows) h += '<tr><td>' + statusBadge(st.status) + ' ' + markBadge(st.mark) + '</td><td>' + esc(r.name) + '</td></tr>';
  el.innerHTML = h + '</table>';
}

function highlightVars(text, missing, pending) {
  return esc(text).replace(/\{\{\s*([^{}]+?)\s*\}\}/g, (m, name) => {
    const raw = name.replace(/&amp;/g, '&');
    if (missing.includes(raw)) return '<mark class="missing" title="정의되지 않은 변수">' + m + '</mark>';
    if (pending.includes(raw)) return '<mark class="pending" title="앞 요청의 @capture 로 채워집니다">' + m + '</mark>';
    return m;
  });
}

function renderRequest(d, el) {
  let h = '<h2>' + esc(d.name) + '</h2>';
  h += '<p class="muted mono">' + esc(d.file + ':' + d.line) + '</p>';
  if (d.tags.length) h += '<p>' + d.tags.map((t) => '<span class="tag">#' + esc(t) + '</span>').join('') + '</p>';
  if (d.error) h += '<div class="errbox"><b>⚠ 파싱 오류</b> <span class="mono">' + esc(d.file + ':' + d.errorLine) + '</span><br>' + esc(d.error) + '<br><span class="muted">이 요청은 실행할 수 없습니다.</span></div>';
  for (const w of d.warnings) h += '<p class="warn">⚠ ' + esc(w) + '</p>';
  if (d.missing.length) h += '<div class="errbox fail">정의되지 않은 변수: ' + d.missing.map((m) => '<code>' + esc(m) + '</code>').join(', ') + '<br><span class="muted">이대로 실행하면 요청을 보내지 않고 오류로 기록합니다.</span></div>';
  h += '<div class="actions"><button type="button" class="primary" id="unit-run">▶ 이 요청 실행</button></div>';

  h += '<h3>치환 미리보기' + (S.env ? ' (' + esc(S.env) + ')' : '') + '</h3>';
  const p = d.preview;
  let pv = esc(p.method) + ' ' + highlightVars(p.url, d.missing, d.pendingCaptures);
  for (const hd of p.headers) pv += '\n' + highlightVars(hd.name, d.missing, d.pendingCaptures) + ': ' + highlightVars(hd.value, d.missing, d.pendingCaptures);
  if (p.body) pv += '\n\n' + highlightVars(p.body, d.missing, d.pendingCaptures);
  h += '<pre>' + pv + '</pre>';
  if (d.pendingCaptures.length) h += '<p class="muted">실행할 때 앞 요청의 <code>@capture</code> 로 채워질 변수: ' + d.pendingCaptures.map((m) => '<code>' + esc(m) + '</code>').join(', ') + '</p>';

  h += '<h3>검증</h3><ul>';
  if (d.implicit) h += '<li>암묵 검증: <code>status &lt; 400</code> <span class="muted">(@expect 가 없을 때)</span></li>';
  for (const e of d.expects) h += '<li><code>' + esc(e) + '</code></li>';
  h += '</ul>';
  if (d.captures.length) h += '<h3>캡처</h3><ul>' + d.captures.map((c) => '<li><code>' + esc(c.var) + ' = ' + esc(c.path) + '</code></li>').join('') + '</ul>';
  if (d.noRedirect) h += '<p class="muted">리다이렉트를 따라가지 않습니다 (@no-redirect)</p>';
  h += '<details><summary>요청 원문</summary><pre>' + esc(d.raw) + '</pre></details>';
  el.innerHTML = h;
  const b = $('unit-run');
  b.disabled = isRunning() || !!d.error || d.unsupported;
  b.onclick = () => startRun([d.id], '요청: ' + d.name);
}

async function resultFor(id) {
  const r = runResult(id);
  if (r) return { r, run: S.run };
  const l = S.last[id];
  if (!l) return null;
  const run = S.runCache[l.runId] || await fetchRun(l.runId).catch(() => null);
  if (!run) return null;
  const rr = run.results[l.index];
  return rr ? { r: rr, run } : null;
}

let noteTimer = null;
async function renderResult(node, el, progressOnly) {
  if (progressOnly && el.querySelector('textarea:focus')) return;
  const found = await resultFor(node.id);
  if (!found) {
    if (isRunning() && runningIds().has(node.id)) { el.innerHTML = '<div class="empty">' + LABEL.running + '…</div>'; return; }
    el.innerHTML = '<div class="empty">아직 실행하지 않았습니다</div>';
    return;
  }
  const { r, run } = found;
  const mark = run.compare && run.compare[node.id];
  let h = '<div class="res-head">' + statusBadge(r.status, true) + markBadge(mark);
  if (r.response) h += '<span>응답 코드 <b>' + r.response.status + '</b></span>';
  h += '<span>' + r.timeMs + ' ms</span></div>';
  h += '<p class="muted">' + (run === S.run ? '현재 실행' : '이전 실행') + ' · ' + esc(fmtTime(run.startedAt)) + (run.env ? ' · ' + esc(run.env) : '') + '</p>';
  const c = run.counts || {};
  if (run === S.run && run.status !== 'running' && (c.fail || 0) + (c.error || 0) > 0) {
    h += '<div class="actions"><button type="button" id="res-rerun">↻ 실패만 다시 실행</button></div>';
  }
  if (r.error) h += '<div class="errbox' + (r.status === 'error' ? '' : '') + '">' + esc(r.error) + '</div>';

  if (r.assertions && r.assertions.length) {
    const sorted = [...r.assertions].sort((a, b) => (a.pass === b.pass ? 0 : a.pass ? 1 : -1));
    h += '<h3>검증 결과</h3><table class="asr"><thead><tr><th>결과</th><th>검증</th><th>기대값</th><th>실제값</th></tr></thead><tbody>';
    for (const a of sorted) {
      h += '<tr class="' + (a.pass ? 'ok' : 'bad') + '"><td>' + (a.pass ? statusBadge('pass') : statusBadge('fail')) + '</td><td><code>' + esc(a.expr) + '</code>' +
        (a.implicit ? ' <span class="muted">암묵 검증</span>' : '') + '</td><td><code>' + esc(a.expected) + '</code></td><td><code>' + esc(a.actual) + '</code></td></tr>';
    }
    h += '</tbody></table>';
  }
  for (const w of r.warnings || []) h += '<p class="warn">⚠ ' + esc(w) + '</p>';

  h += '<div class="note-box"><h3><label for="note">QA 메모</label></h3><textarea id="note" placeholder="이 결과에 대한 메모 (입력을 멈추면 1초 뒤 저장)">' + esc(r.note || '') + '</textarea><div class="note-status" id="note-status"></div></div>';

  if (r.response) {
    h += '<h3>응답 본문' + (r.response.truncated ? ' <span class="warn">(256 KB 넘어서 잘림)</span>' : '') + '</h3><pre>' + esc(prettyBody(r.response.body, r.response.headers)) + '</pre>';
    h += '<details><summary>응답 헤더 (' + r.response.headers.length + ')</summary><pre>' + r.response.headers.map((x) => esc(x.name) + ': ' + esc(x.value)).join('\n') + '</pre></details>';
  }
  if (r.request) {
    let rq = esc(r.request.method) + ' ' + esc(r.request.url);
    for (const x of r.request.headers) rq += '\n' + esc(x.name) + ': ' + esc(x.value);
    if (r.request.body) rq += '\n\n' + esc(r.request.body);
    h += '<details><summary>보낸 요청</summary><pre>' + rq + '</pre></details>';
  }
  el.innerHTML = h;
  const rb = $('res-rerun');
  if (rb) rb.onclick = rerunFailed;
  const ta = $('note');
  const ns = $('note-status');
  ta.oninput = () => {
    ns.textContent = '입력 중…';
    ns.className = 'note-status';
    clearTimeout(noteTimer);
    const runId = run.id, index = r.index, value = ta.value;
    noteTimer = setTimeout(async () => {
      try {
        await api('PUT', '/api/runs/' + runId + '/results/' + index + '/note', { note: value });
        r.note = value;
        if (S.runCache[runId]) S.runCache[runId].results[index].note = value;
        ns.textContent = '✓ 저장됨';
        ns.className = 'note-status saved';
      } catch (e) {
        ns.textContent = '저장하지 못했습니다: ' + e.message;
      }
    }, 1000);
  };
}

function prettyBody(body, headers) {
  const ct = (headers.find((h) => h.name.toLowerCase() === 'content-type') || {}).value || '';
  const t = (body || '').trim();
  if (ct.includes('json') || t.startsWith('{') || t.startsWith('[')) {
    try { return JSON.stringify(JSON.parse(t), null, 2); } catch (e) { /* 원문 */ }
  }
  return body;
}

// ---------- 탭 (좁은 화면) ----------
function setTab(id) {
  S.tab = id;
  renderTabs();
}

function renderTabs() {
  for (const b of document.querySelectorAll('.tabs [role=tab]')) {
    const on = b.dataset.pane === S.tab;
    b.setAttribute('aria-selected', on ? 'true' : 'false');
    b.tabIndex = on ? 0 : -1;
  }
  for (const p of document.querySelectorAll('.pane')) p.classList.toggle('active', p.id === S.tab);
}

// ---------- 실행 기록 ----------
let historySel = null;
async function openHistory() {
  const ov = $('history');
  ov.hidden = false;
  historySel = null;
  await renderHistory();
  $('history-close').focus();
}

async function renderHistory() {
  const body = $('history-body');
  let runs;
  try { runs = (await api('GET', '/api/runs')).runs; } catch (e) { body.innerHTML = '<div class="errbox">' + esc(e.message) + '</div>'; return; }
  if (!runs.length) { body.innerHTML = '<div class="empty">실행 기록이 없습니다</div>'; return; }
  let h = '<table class="runs"><thead><tr><th>시각</th><th>환경</th><th>범위</th><th>결과</th></tr></thead><tbody>';
  for (const r of runs) {
    const c = r.counts || {};
    h += '<tr class="' + (r.id === historySel ? 'sel' : '') + '"><td><button type="button" class="pick" data-id="' + esc(r.id) + '">' + esc(fmtTime(r.startedAt)) + '</button></td><td>' + esc(r.env || '환경 없음') + '</td><td>' + esc(r.scope || '') +
      (r.status === 'running' ? ' ' + statusBadge('running') : r.status === 'stopped' ? ' <span class="muted">(중지됨)</span>' : '') + '</td><td>' +
      statusBadge('pass') + ' ' + (c.pass || 0) + ' ' + statusBadge('fail') + ' ' + (c.fail || 0) + ' ' + statusBadge('error') + ' ' + (c.error || 0) + ' ' + statusBadge('skipped') + ' ' + (c.skipped || 0) + '</td></tr>';
    if (r.id === historySel) {
      h += '<tr class="sel"><td colspan="4"><div class="run-actions">' +
        '<a class="button" id="dl-report" href="/api/runs/' + esc(r.id) + '/report" download="httpdeck-report-' + esc(r.id) + '.html">⬇ 리포트 내려받기</a> ' +
        '<a href="/api/runs/' + esc(r.id) + '/report?inline=1" target="_blank" rel="noopener">새 탭에서 보기</a> · ' +
        '<span class="muted">이 실행을 화면에 불러왔습니다</span></div></td></tr>';
    }
  }
  body.innerHTML = h + '</tbody></table>';
  for (const b of body.querySelectorAll('button.pick')) {
    b.onclick = async () => {
      historySel = b.dataset.id;
      S.statusFilter = null;
      try { await showRun(historySel); } catch (e) { toast(e.message); }
      await renderHistory();
      const dl = $('dl-report');
      if (dl) dl.focus();
    };
  }
}

function closeHistory() {
  $('history').hidden = true;
  $('history-btn').focus();
}

// ---------- 이벤트 연결 ----------
function wire() {
  $('env-select').onchange = async (e) => {
    S.env = e.target.value || null;
    LS.set('env', S.env);
    S.statusFilter = null;
    await loadTree();
    if (!isRunning()) await loadLatestRun();
    renderAll();
  };
  $('run-btn').onclick = onRunClick;
  $('reload-btn').onclick = async () => {
    try {
      S.envInfo = await api('GET', '/api/envs');
      S.envs = S.envInfo.envs;
      if (!S.envs.includes(S.env)) S.env = S.envInfo.default || S.envs[0] || null;
      await loadTree(true);
      renderAll();
    } catch (e) { toast(e.message); }
  };
  $('history-btn').onclick = openHistory;
  $('history-close').onclick = closeHistory;
  $('history').addEventListener('click', (e) => { if (e.target.id === 'history') closeHistory(); });
  document.addEventListener('keydown', (e) => { if (e.key === 'Escape' && !$('history').hidden) closeHistory(); });
  $('retry-btn').onclick = async () => {
    try { await init(); } catch (e) { setDisconnected(true); }
  };
  $('search').oninput = (e) => { S.search = e.target.value.trim(); renderTree(); renderRunButton(); };
  $('tree').addEventListener('keydown', onTreeKey);
  for (const b of document.querySelectorAll('.tabs [role=tab]')) {
    b.onclick = () => setTab(b.dataset.pane);
    b.onkeydown = (e) => {
      const tabs = [...document.querySelectorAll('.tabs [role=tab]')];
      const i = tabs.indexOf(b);
      if (e.key === 'ArrowRight' || e.key === 'ArrowLeft') {
        const n = tabs[(i + (e.key === 'ArrowRight' ? 1 : tabs.length - 1)) % tabs.length];
        setTab(n.dataset.pane);
        n.focus();
        e.preventDefault();
      }
    };
  }
  setInterval(ping, 3000);
}

wire();
renderTabs();
init().catch((e) => {
  if (!S.disconnected) toast(e.message);
});
