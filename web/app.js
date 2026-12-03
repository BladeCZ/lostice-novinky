const LABELS = {
  aktuality: 'Aktuality',
  akce: 'Kalendář akcí',
  hlaseni: 'Hlášení městského rozhlasu',
  rm: 'Usnesení rady města',
  zm: 'Usnesení zastupitelstva',
  hlas: 'Hlas Loštic (zpravodaj)'
};
const CZECH_MONTHS = ['Leden', 'Únor', 'Březen', 'Duben', 'Květen', 'Červen', 'Červenec', 'Srpen', 'Září', 'Říjen', 'Listopad', 'Prosinec'];
const CZECH_DAYS = ['Neděle', 'Pondělí', 'Úterý', 'Středa', 'Čtvrtek', 'Pátek', 'Sobota'];

const $ = id => document.getElementById(id);
const store = {
  get: (k, d) => { const v = localStorage.getItem(k); return v === null ? d : parseFloat(v); },
  set: (k, v) => localStorage.setItem(k, v)
};
let tab = 'aktuality', feeds = {}, current = null;
let fontScale = store.get('fontScale', 1), rate = store.get('speechRate', 1);
let chunks = [], idx = 0, speaking = false;
let detailTab = 'summary'; // 'summary' nebo 'full'
let searchQuery = '';
let hideFormal = true;
let summaryScrollPos = 0;

// Stav kalendáře akcí
const todayIso = () => {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
};
let calYear = new Date().getFullYear();
let calMonth = new Date().getMonth(); // 0-11
let calExpanded = true;
let selectedEventDate = null;
let evTimeFilter = 'upcoming';
let evTypeFilter = '';
let evVenueFilter = '';
let evSearchQuery = '';

// Správa přečtených záznamů
function getReadIds() {
  try {
    const raw = localStorage.getItem('lostice_read_ids');
    return new Set(raw ? JSON.parse(raw) : []);
  } catch (e) {
    return new Set();
  }
}
function saveReadIds(set) {
  try {
    localStorage.setItem('lostice_read_ids', JSON.stringify(Array.from(set)));
  } catch (e) {}
}
let readIds = getReadIds();

function isFirstRun() {
  return localStorage.getItem('lostice_first_run_done') === null;
}
function setFirstRunDone() {
  localStorage.setItem('lostice_first_run_done', 'true');
}

function checkInitialReadState() {
  if (!isFirstRun()) return;
  let changed = false;
  for (const cat of Object.keys(LABELS)) {
    const feed = feeds[cat];
    if (feed && feed.items && feed.items.length > 2) {
      for (let i = 2; i < feed.items.length; i++) {
        if (!readIds.has(feed.items[i].id)) {
          readIds.add(feed.items[i].id);
          changed = true;
        }
      }
    }
  }
  if (changed) saveReadIds(readIds);
  if (Object.keys(feeds).length > 0) setFirstRunDone();
}

function markAsRead(id) {
  if (!readIds.has(id)) {
    readIds.add(id);
    saveReadIds(readIds);
    updateBadges();
  }
}

function markAllAsRead() {
  let anyAdded = false;
  for (const cat of Object.keys(LABELS)) {
    const f = feeds[cat];
    if (f && f.items) {
      for (const it of f.items) {
        if (!readIds.has(it.id)) {
          readIds.add(it.id);
          anyAdded = true;
        }
      }
    }
  }
  if (anyAdded) saveReadIds(readIds);
  renderList();
  updateBadges();
}

function updateBadges() {
  let totalUnread = 0;
  for (const cat of Object.keys(LABELS)) {
    const f = feeds[cat];
    const badgeEl = $(`badge-${cat}`);
    if (!f || !f.items) {
      if (badgeEl) badgeEl.hidden = true;
      continue;
    }
    const unreadCount = f.items.filter(it => !readIds.has(it.id)).length;
    totalUnread += unreadCount;
    if (badgeEl) {
      if (unreadCount > 0) {
        badgeEl.textContent = unreadCount > 99 ? '99+' : unreadCount;
        badgeEl.hidden = false;
      } else {
        badgeEl.hidden = true;
      }
    }
  }
  const markAllBtn = $('mark-all-read');
  if (markAllBtn) {
    markAllBtn.disabled = totalUnread === 0;
    markAllBtn.style.opacity = totalUnread === 0 ? '0.35' : '1';
  }
}

const fmtDate = d => { if (!d) return ''; const [y, m, dd] = d.split('-'); return `${+dd}. ${+m}. ${y}`; };
const fmtDayHeader = iso => {
  if (!iso) return 'Ostatní termíny';
  const [y, m, dd] = iso.split('-').map(Number);
  const dt = new Date(y, m - 1, dd);
  return `${CZECH_DAYS[dt.getDay()]} ${dd}. ${m}. ${y}`;
};
const r1 = v => Math.round(v * 10) / 10;

async function load(kind, force) {
  try {
    const r = await fetch(`data/${kind}.json` + (force ? `?t=${Date.now()}` : ''));
    feeds[kind] = await r.json();
  } catch (e) { /* offline – ponecháme data */ }
}

function addDaysIso(iso, days) {
  const [y, m, d] = iso.split('-').map(Number);
  const dt = new Date(y, m - 1, d + days);
  return `${dt.getFullYear()}-${String(dt.getMonth() + 1).padStart(2, '0')}-${String(dt.getDate()).padStart(2, '0')}`;
}
function daysBetweenIso(a, b) {
  const d1 = new Date(a + 'T00:00:00');
  const d2 = new Date(b + 'T00:00:00');
  return Math.round((d2 - d1) / 86400000);
}

function renderList() {
  $('title').textContent = LABELS[tab];
  const calView = $('calendar-view');
  const list = $('list');
  list.innerHTML = '';

  if (tab === 'akce') {
    calView.hidden = false;
    renderEventsList();
    updateBadges();
    return;
  }
  calView.hidden = true;

  const f = feeds[tab];
  if (!f) { list.innerHTML = '<div class="msg">Načítání…</div>'; return; }
  f.items.forEach(it => {
    const isUnread = !readIds.has(it.id);
    const c = document.createElement('div');
    c.className = 'card' + (isUnread ? ' unread' : '');
    const prev = (it.text || '').replace(/\s+/g, ' ').slice(0, 160);
    let countBadge = '';
    if (it.resolutions && it.resolutions.length) {
      countBadge = `<span style="font-size:0.8rem;color:var(--p);font-weight:600">${it.resolutions.length} bodů</span>`;
    } else if (tab === 'hlas' && it.pages_count) {
      countBadge = `<span style="font-size:0.8rem;color:var(--p);font-weight:600">${it.pages_count} stran A5</span>`;
    } else if (it.images && it.images.length) {
      countBadge = `<span style="font-size:0.8rem;color:var(--p);font-weight:600">📷 ${it.images.length}</span>`;
    } else if (it.files && it.files.length) {
      countBadge = `<span style="font-size:0.8rem;color:var(--p);font-weight:600">📎 ${it.files.length}</span>`;
    }
    const newBadge = isUnread ? '<span class="new-tag">NOVÉ</span>' : '';
    c.innerHTML = `<div class="d"><span>${newBadge}${fmtDate(it.date)}</span>${countBadge}</div><div class="t"></div><div class="p"></div>`;
    c.children[1].textContent = it.title;
    c.children[2].textContent = prev;
    c.onclick = () => {
      markAsRead(it.id);
      openItem(it);
    };
    list.appendChild(c);
  });
  updateBadges();
}

function renderEventsList() {
  const calView = $('calendar-view');
  const list = $('list');
  const f = feeds.akce;
  if (!f) {
    calView.innerHTML = '';
    list.innerHTML = '<div class="msg">Načítání kalendáře akcí…</div>';
    return;
  }

  const allItems = f.items || [];
  const today = todayIso();
  const cats = Array.from(new Set(allItems.flatMap(it => it.categories || []))).sort();
  const venues = Array.from(new Set(allItems.map(it => it.venue).filter(Boolean))).sort();

  const q = evSearchQuery.trim().toLowerCase();
  const filteredAttr = allItems.filter(it => {
    const matchQ = !q || [it.title, it.text, it.venue, it.address, it.organizer, it.event_type].some(x => (x || '').toLowerCase().includes(q));
    const matchCat = !evTypeFilter || (it.categories || []).includes(evTypeFilter);
    const matchVenue = !evVenueFilter || it.venue === evVenueFilter;
    return matchQ && matchCat && matchVenue;
  });

  // Vykreslení kalendáře
  const startSet = new Set(filteredAttr.map(it => it.date_start || it.date).filter(Boolean));
  const multiRanges = filteredAttr
    .map(it => [it.date_start || it.date, it.date_end || it.date_start || it.date])
    .filter(([s, e]) => s && e && e > s);

  const firstDt = new Date(calYear, calMonth, 1);
  const blanks = (firstDt.getDay() + 6) % 7; // Po=0..Ne=6
  const daysInMonth = new Date(calYear, calMonth + 1, 0).getDate();

  let calHtml = `<div class="cal-box">
    <div class="cal-head">
      <div class="cal-nav">
        <button id="cal-prev" title="Předchozí měsíc">‹</button>
        <span>${CZECH_MONTHS[calMonth]} ${calYear}</span>
        <button id="cal-next" title="Další měsíc">›</button>
      </div>
      <div style="display:flex;gap:6px">
        <button id="cal-today" class="cal-btn">Dnes</button>
        <button id="cal-toggle" class="cal-btn">${calExpanded ? '▲' : '▼'}</button>
      </div>
    </div>`;

  if (calExpanded) {
    calHtml += `<div class="cal-dow"><div>Po</div><div>Út</div><div>St</div><div>Čt</div><div>Pá</div><div>So</div><div>Ne</div></div><div class="cal-grid">`;
    for (let i = 0; i < blanks; i++) calHtml += '<div></div>';
    for (let d = 1; d <= daysInMonth; d++) {
      const iso = `${calYear}-${String(calMonth + 1).padStart(2, '0')}-${String(d).padStart(2, '0')}`;
      const isSel = selectedEventDate === iso;
      const isToday = today === iso;
      const hasStart = startSet.has(iso);
      const hasOngoing = multiRanges.some(([s, e]) => s < iso && e >= iso);
      const cls = ['cal-day', isSel ? 'selected' : '', isToday ? 'today' : '', hasStart && !isSel ? 'has-ev' : ''].filter(Boolean).join(' ');
      calHtml += `<button class="${cls}" data-day="${iso}"><span>${d}</span><span class="cal-dots">${hasStart ? '<span class="cal-dot"></span>' : ''}${hasOngoing ? '<span class="cal-dot multi"></span>' : ''}</span></button>`;
    }
    calHtml += `</div>
      <div class="cal-legend">
        <span><span class="cal-dot"></span> Začátek / jednodenní akce</span>
        <span><span class="cal-dot multi"></span> Probíhající výstava</span>
      </div>`;
  }
  calHtml += `</div>`;

  // Vyhledávání a filtry
  calHtml += `<div class="search-box"><input type="text" id="ev-search" value="${escapeHtml(evSearchQuery)}" placeholder="Hledat akci, místo nebo pořadatele…"></div>`;
  if (selectedEventDate) {
    calHtml += `<div class="event-filters"><button class="ef-chip active" id="ev-clear-day">📅 Vybraný den: ${fmtDate(selectedEventDate)} ✕</button></div>`;
  } else {
    const timeOpts = [
      ['upcoming', 'Nadcházející'],
      ['week', 'Tento týden'],
      ['month', 'Tento měsíc'],
      ['single', 'Jednodenní'],
      ['all', 'Vše']
    ];
    calHtml += `<div class="event-filters">` +
      timeOpts.map(([k, lbl]) => `<button class="ef-chip ${evTimeFilter === k ? 'active' : ''}" data-evtime="${k}">${lbl}</button>`).join('') +
      `</div>`;
  }
  if (cats.length || venues.length > 1) {
    calHtml += `<div class="event-filters">`;
    if (venues.length > 1) {
      calHtml += `<select id="ev-venue" class="ef-select"><option value="">📍 Všechna místa</option>` +
        venues.map(v => `<option value="${escapeHtml(v)}" ${evVenueFilter === v ? 'selected' : ''}>${escapeHtml(v)}</option>`).join('') +
        `</select>`;
    }
    calHtml += cats.map(c => `<button class="ef-chip ${evTypeFilter === c ? 'active' : ''}" data-evtype="${escapeHtml(c)}">${escapeHtml(c)}</button>`).join('');
    calHtml += `</div>`;
  }
  calView.innerHTML = calHtml;

  // Bind událostí kalendáře
  $('cal-prev').onclick = () => { calMonth--; if (calMonth < 0) { calMonth = 11; calYear--; } renderEventsList(); };
  $('cal-next').onclick = () => { calMonth++; if (calMonth > 11) { calMonth = 0; calYear++; } renderEventsList(); };
  $('cal-today').onclick = () => { const n = new Date(); calYear = n.getFullYear(); calMonth = n.getMonth(); selectedEventDate = null; renderEventsList(); };
  $('cal-toggle').onclick = () => { calExpanded = !calExpanded; renderEventsList(); };
  calView.querySelectorAll('.cal-day[data-day]').forEach(btn => {
    btn.onclick = () => {
      selectedEventDate = (selectedEventDate === btn.dataset.day) ? null : btn.dataset.day;
      renderEventsList();
    };
  });
  const evSearch = $('ev-search');
  evSearch.oninput = e => {
    const pos = e.target.selectionStart;
    evSearchQuery = e.target.value;
    renderEventsList();
    const el = $('ev-search');
    if (el) { el.focus(); el.setSelectionRange(pos, pos); }
  };
  if ($('ev-clear-day')) $('ev-clear-day').onclick = () => { selectedEventDate = null; renderEventsList(); };
  calView.querySelectorAll('[data-evtime]').forEach(b => b.onclick = () => { evTimeFilter = b.dataset.evtime; renderEventsList(); });
  calView.querySelectorAll('[data-evtype]').forEach(b => b.onclick = () => { evTypeFilter = (evTypeFilter === b.dataset.evtype) ? '' : b.dataset.evtype; renderEventsList(); });
  if ($('ev-venue')) $('ev-venue').onchange = e => { evVenueFilter = e.target.value; renderEventsList(); };

  // Vypsat karty akcí pod kalendářem
  const appendEventCard = it => {
    const isUnread = !readIds.has(it.id);
    const card = document.createElement('div');
    card.className = 'card event-card' + (isUnread ? ' unread' : '');
    const imgUrl = it.thumb || (it.images && it.images[0]) || '';
    const thumbHtml = imgUrl
      ? `<img class="event-thumb" src="${imgUrl}" alt="" loading="lazy">`
      : `<div class="event-thumb-empty">📅</div>`;
    const newBadge = isUnread ? '<span class="new-tag">NOVÉ</span>' : '';
    const metaTags = [];
    if (it.categories && it.categories[0]) metaTags.push(`<span class="event-flag">${escapeHtml(it.categories[0])}</span>`);
    if (it.price) metaTags.push(`<span style="font-size:0.78rem;color:var(--p);font-weight:700">${escapeHtml(it.price)}</span>`);

    card.innerHTML = `${thumbHtml}
      <div style="flex:1;min-width:0">
        <div class="d" style="margin-bottom:2px"><span>${newBadge}${escapeHtml(it.date_text || fmtDate(it.date))}</span></div>
        <div class="t" style="font-size:1rem"></div>
        ${it.venue ? `<div style="font-size:0.84rem;color:#64748b;margin-top:3px">📍 ${escapeHtml(it.venue)}</div>` : ''}
        ${metaTags.length ? `<div style="display:flex;gap:6px;align-items:center;flex-wrap:wrap;margin-top:5px">${metaTags.join('')}</div>` : ''}
      </div>`;
    card.querySelector('.t').textContent = it.title;
    card.onclick = () => { markAsRead(it.id); openItem(it); };
    list.appendChild(card);
  };

  if (selectedEventDate) {
    const starting = filteredAttr.filter(it => (it.date_start || it.date) === selectedEventDate);
    const ongoing = filteredAttr.filter(it => {
      const s = it.date_start || it.date, e = it.date_end || s;
      return s && e && s < selectedEventDate && e >= selectedEventDate;
    });
    if (!starting.length && !ongoing.length) {
      list.innerHTML = `<div class="msg">Na den ${fmtDate(selectedEventDate)} nejsou naplánovány žádné akce.</div>`;
      return;
    }
    if (starting.length) {
      const h = document.createElement('div'); h.className = 'event-sec-title'; h.textContent = `Akce dne ${fmtDayHeader(selectedEventDate)}`;
      list.appendChild(h);
      starting.forEach(appendEventCard);
    }
    if (ongoing.length) {
      const h = document.createElement('div'); h.className = 'event-sec-title'; h.textContent = 'Probíhající výstavy a dlouhodobé akce';
      list.appendChild(h);
      ongoing.forEach(appendEventCard);
    }
    return;
  }

  const ongoingNow = (evTimeFilter === 'single' || evTimeFilter === 'all') ? [] : filteredAttr.filter(it => {
    const s = it.date_start || it.date, e = it.date_end || s;
    return s && e && s < today && e >= today && daysBetweenIso(s, e) >= 2;
  });
  const ongoingIds = new Set(ongoingNow.map(it => it.id));

  const mStart = `${calYear}-${String(calMonth + 1).padStart(2, '0')}-01`;
  const mEnd = `${calYear}-${String(calMonth + 1).padStart(2, '0')}-${String(daysInMonth).padStart(2, '0')}`;
  const weekEnd = addDaysIso(today, 7);

  const chrono = filteredAttr.filter(it => {
    if (ongoingIds.has(it.id)) return false;
    const s = it.date_start || it.date, e = it.date_end || s;
    if (evTimeFilter === 'upcoming') return !e || e >= today;
    if (evTimeFilter === 'week') return s && e && s <= weekEnd && e >= today;
    if (evTimeFilter === 'month') return s && e && s <= mEnd && e >= mStart;
    if (evTimeFilter === 'single') return s && e && daysBetweenIso(s, e) <= 1 && e >= today;
    return true;
  }).sort((a, b) => ((a.date_start || a.date || '9999') + (a.time_start || '')).localeCompare((b.date_start || b.date || '9999') + (b.time_start || '')));

  if (ongoingNow.length) {
    const h = document.createElement('div'); h.className = 'event-sec-title'; h.textContent = '📌 Právě probíhá (dlouhodobé akce)';
    list.appendChild(h);
    ongoingNow.forEach(appendEventCard);
  }
  if (!chrono.length && !ongoingNow.length) {
    list.innerHTML = '<div class="msg">Zadaným filtrům neodpovídá žádná akce.</div>';
    return;
  }

  let lastDay = null;
  chrono.forEach(it => {
    const dKey = it.date_start || it.date || '';
    if (dKey !== lastDay) {
      lastDay = dKey;
      const h = document.createElement('div');
      h.className = 'event-sec-title';
      h.textContent = fmtDayHeader(dKey);
      list.appendChild(h);
    }
    appendEventCard(it);
  });
}

function applyFont() {
  const content = $('d-content');
  if (content) content.style.fontSize = (16 * fontScale) + 'px';
  $('font-val').textContent = Math.round(fontScale * 100) + ' %';
  $('rate-val').textContent = rate.toFixed(1) + '×';
}

function getBadgeClass(decision) {
  if (['SCHVALUJE', 'SOUHLASÍ', 'VOLÍ', 'JMENUJE'].includes(decision)) return 'schvaluje';
  if (decision === 'NESCHVALUJE') return 'neschvaluje';
  if (decision === 'BERE NA VĚDOMÍ') return 'vedomi';
  if (['UKLÁDÁ', 'POVĚŘUJE'].includes(decision)) return 'uklada';
  return 'ostatni';
}

function highlight(text, q) {
  if (!q) return escapeHtml(text);
  const regex = new RegExp(`(${escapeRegex(q)})`, 'gi');
  return escapeHtml(text).replace(regex, '<mark>$1</mark>');
}

function escapeHtml(s) {
  return (s || '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
}

function escapeRegex(s) {
  return s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

function splitBodyAndFooter(text) {
  const clean = (text || '').trim();
  if (!clean) return { paras: ['Text se nepodařilo získat. Otevřete původní odkaz.'], footer: '' };
  const idx = clean.indexOf('\n\nDatum vložení:');
  let body = clean, footer = '';
  if (idx >= 0) {
    body = clean.slice(0, idx).trim();
    footer = clean.slice(idx + 2).trim();
  } else if (clean.startsWith('Datum vložení:')) {
    body = '';
    footer = clean;
  }
  const paras = body ? body.split(/\n{2,}/).map(s => s.trim()).filter(Boolean) : [];
  return { paras, footer };
}

function scrollToResolution(idx) {
  summaryScrollPos = window.scrollY;
  detailTab = 'full';
  $('tab-full').classList.add('active');
  $('tab-summary').classList.remove('active');
  renderDetailContent();

  setTimeout(() => {
    const target = document.getElementById(`res-block-${idx}`);
    if (target) {
      target.scrollIntoView({ behavior: 'smooth', block: 'center' });
      target.classList.add('highlight');
      setTimeout(() => target.classList.remove('highlight'), 1500);
    }
  }, 50);
}

function renderDetailContent() {
  const it = current;
  if (!it) return;
  const container = $('d-content');
  container.innerHTML = '';

  const hasRes = it.resolutions && it.resolutions.length > 0;
  $('sub-tabs').hidden = !hasRes;
  $('search-box').hidden = !hasRes;
  $('formal-filter').hidden = !hasRes || detailTab !== 'summary';
  $('jump-bar').hidden = !hasRes || detailTab !== 'full';
  $('res-controls').classList.remove('scroll-hidden');

  const isHlas = Boolean(it.a5_url);
  $('controls-reading').hidden = isHlas;
  $('controls-hlas').hidden = !isHlas;
  if (isHlas) $('btn-a5').href = it.a5_url;

  if (!hasRes) {
    let html = '';

    // Obrázky (aktuality i akce)
    const imgs = (it.images && it.images.length) ? it.images : (it.thumb ? [it.thumb] : []);
    if (imgs.length > 0) {
      html += '<div style="display:flex;gap:10px;overflow-x:auto;padding-bottom:12px;margin-bottom:12px">';
      imgs.forEach(img => {
        html += `<a href="${img}" target="_blank" rel="noopener"><img src="${img}" style="max-height:220px;border-radius:8px;box-shadow:0 1px 3px rgba(0,0,0,0.15);object-fit:cover" loading="lazy"></a>`;
      });
      html += '</div>';
    }

    // Kompletní metadata události (Kalendář akcí)
    if (it.date_text || it.venue || it.address || it.duration || it.organizer || it.event_type || it.price) {
      html += '<div class="event-meta-grid">';
      if (it.date_text) html += `<div class="event-meta-item"><small>📅 Kdy</small>${escapeHtml(it.date_text)}</div>`;
      if (it.duration) html += `<div class="event-meta-item"><small>⏱ Časové informace</small>${escapeHtml(it.duration)}</div>`;
      if (it.venue) html += `<div class="event-meta-item"><small>📍 Místo konání</small>${escapeHtml(it.venue)}</div>`;
      if (it.address) html += `<div class="event-meta-item"><small>🗺 Adresa místa konání</small><a href="https://maps.google.com/?q=${encodeURIComponent(it.address)}" target="_blank" rel="noopener" style="color:var(--p);font-weight:600">${escapeHtml(it.address)}</a></div>`;
      if (it.event_type) html += `<div class="event-meta-item"><small>🏷 Typ akce</small>${escapeHtml(it.event_type)}</div>`;
      if (it.price) html += `<div class="event-meta-item"><small>🎟 Vstupné / cena</small>${escapeHtml(it.price)}</div>`;
      if (it.organizer) html += `<div class="event-meta-item"><small>👤 Organizátor</small>${escapeHtml(it.organizer)}</div>`;
      if (it.extra_info && it.extra_info.length) {
        it.extra_info.forEach(ex => {
          html += `<div class="event-meta-item"><small>${escapeHtml(ex.label)}</small>${escapeHtml(ex.value)}</div>`;
        });
      }
      if (it.flags && it.flags.length) {
        html += `<div class="event-flags">${it.flags.map(fl => `<span class="event-flag">${escapeHtml(fl)}</span>`).join('')}</div>`;
      }
      html += '</div>';
    }

    if (it.toc && it.toc.length > 0) {
      html += `<div style="margin-bottom:12px;font-weight:700;color:var(--p)">📑 Přehled článků (${it.toc.length}):</div><div style="display:flex;flex-direction:column;gap:8px">`;
      it.toc.forEach(item => {
        html += `
          <a href="${it.a5_url || it.url}#page=${item.page}" target="_blank" class="res-summary-card" style="text-decoration:none;color:inherit;display:flex;align-items:center;justify-content:space-between">
            <span style="font-weight:600">${escapeHtml(item.title)}</span>
            <span class="res-badge ostatni" style="white-space:nowrap;margin-left:8px">str. ${item.page}</span>
          </a>
        `;
      });
      html += `</div>`;
    } else {
      const { paras, footer } = splitBodyAndFooter(it.text);
      paras.forEach((p, pIdx) => {
        html += `<div class="para-block" id="para-${pIdx}"><div class="para-accent"></div><div class="para-text">${escapeHtml(p)}</div></div>`;
      });
      if (footer) {
        html += `<div class="para-footer">${escapeHtml(footer)}</div>`;
      }
    }

    if (it.files && it.files.length > 0) {
      html += '<div style="margin-top:16px;padding:12px;background:#f8fafc;border:1px solid #e2e8f0;border-radius:8px">';
      html += `<div style="font-weight:700;margin-bottom:8px;color:var(--p)">📎 Přílohy a soubory (${it.files.length}):</div>`;
      it.files.forEach(f => {
        html += `
          <a href="${f.url}" target="_blank" rel="noopener" class="res-summary-card" style="display:flex;align-items:center;justify-content:space-between;text-decoration:none;color:inherit;margin-bottom:6px">
            <span style="font-weight:600">${escapeHtml(f.name)}</span>
            <span style="color:var(--s);font-size:0.85rem;font-weight:bold">Otevřít ↗</span>
          </a>
        `;
      });
      html += '</div>';
    }

    container.innerHTML = html;
    applyFont();
    return;
  }

  const q = searchQuery.trim().toLowerCase();

  if (detailTab === 'summary') {
    const list = it.resolutions.map((r, i) => ({ res: r, origIdx: i }))
      .filter(x => (!hideFormal || !x.res.is_procedural) && (!q || x.res.num.toLowerCase().includes(q) || x.res.summary.toLowerCase().includes(q) || x.res.text.toLowerCase().includes(q)));

    if (list.length === 0) {
      container.innerHTML = '<div class="msg">Žádné usnesení neodpovídá hledání.</div>';
    } else {
      list.forEach(({ res, origIdx }) => {
        const card = document.createElement('div');
        card.className = 'res-summary-card';
        card.id = `sum-card-${res.num}`;
        card.style.cursor = 'pointer';
        card.title = 'Klepnutím zobrazíte celé znění tohoto usnesení';
        card.innerHTML = `
          <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:4px">
            <b style="color:var(--p)">Usnesení ${highlight(res.num, q)}</b>
            <span class="res-badge ${getBadgeClass(res.decision)}">${escapeHtml(res.decision)}</span>
          </div>
          <div>${highlight(res.summary, q)}</div>
          <div style="text-align:right;font-size:0.8rem;color:var(--s);font-weight:700;margin-top:4px">Zobrazit celé znění →</div>
        `;
        card.onclick = () => scrollToResolution(origIdx);
        container.appendChild(card);
      });
    }
  } else {
    if (it.header && !q) {
      const hDiv = document.createElement('div');
      hDiv.style.cssText = 'color:#64748b;margin-bottom:14px;padding:10px;background:#f1f5f9;border-radius:8px;font-size:0.95em';
      hDiv.textContent = it.header;
      container.appendChild(hDiv);
    }

    const jumpBar = $('jump-bar');
    jumpBar.innerHTML = '';
    it.resolutions.forEach((res, i) => {
      const chip = document.createElement('button');
      chip.className = 'jump-chip';
      const shortNum = res.num.split('/')[1] || res.num;
      chip.textContent = `Bod ${shortNum}`;
      chip.onclick = () => {
        const target = document.getElementById(`res-block-${i}`);
        if (target) {
          target.scrollIntoView({ behavior: 'smooth', block: 'center' });
          target.classList.add('highlight');
          setTimeout(() => target.classList.remove('highlight'), 1200);
        }
      };
      jumpBar.appendChild(chip);
    });

    const list = it.resolutions.map((res, i) => ({ res, idx: i })).filter(x => !q || x.res.num.toLowerCase().includes(q) || x.res.text.toLowerCase().includes(q));

    if (list.length === 0) {
      container.innerHTML = '<div class="msg">Žádné usnesení neodpovídá hledání.</div>';
    } else {
      list.forEach(({ res, idx: origIdx }) => {
        const block = document.createElement('div');
        block.className = 'res-block';
        block.id = `res-block-${origIdx}`;
        block.innerHTML = `
          <div class="res-header">
            <span class="res-num">Usnesení ${highlight(res.num, q)}:</span>
            <span class="res-badge ${getBadgeClass(res.decision)}">${escapeHtml(res.decision)}</span>
          </div>
          <div class="res-body">${highlight(res.text, q)}</div>
        `;
        container.appendChild(block);
      });
    }
  }

  applyFont();
}

function openItem(it) {
  current = it; history.pushState({ d: 1 }, '');
  detailTab = (it.resolutions && it.resolutions.length > 0) ? 'summary' : 'full';
  searchQuery = '';
  summaryScrollPos = 0;
  $('search-input').value = '';
  $('list-view').hidden = true; $('detail-view').hidden = false; $('back').hidden = false;
  $('title').textContent = it.title;
  $('d-date').textContent = it.date_text || fmtDate(it.date);
  $('pdf').href = it.url;
  $('pdf').textContent = (tab === 'aktuality' || tab === 'akce') ? 'Původní odkaz' : 'Původní PDF';

  $('tab-summary').classList.toggle('active', detailTab === 'summary');
  $('tab-full').classList.toggle('active', detailTab === 'full');

  renderDetailContent();
  window.scrollTo(0, 0);
}

function closeItem() {
  stop(); current = null;
  $('list-view').hidden = false; $('detail-view').hidden = true; $('back').hidden = true;
  renderList();
}

$('tab-summary').onclick = () => {
  detailTab = 'summary';
  $('tab-summary').classList.add('active');
  $('tab-full').classList.remove('active');
  renderDetailContent();
  window.scrollTo({ top: summaryScrollPos, behavior: 'instant' });
};

$('tab-full').onclick = () => {
  detailTab = 'full';
  $('tab-full').classList.add('active');
  $('tab-summary').classList.remove('active');
  renderDetailContent();
};

$('search-input').oninput = e => {
  searchQuery = e.target.value;
  renderDetailContent();
};

$('hide-formal').onchange = e => {
  hideFormal = e.target.checked;
  renderDetailContent();
};

$('toggle-reading-settings').onclick = () => {
  const rs = $('reading-settings');
  const open = rs.hidden;
  rs.hidden = !open;
  $('toggle-reading-settings').setAttribute('aria-expanded', String(open));
};

// Skrytí vyhledávání a tlačítka Skrýt formální body při scrollu dolů v Radě/Zastupitelstvu
let lastScrollY = 0;
window.addEventListener('scroll', () => {
  if (!current || !current.resolutions || !current.resolutions.length) return;
  const rc = $('res-controls');
  if (!rc) return;
  const y = window.scrollY;
  if (searchQuery.trim() || y < 60) {
    rc.classList.remove('scroll-hidden');
  } else if (y > lastScrollY + 12) {
    rc.classList.add('scroll-hidden');
  } else if (y < lastScrollY - 12) {
    rc.classList.remove('scroll-hidden');
  }
  lastScrollY = y;
}, { passive: true });

function splitParagraphToChunks(text, max = 1500) {
  const out = []; let buf = '';
  for (const para of (text || '').split('\n')) {
    for (const s of para.split(/(?<=[.!?;:])\s+/)) {
      if (buf.length + s.length + 1 > max) { if (buf.trim()) out.push(buf.trim()); buf = ''; }
      buf += s + ' ';
    }
    if (buf.trim()) out.push(buf.trim()); buf = '';
  }
  return out;
}

function clearSpeakingHighlight() {
  document.querySelectorAll('.speaking').forEach(el => el.classList.remove('speaking'));
}

function speakFrom(i) {
  speechSynthesis.cancel(); speaking = true; idx = i; $('speak').textContent = '■ Zastavit čtení';
  chunks.slice(i).forEach((item, k) => {
    const u = new SpeechSynthesisUtterance(item.text);
    u.lang = 'cs-CZ'; u.rate = rate;
    u.onstart = () => {
      idx = i + k;
      clearSpeakingHighlight();
      if (item.elId) {
        const el = document.getElementById(item.elId);
        if (el) {
          el.classList.add('speaking');
          el.scrollIntoView({ behavior: 'smooth', block: 'center' });
        }
      }
    };
    u.onend = () => { if (i + k === chunks.length - 1) stop(); };
    speechSynthesis.speak(u);
  });
}
function stop() {
  speechSynthesis.cancel();
  speaking = false;
  clearSpeakingHighlight();
  $('speak').textContent = '▶ Přečíst nahlas';
}

$('speak').onclick = () => {
  if (!('speechSynthesis' in window)) return alert('Prohlížeč nepodporuje předčítání.');
  if (speaking) return stop();
  chunks = [];
  if (current.resolutions && current.resolutions.length && detailTab === 'summary') {
    chunks.push({ text: `${current.title}. Stručný přehled schválených usnesení:`, elId: null });
    current.resolutions.filter(r => !hideFormal || !r.is_procedural).forEach(r => {
      splitParagraphToChunks(`Usnesení ${r.num}: ${r.summary}`).forEach(t => {
        chunks.push({ text: t, elId: `sum-card-${r.num}` });
      });
    });
  } else if (current.resolutions && current.resolutions.length) {
    chunks.push({ text: current.title, elId: null });
    current.resolutions.forEach((r, rIdx) => {
      splitParagraphToChunks(`Usnesení ${r.num}. ${r.text}`).forEach(t => {
        chunks.push({ text: t, elId: `res-block-${rIdx}` });
      });
    });
  } else {
    chunks.push({ text: current.title, elId: null });
    const { paras } = splitBodyAndFooter(current.text);
    paras.forEach((p, pIdx) => {
      splitParagraphToChunks(p).forEach(t => {
        chunks.push({ text: t, elId: `para-${pIdx}` });
      });
    });
  }
  speakFrom(0);
};

$('font-minus').onclick = () => { fontScale = Math.max(0.7, r1(fontScale - 0.1)); store.set('fontScale', fontScale); applyFont(); };
$('font-plus').onclick = () => { fontScale = Math.min(2.5, r1(fontScale + 0.1)); store.set('fontScale', fontScale); applyFont(); };
function setRate(v) { rate = v; store.set('speechRate', rate); applyFont(); if (speaking) speakFrom(idx); }
$('rate-minus').onclick = () => setRate(Math.max(0.5, r1(rate - 0.1)));
$('rate-plus').onclick = () => setRate(Math.min(2, r1(rate + 0.1)));
$('back').onclick = () => history.back();
window.onpopstate = () => { if (current) closeItem(); };
$('mark-all-read').onclick = () => { markAllAsRead(); };
$('refresh').onclick = async () => { await load(tab, true); if (!current) renderList(); updateBadges(); };
document.querySelectorAll('nav button').forEach(b => b.onclick = async () => {
  document.querySelectorAll('nav button').forEach(x => x.classList.remove('active'));
  b.classList.add('active'); tab = b.dataset.tab;
  if (current) closeItem(); else renderList();
  if (!feeds[tab]) { await load(tab); renderList(); }
});

(async () => {
  renderList();
  await load(tab);
  checkInitialReadState();
  renderList();
  for (const k of Object.keys(LABELS).filter(k => k !== tab)) {
    load(k).then(() => {
      checkInitialReadState();
      updateBadges();
    });
  }
})();
if ('serviceWorker' in navigator) navigator.serviceWorker.register('sw.js');
