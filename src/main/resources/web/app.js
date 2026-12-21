'use strict';
(function () {
  const $ = (id) => document.getElementById(id);
  const enc = encodeURIComponent;
  const LS_KEY = 'httpdeck.ui';
  const ST = { pass: ['●', '통과'], fail: ['✕', '실패'], error: ['!', '오류'], skipped: ['–', '건너뜀'], pending: ['…', '대기'] };
  const ORDER = ['pass', 'fail', 'error', 'skipped'];

  // 모든 서버 데이터는 textContent / append(문자열)로만 넣는다.
  function h(tag, props, ...kids) {
    const e = document.createElement(tag);
    if (props) {
      for (const k of Object.keys(props)) {
        const v = props[k];
        if (v == null || v === false) continue;
        if (k === 'class') e.className = v;
        else if (k === 'text') e.textContent = v;
        else if (k.startsWith('on')) e.addEventListener(k.slice(2), v);
        else e.setAttribute(k, v === true ? '' : String(v));
      }
    }
    for (const c of kids.flat()) if (c != null && c !== false) e.append(c);
    return e;
  }

  const S = {
    tree: null, index: new Map(), allReqs: [], envs: null, env: null,
    tags: new Set(), search: '', statusFilter: null,
    checked: new Set(), expanded: new Set(), expandedSaved: false,
    rows: [], focusKey: null, selKey: null, detail: null, detailErr: null, detailSeq: 0,
    run: null, runs: [], pollId: null, pollTimer: null,
    disconnected: false, histOpen: false, histSel: null, resyncing: false,
  };

  // ---------- 저장 ----------
  function load() {
    try {
      const o = JSON.parse(localStorage.getItem(LS_KEY) || '{}');
      if (typeof o.env === 'string') S.env = o.env;
      if (Array.isArray(o.tags)) S.tags = new Set(o.tags.filter((t) => typeof t === 'string'));
      if (Array.isArray(o.expanded)) { S.expanded = new Set(o.expanded); S.expandedSaved = true; }
    } catch (e) { /* 무시 */ }
  }
  function save() {
    try {
      localStorage.setItem(LS_KEY, JSON.stringify({ env: S.env, tags: [...S.tags], expanded: [...S.expanded] }));
    } catch (e) { /* 무시 */ }
  }

  // ---------- API ----------
  async function api(method, path, body) {
    let res;
    try {
      res = await fetch(path, {
        method,
        headers: body !== undefined ? { 'Content-Type': 'application/json' } : undefined,
        body: body !== undefined ? JSON.stringify(body) : undefined,
      });
    } catch (e) {
      setDisconnected(true);
      throw e;
    }
    if (S.disconnected) { setDisconnected(false); resync(); }
    let data = null;
    try { data = await res.json(); } catch (e) { /* 본문 없음 */ }
    if (!res.ok) throw new Error((data && data.error) || ('HTTP ' + res.status));
    return data;
  }
  function setDisconnected(v) {
    if (S.disconnected === v) return;
    S.disconnected = v;
    $('banner').hidden = !v;
  }
  async function resync() {
    if (S.resyncing) return;
    S.resyncing = true;
    try {
      await Promise.all([loadEnvs(), loadTree()]);
      if (S.run && S.run.state === 'running' && S.pollId == null) startPolling(S.run.id);
      renderAll();
    } catch (e) { /* 다음 하트비트에서 재시도 */ } finally { S.resyncing = false; }
  }
  function toast(msg) {
    const t = $('toast');
    t.textContent = msg;
    t.hidden = false;
    clearTimeout(toast.t);
    toast.t = setTimeout(() => { t.hidden = true; }, 6000);
  }
  const fmtTime = (iso) => { const d = new Date(iso); return isNaN(d) ? String(iso || '') : d.toLocaleString('ko-KR'); };
  const fmtSec = (ms) => (ms / 1000).toFixed(1) + '초';

  // ---------- 트리 색인 ----------
  function indexTree() {
    S.index = new Map();
    S.allReqs = [];
    (function walk(nodes, parent) {
      for (const n of nodes) {
        n._parent = parent;
        n._key = (n.type === 'folder' ? 'd:' : n.type === 'file' ? 'f:' : 'r:') + (n.type === 'request' ? n.id : n.path);
        S.index.set(n._key, n);
        if (n.type === 'request') {
          n._reqs = [n];
          S.allReqs.push(n);
        } else {
          n.children = n.children || [];
          walk(n.children, n);
          n._reqs = n.children.flatMap((c) => c._reqs);
        }
      }
    })(S.tree.nodes || [], null);
    if (!S.expandedSaved) {
      for (const [k, n] of S.index) if (n.type !== 'request') S.expanded.add(k);
      S.expandedSaved = true;
    }
    const known = new Set(S.allReqs.map((r) => r.id));
    for (const id of [...S.checked]) if (!known.has(id)) S.checked.delete(id);
    S.tags = new Set([...S.tags].filter((t) => (S.tree.tags || []).includes(t)));
  }
  async function loadTree(reload) {
    S.tree = await api(reload ? 'POST' : 'GET', reload ? '/api/reload' : '/api/tree', reload ? {} : undefined);
    indexTree();
  }
  async function loadEnvs() {
    S.envs = await api('GET', '/api/envs');
    const list = S.envs.envs || [];
    if (!list.includes(S.env)) S.env = (S.envs.defaultEnv && list.includes(S.envs.defaultEnv)) ? S.envs.defaultEnv : (list[0] || null);
    save();
  }

  // ---------- 필터 ----------
  const filtering = () => S.tags.size > 0 || S.search.trim() !== '' || S.statusFilter != null;
  function runResult(id) {
    return S.run && S.run.results ? S.run.results.find((r) => r.requestId === id) : null;
  }
  function reqVisible(r) {
    if (S.tags.size && !(r.tags || []).some((t) => S.tags.has(t))) return false;
    const q = S.search.trim().toLowerCase();
    if (q && !((r.name || '') + ' ' + (r.method || '') + ' ' + (r.url || '')).toLowerCase().includes(q)) return false;
    if (S.statusFilter) {
      const res = runResult(r.id);
      if (!res || res.status !== S.statusFilter) return false;
    }
    return true;
  }
  function visibleSet() { return new Set(S.allReqs.filter(reqVisible).map((r) => r.id)); }
  function rowsFor(vis) {
    const out = [];
    const force = S.search.trim() !== '' || S.statusFilter != null;
    const active = filtering();
    (function walk(nodes, level) {
      for (const n of nodes) {
        if (active && !n._reqs.some((r) => vis.has(r.id))) continue;
        out.push({ n, level });
        if (n.type !== 'request' && (force || S.expanded.has(n._key))) walk(n.children, level + 1);
      }
    })(S.tree.nodes, 1);
    return out;
  }
  function checkState(n) {
    const total = n._reqs.length;
    if (!total) return 0;
    let c = 0;
    for (const r of n._reqs) if (S.checked.has(r.id)) c++;
    return c === 0 ? 0 : c === total ? 1 : 2;
  }
  function toggleCheck(n) {
    const all = checkState(n) === 1;
    for (const r of n._reqs) { if (all) S.checked.delete(r.id); else S.checked.add(r.id); }
    renderTree(); renderTop();
  }
  const statusOf = (r) => { const x = runResult(r.id); return x ? x.status : (r.lastResult ? r.lastResult.status : null); };
  const cmpOf = (id) => (S.run && S.run.comparison && S.run.comparison.byRequest) ? S.run.comparison.byRequest[id] : null;

  function stBadge(status) {
    const m = ST[status] || ['?', String(status)];
    return h('span', { class: 'st st-' + status, text: m[0] + ' ' + m[1] });
  }
  function cmpBadge(id) {
    const c = cmpOf(id);
    if (c === 'newFail') return h('span', { class: 'badge newfail', text: '새 실패' });
    if (c === 'recovered') return h('span', { class: 'badge recovered', text: '복구' });
    return null;
  }

  // ---------- 렌더: 위쪽 ----------
  const isRunning = () => S.pollId != null || (S.run && S.run.state === 'running');
  function runTargets() {
    const checked = S.allReqs.filter((r) => S.checked.has(r.id));
    if (checked.length) return { ids: checked.map((r) => r.id), label: '선택한 ' + checked.length + '개 실행', scope: '선택 ' + checked.length + '개' };
    const vis = S.allReqs.filter(reqVisible);
    let scope = '전체';
    if (S.tags.size) scope = '태그: ' + [...S.tags].join(', ');
    else if (S.search.trim() || S.statusFilter) scope = '보이는 요청';
    return { ids: vis.map((r) => r.id), label: '보이는 요청 모두 실행 (' + vis.length + ')', scope };
  }
  function renderTop() {
    const run = $('run');
    const t = S.tree ? runTargets() : { ids: [], label: '실행', scope: '' };
    if (isRunning()) {
      run.textContent = '중지';
      run.disabled = false;
      $('scope').textContent = '';
    } else {
      run.textContent = t.label;
      run.disabled = t.ids.length === 0;
      $('scope').textContent = t.ids.length ? '범위: ' + t.scope : '';
    }
    $('histbtn').setAttribute('aria-expanded', String(S.histOpen));
  }
  function renderEnv() {
    const sel = $('env');
    sel.replaceChildren();
    const list = (S.envs && S.envs.envs) || [];
    const hint = $('envhint');
    if (!list.length) {
      sel.append(h('option', { value: '', text: '환경 없음' }));
      sel.disabled = true;
      const files = (S.envs && S.envs.requiredFiles) || ['http-client.env.json', 'http-client.private.env.json'];
      hint.textContent = '환경 파일이 없습니다. ' + files.join(', ') + ' 파일을 만드세요.';
    } else {
      for (const e of list) sel.append(h('option', { value: e, text: e }));
      sel.value = S.env;
      sel.disabled = false;
      hint.textContent = ((S.envs && S.envs.warnings) || []).map((w) => '⚠ ' + w).join(' ');
    }
  }

  // ---------- 렌더: 탐색 ----------
  function renderTags() {
    const bar = $('tagbar');
    bar.replaceChildren();
    for (const t of (S.tree && S.tree.tags) || []) {
      bar.append(h('button', {
        type: 'button', 'aria-pressed': String(S.tags.has(t)), text: t,
        onclick: () => { if (S.tags.has(t)) S.tags.delete(t); else S.tags.add(t); save(); renderExplorer(); renderTop(); },
      }));
    }
  }
  function renderParseErrors() {
    const box = $('parseerrs');
    box.replaceChildren();
    const errs = (S.tree && S.tree.parseErrors) || [];
    if (!errs.length) return;
    box.append(h('div', { text: '⚠ 파싱 오류 ' + errs.length + '건' }));
    for (const e of errs) box.append(h('div', { text: e.file + ':' + e.line + ' ' + e.message }));
  }
  function rowEl(item) {
    const n = item.n, key = n._key, isReq = n.type === 'request';
    const expanded = !isReq && (S.search.trim() !== '' || S.statusFilter != null || S.expanded.has(key));
    const cs = checkState(n);
    const row = h('div', {
      class: 'row' + (S.selKey === key ? ' sel' : ''), role: 'treeitem', 'data-key': key,
      'aria-level': item.level, 'aria-selected': String(S.selKey === key),
      'aria-checked': cs === 2 ? 'mixed' : cs === 1 ? 'true' : 'false',
      'aria-expanded': isReq ? null : String(expanded),
      tabindex: key === S.focusKey ? '0' : '-1',
      style: 'padding-left:' + ((item.level - 1) * 16 + 4) + 'px',
      onclick: (e) => { if (e.target.type === 'checkbox') return; selectNode(key); },
    });
    row.append(h('span', {
      class: 'twisty', 'aria-hidden': 'true', text: isReq ? '' : (expanded ? '▾' : '▸'),
      onclick: (e) => { e.stopPropagation(); if (!isReq) toggleExpand(n); },
    }));
    const cb = h('input', { type: 'checkbox', tabindex: '-1', 'aria-label': n.name + ' 선택', onchange: () => toggleCheck(n) });
    cb.checked = cs === 1;
    cb.indeterminate = cs === 2;
    if (!n._reqs.length) cb.disabled = true;
    row.append(cb);
    if (isReq) row.append(h('span', { class: 'meth', text: n.method || '' }));
    row.append(h('span', { class: 'name', title: n.name, text: n.name }));
    if (isReq) {
      if (n.error || n.runnable === false) row.append(h('span', { class: 'warn', text: errLabel(n.error) }));
      const st = statusOf(n);
      if (st) row.append(stBadge(st));
      const cb2 = cmpBadge(n.id);
      if (cb2) row.append(cb2);
    } else if (n.type === 'file' && n.hasErrors) {
      row.append(h('span', { class: 'warn', text: '⚠ 파싱 오류' }));
    }
    return row;
  }
  function renderTree() {
    const box = $('tree');
    const had = box.contains(document.activeElement);
    const empty = $('treeempty');
    empty.replaceChildren();
    if (!S.tree) { box.replaceChildren(); return; }
    if (S.tree.empty || !(S.tree.nodes || []).length) {
      box.replaceChildren();
      empty.append(h('p', { class: 'muted', text: '폴더: ' + S.tree.root }), h('p', { class: 'errnote' }, h('code', { text: '.http' }), ' 파일이 없습니다'));
      S.rows = [];
      return;
    }
    S.rows = rowsFor(visibleSet());
    if (!S.rows.length) {
      box.replaceChildren();
      empty.append(h('p', { class: 'muted', text: '조건에 맞는 요청이 없습니다.' }));
      return;
    }
    if (!S.rows.some((r) => r.n._key === S.focusKey)) S.focusKey = S.rows[0].n._key;
    box.replaceChildren(...S.rows.map(rowEl));
    if (had) focusRow(S.focusKey);
  }
  function renderExplorer() { renderTags(); renderParseErrors(); renderTree(); }
  function focusRow(key) {
    for (const el of $('tree').children) {
      if (el.getAttribute('data-key') === key) { el.focus(); return; }
    }
  }
  function toggleExpand(n) {
    if (S.expanded.has(n._key)) S.expanded.delete(n._key); else S.expanded.add(n._key);
    save(); renderTree();
  }
  function setFocus(key, el) {
    S.focusKey = key;
    for (const r of $('tree').children) r.setAttribute('tabindex', r === el ? '0' : '-1');
  }
  function onTreeKey(e) {
    const row = e.target.closest ? e.target.closest('.row') : null;
    if (!row || e.target !== row) return;
    const i = S.rows.findIndex((r) => r.n._key === row.getAttribute('data-key'));
    if (i < 0) return;
    const n = S.rows[i].n;
    const isDir = n.type !== 'request';
    const expanded = isDir && (S.search.trim() !== '' || S.statusFilter != null || S.expanded.has(n._key));
    let handled = true;
    switch (e.key) {
      case 'ArrowDown': if (i + 1 < S.rows.length) focusRow(S.rows[i + 1].n._key); break;
      case 'ArrowUp': if (i > 0) focusRow(S.rows[i - 1].n._key); break;
      case 'Home': focusRow(S.rows[0].n._key); break;
      case 'End': focusRow(S.rows[S.rows.length - 1].n._key); break;
      case 'ArrowRight':
        if (isDir && !expanded) { S.focusKey = n._key; toggleExpand(n); }
        else if (isDir && i + 1 < S.rows.length && S.rows[i + 1].level > S.rows[i].level) focusRow(S.rows[i + 1].n._key);
        break;
      case 'ArrowLeft':
        if (isDir && expanded && S.search.trim() === '' && S.statusFilter == null) { S.focusKey = n._key; toggleExpand(n); }
        else if (n._parent && S.rows.some((r) => r.n === n._parent)) focusRow(n._parent._key);
        break;
      case ' ': toggleCheck(n); break;
      case 'Enter': selectNode(n._key); break;
      default: handled = false;
    }
    if (handled) e.preventDefault();
  }

  // ---------- 선택과 상세 ----------
  const narrow = () => window.matchMedia('(max-width: 899px)').matches;
  function setTab(tab) {
    document.body.setAttribute('data-tab', tab);
    for (const b of $('tabs').children) b.setAttribute('aria-selected', String(b.getAttribute('data-tab') === tab));
  }
  async function selectNode(key, tab) {
    const n = S.index.get(key);
    if (!n) return;
    flushNote();
    S.selKey = key;
    S.focusKey = key;
    S.detail = null;
    S.detailErr = null;
    if (narrow()) setTab(tab || 'req');
    renderTree(); renderCenter(); renderResult();
    if (n.type === 'request') await fetchDetail(n.id);
  }
  async function fetchDetail(id) {
    const seq = ++S.detailSeq;
    try {
      const d = await api('GET', '/api/requests/' + enc(id) + (S.env ? '?env=' + enc(S.env) : ''));
      if (seq !== S.detailSeq) return;
      S.detail = d; S.detailErr = null;
    } catch (e) {
      if (seq !== S.detailSeq) return;
      S.detail = null; S.detailErr = '불러오지 못했습니다: ' + e.message;
    }
    renderCenter();
  }
  function hl(text, missing, capture) {
    const out = [];
    const re = /\{\{\s*([^{}]+?)\s*\}\}/g;
    let last = 0, m;
    while ((m = re.exec(text))) {
      if (m.index > last) out.push(text.slice(last, m.index));
      if (missing.includes(m[1])) out.push(h('mark', { class: 'miss', title: '정의되지 않은 변수', text: m[0] }));
      else if (capture.includes(m[1])) out.push(h('span', { class: 'cap', title: '실행 중 @capture로 채워짐', text: m[0] }));
      else out.push(m[0]);
      last = re.lastIndex;
    }
    if (last < text.length) out.push(text.slice(last));
    return out;
  }
  function errLine(e) { return e.file + ':' + e.line + ' ' + e.message; }
  function errLabel(e) { return e && /^미지원 문법/.test(e.message || '') ? '⚠ 미지원 문법' : '⚠ 파싱 오류'; }
  function renderCenter() {
    const c = $('request');
    c.replaceChildren();
    const n = S.selKey ? S.index.get(S.selKey) : null;
    if (!n) { c.append(h('p', { class: 'muted', text: '왼쪽에서 요청을 골라 주세요.' })); return; }
    if (n.type !== 'request') {
      c.append(h('h2', { text: n.name }), h('p', { class: 'muted', text: n.path }),
        h('p', { text: '요청 ' + n._reqs.length + '개' }));
      if (n.type === 'file' && n.hasErrors) {
        const errs = ((S.tree && S.tree.parseErrors) || []).filter((e) => e.file === n.path);
        c.append(h('div', { class: 'box bad' }, h('strong', { text: '⚠ 파싱 오류' }),
          errs.map((e) => h('div', { text: errLine(e) }))));
      }
      return;
    }
    const d = S.detail && S.detail.id === n.id ? S.detail : null;
    c.append(h('h2', { text: n.name }));
    if (!d) { c.append(h('p', { class: S.detailErr ? 'errnote' : 'muted', text: S.detailErr || '불러오는 중…' })); return; }
    c.append(h('p', { class: 'muted', text: d.file + ':' + d.line }));
    if ((d.tags || []).length) c.append(h('p', {}, d.tags.map((t) => h('span', { class: 'tagchip', text: t }))));
    if (d.error) {
      c.append(h('div', { class: 'box bad' }, h('strong', { text: errLabel(d.error) }),
        h('div', { text: errLine(d.error) }),
        h('div', { class: 'muted', text: '실행하면 건너뜀으로 기록됩니다.' })));
    }
    for (const w of d.warnings || []) c.append(h('div', { class: 'box' }, '⚠ ', w));
    c.append(h('h3', { text: '요청 원문' }), h('pre', { text: d.raw || '' }));
    const p = d.preview;
    if (p) {
      const missing = d.missingVars || [], capture = d.captureVars || [];
      let text = p.method + ' ' + p.url + '\n';
      for (const hd of p.headers || []) text += hd.name + ': ' + hd.value + '\n';
      if (p.body) text += '\n' + p.body;
      c.append(h('h3', { text: '치환 미리보기 (비밀값은 ***)' }), h('pre', {}, hl(text, missing, capture)));
      if (missing.length) c.append(h('p', { class: 'missnote', text: '정의되지 않은 변수: ' + missing.join(', ') }));
      if (capture.length) c.append(h('p', { class: 'capnote', text: '실행 중 @capture로 채워짐: ' + capture.join(', ') }));
    }
    c.append(h('h3', { text: '검증' }));
    const ex = d.expects || [];
    if (!ex.length) c.append(h('p', { class: 'muted', text: '@expect 없음' }));
    else c.append(h('ul', {}, ex.map((x) => h('li', { text: x.text + (x.implicit ? ' (기본)' : '') }))));
  }

  // ---------- 렌더: 결과 ----------
  function prettyBody(body) {
    const t = (body || '').trim();
    if (t.startsWith('{') || t.startsWith('[')) {
      try { return JSON.stringify(JSON.parse(t), null, 2); } catch (e) { /* 그대로 */ }
    }
    return body || '';
  }
  const noteTimers = new Map(); // "runId/index" -> {timer, run, index, value, label}
  function flushNote() {
    for (const [k, p] of [...noteTimers]) { clearTimeout(p.timer); noteTimers.delete(k); sendNote(p); }
  }
  async function sendNote(p) {
    try {
      await api('PUT', '/api/runs/' + enc(p.runId) + '/results/' + p.index + '/note', { note: p.value });
      p.result.note = p.value;
      if (p.label) p.label.textContent = '저장됨';
    } catch (e) {
      if (p.label) p.label.textContent = '저장 실패: ' + e.message;
    }
  }
  function noteBox(run, res) {
    const label = h('span', { class: 'muted', role: 'status', 'aria-live': 'polite' });
    const ta = h('textarea', { id: 'note', 'aria-label': 'QA 메모', placeholder: '메모를 입력하면 1초 뒤 저장됩니다.' });
    ta.value = res.note || '';
    ta.addEventListener('input', () => {
      const k = run.id + '/' + res.index;
      const old = noteTimers.get(k);
      if (old) clearTimeout(old.timer);
      label.textContent = '저장 대기…';
      const p = { runId: run.id, index: res.index, value: ta.value, label, result: res };
      p.timer = setTimeout(() => { noteTimers.delete(k); sendNote(p); }, 1000);
      noteTimers.set(k, p);
    });
    return h('div', {}, h('h3', { text: 'QA 메모' }), ta, label);
  }
  function renderResult() {
    const box = $('result');
    if (document.activeElement && document.activeElement.id === 'note') return;
    box.replaceChildren();
    const run = S.run;
    const failed = run ? (run.counts.fail || 0) + (run.counts.error || 0) : 0;
    const bar = h('div', { class: 'resbar' });
    bar.append(h('button', {
      type: 'button', id: 'rerun', text: '실패만 다시 실행',
      disabled: !run || isRunning() || failed === 0 || undefined, onclick: rerunFailed,
    }));
    if (run && !isRunning()) {
      bar.append(h('a', { class: 'dl', href: '/api/runs/' + enc(run.id) + '/report', download: '', text: '리포트 내려받기' }));
    }
    if (run) bar.append(h('span', { class: 'muted', text: fmtTime(run.startedAt) + ' · ' + (run.env || '환경 없음') + ' · ' + (run.scope || '') }));
    box.append(bar);

    const n = S.selKey ? S.index.get(S.selKey) : null;
    if (!n || n.type !== 'request') {
      box.append(h('p', { class: 'muted', text: run ? '트리에서 요청을 골라 주세요.' : '아직 실행하지 않았습니다' }));
      return;
    }
    const res = runResult(n.id);
    if (!res) {
      box.append(h('h2', { text: n.name }), h('p', { class: 'muted', text: '아직 실행하지 않았습니다' }));
      if (n.lastResult && n.lastResult.runId) {
        box.append(h('p', {}, '마지막 결과: ', stBadge(n.lastResult.status), ' ',
          h('button', { type: 'button', text: '그 실행 열기', onclick: () => openRun(n.lastResult.runId) })));
      }
      return;
    }
    box.append(h('h2', { text: res.name }));
    const facts = h('div', { class: 'facts' }, stBadge(res.status), cmpBadge(res.requestId));
    if (res.response) facts.append(h('span', { text: '응답 코드 ' + res.response.status }));
    if (res.timeMs != null) facts.append(h('span', { text: res.timeMs + 'ms' }));
    box.append(facts);
    if (res.error) box.append(h('p', { class: 'errnote', text: res.error }));
    for (const w of res.warnings || []) box.append(h('div', { class: 'box', text: '⚠ ' + w }));
    const as = (res.assertions || []).map((a, i) => ({ a, i })).sort((x, y) => (x.a.passed - y.a.passed) || (x.i - y.i));
    if (as.length) {
      box.append(h('h3', { text: '검증' }));
      for (const { a } of as) {
        box.append(h('div', { class: 'asrt ' + (a.passed ? 'ok' : 'failed') },
          h('strong', { class: a.passed ? 'st-pass' : 'st-fail', text: (a.passed ? '● 통과' : '✕ 실패') + ' ' }),
          a.text + (a.implicit ? ' (기본)' : ''),
          h('dl', {}, h('dt', { text: '기대값' }), h('dd', { text: String(a.expected == null ? '' : a.expected) }),
            h('dt', { text: '실제값' }), h('dd', { text: String(a.actual == null ? '' : a.actual) }))));
      }
    }
    if (res.request) {
      const q = res.request;
      box.append(h('h3', { text: '보낸 요청' }),
        h('pre', { text: q.method + ' ' + q.url + '\n' + (q.headers || []).map((x) => x.name + ': ' + x.value).join('\n') + (q.body ? '\n\n' + q.body : '') }));
    }
    if (res.response) {
      const r = res.response;
      box.append(h('h3', { text: '응답 헤더' }),
        h('pre', { text: (r.headers || []).map((x) => x.name + ': ' + x.value).join('\n') }),
        h('h3', { text: '응답 본문' + (r.truncated ? ' (일부만 저장됨)' : '') }),
        h('pre', { text: prettyBody(r.body) }));
    } else if (res.status !== 'pending') {
      box.append(h('p', { class: 'muted', text: '받은 응답이 없습니다.' }));
    }
    box.append(noteBox(run, res));
  }

  // ---------- 렌더: 아래쪽 ----------
  function renderBottom() {
    const b = $('bottombar');
    b.replaceChildren();
    const run = S.run;
    if (!run && S.pollId == null) { b.append(h('span', { class: 'muted', text: '아직 실행하지 않았습니다' })); return; }
    if (isRunning()) {
      const p = (run && run.progress) || { done: 0, total: 0, current: '' };
      b.append(h('progress', { max: Math.max(p.total, 1), value: p.done, 'aria-label': '진행률' }),
        h('span', { text: p.done + ' / ' + p.total }),
        h('span', { text: p.current ? '실행 중: ' + p.current : '시작하는 중…' }));
      return;
    }
    const c = run.counts || {};
    ORDER.forEach((s, i) => {
      if (i) b.append(' · ');
      b.append(h('button', {
        type: 'button', 'aria-pressed': String(S.statusFilter === s), text: ST[s][1] + ' ' + (c[s] || 0),
        title: ST[s][1] + ' 요청만 보기', onclick: () => onStatusFilter(s),
      }));
    });
    b.append(' · ' + fmtSec(run.durationMs || 0));
    if (run.state === 'stopped') b.append(h('span', { class: 'muted', text: '(중지됨)' }));
    if (S.statusFilter) {
      b.append(h('button', { type: 'button', text: '필터 해제 (' + ST[S.statusFilter][1] + ')', onclick: () => { S.statusFilter = null; renderAll(); } }));
    }
  }
  function onStatusFilter(s) {
    S.statusFilter = S.statusFilter === s ? null : s;
    renderAll();
    if (S.statusFilter) {
      const first = S.rows.find((r) => r.n.type === 'request');
      if (first) selectNode(first.n._key, 'result');
    }
  }
  function renderAll() {
    renderEnv(); renderTop(); renderExplorer(); renderCenter(); renderResult(); renderBottom(); renderHistory();
  }

  // ---------- 실행 ----------
  async function onRun() {
    if (isRunning()) {
      const id = (S.run && S.run.id) || S.pollId;
      try { await api('POST', '/api/runs/' + enc(id) + '/stop', {}); } catch (e) { toast('중지하지 못했습니다: ' + e.message); }
      return;
    }
    const t = runTargets();
    if (!t.ids.length) return;
    flushNote();
    try {
      const r = await api('POST', '/api/runs', { env: S.env, ids: t.ids, scope: t.scope });
      beginRun(r.runId);
    } catch (e) { toast('실행하지 못했습니다: ' + e.message); }
  }
  async function rerunFailed() {
    if (!S.run) return;
    flushNote();
    try {
      const r = await api('POST', '/api/runs/' + enc(S.run.id) + '/rerun-failed', {});
      beginRun(r.runId);
    } catch (e) { toast('다시 실행하지 못했습니다: ' + e.message); }
  }
  function beginRun(id) {
    S.statusFilter = null;
    S.run = null;
    startPolling(id);
    renderAll();
  }
  function startPolling(id) {
    stopPolling();
    S.pollId = id;
    tick(id);
  }
  function stopPolling() {
    clearTimeout(S.pollTimer);
    S.pollTimer = null;
    S.pollId = null;
  }
  async function tick(id) {
    if (S.pollId !== id) return;
    let next = 1000;
    try {
      const r = await api('GET', '/api/runs/' + enc(id));
      if (S.pollId !== id) return;
      S.run = r;
      if (r.state === 'running') next = 400;
      else { stopPolling(); await finishRun(); return; }
      renderTop(); renderTree(); renderResult(); renderBottom();
    } catch (e) { /* 연결 끊김은 배너가 알린다. 다시 시도 */ }
    if (S.pollId === id) S.pollTimer = setTimeout(() => tick(id), next);
  }
  async function finishRun() {
    try { await loadTree(); } catch (e) { /* 무시 */ }
    try { const r = await api('GET', '/api/runs'); S.runs = r.runs || []; } catch (e) { /* 무시 */ }
    renderAll();
    if (S.selKey && S.selKey.startsWith('r:')) fetchDetail(S.selKey.slice(2));
  }
  async function openRun(id) {
    flushNote();
    try {
      const r = await api('GET', '/api/runs/' + enc(id));
      S.statusFilter = null;
      stopPolling();
      S.run = r;
      if (r.state === 'running') startPolling(r.id);
      renderAll();
    } catch (e) { toast('실행 기록을 열지 못했습니다: ' + e.message); }
  }

  // ---------- 실행 기록 ----------
  async function toggleHistory(open) {
    S.histOpen = open;
    $('history').hidden = !open;
    renderTop();
    if (open) {
      try { const r = await api('GET', '/api/runs'); S.runs = r.runs || []; } catch (e) { /* 무시 */ }
      renderHistory();
      const first = $('histlist').querySelector('button');
      if (first) first.focus(); else $('histclose').focus();
    } else $('histbtn').focus();
  }
  function renderHistory() {
    const list = $('histlist');
    const sel = $('histsel');
    list.replaceChildren();
    sel.replaceChildren();
    if (!S.histOpen) return;
    if (S.run) {
      sel.append(h('span', { text: '선택한 실행: ' + fmtTime(S.run.startedAt) + ' · ' + (S.run.env || '환경 없음') }));
      if (!isRunning()) sel.append(h('a', { class: 'dl', href: '/api/runs/' + enc(S.run.id) + '/report', download: '', text: '리포트 내려받기' }));
    } else sel.append(h('span', { class: 'muted', text: '아래 목록에서 실행을 고르면 리포트를 내려받을 수 있습니다.' }));
    if (!S.runs.length) { list.append(h('li', { class: 'muted', text: '실행 기록이 없습니다.' })); return; }
    for (const r of S.runs) {
      const c = r.counts || {};
      const text = fmtTime(r.startedAt) + ' · ' + (r.env || '환경 없음') + ' · ' + (r.scope || '') +
        ' · 통과 ' + (c.pass || 0) + ' 실패 ' + (c.fail || 0) + ' 오류 ' + (c.error || 0) + ' 건너뜀 ' + (c.skipped || 0) +
        (r.state === 'running' ? ' · 실행 중' : r.state === 'stopped' ? ' · 중지됨' : '');
      list.append(h('li', {}, h('button', {
        type: 'button', 'aria-current': String(!!S.run && S.run.id === r.id), text, onclick: () => openRun(r.id),
      })));
    }
  }

  // ---------- 시작 ----------
  async function loadLatestRun() {
    try {
      const r = await api('GET', '/api/runs');
      S.runs = r.runs || [];
      const pick = S.runs.find((x) => x.env === S.env) || S.runs[0];
      if (pick) {
        S.run = await api('GET', '/api/runs/' + enc(pick.id));
        if (S.run.state === 'running') startPolling(S.run.id);
      }
    } catch (e) { /* 실행 기록 없음 */ }
  }
  async function init() {
    load();
    try {
      await Promise.all([loadEnvs(), loadTree()]);
      await loadLatestRun();
    } catch (e) {
      if (!S.disconnected) toast('불러오지 못했습니다: ' + e.message);
    }
    renderAll();
  }
  function heartbeat() {
    api('GET', '/api/envs').catch(() => { /* 배너는 api()가 켠다 */ });
  }

  document.addEventListener('DOMContentLoaded', () => {
    $('run').addEventListener('click', onRun);
    $('reload').addEventListener('click', async () => {
      try { await Promise.all([loadTree(true), loadEnvs()]); renderAll(); toast('다시 읽었습니다.'); }
      catch (e) { toast('다시 읽지 못했습니다: ' + e.message); }
    });
    $('histbtn').addEventListener('click', () => toggleHistory(!S.histOpen));
    $('histclose').addEventListener('click', () => toggleHistory(false));
    document.addEventListener('keydown', (e) => { if (e.key === 'Escape' && S.histOpen) toggleHistory(false); });
    $('env').addEventListener('change', (e) => {
      S.env = e.target.value || null; save();
      const n = S.selKey ? S.index.get(S.selKey) : null;
      if (n && n.type === 'request') fetchDetail(n.id);
    });
    $('search').addEventListener('input', (e) => { S.search = e.target.value; renderTree(); renderTop(); });
    $('tree').addEventListener('keydown', onTreeKey);
    $('tree').addEventListener('focusin', (e) => {
      const row = e.target.closest('.row');
      if (row && e.target === row) setFocus(row.getAttribute('data-key'), row);
    });
    for (const b of $('tabs').children) b.addEventListener('click', () => setTab(b.getAttribute('data-tab')));
    $('retry').addEventListener('click', heartbeat);
    window.addEventListener('beforeunload', flushNote);
    setInterval(heartbeat, 5000);
    init();
  });
})();
