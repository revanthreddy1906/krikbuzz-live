(() => {
  'use strict';

  const state = {
    token: localStorage.getItem('kb_token') || null,
    user: JSON.parse(localStorage.getItem('kb_user') || 'null'),
    matches: [],
    matchFilter: 'ALL',
    matchId: localStorage.getItem('kb_match_id') || 'demo',
    match: null,
    lastSeq: 0,
    ballsBySeq: new Map(),
    summaries: [],
    ws: null,
    wsRetryTimer: null,
    wsBackoff: 1000,
    notificationsEnabled: localStorage.getItem('kb_notif') === '1',
    authMode: 'login',
    recognition: null
  };

  const $ = (id) => document.getElementById(id);

  function esc(str) {
    return String(str ?? '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  function showToast(text, kind = 'info') {
    const container = $('toast-container');
    const el = document.createElement('div');
    el.className = `toast ${kind}`;
    el.textContent = text;
    container.appendChild(el);
    setTimeout(() => el.remove(), 3800);
  }

  function setError(msg) {
    const el = $('global-error');
    if (!msg) {
      el.classList.add('hidden');
      el.textContent = '';
    } else {
      el.textContent = msg;
      el.classList.remove('hidden');
    }
  }

  async function api(path, options = {}) {
    const headers = { 'Content-Type': 'application/json', ...(options.headers || {}) };
    if (state.token) {
      headers.Authorization = `Bearer ${state.token}`;
    }
    const resp = await fetch(path, { ...options, headers });
    let data = null;
    try {
      data = await resp.json();
    } catch {
      data = {};
    }
    if (!resp.ok) {
      if (resp.status === 401 && state.token && !path.startsWith('/api/auth/')) {
        state.token = null;
        state.user = null;
        localStorage.removeItem('kb_token');
        localStorage.removeItem('kb_user');
        updateAuthUI();
      }
      const err = new Error(data.error || `Request failed (${resp.status})`);
      err.status = resp.status;
      err.retryAfter = resp.headers.get('Retry-After');
      throw err;
    }
    return data;
  }

  // ---- Auth UI ----
  function updateAuthUI() {
    const loggedIn = Boolean(state.user && state.token);
    $('auth-open-btn').classList.toggle('hidden', loggedIn);
    $('user-pill').classList.toggle('hidden', !loggedIn);
    const isAdmin = loggedIn && state.user.role === 'admin';
    document.querySelectorAll('.admin-only').forEach((el) => el.classList.toggle('hidden', !isAdmin));
    if (loggedIn) {
      $('user-name-label').textContent = state.user.name;
      const badge = $('user-role-badge');
      badge.textContent = state.user.role;
      badge.classList.toggle('admin', isAdmin);
    }
  }

  function openAuthModal(mode = 'login') {
    state.authMode = mode;
    $('auth-tab-login').classList.toggle('active', mode === 'login');
    $('auth-tab-signup').classList.toggle('active', mode === 'signup');
    $('auth-name-wrap').classList.toggle('hidden', mode === 'login');
    $('auth-name').required = mode === 'signup';
    $('auth-submit-btn').textContent = mode === 'login' ? 'Log in' : 'Create fan account';
    $('auth-error').textContent = '';
    $('auth-modal').classList.remove('hidden');
    setTimeout(() => $('auth-email').focus(), 40);
  }

  function closeAuthModal() {
    $('auth-modal').classList.add('hidden');
  }

  function saveAuth(auth) {
    state.token = auth.token;
    state.user = auth.user;
    localStorage.setItem('kb_token', auth.token);
    localStorage.setItem('kb_user', JSON.stringify(auth.user));
    updateAuthUI();
    loadMyPredictions();
  }

  function logout() {
    state.token = null;
    state.user = null;
    localStorage.removeItem('kb_token');
    localStorage.removeItem('kb_user');
    updateAuthUI();
    $('my-predictions-list').innerHTML = '<div class="empty-state">Log in to track your predictions.</div>';
    showToast('Logged out');
  }

  // ---- Offline cache for PWA scorecard ----
  function cacheMatchSnapshot(match) {
    try {
      localStorage.setItem(`kb_cache_${match.id}`, JSON.stringify(match));
    } catch {}
  }

  function loadCachedSnapshot(matchId) {
    try {
      const raw = localStorage.getItem(`kb_cache_${matchId}`);
      return raw ? JSON.parse(raw) : null;
    } catch {
      return null;
    }
  }

  // ---- Rendering ----
  function pillClass(tag) {
    if (tag === '4') return 'four';
    if (tag === '6') return 'six';
    if (tag === 'W') return 'wicket';
    if (String(tag).includes('wd') || String(tag).includes('nb') || String(tag).includes('b')) return 'extra';
    return '';
  }

  const TEAM_COLORS = {
    IND: '#1d4ed8', AUS: '#ca8a04', ENG: '#dc2626', SA: '#15803d',
    PAK: '#047857', NZ: '#334155', MM: '#0284c7', CK: '#eab308',
    BC: '#b91c1c', KK: '#6d28d9'
  };

  function teamColor(shortCode) {
    return TEAM_COLORS[shortCode] || '#0f766e';
  }

  function formatMatchDate(iso) {
    if (!iso) return '';
    try {
      const d = new Date(iso);
      return d.toLocaleString(undefined, {
        weekday: 'short', day: 'numeric', month: 'short',
        hour: 'numeric', minute: '2-digit'
      });
    } catch {
      return '';
    }
  }

  function formatCountdown(iso) {
    if (!iso) return '';
    const diffMs = new Date(iso).getTime() - Date.now();
    if (diffMs <= 0) return 'Starting soon';
    const totalMins = Math.floor(diffMs / 60000);
    const days = Math.floor(totalMins / 1440);
    const hrs = Math.floor((totalMins % 1440) / 60);
    const mins = totalMins % 60;
    if (days > 0) return `Starts in ${days}d ${hrs}h`;
    if (hrs > 0) return `Starts in ${hrs}h ${mins}m`;
    return `Starts in ${mins}m`;
  }

  function scoreLabel(inn, isUpcoming) {
    if (isUpcoming || !inn || (inn.legalBalls === 0 && inn.runs === 0 && inn.wickets === 0)) {
      return isUpcoming ? '' : '<small>Yet to bat</small>';
    }
    return `${inn.runs}/${inn.wickets}<small>(${esc(inn.overs)})</small>`;
  }

  function renderMatchPills() {
    const wrap = $('match-cards');
    const liveCount = state.matches.filter((m) => m.status === 'LIVE').length;
    const upCount = state.matches.filter((m) => m.status === 'UPCOMING').length;
    const doneCount = state.matches.filter((m) => m.status === 'COMPLETED').length;
    $('count-all').textContent = state.matches.length;
    $('count-live').textContent = liveCount;
    $('count-upcoming').textContent = upCount;
    $('count-completed').textContent = doneCount;

    const filtered = state.matchFilter === 'ALL'
      ? state.matches
      : state.matches.filter((m) => m.status === state.matchFilter);

    if (!filtered.length) {
      wrap.innerHTML = '<div class="empty-state">No matches in this category.</div>';
      return;
    }

    wrap.innerHTML = filtered
      .map((m) => {
        const sb = m.scoreboard || {};
        const status = m.status || 'LIVE';
        const isUp = status === 'UPCOMING';
        const isDone = status === 'COMPLETED';
        const badgeCls = isUp ? 'upcoming' : isDone ? 'completed' : 'live';
        const badgeTxt = isUp ? 'UPCOMING' : isDone ? 'RESULT' : '● LIVE';
        const metaLine = [m.matchNumber, m.seriesName].filter(Boolean).join(' · ') || m.format;
        const footText = isUp
          ? `${formatCountdown(m.scheduledAt)} · ${formatMatchDate(m.scheduledAt)}`
          : isDone
            ? `${m.resultNote || 'Completed'} · ${formatMatchDate(m.scheduledAt)}`
            : (sb.resultNote || m.tossNote || 'Match in progress');

        return `<button type="button" class="mcard ${m.id === state.matchId ? 'active' : ''}" data-match="${esc(m.id)}">
          <div class="mcard-top">
            <span class="mcard-series">${esc(metaLine)}</span>
            <span class="mcard-badge ${badgeCls}">${badgeTxt}</span>
          </div>
          <div class="mcard-teams">
            <div class="mcard-team">
              <span class="mcard-team-left">
                <span class="team-avatar" style="background:${teamColor(m.teamAShort)}">${esc(m.teamAShort)}</span>
                <span>${esc(m.teamAShort)}</span>
              </span>
              <span class="mcard-score">${scoreLabel(sb.innings1, isUp)}</span>
            </div>
            <div class="mcard-team">
              <span class="mcard-team-left">
                <span class="team-avatar" style="background:${teamColor(m.teamBShort)}">${esc(m.teamBShort)}</span>
                <span>${esc(m.teamBShort)}</span>
              </span>
              <span class="mcard-score">${scoreLabel(sb.innings2, isUp)}</span>
            </div>
          </div>
          <div class="mcard-foot ${badgeCls}">${esc(footText)}</div>
        </button>`;
      })
      .join('');

    wrap.querySelectorAll('.mcard').forEach((btn) => {
      btn.addEventListener('click', () => switchMatch(btn.dataset.match));
    });
  }

  function renderScoreboard(match) {
    if (!match || !match.scoreboard) return;
    const sb = match.scoreboard;
    $('match-title').textContent = match.title;
    $('match-venue').textContent = [match.matchNumber, match.seriesName, match.venue].filter(Boolean).join(' · ');
    $('match-format').textContent = `${match.format} · Round ${sb.roundNumber}`;

    const schedEl = $('match-schedule');
    if (match.scheduledAt) {
      schedEl.classList.remove('hidden');
      schedEl.textContent = match.status === 'UPCOMING'
        ? `📅 ${formatMatchDate(match.scheduledAt)} (${formatCountdown(match.scheduledAt)})`
        : match.status === 'COMPLETED'
          ? `📅 Played ${formatMatchDate(match.scheduledAt)}`
          : `📅 Started ${formatMatchDate(match.scheduledAt)}`;
    } else {
      schedEl.classList.add('hidden');
    }

    const chip = $('match-status-chip');
    if (sb.status === 'COMPLETED') {
      chip.className = 'live-chip done';
      chip.textContent = 'FINAL';
    } else if (sb.status === 'UPCOMING') {
      chip.className = 'live-chip upcoming';
      chip.textContent = 'UPCOMING';
    } else {
      chip.className = 'live-chip';
      chip.innerHTML = '<span class="pulse-dot"></span> LIVE';
    }

    const dualEl = $('hero-dual-scores');
    if (sb.status === 'COMPLETED' && sb.innings1 && sb.innings2) {
      dualEl.classList.remove('hidden');
      dualEl.innerHTML = `
        <div class="dual-score-pill">${esc(match.teamAShort)}<strong>${sb.innings1.runs}/${sb.innings1.wickets}</strong><span>(${esc(sb.innings1.overs)} ov)</span></div>
        <div class="dual-score-pill">${esc(match.teamBShort)}<strong>${sb.innings2.runs}/${sb.innings2.wickets}</strong><span>(${esc(sb.innings2.overs)} ov)</span></div>`;
    } else {
      dualEl.classList.add('hidden');
      dualEl.innerHTML = '';
    }

    const isUpcoming = sb.status === 'UPCOMING';
    $('batting-team').textContent = isUpcoming ? `${match.teamA} vs ${match.teamB}` : sb.battingTeam;
    $('innings-chip').textContent = isUpcoming ? 'Scheduled' : (sb.currentInnings === 2 ? '2nd Inn' : '1st Inn');
    $('score-runs-wkts').textContent = isUpcoming ? 'Upcoming' : `${sb.runs}/${sb.wickets}`;
    const oversWrap = document.querySelector('.overs-text');
    if (oversWrap) oversWrap.textContent = isUpcoming ? `(${match.oversPerInnings} overs match)` : `(${sb.overs} ov)`;
    document.querySelector('.rates-row').classList.toggle('hidden', isUpcoming);
    document.querySelector('.crease-box').classList.toggle('hidden', isUpcoming);
    document.querySelector('.recent-wrap').classList.toggle('hidden', isUpcoming);
    $('score-crr').textContent = Number(sb.runRate).toFixed(2);
    $('seq-badge').textContent = `seq #${state.lastSeq}`;

    const hasTarget = sb.target != null;
    $('target-wrap').classList.toggle('hidden', !hasTarget);
    $('rrr-wrap').classList.toggle('hidden', !hasTarget);
    if (hasTarget) {
      $('score-target').textContent = sb.target;
      $('score-rrr').textContent = Number(sb.requiredRunRate || 0).toFixed(2);
    }

    $('match-note').textContent = sb.resultNote || match.tossNote || '';

    const activeInn = sb.currentInnings === 2 ? sb.innings2 : sb.innings1;
    const findBat = (name) => activeInn?.batters?.find((b) => b.name === name);
    const findBowl = (name) => activeInn?.bowlers?.find((b) => b.name === name);

    const sBat = findBat(sb.currentStriker);
    const nsBat = findBat(sb.currentNonStriker);
    const cBowl = findBowl(sb.currentBowler);

    $('striker-name').textContent = sb.currentStriker ? `${sb.currentStriker}*` : '—';
    $('striker-stat').textContent = sBat ? `${sBat.runs} (${sBat.balls})` : '';
    $('nonstriker-name').textContent = sb.currentNonStriker || '—';
    $('nonstriker-stat').textContent = nsBat ? `${nsBat.runs} (${nsBat.balls})` : '';
    $('bowler-name').textContent = sb.currentBowler || '—';
    $('bowler-stat').textContent = cBowl ? `${cBowl.wickets}/${cBowl.runsConceded} (${cBowl.overs})` : '';

    $('recent-balls').innerHTML = (sb.recentBalls || [])
      .map((tag) => `<span class="ball-pill ${pillClass(tag)}">${esc(tag)}</span>`)
      .join('');

    // Suggest next open over in predictions form
    if ($('pred-over').dataset.touched !== '1') {
      $('pred-innings').value = String(sb.currentInnings);
      $('pred-over').value = String(Math.min(sb.oversPerInnings, sb.nextPredictableOver || 2));
    }

    renderScorecard(sb);
    cacheMatchSnapshot(match);
  }

  function renderInningsCard(inn) {
    if (!inn || (inn.legalBalls === 0 && inn.runs === 0 && !inn.batters?.length)) {
      return '';
    }
    const batRows = inn.batters
      .map(
        (b) => `<tr>
          <td><strong>${esc(b.name)}${b.onStrike ? '*' : ''}</strong><div class="meta-text">${esc(b.dismissalText)}</div></td>
          <td><strong>${b.runs}</strong></td>
          <td>${b.balls}</td>
          <td>${b.fours}</td>
          <td>${b.sixes}</td>
          <td>${Number(b.strikeRate).toFixed(1)}</td>
        </tr>`
      )
      .join('');

    const bowlRows = inn.bowlers
      .map(
        (b) => `<tr>
          <td><strong>${esc(b.name)}${b.current ? '*' : ''}</strong></td>
          <td>${esc(b.overs)}</td>
          <td>${b.maidens}</td>
          <td>${b.runsConceded}</td>
          <td><strong>${b.wickets}</strong></td>
          <td>${Number(b.economy).toFixed(2)}</td>
        </tr>`
      )
      .join('');

    const fowHtml = inn.fallOfWickets?.length
      ? `<p class="meta-text" style="margin-top:8px;"><strong>Fall of wickets:</strong> ${inn.fallOfWickets
          .map((w) => `${w.wicketNumber}-${w.score} (${esc(w.batter)}, ${esc(w.overLabel)})`)
          .join(', ')}</p>`
      : '';

    return `<div class="card">
      <div class="panel-header">
        <h2>${esc(inn.battingTeam)} — ${inn.runs}/${inn.wickets} (${esc(inn.overs)} ov)</h2>
        <span class="meta-text">RR ${Number(inn.runRate).toFixed(2)}</span>
      </div>
      <div class="table-wrap">
        <table class="data-table">
          <thead><tr><th>Batter</th><th>R</th><th>B</th><th>4s</th><th>6s</th><th>SR</th></tr></thead>
          <tbody>${batRows}</tbody>
        </table>
      </div>
      <p class="meta-text" style="margin:10px 0;">Extras: ${inn.extras} (wd ${inn.wides}, nb ${inn.noBalls}, b ${inn.byes}, lb ${inn.legByes})</p>
      <div class="table-wrap">
        <table class="data-table">
          <thead><tr><th>Bowler</th><th>O</th><th>M</th><th>R</th><th>W</th><th>Econ</th></tr></thead>
          <tbody>${bowlRows}</tbody>
        </table>
      </div>
      ${fowHtml}
    </div>`;
  }

  function renderScorecard(sb) {
    const html = renderInningsCard(sb.innings1) + renderInningsCard(sb.innings2);
    $('scorecard-content').innerHTML = html || '<div class="empty-state">No deliveries bowled yet.</div>';
  }

  function renderSummaries() {
    const wrap = $('summaries-container');
    if (!state.summaries.length) {
      wrap.innerHTML = '';
      return;
    }
    wrap.innerHTML = state.summaries
      .map(
        (s) => `<article class="summary-card">
          <h3>✨ AI Innings ${s.innings} Summary — ${esc(s.battingTeam)} (${s.totalRuns}/${s.totalWickets}, ${esc(s.overs)} ov)</h3>
          <ul>${(s.highlights || []).map((h) => `<li>${esc(h)}</li>`).join('')}</ul>
        </article>`
      )
      .join('');
  }

  function renderFeed() {
    const sorted = Array.from(state.ballsBySeq.values()).sort((a, b) => b.seq - a.seq);
    $('feed-count').textContent = `${sorted.length} balls`;
    if (!sorted.length) {
      $('feed-list').innerHTML = '<div class="empty-state">Waiting for live deliveries…</div>';
      return;
    }
    const items = sorted.slice(0, 60);
    $('feed-list').innerHTML = items
      .map(
        (b) => `<article class="feed-item">
          <div class="feed-over">${esc(b.overLabel)}<div class="meta-text">#${b.seq}</div></div>
          <div><span class="ball-pill ${pillClass(b.eventTag)}">${esc(b.eventTag)}</span></div>
          <div class="feed-body">
            <p>${esc(b.commentary)}</p>
            <span class="feed-meta">${esc(b.bowler)} to ${esc(b.batter)} · ${b.scoreAfterRuns}/${b.scoreAfterWickets} (${esc(b.oversAfter)}) · ${esc(b.commentarySource || 'live')}</span>
          </div>
        </article>`
      )
      .join('');
  }

  function renderLeaderboard(board) {
    const body = $('leaderboard-body');
    if (!board || !board.length) {
      body.innerHTML = '<tr><td colspan="6" class="empty-cell">No predictions yet — be the first!</td></tr>';
      return;
    }
    body.innerHTML = board
      .map(
        (r) => `<tr>
          <td><strong>${r.rank}</strong></td>
          <td>${esc(r.name)}</td>
          <td><strong>${r.points}</strong></td>
          <td>${r.exactHits}</td>
          <td>${r.closeHits}</td>
          <td>${r.totalPredictions}</td>
        </tr>`
      )
      .join('');
  }

  function appendChatMessage(msg) {
    const list = $('chat-messages');
    if (list.querySelector('.empty-state')) list.innerHTML = '';
    const div = document.createElement('div');
    div.className = 'chat-bubble';
    const time = msg.createdAt ? new Date(msg.createdAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) : '';
    div.innerHTML = `<div class="chat-bubble-top"><strong>${esc(msg.userName)}${msg.userRole === 'admin' ? ' ★' : ''}</strong><span>${esc(time)}</span></div><p>${esc(msg.text)}</p>`;
    list.appendChild(div);
    list.scrollTop = list.scrollHeight;
  }

  function handleIncomingBall(ball, isLive = true) {
    if (!ball || typeof ball.seq !== 'number') return;
    if (state.ballsBySeq.has(ball.seq)) return;
    state.ballsBySeq.set(ball.seq, ball);
    if (ball.seq > state.lastSeq) state.lastSeq = ball.seq;

    if (ball.scoreboard && state.match) {
      state.match.scoreboard = ball.scoreboard;
      state.match.lastSeq = state.lastSeq;
      state.match.status = ball.scoreboard.status;
      const pillEntry = state.matches.find((m) => m.id === state.match.id);
      if (pillEntry) {
        pillEntry.scoreboard = ball.scoreboard;
        renderMatchPills();
      }
      renderScoreboard(state.match);
    }
    renderFeed();

    const flash = $('last-ball-flash');
    flash.textContent = `${ball.overLabel}: ${ball.commentary}`;
    flash.classList.remove('hidden');

    if (isLive && ball.wicket) {
      showToast(`WICKET! ${ball.dismissedBatter || ball.batter} out (${ball.scoreAfterRuns}/${ball.scoreAfterWickets})`, 'wicket');
      sendWicketNotification(ball);
    }
  }

  function sendWicketNotification(ball) {
    if (!state.notificationsEnabled || !('Notification' in window) || Notification.permission !== 'granted') return;
    try {
      new Notification('Krikbuzz Live — WICKET!', {
        body: `${ball.dismissedBatter || ball.batter} is out! Score: ${ball.scoreAfterRuns}/${ball.scoreAfterWickets} (${ball.oversAfter} ov)`,
        icon: '/icon.svg',
        tag: `wicket-${ball.matchId}-${ball.seq}`
      });
    } catch {}
  }

  // ---- WebSocket with gap-free reconnect replay ----
  function closeWs() {
    if (state.wsRetryTimer) {
      clearTimeout(state.wsRetryTimer);
      state.wsRetryTimer = null;
    }
    if (state.ws) {
      state.ws.onclose = null;
      state.ws.close();
      state.ws = null;
    }
  }

  function connectWs() {
    closeWs();
    const proto = location.protocol === 'https:' ? 'wss' : 'ws';
    const url = `${proto}://${location.host}/ws?matchId=${encodeURIComponent(state.matchId)}&since=${state.lastSeq}`;
    const badge = $('connection-badge');
    badge.textContent = 'Syncing…';
    badge.className = 'brand-sub';

    const ws = new WebSocket(url);
    state.ws = ws;

    ws.onopen = () => {
      state.wsBackoff = 1000;
      badge.textContent = 'Live · WS connected';
      badge.className = 'brand-sub online';
      $('offline-banner').classList.add('hidden');
    };

    ws.onmessage = (event) => {
      try {
        const data = JSON.parse(event.data);
        if (data.type === 'ball') {
          handleIncomingBall(data, true);
        } else if (data.type === 'commentary') {
          const existing = state.ballsBySeq.get(data.seq);
          if (existing) {
            existing.commentary = data.commentary;
            existing.commentarySource = data.source;
            renderFeed();
          }
        } else if (data.type === 'chat' && data.message) {
          appendChatMessage(data.message);
        } else if (data.type === 'leaderboard') {
          renderLeaderboard(data.leaderboard);
          showToast(`Over ${data.over} scored (${data.actualRuns} runs · ${data.actualBucket})`);
          loadMyPredictions();
        } else if (data.type === 'innings_summary' && data.summary) {
          state.summaries.push(data.summary);
          renderSummaries();
          showToast(`AI Innings ${data.summary.innings} summary ready!`);
        }
      } catch {}
    };

    ws.onclose = () => {
      badge.textContent = 'Reconnecting…';
      badge.className = 'brand-sub offline';
      const delay = state.wsBackoff;
      state.wsBackoff = Math.min(8000, state.wsBackoff * 1.6);
      state.wsRetryTimer = setTimeout(connectWs, delay);
    };

    ws.onerror = () => {
      badge.textContent = 'Connection error';
      badge.className = 'brand-sub offline';
    };
  }

  // ---- Data loaders ----
  async function loadMatches() {
    const res = await api('/api/matches');
    state.matches = res.matches || [];
    if (!state.matches.find((m) => m.id === state.matchId) && state.matches.length) {
      state.matchId = state.matches[0].id;
    }
    renderMatchPills();
  }

  async function loadMatchDetails() {
    const match = await api(`/api/matches/${encodeURIComponent(state.matchId)}`);
    state.match = match;
    state.summaries = match.summaries || [];
    renderScoreboard(match);
    renderSummaries();

    const since = Math.max(0, (match.lastSeq || 0) - 80);
    const ballsRes = await api(`/api/matches/${encodeURIComponent(state.matchId)}/balls?since=${since}`);
    (ballsRes.balls || []).forEach((b) => handleIncomingBall(b, false));
    renderFeed();
  }

  async function loadLeaderboard() {
    try {
      const res = await api(`/api/matches/${encodeURIComponent(state.matchId)}/leaderboard`);
      renderLeaderboard(res.leaderboard || []);
    } catch {}
  }

  async function loadMyPredictions() {
    if (!state.token) return;
    try {
      const res = await api(`/api/matches/${encodeURIComponent(state.matchId)}/predictions/me`);
      const list = res.predictions || [];
      $('my-predictions-list').innerHTML = list.length
        ? list
            .map(
              (p) => `<div class="mini-row">
                <span>Inn ${p.innings}, Over ${p.over} · <strong>${esc(p.bucket)}</strong></span>
                <span>${p.scored ? `Actual ${p.actualRuns} (${esc(p.actualBucket)}) · <strong>+${p.points} pts</strong>` : 'Pending…'}</span>
              </div>`
            )
            .join('')
        : '<div class="empty-state">No predictions for this match yet.</div>';
    } catch {}
  }

  async function loadChat() {
    try {
      const res = await api(`/api/matches/${encodeURIComponent(state.matchId)}/chat`);
      const msgs = res.messages || [];
      const wrap = $('chat-messages');
      wrap.innerHTML = msgs.length ? '' : '<div class="empty-state">No messages yet. Start the banter!</div>';
      msgs.forEach(appendChatMessage);
    } catch {}
  }

  async function switchMatch(matchId) {
    state.matchId = matchId;
    localStorage.setItem('kb_match_id', matchId);
    state.lastSeq = 0;
    state.ballsBySeq.clear();
    renderFeed();
    const flash = $('last-ball-flash');
    if (flash) {
      flash.textContent = '';
      flash.classList.add('hidden');
    }
    $('pred-over').dataset.touched = '0';
    renderMatchPills();
    try {
      await loadMatchDetails();
      await Promise.all([loadLeaderboard(), loadChat(), loadMyPredictions()]);
      connectWs();
    } catch (err) {
      setError(err.message);
    }
  }

  // ---- Tabs with keyboard navigation ----
  function activateTab(tabName) {
    document.querySelectorAll('.tab').forEach((btn) => {
      const active = btn.dataset.tab === tabName;
      btn.classList.toggle('active', active);
      btn.setAttribute('aria-selected', String(active));
    });
    document.querySelectorAll('.tab-panel').forEach((panel) => {
      const active = panel.id === `panel-${tabName}`;
      panel.classList.toggle('active', active);
      panel.hidden = !active;
    });
    if (tabName === 'predict') {
      loadLeaderboard();
      loadMyPredictions();
    } else if (tabName === 'chat') {
      loadChat();
    }
  }

  function bindEvents() {
    document.querySelectorAll('.filter-chip').forEach((chip) => {
      chip.addEventListener('click', () => {
        state.matchFilter = chip.dataset.filter;
        document.querySelectorAll('.filter-chip').forEach((c) => {
          const active = c === chip;
          c.classList.toggle('active', active);
          c.setAttribute('aria-selected', String(active));
        });
        renderMatchPills();
      });
    });

    document.querySelectorAll('.tab').forEach((btn) => {
      btn.addEventListener('click', () => activateTab(btn.dataset.tab));
      btn.addEventListener('keydown', (e) => {
        const tabs = Array.from(document.querySelectorAll('.tab:not(.hidden)'));
        const idx = tabs.indexOf(btn);
        if (e.key === 'ArrowRight') {
          tabs[(idx + 1) % tabs.length].focus();
          tabs[(idx + 1) % tabs.length].click();
        } else if (e.key === 'ArrowLeft') {
          tabs[(idx - 1 + tabs.length) % tabs.length].focus();
          tabs[(idx - 1 + tabs.length) % tabs.length].click();
        }
      });
    });

    // Auth modal
    $('auth-open-btn').addEventListener('click', () => openAuthModal('login'));
    $('auth-close-btn').addEventListener('click', closeAuthModal);
    $('auth-tab-login').addEventListener('click', () => openAuthModal('login'));
    $('auth-tab-signup').addEventListener('click', () => openAuthModal('signup'));
    $('logout-btn').addEventListener('click', logout);

    $('auth-form').addEventListener('submit', async (e) => {
      e.preventDefault();
      $('auth-error').textContent = '';
      const email = $('auth-email').value.trim();
      const password = $('auth-password').value;
      const name = $('auth-name').value.trim();
      try {
        const path = state.authMode === 'signup' ? '/api/auth/signup' : '/api/auth/login';
        const body = state.authMode === 'signup' ? { email, password, name } : { email, password };
        const res = await api(path, { method: 'POST', body: JSON.stringify(body) });
        saveAuth(res);
        closeAuthModal();
        showToast(`Signed in as ${res.user.name} (${res.user.role})`);
      } catch (err) {
        $('auth-error').textContent = err.message;
      }
    });

    // Predictions
    $('pred-over').addEventListener('change', () => { $('pred-over').dataset.touched = '1'; });
    $('predict-form').addEventListener('submit', async (e) => {
      e.preventDefault();
      const fb = $('predict-msg');
      fb.className = 'form-feedback';
      if (!state.token) {
        openAuthModal('login');
        return;
      }
      const innings = Number($('pred-innings').value);
      const over = Number($('pred-over').value);
      const bucket = document.querySelector('input[name="bucket"]:checked').value;
      try {
        await api(`/api/matches/${encodeURIComponent(state.matchId)}/predictions`, {
          method: 'POST',
          body: JSON.stringify({ innings, over, bucket })
        });
        fb.textContent = `Prediction locked: Inn ${innings}, Over ${over} → ${bucket} runs!`;
        $('pred-over').dataset.touched = '0';
        loadMyPredictions();
        loadLeaderboard();
      } catch (err) {
        fb.className = 'form-feedback error';
        fb.textContent = err.message;
      }
    });
    $('refresh-lb-btn').addEventListener('click', loadLeaderboard);

    // Chat
    $('chat-form').addEventListener('submit', async (e) => {
      e.preventDefault();
      const fb = $('chat-msg');
      fb.className = 'form-feedback';
      fb.textContent = '';
      if (!state.token) {
        openAuthModal('login');
        return;
      }
      const input = $('chat-input');
      const text = input.value.trim();
      if (!text) return;
      try {
        await api(`/api/matches/${encodeURIComponent(state.matchId)}/chat`, {
          method: 'POST',
          body: JSON.stringify({ text })
        });
        input.value = '';
      } catch (err) {
        fb.className = 'form-feedback error';
        fb.textContent = err.status === 422
          ? `Blocked (422): ${err.message}`
          : err.status === 429
            ? `Slow down (429): retry in ${err.retryAfter || 2}s.`
            : err.message;
      }
    });

    // Ask AI
    document.querySelectorAll('.chip-btn').forEach((btn) => {
      btn.addEventListener('click', () => {
        $('ask-input').value = btn.dataset.q;
        $('ask-form').requestSubmit();
      });
    });

    $('ask-form').addEventListener('submit', async (e) => {
      e.preventDefault();
      const input = $('ask-input');
      const question = input.value.trim();
      if (!question) return;
      input.value = '';
      try {
        const res = await api(`/api/matches/${encodeURIComponent(state.matchId)}/ask`, {
          method: 'POST',
          body: JSON.stringify({ question })
        });
        const hist = $('ask-history');
        if (hist.querySelector('.empty-state')) hist.innerHTML = '';
        const div = document.createElement('div');
        div.className = `qa-item ${res.refused ? 'refused' : ''}`;
        div.innerHTML = `<p class="qa-q">Q: ${esc(question)}</p><p class="qa-a">${esc(res.answer)}</p><span class="qa-meta">${res.refused ? 'Refused (out of match data)' : 'Grounded answer'} · source: ${esc(res.source)}</span>`;
        hist.prepend(div);
      } catch (err) {
        showToast(err.message, 'error');
      }
    });

    // Bonus: Voice "Ask the match"
    $('voice-ask-btn').addEventListener('click', () => {
      const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
      const status = $('voice-status');
      if (!SR) {
        status.className = 'form-feedback error';
        status.textContent = 'Voice input is not supported in this browser. Try Chrome or Edge.';
        return;
      }
      const rec = new SR();
      rec.lang = 'en-IN';
      rec.interimResults = false;
      status.className = 'form-feedback';
      status.textContent = 'Listening… ask your match question.';
      rec.onresult = (ev) => {
        const transcript = ev.results[0][0].transcript;
        status.textContent = `Heard: "${transcript}"`;
        $('ask-input').value = transcript;
        $('ask-form').requestSubmit();
      };
      rec.onerror = () => {
        status.className = 'form-feedback error';
        status.textContent = 'Could not capture voice. Please try again.';
      };
      rec.start();
    });

    // Bonus: Wicket Notifications
    $('notif-btn').addEventListener('click', async () => {
      if (!('Notification' in window)) {
        showToast('Browser notifications not supported', 'error');
        return;
      }
      const perm = await Notification.requestPermission();
      if (perm === 'granted') {
        state.notificationsEnabled = true;
        localStorage.setItem('kb_notif', '1');
        showToast('Wicket notifications enabled! 🔔');
      } else {
        state.notificationsEnabled = false;
        localStorage.setItem('kb_notif', '0');
        showToast('Notification permission denied', 'error');
      }
    });

    // Reconnect demo button
    $('reconnect-test-btn').addEventListener('click', () => {
      const replayFrom = Math.max(0, state.lastSeq - 3);
      state.ballsBySeq.delete(state.lastSeq);
      state.ballsBySeq.delete(state.lastSeq - 1);
      state.lastSeq = replayFrom;
      showToast(`Simulating reconnect from seq #${replayFrom}…`);
      connectWs();
    });

    // Admin Simulator
    document.querySelectorAll('[data-sim]').forEach((btn) => {
      btn.addEventListener('click', async () => {
        const msg = $('admin-msg');
        msg.className = 'form-feedback';
        try {
          const payload = JSON.parse(btn.dataset.sim);
          const ball = await api(`/api/matches/${encodeURIComponent(state.matchId)}/simulate`, {
            method: 'POST',
            body: JSON.stringify(payload)
          });
          msg.textContent = `Simulated seq #${ball.seq}: ${ball.eventTag} (${ball.scoreAfterRuns}/${ball.scoreAfterWickets})`;
        } catch (err) {
          msg.className = 'form-feedback error';
          msg.textContent = err.message;
        }
      });
    });

    $('toggle-autosim-btn').addEventListener('click', async () => {
      try {
        const next = !(state.match?.autoSimulate);
        await api(`/api/matches/${encodeURIComponent(state.matchId)}/simulate`, {
          method: 'POST',
          body: JSON.stringify({ toggleAutoSimulate: next })
        });
        if (state.match) state.match.autoSimulate = next;
        $('admin-msg').textContent = `Auto-simulator ${next ? 'ENABLED' : 'PAUSED'} for ${state.matchId}`;
      } catch (err) {
        $('admin-msg').textContent = err.message;
      }
    });

    window.addEventListener('offline', () => $('offline-banner').classList.remove('hidden'));
    window.addEventListener('online', () => {
      $('offline-banner').classList.add('hidden');
      connectWs();
    });
  }

  async function bootstrapMatchData(attempt = 1) {
    try {
      setError('');
      await loadMatches();
      await loadMatchDetails();
      await Promise.all([loadLeaderboard(), loadChat(), loadMyPredictions()]);
      connectWs();
    } catch (err) {
      const cached = loadCachedSnapshot(state.matchId);
      if (cached) {
        state.match = cached;
        renderScoreboard(cached);
        $('offline-banner').classList.remove('hidden');
      }
      const badge = $('connection-badge');
      badge.textContent = `Waking server… (${attempt})`;
      badge.className = 'brand-sub offline';
      setError(`Connecting to live server (retrying automatically)…`);
      const delay = Math.min(8000, 2000 * attempt);
      setTimeout(() => bootstrapMatchData(attempt + 1), delay);
    }
  }

  async function init() {
    updateAuthUI();
    bindEvents();

    if ('serviceWorker' in navigator) {
      navigator.serviceWorker.register('/sw.js').catch(() => {});
    }

    bootstrapMatchData(1);
  }

  document.addEventListener('DOMContentLoaded', init);
})();
