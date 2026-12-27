/* ==========================================================================
   每日学习计划 —— 前端逻辑
   纯原生 JavaScript，无第三方依赖。
   ========================================================================== */

(() => {
  'use strict';

  // ------------------------------------------------------------------ 工具

  const $ = (sel, root = document) => root.querySelector(sel);
  const $$ = (sel, root = document) => Array.from(root.querySelectorAll(sel));

  const ESCAPE_MAP = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' };
  const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ESCAPE_MAP[c]);

  const pad = (n) => String(n).padStart(2, '0');
  const WEEK = ['周一', '周二', '周三', '周四', '周五', '周六', '周日'];

  function parseDate(s) {
    const [y, m, d] = s.split('-').map(Number);
    return new Date(y, m - 1, d);
  }

  function fmtDate(d) {
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
  }

  function addDays(s, n) {
    const d = parseDate(s);
    d.setDate(d.getDate() + n);
    return fmtDate(d);
  }

  function fmtMin(m) {
    if (m < 60) return `${m} 分钟`;
    const h = Math.floor(m / 60);
    const rest = m % 60;
    return rest ? `${h} 小时 ${rest} 分` : `${h} 小时`;
  }

  // ------------------------------------------------------------------ 接口

  async function request(path, options) {
    const res = await fetch(path, { credentials: 'same-origin', ...options });
    let data = null;
    try {
      data = await res.json();
    } catch (e) {
      throw new Error('服务器返回了无法解析的内容');
    }
    if (res.status === 401) {
      const err = new Error((data && data.error) || '请先登录');
      err.auth = true;
      throw err;
    }
    if (!res.ok || (data && data.error)) {
      throw new Error((data && data.error) || `请求失败（${res.status}）`);
    }
    return data;
  }

  function post(path, body) {
    return request(path, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body)
    });
  }

  const api = {
    me: () => request('api/auth/me'),
    login: (username, password) => post('api/auth/login', { username, password }),
    register: (username, password, displayName) =>
      post('api/auth/register', { username, password, displayName }),
    logout: () => post('api/auth/logout', {}),
    bootstrap: () => request('api/bootstrap'),
    setup: (body) => post('api/setup', body),
    demo: () => post('api/setup/demo', {}),
    overview: () => request('api/overview'),
    day: (date) => request(`api/day?date=${encodeURIComponent(date)}`),
    calendar: (month) => request(`api/calendar?month=${encodeURIComponent(month)}`),
    toggle: (id) => post('api/task/toggle', { id }),
    add: (body) => post('api/task/add', body),
    update: (body) => post('api/task/update', body),
    del: (id) => post('api/task/delete', { id }),
    mistakes: (subject, status, keyword) =>
      request(
        `api/mistakes?subject=${encodeURIComponent(subject || '')}` +
          `&status=${encodeURIComponent(status || 'all')}` +
          `&q=${encodeURIComponent(keyword || '')}`
      ),
    mistakeAdd: (body) => post('api/mistakes/add', body),
    mistakeUpdate: (body) => post('api/mistakes/update', body),
    mistakeDelete: (id) => post('api/mistakes/delete', { id }),
    mistakeMaster: (id, mastered) => post('api/mistakes/master', { id, mastered }),
    mistakeReview: (id) => post('api/mistakes/review', { id })
  };

  // ------------------------------------------------------------------ 状态

  const SUBJECT_IMG = {
    algo: 'assets/algo.png',
    web: 'assets/web.png',
    english: 'assets/english.png'
  };

  const RING_C = 326.73; // 进度环周长（r = 52）
  const TIMER_C = 628.32; // 番茄钟周长（r = 100）
  const PRIO_NAME = ['', '高', '中', '低'];

  const CUSTOM_COLORS = ['#4F7BF5', '#12A594', '#F59E0B', '#EC4899', '#8B5CF6', '#EF4444', '#0EA5E9', '#84CC16'];
  const CUSTOM_ICONS = ['📘', '🐍', '☕', '🔬', '📊', '🎯', '🖥️', '🌐'];

  const state = {
    user: null,
    boot: null,
    today: '',
    dataStart: '',
    dataEnd: '',
    goal: '',
    demo: false,
    date: '',
    subjects: [],
    subjectMap: {},
    kinds: [],
    day: null,
    overview: null,
    filter: 'all',
    view: 'today',
    calMonth: '',
    calData: null,
    calSelected: '',
    loaded: false
  };

  const setupState = {
    goal: '',
    subjects: [], // {id, name, color, icon, goal, selected, preset}
    templates: {}, // subjectId -> [{title, kind, minutes, priority}]
    weekdays: [1, 2, 3, 4, 5, 6, 7],
    days: 30,
    dailyMinutes: 0,
    color: CUSTOM_COLORS[0],
    icon: CUSTOM_ICONS[0]
  };

  const focus = {
    minutes: 25,
    total: 25 * 60,
    left: 25 * 60,
    running: false,
    timer: null,
    mode: '专注时段',
    taskId: '',
    rounds: 0,
    focusedMinutes: 0,
    log: []
  };

  const mistakes = {
    subject: '',
    status: 'all',
    keyword: '',
    data: null,
    open: new Set(),
    loaded: false
  };

  // ------------------------------------------------------------------ 提示与弹窗

  function toast(msg, type) {
    const wrap = $('#toastWrap');
    const el = document.createElement('div');
    el.className = `toast${type === 'error' ? ' error' : ''}`;
    el.textContent = msg;
    wrap.appendChild(el);
    setTimeout(() => {
      el.classList.add('out');
      setTimeout(() => el.remove(), 260);
    }, 2600);
  }

  function handleError(e) {
    if (e && e.auth) {
      showAuth();
      toast('登录已失效，请重新登录', 'error');
      return;
    }
    toast((e && e.message) || '操作失败', 'error');
  }

  let confirmCb = null;

  function confirmDialog(text, onOk) {
    $('#confirmText').textContent = text;
    confirmCb = onOk;
    $('#confirmModal').hidden = false;
  }

  function closeConfirm() {
    $('#confirmModal').hidden = true;
    confirmCb = null;
  }

  // ------------------------------------------------------------------ 主题

  function initTheme() {
    let saved = null;
    try {
      saved = localStorage.getItem('sp-theme');
    } catch (e) {
      saved = null;
    }
    const prefersDark = window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches;
    document.documentElement.dataset.theme = saved || (prefersDark ? 'dark' : 'light');
  }

  function toggleTheme() {
    const next = document.documentElement.dataset.theme === 'dark' ? 'light' : 'dark';
    document.documentElement.dataset.theme = next;
    try {
      localStorage.setItem('sp-theme', next);
    } catch (e) {
      /* 隐私模式下忽略 */
    }
  }

  // ------------------------------------------------------------------ 登录 / 注册

  function showAuthMsg(text, ok) {
    const el = $('#authMsg');
    el.textContent = text;
    el.className = ok ? 'auth-msg ok' : 'auth-msg';
    el.hidden = false;
  }

  function hideAuthMsg() {
    $('#authMsg').hidden = true;
  }

  function switchAuth(mode) {
    $$('.auth-tab').forEach((t) => {
      const on = t.dataset.auth === mode;
      t.classList.toggle('active', on);
      t.setAttribute('aria-selected', on ? 'true' : 'false');
    });
    $('#loginForm').hidden = mode !== 'login';
    $('#registerForm').hidden = mode !== 'register';
    hideAuthMsg();
    const target = mode === 'login' ? $('#loginUser') : $('#regUser');
    if (target) target.focus();
  }

  function resetClientState() {
    pauseTimer();
    state.user = null;
    state.boot = null;
    state.day = null;
    state.overview = null;
    state.calData = null;
    state.loaded = false;
    state.calSelected = '';
    state.filter = 'all';
    state.subjects = [];
    state.subjectMap = {};
    focus.taskId = '';
    focus.log = [];
    focus.rounds = 0;
    focus.focusedMinutes = 0;
    mistakes.subject = '';
    mistakes.status = 'all';
    mistakes.keyword = '';
    mistakes.data = null;
    mistakes.loaded = false;
    mistakes.open.clear();
    closeEdit();
    closeConfirm();
    closeMistakeModal();
  }

  function showAuth() {
    resetClientState();
    $('#app').hidden = true;
    $('#setupView').hidden = true;
    $('#authView').hidden = false;
    document.title = '登录 · 每日学习计划';
    switchAuth('login');
  }

  function showApp() {
    $('#authView').hidden = true;
    $('#setupView').hidden = true;
    $('#app').hidden = false;
    document.title = '每日学习计划';
  }

  function showSetup() {
    loadSetupFromBoot();
    $('#authView').hidden = true;
    $('#app').hidden = true;
    $('#setupView').hidden = false;
    document.title = '制定学习计划 · 每日学习计划';
    renderSetupAll();
    window.scrollTo({ top: 0 });
  }

  function renderUser() {
    const u = state.user;
    if (!u) return;
    const name = u.displayName || u.username;
    $('#userName').textContent = name;
    $('#userAvatar').textContent = Array.from(name)[0].toUpperCase();
    $('#userChip').title = `用户名：${u.username}`;
  }

  /** 登录或注册成功后进入：已填过计划直接进主界面，否则先填写计划。 */
  async function enterApp() {
    try {
      await loadAll();
      if (state.boot && state.boot.setupDone) {
        showApp();
      } else {
        showSetup();
      }
    } catch (e) {
      handleError(e);
    }
  }

  async function authSubmit(btn, fn) {
    if (btn.disabled) return;
    const old = btn.textContent;
    btn.disabled = true;
    btn.textContent = '处理中…';
    hideAuthMsg();
    try {
      const res = await fn();
      state.user = res.user;
      renderUser();
      await enterApp();
    } catch (e) {
      showAuthMsg(e.message || '操作失败', false);
    } finally {
      btn.disabled = false;
      btn.textContent = old;
    }
  }

  // ------------------------------------------------------------------ 填写计划

  function blankTpl() {
    return { title: '', kind: '学习', minutes: 45, priority: 2 };
  }

  function loadSetupFromBoot() {
    const boot = state.boot || {};
    const map = new Map();

    (boot.presetSubjects || []).forEach((s) => {
      map.set(s.id, { ...s, selected: false, preset: true });
    });
    (boot.subjects || []).forEach((s) => {
      if (map.has(s.id)) {
        map.set(s.id, { ...map.get(s.id), name: s.name, color: s.color, icon: s.icon, goal: s.goal, selected: true });
      } else {
        map.set(s.id, { ...s, selected: true, preset: false });
      }
    });

    setupState.subjects = Array.from(map.values());
    setupState.templates = {};
    (boot.subjects || []).forEach((s) => {
      setupState.templates[s.id] = [];
    });
    (boot.templates || []).forEach((t) => {
      if (!setupState.templates[t.subject]) {
        setupState.templates[t.subject] = [];
      }
      setupState.templates[t.subject].push({
        title: t.title,
        kind: t.kind,
        minutes: t.minutes,
        priority: t.priority
      });
    });

    setupState.goal = boot.goal || '';
    setupState.weekdays = boot.weekdays && boot.weekdays.length ? [...boot.weekdays] : [1, 2, 3, 4, 5, 6, 7];
    setupState.days = boot.days || 30;
    setupState.dailyMinutes = boot.dailyMinutes || 0;
  }

  function renderSetupAll() {
    $('#setupGoal').value = setupState.goal;
    $('#setupDays').value = String(setupState.days);
    $('#setupDaily').value = String(setupState.dailyMinutes);
    renderSubjectPicker();
    renderCustomPickers();
    renderTplGroups();
    renderWeekdays();
    renderPreview();
  }

  function renderSubjectPicker() {
    $('#subjectPicker').innerHTML = setupState.subjects
      .map((s, i) => {
        const cls = s.selected ? ' selected' : '';
        return `
          <button type="button" class="subject-option${cls}" data-idx="${i}" style="--c:${esc(s.color)}">
            <span class="ico">${esc(s.icon)}</span>
            <span class="txt">
              <div class="nm">${esc(s.name)}</div>
              <div class="gl">${esc(s.goal || '')}</div>
            </span>
            <span class="tick">
              <svg viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="3.5" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12.5l4.5 4.5L19 7.5"/></svg>
            </span>
          </button>`;
      })
      .join('');
  }

  function renderCustomPickers() {
    $('#colorPicker').innerHTML = CUSTOM_COLORS.map(
      (c) => `<button type="button" class="color-dot${c === setupState.color ? ' active' : ''}" data-color="${esc(c)}" style="background:${esc(c)}" aria-label="颜色 ${esc(c)}"></button>`
    ).join('');
    $('#iconPicker').innerHTML = CUSTOM_ICONS.map(
      (ic) => `<button type="button" class="icon-opt${ic === setupState.icon ? ' active' : ''}" data-icon="${esc(ic)}">${esc(ic)}</button>`
    ).join('');
  }

  function tplRowHtml(subjectId, t, i) {
    const kindOpts = state.kinds
      .map((k) => `<option value="${esc(k)}"${k === t.kind ? ' selected' : ''}>${esc(k)}</option>`)
      .join('');
    const prioOpts = [[1, '高'], [2, '中'], [3, '低']]
      .map(([v, n]) => `<option value="${v}"${v === t.priority ? ' selected' : ''}>${n}优先</option>`)
      .join('');
    return `
      <div class="tpl-row" data-subject="${esc(subjectId)}" data-idx="${i}">
        <input type="text" class="tpl-title" value="${esc(t.title)}" maxlength="60" placeholder="学习内容，例如：动态规划背包问题">
        <select class="tpl-kind" aria-label="类型">${kindOpts}</select>
        <input type="number" class="tpl-minutes" min="5" max="600" step="5" value="${t.minutes}" aria-label="时长（分钟）">
        <select class="tpl-prio" aria-label="优先级">${prioOpts}</select>
        <button type="button" class="tpl-remove" data-act="remove" title="删除这条" aria-label="删除这条">✕</button>
      </div>`;
  }

  function renderTplGroups() {
    const sel = setupState.subjects.filter((s) => s.selected);
    if (sel.length === 0) {
      $('#tplGroups').innerHTML = '<div class="tpl-none">先在上一步选择至少一门科目</div>';
      return;
    }
    $('#tplGroups').innerHTML = sel
      .map((s) => {
        const list = setupState.templates[s.id] || [];
        const rows = list.map((t, i) => tplRowHtml(s.id, t, i)).join('');
        return `
          <div class="tpl-group">
            <div class="tpl-group-head">
              <span class="dot" style="background:${esc(s.color)}"></span>
              <span>${esc(s.icon)} ${esc(s.name)}</span>
              <span class="cnt">${list.length} 条</span>
            </div>
            <div class="tpl-list">${rows || '<div class="tpl-empty">还没有内容，点下面的按钮添加</div>'}</div>
            <button type="button" class="ghost-btn small tpl-add" data-act="add" data-subject="${esc(s.id)}">+ 添加一条</button>
          </div>`;
      })
      .join('');
  }

  function renderWeekdays() {
    $('#weekdayPicker').innerHTML = WEEK.map((n, i) => {
      const w = i + 1;
      const cls = setupState.weekdays.includes(w) ? ' active' : '';
      return `<button type="button" class="weekday-btn${cls}" data-w="${w}">${n}</button>`;
    }).join('');
  }

  /** 实时预览按当前填写会生成多少任务。 */
  function renderPreview() {
    const sel = setupState.subjects.filter((s) => s.selected);
    const counter = {};
    let tasks = 0;
    let minutes = 0;
    let activeDays = 0;
    let filledSubjects = 0;

    sel.forEach((s) => {
      if ((setupState.templates[s.id] || []).some((t) => t.title.trim())) {
        filledSubjects++;
      }
    });

    const base = state.today ? parseDate(state.today) : new Date();
    for (let i = 0; i < setupState.days; i++) {
      const d = new Date(base);
      d.setDate(d.getDate() + i);
      const w = d.getDay() === 0 ? 7 : d.getDay();
      if (!setupState.weekdays.includes(w)) continue;
      activeDays++;
      sel.forEach((s) => {
        const list = (setupState.templates[s.id] || []).filter((t) => t.title.trim());
        if (list.length === 0) return;
        const c = (counter[s.id] = (counter[s.id] || 0) + 1);
        const t = list[(c - 1) % list.length];
        tasks++;
        minutes += Number(t.minutes) || 0;
      });
    }

    const avg = activeDays ? Math.round(minutes / activeDays) : 0;
    const warnings = [];
    if (sel.length === 0) {
      warnings.push('还没有选择科目');
    } else if (filledSubjects === 0) {
      warnings.push('还没有填写学习内容');
    } else if (setupState.weekdays.length === 0) {
      warnings.push('还没有选择学习日');
    } else if (setupState.dailyMinutes && avg > setupState.dailyMinutes) {
      warnings.push(`日均 ${avg} 分钟，超过了每日目标 ${setupState.dailyMinutes} 分钟`);
    }

    $('#setupPreview').innerHTML =
      `按当前填写，将从今天起生成 <b>${tasks}</b> 个任务，覆盖 <b>${activeDays}</b> 个学习日` +
      `，日均约 <b>${avg}</b> 分钟。` +
      (warnings.length ? `<br><span class="warn">⚠ ${esc(warnings.join('；'))}</span>` : '');
  }

  function collectSetup() {
    const sel = setupState.subjects.filter((s) => s.selected);
    const templates = [];
    const empty = [];
    sel.forEach((s) => {
      const list = (setupState.templates[s.id] || []).filter((t) => t.title.trim());
      if (list.length === 0) {
        empty.push(s.name);
        return;
      }
      list.forEach((t) => {
        templates.push({
          subject: s.id,
          title: t.title.trim(),
          kind: t.kind,
          minutes: Number(t.minutes) || 0,
          priority: Number(t.priority) || 2
        });
      });
    });
    return {
      subjects: sel.map((s) => ({ id: s.id, name: s.name, color: s.color, icon: s.icon, goal: s.goal })),
      templates,
      empty
    };
  }

  async function submitSetup() {
    const sel = setupState.subjects.filter((s) => s.selected);
    if (sel.length === 0) {
      toast('请至少选择一门科目', 'error');
      return;
    }
    const data = collectSetup();
    if (data.empty.length > 0) {
      toast(`${data.empty.join('、')} 还没有填写学习内容`, 'error');
      return;
    }
    if (data.templates.length === 0) {
      toast('请至少填写一条学习内容', 'error');
      return;
    }
    const bad = data.templates.find((t) => !(t.minutes >= 5 && t.minutes <= 600));
    if (bad) {
      toast(`「${bad.title}」的时长需在 5 到 600 分钟之间`, 'error');
      return;
    }
    if (setupState.weekdays.length === 0) {
      toast('请至少选择一个学习日', 'error');
      return;
    }

    const btn = $('#setupSubmit');
    if (btn.disabled) return;
    const old = btn.textContent;
    btn.disabled = true;
    btn.textContent = '生成中…';
    try {
      const res = await api.setup({
        goal: $('#setupGoal').value.trim(),
        subjects: data.subjects,
        templates: data.templates,
        weekdays: setupState.weekdays,
        days: parseInt($('#setupDays').value, 10) || 30,
        dailyMinutes: parseInt($('#setupDaily').value, 10) || 0
      });
      toast(`已生成 ${res.created} 个任务`);
      await loadAll();
      showApp();
    } catch (e) {
      handleError(e);
    } finally {
      btn.disabled = false;
      btn.textContent = old;
    }
  }

  // ------------------------------------------------------------------ 加载数据

  async function loadAll() {
    const boot = await api.bootstrap();
    state.boot = boot;
    state.today = boot.today;
    state.dataStart = boot.dataStart;
    state.dataEnd = boot.dataEnd;
    state.goal = boot.goal || '';
    state.demo = !!boot.demo;
    state.subjects = boot.subjects || [];
    state.subjectMap = Object.fromEntries(state.subjects.map((s) => [s.id, s]));
    state.kinds = boot.kinds || [];
    state.date = boot.today;
    state.calMonth = boot.today.substring(0, 7);
    state.calSelected = boot.today;
    state.filter = 'all';
    state.loaded = true;

    fillSelects();
    renderFilters();
    renderGoal();
    $('#brandSub').textContent =
      `计划区间 ${boot.dataStart} 至 ${boot.dataEnd} · ${state.subjects.length} 门科目` +
      (state.demo ? ' · 示例数据' : '');
    $('#footInfo').textContent = `学习记录从 ${boot.dataStart} 开始`;

    await loadDay(state.date);
    await loadOverview();
    switchView(viewFromHash(), true);
  }

  async function loadDay(date) {
    const d = await api.day(date);
    state.day = d;
    state.date = d.date;
    renderDay();
    if (state.view === 'focus') {
      renderFocus();
    }
  }

  async function loadOverview() {
    state.overview = await api.overview();
    renderHero();
    renderSubjectList();
    if (state.view === 'stats') {
      renderStats();
    }
  }

  async function loadCalendar(month) {
    const data = await api.calendar(month);
    state.calData = data;
    state.calMonth = data.month;
    renderCalendar();
  }

  function recomputeDay() {
    const d = state.day;
    if (!d) return;
    let done = 0;
    let minutes = 0;
    let doneMinutes = 0;
    d.tasks.forEach((t) => {
      minutes += t.minutes;
      if (t.done) {
        done++;
        doneMinutes += t.minutes;
      }
    });
    d.total = d.tasks.length;
    d.done = done;
    d.minutes = minutes;
    d.doneMinutes = doneMinutes;
  }

  // ------------------------------------------------------------------ 渲染：今日

  function renderGoal() {
    const el = $('#heroGoal');
    if (state.goal) {
      el.hidden = false;
      el.textContent = `🎯 ${state.goal}`;
      el.title = state.goal;
    } else {
      el.hidden = true;
    }
  }

  function renderDay() {
    renderHero();
    renderDateNav();
    renderTasks();
    renderQuote();
  }

  function renderHero() {
    const d = state.day;
    if (!d) return;
    const pct = d.total ? Math.round((d.done / d.total) * 100) : 0;
    $('#ringFg').style.strokeDashoffset = String(RING_C * (1 - pct / 100));
    $('#ringPct').textContent = `${pct}%`;
    $('#heroDone').textContent = d.done;
    $('#heroTotal').textContent = d.total;
    $('#heroMinutes').textContent = d.doneMinutes;
    $('#heroDate').textContent = `${d.date} · ${d.weekday}`;
    $('#heroStreak').textContent = state.overview ? state.overview.streak : 0;

    const st = $('#heroStatus');
    let text;
    let cls = 'badge';
    if (d.total === 0) {
      text = d.isToday ? '今天没有安排任务' : '暂无任务';
    } else if (d.done === d.total) {
      text = d.isToday ? '今日已完成' : '全部完成';
      cls = 'badge ok';
    } else if (d.isToday) {
      text = `还有 ${d.total - d.done} 项待完成`;
      cls = 'badge todo';
    } else if (d.isPast) {
      text = `有 ${d.total - d.done} 项未完成`;
    } else {
      text = '计划中';
    }
    st.textContent = text;
    st.className = cls;
  }

  function renderDateNav() {
    const d = state.day;
    if (!d) return;
    const tag = d.isToday ? '今天' : d.isPast ? '过去' : '未来';
    $('#dateLabel').textContent = `${d.date} ${d.weekday} · ${tag}`;
    $('#dateInput').value = d.date;
    $('#toToday').hidden = d.isToday;
  }

  function renderQuote() {
    const d = state.day;
    if (!d || !d.quote) return;
    $('#quoteText').textContent = `「${d.quote.text}」`;
    $('#quoteFrom').textContent = `—— ${d.quote.from}`;
  }

  function renderFilters() {
    const chips = [{ id: 'all', name: '全部' }, ...state.subjects];
    $('#filters').innerHTML = chips
      .map((c) => {
        const active = state.filter === c.id ? ' active' : '';
        const dot = c.color ? `<i style="background:${esc(c.color)}"></i>` : '';
        return `<button type="button" class="filter-chip${active}" data-id="${esc(c.id)}">${dot}${esc(c.name)}</button>`;
      })
      .join('');
  }

  function taskHtml(t) {
    const s = state.subjectMap[t.subject] || { name: t.subject, color: '#8b93a7', icon: '📌' };
    const note = t.note ? `<div class="task-note">${esc(t.note)}</div>` : '';
    const checkLabel = t.done ? '取消完成' : '标记完成';
    return `
      <li class="task${t.done ? ' done' : ''}" data-id="${esc(t.id)}">
        <button class="check" type="button" data-act="toggle" aria-label="${checkLabel}" title="${checkLabel}">
          <svg viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="3.5" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12.5l4.5 4.5L19 7.5"/></svg>
        </button>
        <div class="task-main">
          <div class="task-title">${esc(t.title)}</div>
          ${note}
          <div class="task-meta">
            <span class="chip subject" style="--c:${esc(s.color)}">${esc(s.icon)} ${esc(s.name)}</span>
            <span class="chip">${esc(t.kind)}</span>
            <span class="chip">⏱ ${t.minutes} 分钟</span>
            <span class="chip prio-${t.priority}">${PRIO_NAME[t.priority] || '中'}优先</span>
          </div>
        </div>
        <div class="task-actions">
          <button type="button" data-act="focus" title="进入专注计时" aria-label="专注">
            <svg viewBox="0 0 24 24" width="15" height="15" fill="currentColor" aria-hidden="true"><path d="M8 5.5v13l11-6.5z"/></svg>
          </button>
          <button type="button" data-act="mistake" title="记一道错题" aria-label="记错题">
            <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M5 4h11a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5z"/><path d="M9 9h5M9 13h3"/><path d="M19.5 14v4.5M19.5 11v.6"/></svg>
          </button>
          <button type="button" data-act="edit" title="编辑任务" aria-label="编辑">
            <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M4 20h4L19 9a2.83 2.83 0 0 0-4-4L4 16z"/></svg>
          </button>
          <button type="button" data-act="del" class="del" title="删除任务" aria-label="删除">
            <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M4 7h16M9 7V5a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v2M6 7l1 12a1 1 0 0 0 1 1h8a1 1 0 0 0 1-1l1-12"/></svg>
          </button>
        </div>
      </li>`;
  }

  function renderTasks() {
    const d = state.day;
    if (!d) return;
    const items = d.tasks.filter((t) => state.filter === 'all' || t.subject === state.filter);
    const list = $('#taskList');
    const empty = $('#taskEmpty');

    if (items.length === 0) {
      list.innerHTML = '';
      empty.hidden = false;
      const p = empty.querySelector('p');
      const s = empty.querySelector('span');
      const btn = $('#gotoDateBtn');
      const filtered = state.filter !== 'all' && d.tasks.length > 0;
      btn.hidden = true;

      if (filtered) {
        p.textContent = '这个科目下没有任务';
        s.textContent = '切换到「全部」查看所有任务';
      } else if (d.nextDate) {
        p.textContent = d.isToday ? '今天没有安排任务' : '这一天没有任务';
        s.textContent = `下一个有任务的日期是 ${d.nextDate}`;
        btn.hidden = false;
        btn.textContent = `查看 ${d.nextDate}`;
        btn.dataset.date = d.nextDate;
      } else if (d.prevDate) {
        p.textContent = '这一天没有任务';
        s.textContent = `上一个有任务的日期是 ${d.prevDate}`;
        btn.hidden = false;
        btn.textContent = `查看 ${d.prevDate}`;
        btn.dataset.date = d.prevDate;
      } else {
        p.textContent = '还没有任何任务';
        s.textContent = '可以在下方手动添加，或到「计划设置」里重新填写计划';
      }
    } else {
      empty.hidden = true;
      list.innerHTML = items.map(taskHtml).join('');
    }
    renderTasksCount();
  }

  function renderTasksCount() {
    const d = state.day;
    if (!d) return;
    const items = d.tasks.filter((t) => state.filter === 'all' || t.subject === state.filter);
    const done = items.filter((t) => t.done).length;
    const mins = items.reduce((a, t) => a + t.minutes, 0);
    $('#taskCount').textContent = `${items.length} 项 · 已完成 ${done} · 共 ${fmtMin(mins)}`;
  }

  function renderSubjectList() {
    const ov = state.overview;
    if (!ov) return;
    if (ov.bySubject.length === 0) {
      $('#subjectList').innerHTML = '<li class="tpl-none">还没有科目</li>';
      return;
    }
    $('#subjectList').innerHTML = ov.bySubject
      .map((s) => {
        const pct = s.total ? Math.round((s.done / s.total) * 100) : 0;
        const img = SUBJECT_IMG[s.id];
        const icon = img
          ? `<img src="${img}" alt="${esc(s.name)}插画" data-fallback="${esc(s.icon)}" onerror="this.parentNode.textContent=this.dataset.fallback">`
          : esc(s.icon);
        return `
          <li class="subject-item">
            <div class="subject-icon" style="--c:${esc(s.color)}">${icon}</div>
            <div class="subject-info">
              <div class="subject-name">
                <span>${esc(s.name)}</span>
                <span>${fmtMin(s.doneMinutes)}</span>
              </div>
              <div class="progress"><i style="width:${pct}%;background:${esc(s.color)}"></i></div>
              <div class="subject-goal">完成 ${s.done}/${s.total} 项 · ${pct}%</div>
            </div>
          </li>`;
      })
      .join('');
  }

  // ------------------------------------------------------------------ 任务操作

  async function toggleTask(id) {
    try {
      const res = await api.toggle(id);
      const t = state.day.tasks.find((x) => x.id === id);
      if (t) {
        t.done = res.task.done;
        t.doneAt = res.task.doneAt;
      }
      const li = $(`.task[data-id="${CSS.escape(id)}"]`);
      if (li && t) {
        li.classList.toggle('done', t.done);
        const btn = li.querySelector('.check');
        btn.setAttribute('aria-label', t.done ? '取消完成' : '标记完成');
        btn.setAttribute('title', t.done ? '取消完成' : '标记完成');
      }
      recomputeDay();
      renderHero();
      renderTasksCount();
      await loadOverview();
      toast(t && t.done ? '打卡成功！有错题可以点任务右侧的按钮记录' : '已取消完成');
    } catch (e) {
      handleError(e);
    }
  }

  async function goDate(date) {
    if (!date || !/^\d{4}-\d{2}-\d{2}$/.test(date)) {
      toast('请选择有效的日期', 'error');
      return;
    }
    try {
      await loadDay(date);
    } catch (e) {
      handleError(e);
    }
  }

  function openEdit(id) {
    const t = state.day.tasks.find((x) => x.id === id);
    if (!t) return;
    $('#editId').value = t.id;
    $('#editTitle').value = t.title;
    $('#editSubject').value = t.subject;
    $('#editKind').value = t.kind;
    $('#editMinutes').value = t.minutes;
    $('#editPriority').value = t.priority;
    $('#editNote').value = t.note || '';
    $('#editModal').hidden = false;
    $('#editTitle').focus();
  }

  function closeEdit() {
    $('#editModal').hidden = true;
  }

  function askDelete(id) {
    const t = state.day.tasks.find((x) => x.id === id);
    if (!t) return;
    confirmDialog(`确定删除任务「${t.title}」吗？删除后无法恢复。`, async () => {
      try {
        await api.del(id);
        toast('任务已删除');
        await loadDay(state.date);
        await loadOverview();
      } catch (e) {
        handleError(e);
      }
    });
  }

  // ------------------------------------------------------------------ 渲染：日历

  function levelOf(info) {
    if (!info || !info.total) return 0;
    const r = info.done / info.total;
    if (r === 0) return 1;
    if (r < 0.5) return 2;
    if (r < 1) return 3;
    return 4;
  }

  function shiftMonth(delta) {
    const [y, m] = state.calMonth.split('-').map(Number);
    const d = new Date(y, m - 1 + delta, 1);
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}`;
  }

  async function gotoMonth(month) {
    try {
      await loadCalendar(month);
      const thisMonth = state.today.substring(0, 7);
      if (!state.calSelected || state.calSelected.substring(0, 7) !== month) {
        state.calSelected = month === thisMonth ? state.today : `${month}-01`;
      }
      renderCalendar();
      await renderCalDetail(state.calSelected);
    } catch (e) {
      handleError(e);
    }
  }

  function renderCalendar() {
    const data = state.calData;
    if (!data) return;

    const [cy, cm] = data.month.split('-').map(Number);
    $('#calMonthLabel').textContent = `${cy} 年 ${cm} 月`;
    $('#monthInput').value = data.month;
    $('#calToday').hidden = data.month === state.today.substring(0, 7);

    $('#calSummary').innerHTML = `
      <div class="cal-stat">
        <div class="cal-stat-label">本月任务</div>
        <div class="cal-stat-value">${data.total}<small>项</small></div>
      </div>
      <div class="cal-stat">
        <div class="cal-stat-label">已完成</div>
        <div class="cal-stat-value">${data.done}<small>项</small></div>
      </div>
      <div class="cal-stat">
        <div class="cal-stat-label">计划时长</div>
        <div class="cal-stat-value">${(data.minutes / 60).toFixed(1)}<small>小时</small></div>
      </div>
      <div class="cal-stat">
        <div class="cal-stat-label">有任务的天数</div>
        <div class="cal-stat-value">${data.activeDays}<small>天</small></div>
      </div>`;

    const map = new Map(data.days.map((d) => [d.date, d]));
    const first = parseDate(data.firstDay);
    const lead = (first.getDay() + 6) % 7;
    const cells = Math.ceil((lead + data.daysInMonth) / 7) * 7;

    const html = [];
    for (let i = 0; i < cells; i++) {
      const dayNum = i - lead + 1;
      if (dayNum < 1 || dayNum > data.daysInMonth) {
        const d = new Date(cy, cm - 1, dayNum);
        html.push(
          `<button type="button" class="cal-cell out" data-date="${fmtDate(d)}"><div class="cal-day">${d.getDate()}</div></button>`
        );
        continue;
      }
      const key = `${data.month}-${pad(dayNum)}`;
      const info = map.get(key) || { total: 0, done: 0, minutes: 0 };
      const cls = ['cal-cell', `lv${levelOf(info)}`];
      if (key === state.today) cls.push('today');
      if (key > state.today) cls.push('future');
      if (key === state.calSelected) cls.push('selected');
      const sub = info.total ? `${info.done}/${info.total} 项<br>${info.minutes} 分钟` : '无任务';
      html.push(`
        <button type="button" class="${cls.join(' ')}" data-date="${key}">
          <div class="cal-day">${dayNum}${dayNum === 1 ? `<small>${cm}月</small>` : ''}</div>
          <div class="cal-sub">${sub}</div>
        </button>`);
    }
    $('#calGrid').innerHTML = html.join('');
  }

  async function renderCalDetail(date) {
    const body = $('#calDetailBody');
    try {
      const d = await api.day(date);
      const tail = d.total
        ? `完成 ${d.done}/${d.total} 项 · 共 ${fmtMin(d.minutes)}`
        : '这一天没有任务';
      $('#calDetailTitle').textContent = `${d.date} ${d.weekday} · ${tail}`;
      if (d.tasks.length === 0) {
        body.innerHTML =
          '<div class="empty small"><p>这一天没有安排学习任务</p><span>可以点「在今日计划中打开」后手动添加</span></div>';
        return;
      }
      body.innerHTML = d.tasks
        .map((t) => {
          const s = state.subjectMap[t.subject] || { color: '#8b93a7' };
          return `<div class="mini-task${t.done ? ' done' : ''}">
            <i style="background:${esc(s.color)}"></i>
            <span title="${esc(t.title)}">${esc(t.title)}</span>
            <em>${t.minutes} 分</em>
          </div>`;
        })
        .join('');
    } catch (e) {
      if (e && e.auth) {
        handleError(e);
        return;
      }
      body.innerHTML = `<div class="empty small"><p>加载失败：${esc(e.message)}</p></div>`;
    }
  }

  // ------------------------------------------------------------------ 渲染：统计

  function renderStats() {
    const ov = state.overview;
    if (!ov) return;
    const rate = ov.total ? Math.round((ov.done / ov.total) * 100) : 0;

    $('#kpiRow').innerHTML = `
      <div class="card kpi">
        <div class="kpi-label">连续打卡</div>
        <div class="kpi-value">${ov.streak}<small>天</small></div>
        <div class="kpi-foot">每天至少完成一项</div>
      </div>
      <div class="card kpi">
        <div class="kpi-label">总完成率</div>
        <div class="kpi-value">${rate}<small>%</small></div>
        <div class="kpi-foot">${ov.done} / ${ov.total} 项 · 共 ${ov.activeDays} 天</div>
      </div>
      <div class="card kpi">
        <div class="kpi-label">累计学习时长</div>
        <div class="kpi-value">${(ov.doneMinutes / 60).toFixed(1)}<small>小时</small></div>
        <div class="kpi-foot">计划总量 ${(ov.plannedMinutes / 60).toFixed(1)} 小时 · ${ov.plannedTasks} 项</div>
      </div>
      <div class="card kpi">
        <div class="kpi-label">今日进度</div>
        <div class="kpi-value">${ov.todayDone}<small>/ ${ov.todayTotal} 项</small></div>
        <div class="kpi-foot">今日已学 ${ov.todayDoneMinutes} 分钟</div>
      </div>`;

    renderBars();
    renderDonut();
    renderSubjectCards();
  }

  function renderBars() {
    const ov = state.overview;
    const days = ov.last7;
    if (days.every((d) => d.total === 0)) {
      $('#bars').innerHTML =
        '<div class="tpl-none" style="width:100%;align-self:center">最近 7 天还没有任务，开始打卡后这里会显示进度</div>';
      return;
    }
    const max = Math.max(1, ...days.map((d) => d.total));
    $('#bars').innerHTML = days
      .map((d) => {
        const h = (d.total / max) * 100;
        const donePct = d.total ? (d.done / d.total) * 100 : 0;
        const isToday = d.date === ov.today;
        return `
          <div class="bar-col" title="${d.date} ${d.weekday}：完成 ${d.done}/${d.total} 项，共 ${d.minutes} 分钟">
            <div class="bar-value">${d.done}/${d.total}</div>
            <div class="bar-track">
              <div class="bar-stack" style="height:${h}%">
                <div class="bar-rest" style="height:${100 - donePct}%"></div>
                <div class="bar-done" style="height:${donePct}%"></div>
              </div>
            </div>
            <div class="bar-label${isToday ? ' today' : ''}">${isToday ? '今天' : d.weekday}</div>
          </div>`;
      })
      .join('');
  }

  function renderDonut() {
    const subs = state.overview.bySubject;
    const total = subs.reduce((a, s) => a + s.minutes, 0);
    const r = 58;
    const C = 2 * Math.PI * r;
    let acc = 0;

    const circles = total
      ? subs
          .filter((s) => s.minutes > 0)
          .map((s) => {
            const len = (s.minutes / total) * C;
            const el =
              `<circle cx="80" cy="80" r="${r}" stroke="${esc(s.color)}" ` +
              `stroke-dasharray="${len.toFixed(2)} ${(C - len).toFixed(2)}" ` +
              `stroke-dashoffset="${(-acc).toFixed(2)}" transform="rotate(-90 80 80)"/>`;
            acc += len;
            return el;
          })
          .join('')
      : '';

    $('#donut').innerHTML =
      circles +
      `<text x="80" y="78" text-anchor="middle" font-size="22" font-weight="700" fill="currentColor">${(total / 60).toFixed(1)}</text>` +
      `<text x="80" y="96" text-anchor="middle" font-size="11" fill="var(--muted)">计划小时</text>`;

    $('#donutLegend').innerHTML = subs.length
      ? subs
          .map((s) => {
            const pct = total ? Math.round((s.minutes / total) * 100) : 0;
            return `<li>
              <i style="background:${esc(s.color)}"></i>
              <span>${esc(s.name)}</span>
              <em>${pct}% · ${(s.minutes / 60).toFixed(1)}h</em>
            </li>`;
          })
          .join('')
      : '<li><span>还没有科目</span></li>';
  }

  function renderSubjectCards() {
    const subs = state.overview.bySubject;
    $('#subjectCount').textContent = subs.length;
    if (subs.length === 0) {
      $('#subjectCards').innerHTML = '<div class="tpl-none">还没有科目，去「计划设置」里添加</div>';
      return;
    }
    $('#subjectCards').innerHTML = subs
      .map((s) => {
        const pct = s.total ? Math.round((s.done / s.total) * 100) : 0;
        const img = SUBJECT_IMG[s.id];
        const art = img
          ? `<img src="${img}" alt="${esc(s.name)}插画" data-fallback="${esc(s.icon)}" onerror="this.parentNode.textContent=this.dataset.fallback">`
          : esc(s.icon);
        return `
          <div class="subject-card">
            <div class="subject-card-art" style="--c:${esc(s.color)}">${art}</div>
            <div class="subject-card-body">
              <div class="subject-card-title">
                <span>${esc(s.icon)} ${esc(s.name)}</span>
                <em>${pct}%</em>
              </div>
              <div class="progress"><i style="width:${pct}%;background:${esc(s.color)}"></i></div>
              <div class="subject-card-stats">
                <span>完成 ${s.done}/${s.total} 项</span>
                <span>${fmtMin(s.minutes)}</span>
              </div>
            </div>
          </div>`;
      })
      .join('');
  }

  // ------------------------------------------------------------------ 专注计时

  function renderFocus() {
    const d = state.day;
    const sel = $('#focusTask');
    const opts = ['<option value="">— 不关联任务 —</option>'];
    (d ? d.tasks : []).forEach((t) => {
      const selected = t.id === focus.taskId ? ' selected' : '';
      opts.push(`<option value="${esc(t.id)}"${selected}>${t.done ? '✓ ' : ''}${esc(t.title)}</option>`);
    });
    sel.innerHTML = opts.join('');
    $('#focusTaskDate').textContent = d ? `${d.date} ${d.weekday}` : '';
    renderFocusTaskCard();
    renderTimer();
    renderFocusLog();
  }

  function renderFocusTaskCard() {
    const d = state.day;
    const t = d && focus.taskId ? d.tasks.find((x) => x.id === focus.taskId) : null;
    const el = $('#focusTaskCard');
    if (!t) {
      el.innerHTML = '<span class="muted">未选择任务，可以直接开始计时。</span>';
      return;
    }
    const s = state.subjectMap[t.subject] || { icon: '📌', name: t.subject };
    el.innerHTML = `
      <div><b>${esc(t.title)}</b></div>
      <div class="muted">${esc(s.icon)} ${esc(s.name)} · ${esc(t.kind)} · ${t.minutes} 分钟 · ${t.done ? '已完成' : '未完成'}</div>`;
  }

  function renderTimer() {
    const m = Math.floor(focus.left / 60);
    const s = focus.left % 60;
    $('#timerTime').textContent = `${pad(m)}:${pad(s)}`;
    const ratio = focus.total ? focus.left / focus.total : 0;
    $('#timerFg').style.strokeDashoffset = String(TIMER_C * (1 - ratio));
    $('#focusModeLabel').textContent = focus.mode;
    $('#timerStart').textContent = focus.running ? '暂停' : focus.left === focus.total ? '开始' : '继续';
    $('#timerSub').textContent = focus.running ? '专注中…' : focus.left === focus.total ? '准备开始' : '已暂停';
    $('#focusCount').textContent = focus.rounds;
    $('#focusMinutes').textContent = focus.focusedMinutes;
    document.title = focus.running ? `${pad(m)}:${pad(s)} · 每日学习计划` : '每日学习计划';
  }

  function renderFocusLog() {
    $('#focusEmpty').hidden = focus.log.length > 0;
    $('#focusLog').innerHTML = focus.log
      .slice(0, 8)
      .map(
        (l) => `<li>
          <span title="${esc(l.title)}">${esc(l.title)}</span>
          <em>${l.minutes} 分钟 · ${pad(l.at.getHours())}:${pad(l.at.getMinutes())}</em>
        </li>`
      )
      .join('');
  }

  function pauseTimer() {
    focus.running = false;
    if (focus.timer) {
      clearInterval(focus.timer);
      focus.timer = null;
    }
  }

  function toggleTimer() {
    if (focus.running) {
      pauseTimer();
      renderTimer();
      return;
    }
    if (focus.left <= 0) {
      focus.left = focus.total;
    }
    focus.running = true;
    focus.timer = setInterval(() => {
      focus.left -= 1;
      if (focus.left <= 0) {
        focus.left = 0;
        finishTimer();
        return;
      }
      renderTimer();
    }, 1000);
    renderTimer();
  }

  function resetTimer() {
    pauseTimer();
    focus.left = focus.total;
    renderTimer();
  }

  function finishTimer() {
    pauseTimer();
    const minutes = Math.round(focus.total / 60);
    const isBreak = focus.mode === '短休息';
    focus.left = focus.total;

    if (isBreak) {
      toast('休息结束，回到学习吧');
      renderTimer();
      return;
    }

    focus.rounds += 1;
    focus.focusedMinutes += minutes;
    const d = state.day;
    const t = d && focus.taskId ? d.tasks.find((x) => x.id === focus.taskId) : null;
    focus.log.unshift({ title: t ? t.title : '自由专注', minutes, at: new Date() });
    toast(`专注完成 ${minutes} 分钟，起来活动一下`);

    renderTimer();
    renderFocusLog();

    if (t && !t.done && $('#focusAutoDone').checked) {
      markTaskDone(t.id);
    }
  }

  async function markTaskDone(id) {
    try {
      const res = await api.toggle(id);
      const t = state.day.tasks.find((x) => x.id === id);
      if (t) {
        t.done = res.task.done;
        t.doneAt = res.task.doneAt;
      }
      recomputeDay();
      renderHero();
      renderTasks();
      await loadOverview();
      if (state.view === 'focus') {
        renderFocus();
      }
    } catch (e) {
      handleError(e);
    }
  }

  function startFocus(id) {
    focus.taskId = id;
    switchView('focus');
  }

  // ------------------------------------------------------------------ 错题本

  function fmtDay(ts) {
    if (!ts) return '';
    const d = new Date(ts);
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
  }

  async function loadMistakes() {
    const data = await api.mistakes(mistakes.subject, mistakes.status, mistakes.keyword);
    mistakes.data = data;
    mistakes.loaded = true;
    renderMistakes();
  }

  function renderMistakeSubjectFilter() {
    const chips = [{ id: '', name: '全部科目' }, ...state.subjects];
    $('#mistakeSubjectFilter').innerHTML = chips
      .map((c) => {
        const active = mistakes.subject === c.id ? ' active' : '';
        const dot = c.color ? `<i style="background:${esc(c.color)}"></i>` : '';
        return `<button type="button" class="filter-chip${active}" data-id="${esc(c.id)}">${dot}${esc(c.name)}</button>`;
      })
      .join('');
  }

  function mistakeHtml(m) {
    const s = state.subjectMap[m.subject] || { name: '未知科目', color: '#8b93a7', icon: '📌' };
    const isOpen = mistakes.open.has(m.id);
    const diffName = ['', '容易', '中等', '困难'][m.difficulty] || '中等';
    const taskLine = m.taskTitle
      ? `<div class="mistake-task">关联任务：${esc(m.taskTitle)}</div>`
      : '';
    const ansBlock = isOpen
      ? `
        <div class="mistake-ans">
          <div class="ans-row">
            <span class="ans-label wrong">我的答案</span>
            <div class="ans-body${m.myAnswer ? '' : ' blank'}">${m.myAnswer ? esc(m.myAnswer) : '未填写'}</div>
          </div>
          <div class="ans-row">
            <span class="ans-label right">正确答案</span>
            <div class="ans-body${m.correctAnswer ? '' : ' blank'}">${m.correctAnswer ? esc(m.correctAnswer) : '未填写'}</div>
          </div>
          <div class="ans-row">
            <span class="ans-label why">错因</span>
            <div class="ans-body${m.reason ? '' : ' blank'}">${m.reason ? esc(m.reason) : '未填写'}</div>
          </div>
        </div>`
      : '';
    const reviewMeta =
      m.reviewCount > 0
        ? `已复习 ${m.reviewCount} 次${m.lastReviewAt ? ` · 最近 ${fmtDay(m.lastReviewAt)}` : ''}`
        : '还没有复习过';

    return `
      <article class="mistake-card${m.mastered ? ' mastered' : ''}" data-id="${esc(m.id)}">
        <div class="mistake-top">
          <span class="chip subject" style="--c:${esc(s.color)}">${esc(s.icon)} ${esc(s.name)}</span>
          <span class="chip diff-${m.difficulty}">${diffName}</span>
          <span class="chip">${esc(m.date)}</span>
          ${m.source ? `<span class="chip">${esc(m.source)}</span>` : ''}
          <span class="spacer"></span>
          <span class="mistake-state ${m.mastered ? 'ok' : 'un'}">${m.mastered ? '已掌握' : '未掌握'}</span>
        </div>
        <div class="mistake-q">${esc(m.question)}</div>
        ${taskLine}
        ${ansBlock}
        <div class="mistake-foot">
          <span class="meta">${reviewMeta}</span>
          <button type="button" class="mistake-toggle" data-act="toggle">${isOpen ? '收起答案' : '显示答案'}</button>
          <button type="button" class="mistake-btn primary" data-act="master">${m.mastered ? '标为未掌握' : '标为已掌握'}</button>
          <button type="button" class="mistake-btn" data-act="edit">编辑</button>
          <button type="button" class="mistake-btn danger" data-act="del">删除</button>
        </div>
      </article>`;
  }

  function renderMistakes() {
    const d = mistakes.data;
    if (!d) return;

    const rate = d.total ? Math.round((d.mastered / d.total) * 100) : 0;
    $('#mistakeKpi').innerHTML = `
      <div class="card kpi">
        <div class="kpi-label">错题总数</div>
        <div class="kpi-value">${d.total}<small>道</small></div>
        <div class="kpi-foot">累计记录</div>
      </div>
      <div class="card kpi">
        <div class="kpi-label">未掌握</div>
        <div class="kpi-value">${d.unmastered}<small>道</small></div>
        <div class="kpi-foot">建议优先复习</div>
      </div>
      <div class="card kpi">
        <div class="kpi-label">已掌握</div>
        <div class="kpi-value">${d.mastered}<small>道</small></div>
        <div class="kpi-foot">${rate}% 已攻克</div>
      </div>
      <div class="card kpi">
        <div class="kpi-label">本周新增</div>
        <div class="kpi-value">${d.thisWeek}<small>道</small></div>
        <div class="kpi-foot">周一至今</div>
      </div>`;

    renderMistakeSubjectFilter();

    const list = $('#mistakeList');
    const empty = $('#mistakeEmpty');
    if (d.items.length === 0) {
      list.innerHTML = '';
      empty.hidden = false;
      const filtered = d.total > 0;
      empty.querySelector('p').textContent = filtered ? '没有符合条件的错题' : '错题本还是空的';
      empty.querySelector('span').textContent = filtered
        ? '换个筛选条件或清空搜索关键词试试'
        : '做完任务后点任务右侧的「记错题」按钮，或者点上方「添加错题」记录第一道';
    } else {
      empty.hidden = true;
      list.innerHTML = d.items.map(mistakeHtml).join('');
    }
  }

  function openMistakeModal(id, preset) {
    const m = id && mistakes.data ? mistakes.data.items.find((x) => x.id === id) : null;
    $('#mistakeModalTitle').textContent = m ? '编辑错题' : '添加错题';
    $('#mkId').value = m ? m.id : '';
    $('#mkSubject').innerHTML = state.subjects
      .map((s) => `<option value="${esc(s.id)}">${esc(s.icon)} ${esc(s.name)}</option>`)
      .join('');
    const defaultSubject = state.subjects.length ? state.subjects[0].id : '';
    $('#mkSubject').value = m ? m.subject : (preset && preset.subject) || defaultSubject;
    $('#mkDifficulty').value = m ? String(m.difficulty) : '2';
    $('#mkQuestion').value = m ? m.question : '';
    $('#mkMyAnswer').value = m ? m.myAnswer : '';
    $('#mkCorrect').value = m ? m.correctAnswer : '';
    $('#mkReason').value = m ? m.reason : '';
    $('#mkSource').value = m ? m.source : '';
    $('#mkDate').value = m ? m.date : state.today;
    $('#mkTaskId').value = m ? m.taskId : (preset && preset.taskId) || '';
    $('#mkTaskTitle').value = m ? m.taskTitle : (preset && preset.taskTitle) || '';

    const hint = $('#mkTaskHint');
    const title = $('#mkTaskTitle').value;
    if (title) {
      hint.hidden = false;
      hint.textContent = `关联任务：${title}`;
    } else {
      hint.hidden = true;
    }

    $('#mistakeModal').hidden = false;
    $('#mkQuestion').focus();
  }

  function closeMistakeModal() {
    $('#mistakeModal').hidden = true;
  }

  async function submitMistake() {
    const question = $('#mkQuestion').value.trim();
    if (!question) {
      toast('请填写题目内容', 'error');
      return;
    }
    if (state.subjects.length === 0) {
      toast('还没有科目，请先到「计划设置」里添加', 'error');
      return;
    }
    const body = {
      id: $('#mkId').value,
      subject: $('#mkSubject').value,
      difficulty: parseInt($('#mkDifficulty').value, 10) || 2,
      question,
      myAnswer: $('#mkMyAnswer').value.trim(),
      correctAnswer: $('#mkCorrect').value.trim(),
      reason: $('#mkReason').value.trim(),
      source: $('#mkSource').value.trim(),
      date: $('#mkDate').value,
      taskId: $('#mkTaskId').value,
      taskTitle: $('#mkTaskTitle').value
    };

    const btn = $('#mistakeSubmit');
    if (btn.disabled) return;
    const old = btn.textContent;
    btn.disabled = true;
    btn.textContent = '保存中…';
    try {
      if (body.id) {
        await api.mistakeUpdate(body);
        toast('错题已更新');
      } else {
        await api.mistakeAdd(body);
        toast('已加入错题本');
      }
      closeMistakeModal();
      mistakes.open.clear();
      await loadMistakes();
    } catch (e) {
      handleError(e);
    } finally {
      btn.disabled = false;
      btn.textContent = old;
    }
  }

  function askDeleteMistake(id) {
    const m = mistakes.data ? mistakes.data.items.find((x) => x.id === id) : null;
    if (!m) return;
    const preview = m.question.length > 24 ? `${m.question.slice(0, 24)}…` : m.question;
    confirmDialog(`确定删除这道错题吗？「${preview}」删除后无法恢复。`, async () => {
      try {
        await api.mistakeDelete(id);
        mistakes.open.delete(id);
        toast('错题已删除');
        await loadMistakes();
      } catch (e) {
        handleError(e);
      }
    });
  }

  // ------------------------------------------------------------------ 视图切换

  function switchView(view, skipHash) {
    state.view = view;
    $$('.tab').forEach((t) => {
      const on = t.dataset.view === view;
      t.classList.toggle('active', on);
      t.setAttribute('aria-selected', on ? 'true' : 'false');
    });
    $$('.view').forEach((v) => v.classList.toggle('active', v.id === `view-${view}`));

    if (view === 'calendar') {
      if (!state.calSelected) state.calSelected = state.date;
      const selMonth = state.calSelected.substring(0, 7);
      if (!state.calData || state.calData.month !== selMonth) {
        gotoMonth(selMonth);
      } else {
        renderCalendar();
        renderCalDetail(state.calSelected);
      }
    } else if (view === 'stats') {
      renderStats();
    } else if (view === 'mistakes') {
      loadMistakes().catch(handleError);
    } else if (view === 'focus') {
      renderFocus();
    }

    if (!skipHash) {
      try {
        history.replaceState(null, '', `#${view}`);
      } catch (e) {
        /* file:// 下可能受限，忽略 */
      }
    }
    window.scrollTo({ top: 0, behavior: 'smooth' });
  }

  function viewFromHash() {
    const h = (window.location.hash || '').replace(/^#/, '');
    return ['today', 'calendar', 'stats', 'mistakes', 'focus'].includes(h) ? h : 'today';
  }

  // ------------------------------------------------------------------ 事件绑定

  function fillSelects() {
    const subOpts = state.subjects
      .map((s) => `<option value="${esc(s.id)}">${esc(s.icon)} ${esc(s.name)}</option>`)
      .join('');
    const kindOpts = state.kinds.map((k) => `<option value="${esc(k)}">${esc(k)}</option>`).join('');
    $('#addSubject').innerHTML = subOpts;
    $('#editSubject').innerHTML = subOpts;
    $('#addKind').innerHTML = kindOpts;
    $('#editKind').innerHTML = kindOpts;
  }

  function bindEvents() {
    $('#themeBtn').addEventListener('click', toggleTheme);

    // -------- 登录 / 注册
    document.addEventListener('click', (e) => {
      const btn = e.target.closest('[data-auth]');
      if (btn) {
        switchAuth(btn.dataset.auth);
      }
    });

    $('#loginForm').addEventListener('submit', (e) => {
      e.preventDefault();
      const username = $('#loginUser').value.trim();
      const password = $('#loginPass').value;
      if (!username || !password) {
        showAuthMsg('请输入用户名和密码', false);
        return;
      }
      authSubmit($('#loginBtn'), () => api.login(username, password));
    });

    $('#registerForm').addEventListener('submit', (e) => {
      e.preventDefault();
      const username = $('#regUser').value.trim();
      const nickname = $('#regNick').value.trim();
      const p1 = $('#regPass').value;
      const p2 = $('#regPass2').value;
      if (username.length < 2 || username.length > 20) {
        showAuthMsg('用户名需为 2 到 20 个字符', false);
        return;
      }
      if (p1.length < 6) {
        showAuthMsg('密码至少 6 位', false);
        return;
      }
      if (p1 !== p2) {
        showAuthMsg('两次输入的密码不一致', false);
        return;
      }
      authSubmit($('#regBtn'), () => api.register(username, p1, nickname));
    });

    $('#logoutBtn').addEventListener('click', async () => {
      try {
        await api.logout();
      } catch (e) {
        /* 即使请求失败也要回到登录界面 */
      }
      showAuth();
      toast('已退出登录');
    });

    // -------- 计划填写
    $('#setupGoal').addEventListener('input', (e) => {
      setupState.goal = e.target.value;
    });

    $('#setupDays').addEventListener('change', (e) => {
      setupState.days = parseInt(e.target.value, 10) || 30;
      renderPreview();
    });

    $('#setupDaily').addEventListener('input', (e) => {
      setupState.dailyMinutes = parseInt(e.target.value, 10) || 0;
      renderPreview();
    });

    $('#subjectPicker').addEventListener('click', (e) => {
      const btn = e.target.closest('.subject-option');
      if (!btn) return;
      const s = setupState.subjects[Number(btn.dataset.idx)];
      if (!s) return;
      s.selected = !s.selected;
      if (s.selected && !setupState.templates[s.id]) {
        setupState.templates[s.id] = [blankTpl()];
      }
      renderSubjectPicker();
      renderTplGroups();
      renderPreview();
    });

    $('#showCustomBtn').addEventListener('click', () => {
      $('#customForm').hidden = false;
      $('#customName').focus();
    });

    $('#cancelCustomBtn').addEventListener('click', () => {
      $('#customForm').hidden = true;
      $('#customName').value = '';
    });

    $('#colorPicker').addEventListener('click', (e) => {
      const b = e.target.closest('.color-dot');
      if (!b) return;
      setupState.color = b.dataset.color;
      renderCustomPickers();
    });

    $('#iconPicker').addEventListener('click', (e) => {
      const b = e.target.closest('.icon-opt');
      if (!b) return;
      setupState.icon = b.dataset.icon;
      renderCustomPickers();
    });

    $('#addCustomBtn').addEventListener('click', () => {
      const name = $('#customName').value.trim();
      if (!name) {
        toast('请输入科目名称', 'error');
        return;
      }
      if (name.length > 20) {
        toast('科目名称不要超过 20 个字', 'error');
        return;
      }
      if (setupState.subjects.some((s) => s.name === name)) {
        toast('已经有同名的科目了', 'error');
        return;
      }
      const id = `c${Date.now().toString(36)}${Math.floor(Math.random() * 1000).toString(36)}`;
      setupState.subjects.push({
        id,
        name,
        color: setupState.color,
        icon: setupState.icon,
        goal: '每天进步一点',
        selected: true,
        preset: false
      });
      setupState.templates[id] = [blankTpl()];
      $('#customName').value = '';
      $('#customForm').hidden = true;
      renderSubjectPicker();
      renderTplGroups();
      renderPreview();
      toast(`已添加科目「${name}」`);
    });

    $('#tplGroups').addEventListener('click', (e) => {
      const btn = e.target.closest('button[data-act]');
      if (!btn) return;
      if (btn.dataset.act === 'add') {
        const sid = btn.dataset.subject;
        if (!setupState.templates[sid]) setupState.templates[sid] = [];
        setupState.templates[sid].push(blankTpl());
        renderTplGroups();
        renderPreview();
      } else if (btn.dataset.act === 'remove') {
        const row = btn.closest('.tpl-row');
        if (!row) return;
        const sid = row.dataset.subject;
        const idx = Number(row.dataset.idx);
        if (setupState.templates[sid]) {
          setupState.templates[sid].splice(idx, 1);
        }
        renderTplGroups();
        renderPreview();
      }
    });

    // 输入时只更新状态，不重渲染，避免丢失光标
    const onTplInput = (e) => {
      const row = e.target.closest('.tpl-row');
      if (!row) return;
      const list = setupState.templates[row.dataset.subject];
      if (!list) return;
      const t = list[Number(row.dataset.idx)];
      if (!t) return;
      if (e.target.classList.contains('tpl-title')) {
        t.title = e.target.value;
      } else if (e.target.classList.contains('tpl-minutes')) {
        t.minutes = parseInt(e.target.value, 10) || 0;
      } else if (e.target.classList.contains('tpl-kind')) {
        t.kind = e.target.value;
      } else if (e.target.classList.contains('tpl-prio')) {
        t.priority = parseInt(e.target.value, 10) || 2;
      }
      renderPreview();
    };
    $('#tplGroups').addEventListener('input', onTplInput);
    $('#tplGroups').addEventListener('change', onTplInput);

    $('#weekdayPicker').addEventListener('click', (e) => {
      const b = e.target.closest('.weekday-btn');
      if (!b) return;
      const w = Number(b.dataset.w);
      const i = setupState.weekdays.indexOf(w);
      if (i >= 0) {
        setupState.weekdays.splice(i, 1);
      } else {
        setupState.weekdays.push(w);
        setupState.weekdays.sort((a, c) => a - c);
      }
      renderWeekdays();
      renderPreview();
    });

    $('#setupForm').addEventListener('submit', (e) => {
      e.preventDefault();
      submitSetup();
    });

    $('#useDemoBtn').addEventListener('click', () => {
      confirmDialog('使用示例数据会覆盖当前填写的计划和已生成的任务，确定继续吗？', async () => {
        try {
          await api.demo();
          toast('已载入示例数据');
          await loadAll();
          showApp();
        } catch (e) {
          handleError(e);
        }
      });
    });

    $('#replanBtn').addEventListener('click', () => {
      confirmDialog('重新填写计划会覆盖现有的全部任务，确定继续吗？', () => {
        showSetup();
      });
    });

    // -------- 导航
    $('#tabs').addEventListener('click', (e) => {
      const tab = e.target.closest('.tab');
      if (tab) switchView(tab.dataset.view);
    });

    $('#prevDay').addEventListener('click', () => goDate(addDays(state.date, -1)));
    $('#nextDay').addEventListener('click', () => goDate(addDays(state.date, 1)));
    $('#toToday').addEventListener('click', () => goDate(state.today));
    $('#dateInput').addEventListener('change', (e) => goDate(e.target.value));

    $('#filters').addEventListener('click', (e) => {
      const chip = e.target.closest('.filter-chip');
      if (!chip) return;
      state.filter = chip.dataset.id;
      renderFilters();
      renderTasks();
    });

    $('#taskList').addEventListener('click', (e) => {
      const btn = e.target.closest('button[data-act]');
      if (!btn) return;
      const li = btn.closest('.task');
      if (!li) return;
      const id = li.dataset.id;
      const act = btn.dataset.act;
      if (act === 'toggle') toggleTask(id);
      else if (act === 'edit') openEdit(id);
      else if (act === 'del') askDelete(id);
      else if (act === 'focus') startFocus(id);
      else if (act === 'mistake') {
        const t = state.day.tasks.find((x) => x.id === id);
        if (t) {
          openMistakeModal(null, { subject: t.subject, taskId: t.id, taskTitle: t.title });
        }
      }
    });

    // -------- 错题本
    $('#addMistakeBtn').addEventListener('click', () => openMistakeModal(null));

    $('#mistakeSubjectFilter').addEventListener('click', (e) => {
      const chip = e.target.closest('.filter-chip');
      if (!chip) return;
      mistakes.subject = chip.dataset.id;
      renderMistakeSubjectFilter();
      loadMistakes().catch(handleError);
    });

    $('#mistakeStatusSeg').addEventListener('click', (e) => {
      const b = e.target.closest('button[data-status]');
      if (!b) return;
      mistakes.status = b.dataset.status;
      $$('#mistakeStatusSeg button').forEach((x) => x.classList.toggle('active', x === b));
      loadMistakes().catch(handleError);
    });

    let mkTimer = null;
    $('#mistakeSearch').addEventListener('input', (e) => {
      mistakes.keyword = e.target.value;
      clearTimeout(mkTimer);
      mkTimer = setTimeout(() => loadMistakes().catch(handleError), 300);
    });

    $('#mistakeList').addEventListener('click', async (e) => {
      const btn = e.target.closest('button[data-act]');
      if (!btn) return;
      const card = btn.closest('.mistake-card');
      if (!card) return;
      const id = card.dataset.id;
      const act = btn.dataset.act;
      const item = mistakes.data ? mistakes.data.items.find((x) => x.id === id) : null;
      if (!item) return;

      if (act === 'toggle') {
        if (mistakes.open.has(id)) {
          mistakes.open.delete(id);
          renderMistakes();
          return;
        }
        mistakes.open.add(id);
        renderMistakes();
        try {
          const res = await api.mistakeReview(id);
          const i = mistakes.data.items.findIndex((x) => x.id === id);
          if (i >= 0) {
            mistakes.data.items[i] = res.mistake;
          }
          renderMistakes();
        } catch (err) {
          handleError(err);
        }
      } else if (act === 'master') {
        try {
          await api.mistakeMaster(id, !item.mastered);
          toast(item.mastered ? '已标为未掌握' : '已标为掌握');
          mistakes.open.delete(id);
          await loadMistakes();
        } catch (err) {
          handleError(err);
        }
      } else if (act === 'edit') {
        openMistakeModal(id);
      } else if (act === 'del') {
        askDeleteMistake(id);
      }
    });

    $('#mistakeForm').addEventListener('submit', (e) => {
      e.preventDefault();
      submitMistake();
    });
    $('#mistakeClose').addEventListener('click', closeMistakeModal);
    $('#mistakeCancel').addEventListener('click', closeMistakeModal);
    $('#mistakeModal').addEventListener('click', (e) => {
      if (e.target === e.currentTarget) closeMistakeModal();
    });

    $('#gotoDateBtn').addEventListener('click', (e) => {
      const date = e.currentTarget.dataset.date;
      if (date) goDate(date);
    });

    $('#addForm').addEventListener('submit', async (e) => {
      e.preventDefault();
      const title = $('#addTitle').value.trim();
      const minutes = parseInt($('#addMinutes').value, 10);
      if (!title) {
        toast('请输入任务标题', 'error');
        return;
      }
      if (!Number.isFinite(minutes) || minutes < 5 || minutes > 600) {
        toast('时长需在 5 到 600 分钟之间', 'error');
        return;
      }
      try {
        await api.add({
          date: state.date,
          title,
          subject: $('#addSubject').value,
          kind: $('#addKind').value,
          minutes,
          priority: parseInt($('#addPriority').value, 10)
        });
        $('#addTitle').value = '';
        toast('任务已添加');
        await loadDay(state.date);
        await loadOverview();
      } catch (err) {
        handleError(err);
      }
    });

    $('#editForm').addEventListener('submit', async (e) => {
      e.preventDefault();
      const body = {
        id: $('#editId').value,
        title: $('#editTitle').value.trim(),
        subject: $('#editSubject').value,
        kind: $('#editKind').value,
        minutes: parseInt($('#editMinutes').value, 10),
        priority: parseInt($('#editPriority').value, 10),
        note: $('#editNote').value.trim()
      };
      if (!body.title) {
        toast('任务标题不能为空', 'error');
        return;
      }
      if (!Number.isFinite(body.minutes) || body.minutes < 5 || body.minutes > 600) {
        toast('时长需在 5 到 600 分钟之间', 'error');
        return;
      }
      try {
        await api.update(body);
        closeEdit();
        toast('修改已保存');
        await loadDay(state.date);
        await loadOverview();
      } catch (err) {
        handleError(err);
      }
    });

    $('#editClose').addEventListener('click', closeEdit);
    $('#editCancel').addEventListener('click', closeEdit);
    $('#editModal').addEventListener('click', (e) => {
      if (e.target === e.currentTarget) closeEdit();
    });

    $('#confirmCancel').addEventListener('click', closeConfirm);
    $('#confirmOk').addEventListener('click', () => {
      const cb = confirmCb;
      closeConfirm();
      if (cb) cb();
    });
    $('#confirmModal').addEventListener('click', (e) => {
      if (e.target === e.currentTarget) closeConfirm();
    });

    document.addEventListener('keydown', (e) => {
      if (e.key === 'Escape') {
        closeEdit();
        closeConfirm();
        closeMistakeModal();
      }
    });

    // -------- 日历
    $('#calPrev').addEventListener('click', () => gotoMonth(shiftMonth(-1)));
    $('#calNext').addEventListener('click', () => gotoMonth(shiftMonth(1)));
    $('#calToday').addEventListener('click', () => {
      state.calSelected = state.today;
      gotoMonth(state.today.substring(0, 7));
    });
    $('#monthInput').addEventListener('change', (e) => {
      const v = e.target.value;
      if (!/^\d{4}-\d{2}$/.test(v)) {
        toast('月份格式应为 YYYY-MM', 'error');
        return;
      }
      gotoMonth(v);
    });

    $('#calGrid').addEventListener('click', (e) => {
      const cell = e.target.closest('.cal-cell[data-date]');
      if (!cell) return;
      const date = cell.dataset.date;
      const month = date.substring(0, 7);
      state.calSelected = date;
      if (month !== state.calMonth) {
        gotoMonth(month);
      } else {
        renderCalendar();
        renderCalDetail(date);
      }
    });

    $('#calOpenBtn').addEventListener('click', async () => {
      if (!state.calSelected) {
        toast('请先在日历中选择一个日期');
        return;
      }
      await goDate(state.calSelected);
      switchView('today');
    });

    // -------- 番茄钟
    $('#timerStart').addEventListener('click', toggleTimer);
    $('#timerReset').addEventListener('click', resetTimer);

    $('#timerModes').addEventListener('click', (e) => {
      const btn = e.target.closest('.mode-btn');
      if (!btn) return;
      if (focus.running) {
        toast('先暂停，再切换模式');
        return;
      }
      focus.minutes = parseInt(btn.dataset.min, 10);
      focus.total = focus.minutes * 60;
      focus.left = focus.total;
      focus.mode = btn.dataset.mode;
      $$('.mode-btn').forEach((b) => b.classList.toggle('active', b === btn));
      renderTimer();
    });

    $('#focusTask').addEventListener('change', (e) => {
      focus.taskId = e.target.value;
      renderFocusTaskCard();
    });

    window.addEventListener('hashchange', () => {
      if (!state.loaded || $('#app').hidden) return;
      const v = viewFromHash();
      if (v !== state.view) {
        switchView(v, true);
      }
    });
  }

  // ------------------------------------------------------------------ 启动

  async function init() {
    initTheme();
    bindEvents();
    try {
      const me = await api.me();
      state.user = me.user;
      renderUser();
      await enterApp();
    } catch (e) {
      showAuth();
    }
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }
})();
