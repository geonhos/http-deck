'use strict';
// http-deck web UI. Plain JavaScript, no build step, no network access except this server.

const $ = (id) => document.getElementById(id);

/** Creates an element. attrs: props/attributes; kids: nodes or strings (always text). */
function el(tag, attrs, ...kids) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (v === null || v === undefined || v === false) continue;
    if (k === 'class') e.className = v;
    else if (k === 'text') e.textContent = v;
    else if (k.startsWith('on')) e.addEventListener(k.slice(2), v);
    else if (k in e && typeof v !== 'string') e[k] = v;
    else e.setAttribute(k, v === true ? '' : v);
  }
  for (const kid of kids.flat()) {
    if (kid === null || kid === undefined || kid === false) continue;
    e.append(kid instanceof Node ? kid : document.createTextNode(String(kid)));
  }
  return e;
}

const STATUS = {
  pass: ['●', '통과'], fail: ['✕', '실패'], error: ['!', '오류'],
  skipped: ['–', '건너뜀'], running: ['⟳', '실행 중'], pending: ['…', '대기'],
};
const statusText = (s) => (STATUS[s] ? STATUS[s][0] + ' ' + STATUS[s][1] : '');
const statusBadge = (s, cls = 'st') => el('span', { class: cls + ' ' + s, text: statusText(s) });
const CMP = { 'new-fail': '▼ 새 실패', recovered: '▲ 복구' };
const cmpBadge = (c) => (c && CMP[c] ? el('span', { class: 'cmp ' + c, text: CMP[c] }) : null);
const seconds = (ms) => (ms / 1000).toFixed(1) + '초';

const S = {
  root: '', tree: null, tags: [], errors: [], envInfo: null, env: '',
  selTags: new Set(), search: '', statusFilter: null,
  expanded: null, checked: new Set(),
  nodes: new Map(), order: [], rootKey: null,
  focusKey: null, openKey: null, detail: null,
  run: null, cur: new Map(), results: new Map(), compare: {},
  pollTimer: null, tab: 'nav', online: true, rightSig: '',
};

// ------------------------------------------------------------ storage

const store = {
  key: (k) => 'httpdeck:' + S.root + ':' + k,
  get(k, d) {
    try { const v = localStorage.getItem(this.key(k)); return v === null ? d : JSON.parse(v); } catch { return d; }
  },
  set(k, v) { try { localStorage.setItem(this.key(k), JSON.stringify(v)); } catch { /* ignore */ } },
};

// ------------------------------------------------------------ server

async function api(method, path, body) {
  let res;
  try {
    res = await fetch('/api/' + path, {
      method,
      headers: body !== undefined ? { 'Content-Type': 'application/json' } : {},
      body: body !== undefined ? JSON.stringify(body) : undefined,
      cache: 'no-store',
    });
  } catch (e) {
    setOnline(false);
    throw e;
  }
  setOnline(true);
  const data = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(data.error || ('HTTP ' + res.status));
  return data;
}

function setOnline(ok) {
  if (S.online === ok) return;
  S.online = ok;
  $('offline').hidden = ok;
}

async function heartbeat() {
  try { await api('GET', 'ping'); } catch { /* banner shown by api() */ }
}

async function retry() {
  try {
    await api('GET', 'ping');
    await init();
  } catch { /* still offline */ }
}

function toast(msg) {
  alert(msg);
}

// ------------------------------------------------------------ init

async function init() {
  const envInfo = await api('GET', 'envs');
  S.envInfo = envInfo;
  S.root = envInfo.root;
  S.selTags = new Set(store.get('tags', []));
  const exp = store.get('expanded', null);
  S.expanded = exp ? new Set(exp) : null;
  const saved = store.get('env', null);
  S.env = envInfo.envs.includes(saved) ? saved : (envInfo.default || envInfo.envs[0] || '');
  renderEnv();
  await loadTree(await api('GET', 'tree'));
  const runs = (await api('GET', 'runs')).runs;
  if (runs.length) {
    await showRun(runs[0].id);
  } else {
    render();
  }
}

async function loadTree(data) {
  S.tree = data.tree;
  S.tags = data.tags;
  S.errors = data.errors;
  S.nodes = new Map();
  S.order = [];
  const walk = (n, parent, level) => {
    const key = n.type === 'request' ? 'r:' + n.id : (n.type === 'file' ? 'f:' : 'd:') + n.path;
    const node = { key, type: n.type, data: n, parent, level, children: [] };
    S.nodes.set(key, node);
    if (n.type === 'request') S.order.push(n.id);
    for (const c of n.children || []) node.children.push(walk(c, key, level + 1));
    return key;
  };
  S.rootKey = walk(data.tree, null, 1);
  if (!S.expanded) {
    S.expanded = new Set([...S.nodes.values()].filter((n) => n.type !== 'request').map((n) => n.key));
  }
  S.expanded.add(S.rootKey);
  for (const t of [...S.selTags]) if (!S.tags.some((x) => x.name === t)) S.selTags.delete(t);
  for (const id of [...S.checked]) if (!S.nodes.has('r:' + id)) S.checked.delete(id);
  if (S.openKey && !S.nodes.has(S.openKey)) S.openKey = null;
  if (!S.focusKey || !S.nodes.has(S.focusKey)) S.focusKey = S.rootKey;
}

// ------------------------------------------------------------ runs

/** Loads a run (and the runs it re-ran, for requests it did not include) and displays it. */
async function showRun(id) {
  const run = await api('GET', 'runs/' + id);
  const layers = [run];
  let parent = run.rerunOf;
  for (let i = 0; parent && i < 5; i++) {
    try {
      const p = await api('GET', 'runs/' + parent);
      layers.push(p);
      parent = p.rerunOf;
    } catch { break; }
  }
  setRun(run, layers);
  if (run.state === 'running') schedulePoll(run.id);
  render();
}

function setRun(run, layers) {
  S.run = run;
  S.compare = run.compare || {};
  S.cur = new Map();
  for (const r of run.results) S.cur.set(r.id, Object.assign(r, { _run: run.id }));
  const merged = new Map();
  for (const layer of (layers || [run]).slice().reverse()) {
    for (const r of layer.results) {
      if (layer === run || (r.status !== 'pending' && r.status !== 'running')) merged.set(r.id, Object.assign(r, { _run: layer.id }));
    }
  }
  S.results = merged;
}

function schedulePoll(id) {
  clearTimeout(S.pollTimer);
  S.pollTimer = setTimeout(() => poll(id), 300);
}

async function poll(id) {
  let run;
  try { run = await api('GET', 'runs/' + id); } catch { return; }
  const prevLayers = [];
  if (S.run && S.run.id === id) {
    // keep layers from older runs
    for (const [rid, r] of S.results) if (r._run !== id && !run.results.some((x) => x.id === rid)) prevLayers.push(r);
  }
  setRun(run);
  for (const r of prevLayers) if (!S.results.has(r.id)) S.results.set(r.id, r);
  if (run.state === 'running') schedulePoll(id);
  render();
}

async function startRun(selection) {
  if (S.run && S.run.state === 'running') return;
  try {
    const r = await api('POST', 'runs', { env: S.env, selection });
    S.statusFilter = null;
    const keep = new Map(S.results);
    S.run = { id: r.runId, state: 'running', results: [], counts: {}, progress: { done: 0, total: r.total } };
    S.cur = new Map();
    S.results = keep;
    render();
    await poll(r.runId);
  } catch (e) {
    if (S.online) toast('실행하지 못했습니다: ' + e.message);
  }
}

async function stopRun() {
  if (!S.run) return;
  try { await api('POST', 'runs/' + S.run.id + '/stop'); } catch { /* ignore */ }
}

async function rerunFailed() {
  if (!S.run || S.run.state === 'running') return;
  try {
    const r = await api('POST', 'runs/' + S.run.id + '/rerun-failed');
    S.statusFilter = null;
    await poll(r.runId);
  } catch (e) {
    if (S.online) toast('다시 실행하지 못했습니다: ' + e.message);
  }
}

const running = () => S.run && S.run.state === 'running';

// ------------------------------------------------------------ tree model

function reqVisible(id) {
  const n = S.nodes.get('r:' + id).data;
  if (S.selTags.size && !n.tags.some((t) => S.selTags.has(t))) return false;
  if (S.search) {
    const q = S.search.toLowerCase();
    if (![n.name, n.method, n.url].some((x) => (x || '').toLowerCase().includes(q))) return false;
  }
  if (S.statusFilter) {
    const r = S.cur.get(id);
    if (!r || r.status !== S.statusFilter) return false;
  }
  return true;
}

function filtering() {
  return S.selTags.size > 0 || S.search !== '' || S.statusFilter !== null;
}

function descIds(key, onlyVisible) {
  const out = [];
  const walk = (k) => {
    const n = S.nodes.get(k);
    if (n.type === 'request') {
      if (!onlyVisible || reqVisible(n.data.id)) out.push(n.data.id);
    } else n.children.forEach(walk);
  };
  walk(key);
  return out;
}

function visibleIds() {
  return S.order.filter(reqVisible);
}

function nodeVisible(key) {
  const n = S.nodes.get(key);
  if (!filtering()) return true;
  if (n.type === 'request') return reqVisible(n.data.id);
  return descIds(key, true).length > 0;
}

function isExpanded(key) {
  return S.expanded.has(key) || S.search !== '' || S.statusFilter !== null;
}

function flatRows() {
  const rows = [];
  const walk = (key) => {
    if (!nodeVisible(key)) return;
    rows.push(key);
    const n = S.nodes.get(key);
    if (n.type !== 'request' && isExpanded(key)) n.children.forEach(walk);
  };
  walk(S.rootKey);
  return rows;
}

function checkState(key) {
  const ids = S.nodes.get(key).type === 'request' ? [S.nodes.get(key).data.id] : descIds(key, true);
  if (!ids.length) return 'off';
  const n = ids.filter((id) => S.checked.has(id)).length;
  return n === 0 ? 'off' : n === ids.length ? 'on' : 'mixed';
}

function toggleCheck(key) {
  const node = S.nodes.get(key);
  const ids = node.type === 'request' ? [node.data.id] : descIds(key, true);
  if (checkState(key) === 'on') ids.forEach((id) => S.checked.delete(id));
  else ids.forEach((id) => S.checked.add(id));
  render();
}

function setExpanded(key, on) {
  if (on) S.expanded.add(key); else S.expanded.delete(key);
  store.set('expanded', [...S.expanded]);
  render();
}

// ------------------------------------------------------------ render

function render() {
  renderRunButton();
  renderTags();
  renderStatusFilter();
  renderTree();
  renderCenter();
  renderRight();
  renderBottom();
}

function renderEnv() {
  const sel = $('env');
  sel.textContent = '';
  const info = S.envInfo;
  if (!info.envs.length) {
    sel.append(el('option', { value: '', text: '환경 없음' }));
    sel.disabled = true;
    $('envHint').hidden = false;
    $('envHint').textContent = '환경 파일이 없습니다. 필요한 파일: ' + info.files.join(', ') + ' (위치: ' + info.root + ')';
  } else {
    sel.disabled = false;
    for (const name of info.envs) sel.append(el('option', { value: name, text: name }));
    sel.value = S.env;
    const errs = info.errors || [];
    $('envHint').hidden = errs.length === 0;
    $('envHint').textContent = errs.length ? '환경 파일 오류: ' + errs.join('; ') : '';
  }
}

function renderRunButton() {
  const b = $('runBtn');
  if (running()) {
    b.textContent = '중지';
    b.className = 'danger';
    b.disabled = false;
    return;
  }
  b.className = 'primary';
  if (S.checked.size) {
    b.textContent = '선택한 ' + S.checked.size + '개 실행';
    b.disabled = false;
  } else {
    const n = visibleIds().length;
    b.textContent = '보이는 요청 모두 실행 (' + n + '개)';
    b.disabled = n === 0;
  }
}

function onRunButton() {
  if (running()) { stopRun(); return; }
  if (S.checked.size) {
    const ids = S.order.filter((id) => S.checked.has(id));
    startRun({ kind: 'ids', ids, label: '선택한 ' + ids.length + '개' });
    return;
  }
  const ids = visibleIds();
  const parts = [];
  if (S.selTags.size) parts.push('태그: ' + [...S.selTags].join(', '));
  if (S.search) parts.push('검색: ' + S.search);
  if (S.statusFilter) parts.push('상태: ' + STATUS[S.statusFilter][1]);
  if (!parts.length) startRun({ kind: 'all', label: '전체' });
  else startRun({ kind: 'ids', ids, label: parts.join(' · ') });
}

function renderTags() {
  const box = $('tags');
  box.textContent = '';
  for (const t of S.tags) {
    const on = S.selTags.has(t.name);
    box.append(el('button', {
      type: 'button', class: 'tag-chip', 'aria-pressed': on ? 'true' : 'false',
      title: '태그 ' + t.name + ' (' + t.count + '개)',
      onclick: () => {
        if (S.selTags.has(t.name)) S.selTags.delete(t.name); else S.selTags.add(t.name);
        store.set('tags', [...S.selTags]);
        render();
      },
    }, t.name + ' ' + t.count));
  }
}

function renderStatusFilter() {
  const box = $('statusFilter');
  box.textContent = '';
  if (!S.statusFilter) { box.hidden = true; return; }
  box.hidden = false;
  box.append(el('span', {}, '상태 필터: ', statusBadge(S.statusFilter)),
    el('button', { type: 'button', onclick: () => { S.statusFilter = null; render(); } }, '필터 해제'));
}

function renderTree() {
  const tree = $('tree');
  const hadFocus = tree.contains(document.activeElement);
  tree.textContent = '';
  const msg = $('treeMsg');
  msg.textContent = '';
  if (!S.order.length && !(S.tree.children || []).length) {
    msg.append(el('code', { class: 'path', text: S.root }),
      el('span', {}, el('code', { text: '.http' }), ' 파일이 없습니다'));
    return;
  }
  const rows = flatRows();
  if (rows.length <= 1 && filtering()) msg.textContent = '조건에 맞는 요청이 없습니다.';
  if (!rows.includes(S.focusKey)) S.focusKey = rows[0];
  if (S.checked.size) {
    msg.append(el('span', {}, '선택 ' + S.checked.size + '개 '),
      el('button', { type: 'button', class: 'link', onclick: () => { S.checked.clear(); render(); } }, '선택 해제'));
  }
  for (const key of rows) tree.append(treeRow(key));
  if (hadFocus) focusKey(S.focusKey);
}

function treeRow(key) {
  const n = S.nodes.get(key);
  const d = n.data;
  const isReq = n.type === 'request';
  const st = checkState(key);
  const row = el('div', {
    class: 'row' + (S.openKey === key ? ' open' : ''), role: 'treeitem', 'data-key': key,
    'aria-level': String(n.level), 'aria-selected': st === 'on' ? 'true' : 'false',
    tabindex: key === S.focusKey ? '0' : '-1',
    style: 'padding-left:' + (4 + (n.level - 1) * 16) + 'px',
  });
  if (!isReq) row.setAttribute('aria-expanded', isExpanded(key) ? 'true' : 'false');
  row.append(el('span', {
    class: 'twisty', 'aria-hidden': 'true', text: isReq ? '' : isExpanded(key) ? '▾' : '▸',
    onclick: (e) => { e.stopPropagation(); if (!isReq) setExpanded(key, !S.expanded.has(key)); },
  }));
  const cb = el('input', {
    type: 'checkbox', tabindex: '-1', 'aria-hidden': 'true',
    title: '실행 대상으로 선택',
    onclick: (e) => { e.stopPropagation(); e.preventDefault(); S.focusKey = key; toggleCheck(key); },
  });
  cb.checked = st === 'on';
  cb.indeterminate = st === 'mixed';
  row.append(cb);
  const label = el('span', { class: 'label', onclick: () => { S.focusKey = key; openNode(key); focusKey(key); } });
  if (isReq) {
    label.append(el('span', { class: 'method', text: d.method || '?' }), d.name);
  } else {
    label.append((n.type === 'folder' ? '📁 ' : '📄 ') + d.name + ' ', el('span', { class: 'count', text: '(' + d.count + ')' }));
  }
  row.append(label);
  const problems = isReq ? d.errors.length : (d.errors || []).length;
  if (problems) row.append(el('span', { class: 'warn', text: '⚠ 파싱 오류' + (isReq ? '' : ' ' + problems) }));
  if (isReq && d.unsupported) row.append(el('span', { class: 'warn', text: '⚠ 미지원' }));
  if (isReq) {
    const r = S.results.get(d.id);
    if (r) row.append(statusBadge(r.status));
    const c = cmpBadge(S.run && S.cur.has(d.id) ? S.compare[d.id] : null);
    if (c) row.append(c);
  }
  row.addEventListener('focus', () => { S.focusKey = key; });
  let label2 = (isReq ? (d.method + ' ') : '') + d.name;
  if (isReq && S.results.get(d.id)) label2 += ', ' + STATUS[S.results.get(d.id).status][1];
  if (st === 'on') label2 += ', 선택됨';
  row.setAttribute('aria-label', label2);
  return row;
}

function focusKey(key) {
  const row = $('tree').querySelector('[data-key="' + CSS.escape(key) + '"]');
  if (!row) return;
  for (const r of $('tree').querySelectorAll('.row[tabindex="0"]')) r.tabIndex = -1;
  row.tabIndex = 0;
  row.focus();
  S.focusKey = key;
}

function onTreeKey(e) {
  const rows = flatRows();
  const i = rows.indexOf(S.focusKey);
  const key = rows[i];
  const node = key && S.nodes.get(key);
  switch (e.key) {
    case 'ArrowDown': focusKey(rows[Math.min(i + 1, rows.length - 1)]); break;
    case 'ArrowUp': focusKey(rows[Math.max(i - 1, 0)]); break;
    case 'Home': focusKey(rows[0]); break;
    case 'End': focusKey(rows[rows.length - 1]); break;
    case 'ArrowRight':
      if (node && node.type !== 'request') {
        if (!isExpanded(key)) setExpanded(key, true);
        else if (rows[i + 1] && S.nodes.get(rows[i + 1]).parent === key) focusKey(rows[i + 1]);
      }
      break;
    case 'ArrowLeft':
      if (node && node.type !== 'request' && isExpanded(key) && S.expanded.has(key) && key !== S.rootKey) setExpanded(key, false);
      else if (node && node.parent) focusKey(node.parent);
      break;
    case ' ':
    case 'Spacebar':
      if (key) toggleCheck(key);
      break;
    case 'Enter':
      if (key) openNode(key);
      break;
    default:
      return;
  }
  e.preventDefault();
}

// ------------------------------------------------------------ detail panes

async function openNode(key, opts = {}) {
  S.openKey = key;
  S.focusKey = key;
  S.rightSig = '';
  const n = S.nodes.get(key);
  S.detail = null;
  if (n.type === 'request') {
    const id = n.data.id;
    try {
      const d = await api('GET', 'requests/' + encodeURIComponent(id) + '?env=' + encodeURIComponent(S.env));
      if (S.openKey === key) S.detail = d;
    } catch (e) {
      if (S.openKey === key) S.detail = { loadError: e.message };
    }
  }
  setTab(opts.tab || (n.type === 'request' ? 'req' : 'req'), false);
  render();
}

function renderCenter() {
  const pane = $('pane-req');
  pane.textContent = '';
  if (!S.openKey || !S.nodes.has(S.openKey)) {
    pane.append(el('p', { class: 'empty', text: '왼쪽 트리에서 요청을 고르세요.' }));
    return;
  }
  const n = S.nodes.get(S.openKey);
  if (n.type !== 'request') { pane.append(...groupDetail(n)); return; }
  const d = S.detail;
  if (!d) { pane.append(el('p', { class: 'empty', text: '불러오는 중…' })); return; }
  if (d.loadError) { pane.append(el('p', { class: 'undef-note', text: '불러오지 못했습니다: ' + d.loadError })); return; }

  pane.append(el('h2', { text: d.name }));
  if (d.tags.length) pane.append(el('div', {}, d.tags.map((t) => el('span', { class: 'tag', text: t }))));
  pane.append(el('dl', { class: 'kv' },
    el('dt', { text: '위치' }), el('dd', {}, el('code', { text: d.file + ':' + d.line })),
    el('dt', { text: 'id' }), el('dd', {}, el('code', { text: d.id }))));
  if (d.errors.length) {
    pane.append(el('h3', { text: '⚠ 파싱 오류 — 이 요청은 실행할 수 없습니다' }),
      el('ul', { class: 'errors' }, d.errors.map((p) => el('li', {}, el('code', { text: p.file + ':' + p.line }), ' ' + p.message))));
  }
  if (d.unsupported) pane.append(el('ul', { class: 'warnings' }, el('li', { text: '⚠ ' + d.unsupported + ' (실행하지 않습니다)' })));
  if (d.warnings.length) pane.append(el('ul', { class: 'warnings' }, d.warnings.map((w) => el('li', { text: '⚠ ' + w }))));
  pane.append(el('div', { class: 'actions' },
    el('button', { type: 'button', disabled: running(), onclick: () => startRun({ kind: 'ids', ids: [d.id], label: '요청: ' + d.name }) }, '이 요청만 실행'),
    el('button', { type: 'button', disabled: running(), onclick: () => startRun({ kind: 'path', path: d.file, label: '파일: ' + d.file }) }, '이 파일 실행')));

  pane.append(el('h3', { text: '요청 원문' }), el('pre', { text: d.raw }));

  const p = d.preview;
  pane.append(el('h3', { text: '치환 미리보기 (환경: ' + (p.env || '환경 없음') + ', 비밀값은 ***)' }));
  if (p.undefined.length) {
    pane.append(el('p', { class: 'undef-note', role: 'alert', text: '⚠ 정의되지 않은 변수: ' + p.undefined.join(', ') + ' — 실행하면 오류가 됩니다' }));
  }
  let text = p.method + ' ' + p.url;
  for (const [k, v] of p.headers) text += '\n' + k + ': ' + v;
  if (p.body) text += '\n\n' + p.body;
  pane.append(highlight(text, p.undefined, p.fromCapture));
  if (p.fromCapture.length) pane.append(el('p', { class: 'hint', text: '실행할 때 앞 요청의 @capture 값으로 채워집니다: ' + p.fromCapture.join(', ') }));
  if (p.bodyNote) pane.append(el('p', { class: 'undef-note', text: p.bodyNote }));

  pane.append(el('h3', { text: '검증 목록' }));
  if (d.implicit) pane.append(el('ul', {}, el('li', {}, el('code', { text: 'status < 400' }), ' (암묵 검증)')));
  else pane.append(el('ul', {}, d.expects.map((x) => el('li', {}, el('code', { text: x })))));
  if (d.captures.length) {
    pane.append(el('h3', { text: '@capture' }),
      el('ul', {}, d.captures.map((c) => el('li', {}, el('code', { text: c.var + ' = ' + c.path })))));
  }
  if (d.noRedirect) pane.append(el('p', { class: 'hint', text: '@no-redirect: 리다이렉트를 따라가지 않습니다' }));
}

function highlight(text, undef, fromCap) {
  const pre = el('pre', { class: 'preview' });
  const re = /\{\{\s*([^{}\s]+)\s*\}\}/g;
  let last = 0;
  let m;
  while ((m = re.exec(text))) {
    pre.append(text.slice(last, m.index));
    if (undef.includes(m[1])) pre.append(el('mark', { class: 'undef', title: '정의되지 않은 변수: ' + m[1], text: m[0] + ' ⚠' + m[1] }));
    else if (fromCap.includes(m[1])) pre.append(el('mark', { class: 'cap', title: '@capture로 채워짐', text: m[0] }));
    else pre.append(m[0]);
    last = re.lastIndex;
  }
  pre.append(text.slice(last));
  return pre;
}

function groupDetail(n) {
  const d = n.data;
  const out = [];
  const isRoot = n.key === S.rootKey;
  out.push(el('h2', { text: (n.type === 'folder' ? '📁 ' : '📄 ') + (isRoot ? S.root : d.name) }));
  out.push(el('dl', { class: 'kv' },
    el('dt', { text: '경로' }), el('dd', {}, el('code', { text: d.path || '(전체)' })),
    el('dt', { text: '요청 수' }), el('dd', { text: String(d.count) })));
  if ((d.errors || []).length) {
    out.push(el('h3', { text: '⚠ 파싱 오류' }),
      el('ul', { class: 'errors' }, d.errors.map((p) => el('li', {}, el('code', { text: p.file + ':' + p.line }), ' ' + p.message))));
  }
  const label = isRoot ? '전체 실행' : n.type === 'file' ? '이 파일 실행' : '이 폴더 실행';
  out.push(el('div', { class: 'actions' },
    el('button', {
      type: 'button', disabled: running() || !d.count,
      onclick: () => startRun(isRoot ? { kind: 'all', label: '전체' } : { kind: 'path', path: d.path, label: (n.type === 'file' ? '파일: ' : '폴더: ') + d.path }),
    }, label + ' (' + d.count + '개)')));
  return out;
}

function renderRight() {
  const pane = $('pane-res');
  const key = S.openKey;
  const n = key && S.nodes.get(key);
  let r = null;
  if (n && n.type === 'request') r = S.results.get(n.data.id) || null;
  const sig = JSON.stringify([key, r && Object.assign({}, r, { note: undefined }), n && n.type !== 'request' ? [...S.results.values()].map((x) => x.status) : 0, S.compare]);
  if (sig === S.rightSig) return;
  S.rightSig = sig;
  pane.textContent = '';
  if (!n) { pane.append(el('p', { class: 'empty', text: '아직 실행하지 않았습니다' })); return; }
  if (n.type !== 'request') { pane.append(...groupResults(n)); return; }
  if (!r || r.status === 'pending') {
    pane.append(el('p', { class: 'empty', text: r && running() ? '실행 대기 중입니다' : '아직 실행하지 않았습니다' }));
    return;
  }
  pane.append(el('div', { class: 'big-status' }, statusBadge(r.status), ' ', cmpBadge(S.cur.has(r.id) ? S.compare[r.id] : null)));
  pane.append(el('dl', { class: 'kv' },
    el('dt', { text: '응답 코드' }), el('dd', { text: r.responseCode != null ? String(r.responseCode) : '-' }),
    el('dt', { text: '걸린 시간' }), el('dd', { text: r.timeMs != null ? r.timeMs + 'ms' : '-' }),
    el('dt', { text: '보낸 요청' }), el('dd', {}, el('code', { text: (r.method || '') + ' ' + (r.url || '') }))));
  if (r.error) pane.append(el('p', { class: 'undef-note', role: 'status', text: r.error }));

  const asserts = (r.assertions || []).slice().sort((a, b) => Number(a.passed) - Number(b.passed));
  if (asserts.length) {
    pane.append(el('h3', { text: '검증 결과' }));
    const tbody = el('tbody', {});
    for (const a of asserts) {
      tbody.append(el('tr', { class: a.passed ? 'ok' : 'ng' },
        el('td', {}, statusBadge(a.passed ? 'pass' : 'fail')),
        el('td', {}, el('code', { text: a.expression }), a.implicit ? ' (암묵 검증)' : ''),
        el('td', {}, el('code', { text: a.expected })),
        el('td', {}, el('code', { text: a.actual }))));
    }
    pane.append(el('table', { class: 'asserts' },
      el('thead', {}, el('tr', {}, el('th', { text: '결과' }), el('th', { text: '검증' }), el('th', { text: '기대값' }), el('th', { text: '실제값' }))),
      tbody));
  }
  if (r.warnings && r.warnings.length) pane.append(el('ul', { class: 'warnings' }, r.warnings.map((w) => el('li', { text: '⚠ ' + w }))));
  if (r.captures && Object.keys(r.captures).length) {
    pane.append(el('h3', { text: '@capture 값' }),
      el('ul', {}, Object.entries(r.captures).map(([k, v]) => el('li', {}, el('code', { text: k + ' = ' + v })))));
  }
  pane.append(noteBox(r));
  if (r.headers || r.body) {
    let t = (r.method || '') + ' ' + (r.url || '');
    for (const [k, v] of r.headers || []) t += '\n' + k + ': ' + v;
    if (r.body) t += '\n\n' + r.body;
    pane.append(el('details', {}, el('summary', { text: '보낸 요청 (비밀값은 ***)' }), el('pre', { text: t })));
  }
  if (r.responseCode != null) {
    pane.append(el('h3', { text: '응답 헤더' }),
      el('pre', { text: (r.responseHeaders || []).map(([k, v]) => k + ': ' + v).join('\n') }));
    pane.append(el('h3', { text: '응답 본문' }), el('pre', { text: prettyBody(r.responseBody || '') || '(비어 있음)' }));
    if (r.truncated) pane.append(el('p', { class: 'hint', text: '응답 본문이 256 KB를 넘어 잘렸습니다.' }));
  }
}

function prettyBody(text) {
  const t = text.trim();
  if (t.startsWith('{') || t.startsWith('[')) {
    try { return JSON.stringify(JSON.parse(t), null, 2); } catch { /* not JSON */ }
  }
  return text;
}

function noteBox(r) {
  const state = el('span', { class: 'note-state', role: 'status' });
  const ta = el('textarea', { id: 'note', 'aria-label': 'QA 메모', placeholder: '이 결과에 대한 메모를 남기세요' });
  ta.value = r.note || '';
  let timer = null;
  ta.addEventListener('input', () => {
    state.textContent = '입력 중…';
    state.className = 'note-state';
    clearTimeout(timer);
    timer = setTimeout(async () => {
      const value = ta.value;
      try {
        await api('PUT', 'runs/' + r._run + '/results/' + r.index + '/note', { note: value });
        r.note = value;
        state.textContent = '✓ 저장됨';
        state.className = 'note-state saved';
      } catch (e) {
        state.textContent = '저장하지 못했습니다: ' + e.message;
      }
    }, 1000);
  });
  return el('div', { class: 'note' }, el('h3', {}, el('label', { for: 'note', text: 'QA 메모' }), state), ta);
}

function groupResults(n) {
  const ids = descIds(n.key, false);
  const rs = ids.map((id) => S.results.get(id)).filter(Boolean);
  if (!rs.length) return [el('p', { class: 'empty', text: '아직 실행하지 않았습니다' })];
  const counts = { pass: 0, fail: 0, error: 0, skipped: 0 };
  for (const r of rs) if (r.status in counts) counts[r.status]++;
  const out = [el('h2', { text: '결과 요약' }),
    el('p', {}, Object.entries(counts).map(([k, v]) => el('span', {}, statusBadge(k), ' ' + v + '  ')))];
  const bad = rs.filter((r) => r.status === 'fail' || r.status === 'error');
  if (bad.length) {
    out.push(el('h3', { text: '실패한 요청' }), el('ul', {}, bad.map((r) => el('li', {},
      statusBadge(r.status), ' ',
      el('button', { type: 'button', class: 'link', onclick: () => openNode('r:' + r.id, { tab: 'res' }) }, r.name)))));
  }
  return out;
}

function renderBottom() {
  const prog = $('progress');
  const sum = $('summary');
  sum.textContent = '';
  const run = S.run;
  if (!run) { prog.hidden = true; sum.append(el('span', { class: 'hint', text: '아직 실행 기록이 없습니다.' })); return; }
  if (run.state === 'running') {
    const p = run.progress || { done: 0, total: 0 };
    prog.hidden = false;
    $('progressBar').max = Math.max(1, p.total);
    $('progressBar').value = p.done;
    $('progressText').textContent = p.done + ' / ' + p.total;
    $('progressCurrent').textContent = p.current ? '실행 중: ' + p.current : '';
    return;
  }
  prog.hidden = true;
  const c = run.counts || {};
  const item = (status, label) => el('button', {
    type: 'button', class: 'sum ' + status,
    title: label + ' 요청만 트리에 보기',
    onclick: () => filterByStatus(status),
  }, STATUS[status][0] + ' ' + label + ' ' + (c[status] || 0));
  sum.append(el('span', { class: 'hint', text: '마지막 실행 (' + (run.env || '환경 없음') + ', ' + (run.scope || '') + (run.state === 'stopped' ? ', 중지됨' : '') + '):' }),
    item('pass', '통과'), el('span', { class: 'sep', text: '·' }),
    item('fail', '실패'), el('span', { class: 'sep', text: '·' }),
    item('error', '오류'), el('span', { class: 'sep', text: '·' }),
    item('skipped', '건너뜀'), el('span', { class: 'sep', text: '·' }),
    el('span', { text: seconds(run.durationMs || 0) }));
  if ((c.fail || 0) + (c.error || 0) > 0) {
    sum.append(el('button', { type: 'button', class: 'primary', id: 'rerunBtn', onclick: rerunFailed }, '실패만 다시 실행'));
  }
  sum.append(el('a', { href: '/api/runs/' + run.id + '/report', download: '', text: '리포트 내려받기' }));
}

function filterByStatus(status) {
  S.statusFilter = status;
  const first = S.order.find((id) => S.cur.get(id) && S.cur.get(id).status === status);
  if (first) openNode('r:' + first, { tab: 'res' });
  else render();
}

// ------------------------------------------------------------ history

async function openHistory() {
  const modal = $('history');
  modal.hidden = false;
  const body = $('historyBody');
  body.textContent = '불러오는 중…';
  let runs;
  try { runs = (await api('GET', 'runs')).runs; } catch { body.textContent = '불러오지 못했습니다.'; return; }
  body.textContent = '';
  if (!runs.length) { body.append(el('p', { class: 'empty', text: '실행 기록이 없습니다.' })); $('historyClose').focus(); return; }
  const chosen = el('div', { id: 'historyChosen' });
  const tbody = el('tbody', {});
  const table = el('table', { class: 'runs' },
    el('thead', {}, el('tr', {}, ['시각', '환경', '범위', '통과', '실패', '오류', '건너뜀', '걸린 시간', '상태'].map((h) => el('th', { text: h })))),
    tbody);
  for (const r of runs) {
    const tr = el('tr', {},
      el('td', {}, el('button', { type: 'button', class: 'run-pick', onclick: () => pickRun(r, tr, chosen) }, r.startedAtText)),
      el('td', { text: r.env || '환경 없음' }), el('td', { text: r.scope || '' }),
      el('td', {}, statusBadge('pass'), ' ' + r.counts.pass), el('td', {}, statusBadge('fail'), ' ' + r.counts.fail),
      el('td', {}, statusBadge('error'), ' ' + r.counts.error), el('td', {}, statusBadge('skipped'), ' ' + r.counts.skipped),
      el('td', { text: seconds(r.durationMs) }),
      el('td', { text: r.state === 'running' ? '실행 중' : r.state === 'stopped' ? '중지됨' : '완료' }));
    tbody.append(tr);
  }
  body.append(chosen, table);
  const firstBtn = body.querySelector('.run-pick');
  if (firstBtn) firstBtn.focus();
}

async function pickRun(r, tr, chosen) {
  for (const x of tr.parentNode.children) x.classList.remove('chosen');
  tr.classList.add('chosen');
  chosen.textContent = '';
  const link = el('a', { class: 'download', href: '/api/runs/' + r.id + '/report', download: '', text: '리포트 내려받기' });
  chosen.append(el('p', {}, '선택한 실행: ' + r.startedAtText + ' · ' + (r.env || '환경 없음') + ' · ' + (r.scope || '')),
    link, ' ',
    el('button', { type: 'button', onclick: closeHistory }, '결과 화면으로'));
  link.focus();
  S.statusFilter = null;
  await showRun(r.id);
}

function closeHistory() {
  $('history').hidden = true;
  $('historyBtn').focus();
}

// ------------------------------------------------------------ tabs (narrow windows)

function setTab(tab, focus) {
  S.tab = tab;
  for (const [t, pane] of [['nav', 'pane-nav'], ['req', 'pane-req'], ['res', 'pane-res']]) {
    const on = t === tab;
    $('tab-' + t).setAttribute('aria-selected', on ? 'true' : 'false');
    $('tab-' + t).tabIndex = on ? 0 : -1;
    $(pane).classList.toggle('active', on);
  }
  if (focus) $('tab-' + tab).focus();
}

// ------------------------------------------------------------ events

function wire() {
  $('runBtn').addEventListener('click', onRunButton);
  $('reloadBtn').addEventListener('click', async () => {
    try {
      const envInfo = await api('GET', 'envs');
      S.envInfo = envInfo;
      if (!envInfo.envs.includes(S.env)) S.env = envInfo.default || envInfo.envs[0] || '';
      renderEnv();
      await loadTree(await api('POST', 'reload'));
      if (S.openKey) await openNode(S.openKey, { tab: S.tab }); else render();
    } catch (e) { if (S.online) toast('다시 읽지 못했습니다: ' + e.message); }
  });
  $('historyBtn').addEventListener('click', openHistory);
  $('historyClose').addEventListener('click', closeHistory);
  $('history').addEventListener('keydown', (e) => { if (e.key === 'Escape') closeHistory(); });
  $('history').addEventListener('click', (e) => { if (e.target === $('history')) closeHistory(); });
  $('env').addEventListener('change', (e) => {
    S.env = e.target.value;
    store.set('env', S.env);
    if (S.openKey) openNode(S.openKey, { tab: S.tab });
  });
  $('search').addEventListener('input', (e) => { S.search = e.target.value.trim(); render(); });
  $('tree').addEventListener('keydown', onTreeKey);
  $('retry').addEventListener('click', retry);
  for (const t of ['nav', 'req', 'res']) $('tab-' + t).addEventListener('click', () => setTab(t, true));
  document.querySelector('.tabs').addEventListener('keydown', (e) => {
    const order = ['nav', 'req', 'res'];
    const i = order.indexOf(S.tab);
    if (e.key === 'ArrowRight') { setTab(order[(i + 1) % 3], true); e.preventDefault(); }
    if (e.key === 'ArrowLeft') { setTab(order[(i + 2) % 3], true); e.preventDefault(); }
  });
  setInterval(heartbeat, 3000);
}

wire();
setTab('nav', false);
init().catch(() => { /* offline banner is shown */ });
