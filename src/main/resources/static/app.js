'use strict';
/* LoopBack web app: plain JavaScript, no libraries. All text from the server is put into the page with
   textContent (never innerHTML), so nothing a user types can run as code. */

// ---------- small helpers ----------
const $ = (s) => document.querySelector(s);
const state = { token: null, user: null, areas: [], categories: [], unread: 0 };

function store(k, v) { try { v === null ? sessionStorage.removeItem(k) : sessionStorage.setItem(k, v); } catch (e) { /* storage may be blocked */ } }
function load(k) { try { return sessionStorage.getItem(k); } catch (e) { return null; } }

function el(tag, props, ...kids) {
  const n = document.createElement(tag);
  for (const [k, v] of Object.entries(props || {})) {
    if (k === 'class') n.className = v;
    else if (k.startsWith('on')) n.addEventListener(k.slice(2), v);
    else if (v !== false && v != null) n.setAttribute(k, v === true ? '' : v);
  }
  for (const c of kids.flat()) { if (c == null || c === false) continue; n.append(c.nodeType ? c : document.createTextNode(String(c))); }
  return n;
}
const fmt = (s) => s ? new Date(s).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' }) : '';
const word = (s) => String(s || '').toLowerCase().replace(/_/g, ' ');

function badge(status) {
  const good = ['COMPLETED', 'FULLY_DISTRIBUTED', 'CONFIRMED', 'APPROVED', 'ACTIVE', 'RESOLVED', 'ACCEPTED', 'COLLECTED', 'PLAN_PROPOSED', 'PROPOSED'];
  const bad = ['REJECTED', 'EXPIRED', 'CANCELLED', 'COLLECTION_FAILED', 'FAILED', 'WITHDRAWN', 'SUSPENDED', 'NO_MATCH', 'DISPUTED'];
  const warn = ['RECOVERY_PENDING', 'PARTIALLY_DELIVERED', 'PARTIALLY_DISTRIBUTED', 'OPEN', 'PENDING', 'AWAITING_NGO_CONFIRMATION'];
  const cls = bad.includes(status) ? 'bad' : warn.includes(status) ? 'warn' : good.includes(status) ? 'ok' : 'info';
  return el('span', { class: 'badge ' + cls }, word(status));
}

let toastTimer;
function toast(msg, isErr) {
  const t = $('#toast'); t.textContent = msg; t.className = 'show' + (isErr ? ' err' : '');
  clearTimeout(toastTimer); toastTimer = setTimeout(() => { t.className = ''; }, isErr ? 6000 : 3000);
}

async function api(method, path, body) {
  const headers = { 'Content-Type': 'application/json' };
  if (state.token) headers.Authorization = 'Bearer ' + state.token;
  let res;
  try { res = await fetch('/api' + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) }); }
  catch (e) { throw new Error('Cannot reach the server. Is the application running?'); }
  let data = null; const text = await res.text();
  try { data = text ? JSON.parse(text) : null; } catch (e) { data = null; }
  if (!res.ok) {
    if (res.status === 401 && state.token) { logout(true); }
    const fe = data && data.fieldErrors && data.fieldErrors.length ? ' ' + data.fieldErrors.map((f) => (f.field ? f.field + ': ' : '') + (f.message || f)).join('; ') : '';
    const err = new Error((data && data.message ? data.message : 'Request failed (' + res.status + ')') + fe);
    err.code = data && data.code; throw err;
  }
  return data;
}

/** Runs an action, shows a message, then refreshes the current page. */
async function act(fn, okMsg) {
  try { await fn(); if (okMsg) toast(okMsg); await refreshBell(); await route(); }
  catch (e) { toast(e.message, true); }
}

/** A popup form. fields: [{name,label,type,options,value,required}]. Resolves with the values or null. */
function askForm(title, fields, submitLabel) {
  return new Promise((resolve) => {
    const dlg = $('#dlg'); dlg.textContent = '';
    const form = el('form', { method: 'dialog' }, el('h2', {}, title));
    const inputs = {};
    for (const f of fields) {
      let input;
      if (f.type === 'select') input = el('select', { name: f.name }, f.options.map((o) => el('option', { value: o.value }, o.label)));
      else if (f.type === 'textarea') input = el('textarea', { name: f.name, rows: 3 });
      else if (f.type === 'checkbox') input = el('input', { type: 'checkbox', name: f.name });
      else input = el('input', { name: f.name, type: f.type || 'text', required: f.required !== false, min: f.min, max: f.max });
      if (f.value !== undefined && f.type !== 'checkbox') input.value = f.value;
      if (f.type === 'checkbox') input.checked = !!f.value;
      inputs[f.name] = input;
      form.append(f.type === 'checkbox' ? el('label', { class: 'inline' }, input, f.label) : el('label', {}, f.label, el('br'), input));
    }
    const cancel = el('button', { type: 'button', class: 'ghost' }, 'Cancel');
    form.append(el('div', { class: 'row', style: 'margin-top:14px' }, el('button', { type: 'submit' }, submitLabel || 'OK'), cancel));
    let result = null;
    form.addEventListener('submit', () => {
      result = {}; for (const [k, i] of Object.entries(inputs)) result[k] = i.type === 'checkbox' ? i.checked : i.value;
    });
    cancel.addEventListener('click', () => dlg.close());
    dlg.addEventListener('close', () => resolve(result), { once: true });
    dlg.append(form); dlg.showModal();
  });
}

function table(headers, rows) {
  if (!rows.length) return el('p', { class: 'muted' }, 'Nothing here yet.');
  return el('div', { class: 'tablewrap' }, el('table', {}, el('thead', {}, el('tr', {}, headers.map((h) => el('th', {}, h)))),
    el('tbody', {}, rows.map((r) => el('tr', {}, r.map((c) => el('td', {}, c)))))));
}

function qtyBar(d) {
  const total = d.totalQuantity || 1;
  const pct = (n) => (100 * n / total).toFixed(1) + '%';
  return el('div', {}, el('div', { class: 'bar' },
    el('i', { class: 'b-del', style: 'width:' + pct(d.deliveredQuantity) }),
    el('i', { class: 'b-held', style: 'width:' + pct(d.heldQuantity) }),
    el('i', { class: 'b-av', style: 'width:' + pct(d.availableQuantity) })),
  el('div', { class: 'legend' }, `${d.deliveredQuantity} delivered · ${d.heldQuantity} reserved · ${d.availableQuantity} available (of ${d.totalQuantity})`));
}

// ---------- session ----------
function logout(expired) {
  state.token = null; state.user = null; store('lb_token', null);
  if (expired) toast('Please sign in again.', true);
  location.hash = '#/login'; route();
}

async function refreshBell() {
  if (!state.token) return;
  try { const n = await api('GET', '/notifications'); state.unread = n.filter((x) => !x.read).length; renderChrome(); } catch (e) { /* ignore */ }
}

const NAV = {
  DONOR: [['#/donor/donations', 'My donations'], ['#/donor/new', 'Donate items']],
  NGO: [['#/ngo/browse', 'Browse donations'], ['#/ngo/offers', 'Recovery offers'], ['#/ngo/requests', 'Requests'], ['#/ngo/deliveries', 'Deliveries'], ['#/ngo/needs', 'Our needs']],
  VOLUNTEER: [['#/volunteer/open', 'Open pickups'], ['#/volunteer/tasks', 'My tasks']],
  ADMIN: [['#/admin/overview', 'Overview'], ['#/admin/approvals', 'Accounts'], ['#/admin/donations', 'Donations'], ['#/admin/recovery', 'Recovery'], ['#/admin/disputes', 'Disputes'], ['#/admin/plans', 'Pickups']],
};

function renderChrome() {
  const nav = $('#nav'); nav.textContent = ''; const who = $('#who'); who.textContent = '';
  if (!state.user) return;
  const here = location.hash;
  for (const [href, label] of NAV[state.user.role] || []) nav.append(el('a', { href, class: here.startsWith(href) ? 'on' : '' }, label));
  nav.append(el('a', { href: '#/inbox', class: here.startsWith('#/inbox') ? 'on' : '' }, 'Inbox' + (state.unread ? ' (' + state.unread + ')' : '')));
  who.append(el('span', {}, state.user.fullName + ' · ' + word(state.user.role)), el('button', { class: 'ghost', onclick: () => logout(false) }, 'Sign out'));
}

// ---------- pages: login and register ----------
const DEMO = [['Donor Priya', 'priya.donor'], ['Donor Karthik', 'karthik.donor'], ['Asha NGO', 'asha.ngo'], ['Bright NGO', 'bright.ngo'],
  ['Kalvi NGO', 'kalvi.ngo'], ['Anbu NGO', 'anbu.ngo'], ['Volunteer Arun', 'arun.vol'], ['Volunteer Divya', 'divya.vol'], ['Admin', 'admin']];

function pageLogin(main) {
  const email = el('input', { type: 'email', required: true, placeholder: 'you@example.com' });
  const pw = el('input', { type: 'password', required: true });
  const go = async (e, pass) => {
    e && e.preventDefault();
    try { await signIn(email.value.trim(), pass !== undefined ? pass : pw.value); } catch (er) { toast(er.message, true); }
  };
  main.append(el('div', { class: 'hero' }, el('h1', {}, 'LoopBack'), el('p', { class: 'muted' }, 'Smart donation recovery and redistribution. A donation is never lost: if a pickup fails, it is matched to another organisation.')),
    el('form', { class: 'card', onsubmit: go, style: 'max-width:420px;margin:auto' }, el('h2', {}, 'Sign in'),
      el('label', {}, 'Email', el('br'), email), el('label', {}, 'Password', el('br'), pw),
      el('div', { class: 'row', style: 'margin-top:12px' }, el('button', { type: 'submit' }, 'Sign in'), el('a', { href: '#/register' }, 'Create an account'))),
    el('div', { class: 'card demo', style: 'max-width:420px;margin:12px auto' }, el('h3', {}, 'Demo accounts'),
      el('p', { class: 'muted' }, 'Password for all demo accounts: Demo@1234'),
      DEMO.map(([label, user]) => el('button', { class: 'ghost', type: 'button', onclick: () => { email.value = user + '@demo.loopback.test'; go(null, 'Demo@1234'); } }, label))));
}

async function signIn(emailValue, password) {
  const res = await api('POST', '/auth/login', { email: emailValue, password });
  state.token = res.token; state.user = res.user; store('lb_token', res.token);
  await refreshBell();
  location.hash = defaultRoute(); await route();
}
const defaultRoute = () => (NAV[state.user.role] || [['#/inbox']])[0][0];

function pageRegister(main) {
  const role = el('select', {}, ['DONOR', 'NGO', 'VOLUNTEER'].map((r) => el('option', { value: r }, word(r))));
  const areaOpts = () => state.areas.map((a) => el('option', { value: a.id }, a.name + ' (' + a.zone + ')'));
  const f = {};
  const input = (name, label, type, req) => { f[name] = el('input', { type: type || 'text', required: req !== false }); return el('label', {}, label, el('br'), f[name]); };
  f.homeAreaId = el('select', {}, areaOpts()); f.vehicleType = el('select', {}, ['BIKE', 'CAR', 'VAN', 'NONE'].map((v) => el('option', { value: v }, v)));
  f.serviceAreaIds = el('select', { multiple: true, size: 5 }, areaOpts());
  const ngoBox = el('div', {}, input('orgName', 'Organisation name'), input('registrationNo', 'Registration number', 'text', false), input('address', 'Address'), input('contactPerson', 'Contact person'),
    el('label', {}, 'Areas you serve (hold Ctrl to pick several)', el('br'), f.serviceAreaIds));
  const volBox = el('div', {}, el('label', {}, 'Vehicle', el('br'), f.vehicleType), input('capacityItems', 'Items you can carry', 'number'));
  const homeBox = el('label', {}, 'Your area', el('br'), f.homeAreaId);
  const show = () => { ngoBox.style.display = role.value === 'NGO' ? '' : 'none'; volBox.style.display = role.value === 'VOLUNTEER' ? '' : 'none'; homeBox.style.display = role.value === 'DONOR' ? 'none' : ''; };
  role.addEventListener('change', show);
  const form = el('form', { class: 'card', style: 'max-width:480px;margin:auto', onsubmit: async (e) => {
    e.preventDefault();
    const body = { role: role.value, email: f.email.value, password: f.password.value, fullName: f.fullName.value, phone: f.phone.value };
    if (role.value !== 'DONOR') body.homeAreaId = Number(f.homeAreaId.value);
    if (role.value === 'NGO') Object.assign(body, { orgName: f.orgName.value, registrationNo: f.registrationNo.value || null, address: f.address.value, contactPerson: f.contactPerson.value, serviceAreaIds: [...f.serviceAreaIds.selectedOptions].map((o) => Number(o.value)) });
    if (role.value === 'VOLUNTEER') Object.assign(body, { vehicleType: f.vehicleType.value, capacityItems: Number(f.capacityItems.value) });
    try { const r = await api('POST', '/auth/register', body); toast(r.message || 'Registered. An administrator must approve NGO and volunteer accounts before you can sign in.'); location.hash = '#/login'; }
    catch (er) { toast(er.message, true); }
  } }, el('h2', {}, 'Create an account'), el('label', {}, 'I am a', el('br'), role),
  input('fullName', 'Full name'), input('email', 'Email', 'email'), input('password', 'Password (at least 8 characters)', 'password'), input('phone', 'Phone', 'text', false),
  homeBox, ngoBox, volBox, el('div', { class: 'row', style: 'margin-top:12px' }, el('button', { type: 'submit' }, 'Register'), el('a', { href: '#/login' }, 'Back to sign in')));
  show(); main.append(form);
}

// ---------- shared: inbox ----------
async function pageInbox(main) {
  const list = await api('GET', '/notifications');
  main.append(el('div', { class: 'row spread' }, el('h1', {}, 'Inbox'), el('button', { class: 'ghost', onclick: () => act(() => api('POST', '/notifications/read-all')) }, 'Mark all read')));
  if (!list.length) main.append(el('p', { class: 'muted' }, 'No notifications yet.'));
  for (const n of list) main.append(el('div', { class: 'card', style: n.read ? 'opacity:.7' : '' }, el('div', { class: 'row spread' }, el('strong', {}, n.title), el('span', { class: 'muted' }, fmt(n.createdAt))), el('div', {}, n.message)));
}

// ---------- donor ----------
async function pageDonorList(main) {
  const list = await api('GET', '/donations/mine');
  main.append(el('div', { class: 'row spread' }, el('h1', {}, 'My donations'), el('a', { class: 'btn', href: '#/donor/new', style: 'text-decoration:none' }, 'Donate items')));
  if (!list.length) main.append(el('p', { class: 'muted' }, 'You have not donated anything yet.'));
  main.append(el('div', { class: 'grid' }, list.map((d) => el('div', { class: 'card' },
    el('div', { class: 'row spread' }, el('h3', {}, d.itemName), badge(d.status)), el('div', { class: 'muted' }, d.categoryName + ' · ' + d.areaName), qtyBar(d),
    el('a', { href: '#/donation/' + d.id }, 'Open')))));
}

function pageDonorNew(main) {
  const now = new Date(); now.setDate(now.getDate() + 1); now.setHours(15, 0, 0, 0);
  const local = (d) => new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
  const end = new Date(now.getTime() + 2 * 3600000);
  const f = {
    category: el('select', {}, state.categories.map((c) => el('option', { value: c.id }, c.name))), area: el('select', {}, state.areas.map((a) => el('option', { value: a.id }, a.name))),
    name: el('input', { required: true, maxlength: 150 }), desc: el('textarea', { rows: 2 }), cond: el('select', {}, ['NEW', 'LIKE_NEW', 'GOOD', 'FAIR'].map((c) => el('option', { value: c }, word(c)))),
    qty: el('input', { type: 'number', min: 1, required: true, value: 10 }), split: el('input', { type: 'checkbox' }), addr: el('input', { required: true, maxlength: 255 }), handling: el('input', { maxlength: 2000 }),
  };
  const slots = el('div', {});
  const addSlot = (s, e) => slots.append(el('div', { class: 'row', 'data-slot': '1' }, el('input', { type: 'datetime-local', value: local(s), required: true }), 'to', el('input', { type: 'datetime-local', value: local(e), required: true })));
  addSlot(now, end);
  main.append(el('h1', {}, 'Donate items'), el('form', { class: 'card', onsubmit: async (e) => {
    e.preventDefault();
    const body = { categoryId: Number(f.category.value), itemName: f.name.value, description: f.desc.value, condition: f.cond.value, totalQuantity: Number(f.qty.value), allowSplit: f.split.checked,
      areaId: Number(f.area.value), pickupAddress: f.addr.value, handlingInstructions: f.handling.value,
      slots: [...slots.querySelectorAll('[data-slot]')].map((r) => { const i = r.querySelectorAll('input'); return { start: i[0].value + ':00', end: i[1].value + ':00' }; }) };
    try { const r = await api('POST', '/donations', body); toast('Donation created'); location.hash = '#/donation/' + (r.donationId || r.id); } catch (er) { toast(er.message, true); }
  } },
  el('label', {}, 'Item name', el('br'), f.name), el('label', {}, 'Category', el('br'), f.category), el('label', {}, 'Condition', el('br'), f.cond),
  el('label', {}, 'Quantity', el('br'), f.qty), el('label', {}, 'Description', el('br'), f.desc),
  el('label', {}, 'Area', el('br'), f.area), el('label', {}, 'Pickup address (shown only after you accept a request)', el('br'), f.addr), el('label', {}, 'Handling instructions', el('br'), f.handling),
  el('label', { class: 'inline', style: 'margin-top:10px' }, f.split, 'Allow this donation to be shared between several organisations'),
  el('h3', { style: 'margin-top:14px' }, 'Pickup times you can offer'), slots,
  el('button', { type: 'button', class: 'ghost', style: 'margin-top:6px', onclick: () => { const s = new Date(now.getTime() + 86400000); addSlot(s, new Date(s.getTime() + 2 * 3600000)); } }, '+ Add another time'),
  el('div', { style: 'margin-top:14px' }, el('button', { type: 'submit' }, 'Create donation'))));
}

function explainRanking(json) {
  let r; try { r = JSON.parse(json); } catch (e) { return null; }
  const box = el('div', { class: 'explain' }, el('div', {}, el('strong', {}, 'Decision: '), r.decision),
    el('div', { class: 'muted' }, 'Rules: ' + r.rules + '. Quantity to place: ' + r.quantityToPlace + ' · source: ' + word(r.source) + ' · donor allows split: ' + (r.donorAllowsSplit ? 'yes' : 'no')));
  if ((r.excluded || []).length) box.append(el('div', { class: 'muted' }, 'Not offered: ' + r.excluded.map((x) => 'org #' + x.ngoId + ' (' + x.reason + ')').join('; ')));
  if ((r.candidates || []).length) box.append(el('ol', {}, r.candidates.map((c) => el('li', {}, el('strong', {}, c.organisation + ' — ' + c.total + '/100'), ' (needs ' + c.needsQuantity + '): ' + c.explanation))));
  else box.append(el('div', {}, 'No organisation currently needs this kind of item.'));
  return box;
}

function recoverySection(cases, isDonor, planRows) {
  if (!cases.length) return null;
  const sec = el('div', {}, el('h2', {}, 'Recovery'), el('p', { class: 'muted' }, 'When a pickup fails, the stock is released, the donation stays active, and the matching engine looks for another organisation. Nothing changes until you approve a proposal.'));
  for (const v of cases) {
    const c = v.recoveryCase;
    sec.append(el('div', { class: 'card' }, el('div', { class: 'row spread' }, el('strong', {}, 'Case #' + c.id + ' · ' + word(c.reason) + ' · ' + c.quantityReleased + ' items'), badge(c.status)),
      v.attempts.map((a) => el('div', { style: 'margin-top:8px' }, el('div', { class: 'row' }, el('strong', {}, 'Attempt ' + a.attemptNo), badge(a.outcome),
        el('span', { class: 'muted' }, word(a.triggeredBy) + ' · ' + a.candidatesEvaluated + ' candidates · ' + fmt(a.attemptedAt))), a.rankingDetails ? explainRanking(a.rankingDetails) : null))));
  }
  return sec;
}

async function pageDonation(main, id) {
  const [det, tl] = await Promise.all([api('GET', '/donations/' + id), api('GET', '/donations/' + id + '/timeline').catch(() => [])]);
  const role = state.user.role; const d = det.donation; const isDonor = role === 'DONOR';
  const cases = (isDonor || role === 'ADMIN') ? await api('GET', '/donations/' + id + '/recovery').catch(() => []) : [];
  main.append(el('p', {}, el('a', { href: isDonor ? '#/donor/donations' : '#/admin/donations' }, '← Back')),
    el('div', { class: 'card' }, el('div', { class: 'row spread' }, el('h1', { style: 'margin:0' }, d.itemName), badge(d.status)),
      el('div', { class: 'muted' }, d.categoryName + ' · ' + d.areaName + ' (' + d.zone + ') · ' + word(d.condition) + ' · ' + (d.allowSplit ? 'may be shared between organisations' : 'one organisation only')),
      d.description ? el('p', {}, d.description) : null, d.pickupAddress ? el('p', {}, el('strong', {}, 'Pickup address: '), d.pickupAddress) : null, qtyBar(d)));
  main.append(el('h2', {}, 'Pickup times'), el('ul', { class: 'plain' }, det.slots.map((s) => el('li', {}, fmt(s.start) + ' – ' + fmt(s.end)))));
  if (isDonor && !['FULLY_DISTRIBUTED', 'WITHDRAWN'].includes(d.status)) {
    main.append(el('div', { class: 'row' },
      el('button', { class: 'ghost', onclick: async () => { const v = await askForm('Add a pickup time', [{ name: 's', label: 'From', type: 'datetime-local' }, { name: 'e', label: 'To', type: 'datetime-local' }]); if (v) act(() => api('POST', '/donations/' + id + '/slots', { start: v.s + ':00', end: v.e + ':00' }), 'Pickup time added'); } }, 'Add pickup time'),
      ['AVAILABLE', 'REQUESTED', 'RECOVERY_PENDING'].includes(d.status) ? el('button', { class: 'danger', onclick: () => { if (confirm('Withdraw this donation?')) act(() => api('POST', '/donations/' + id + '/withdraw'), 'Donation withdrawn'); } }, 'Withdraw') : null));
  }
  // requests
  const pend = det.requests.filter((r) => r.status === 'PENDING' && r.origin === 'NGO_REQUEST');
  const picks = {};
  main.append(el('h2', {}, 'Requests'), table(['Organisation', 'Quantity', 'Origin', 'Status', 'Expires', ''], det.requests.map((r) => [r.ngoName, r.quantity, word(r.origin), badge(r.status), r.status === 'PENDING' ? fmt(r.expiresAt) : '',
    el('div', { class: 'row' },
      isDonor && r.status === 'PENDING' && r.origin === 'NGO_REQUEST' ? [el('label', { class: 'inline' }, (picks[r.id] = el('input', { type: 'checkbox' })), 'select'), el('button', { class: 'ghost', onclick: () => act(() => api('POST', '/requests/' + r.id + '/reject', { reason: '' }), 'Request declined') }, 'Decline')] : null,
      (isDonor || role === 'ADMIN') && r.status === 'ACCEPTED' ? el('button', { class: 'danger', onclick: async () => { const v = await askForm('Report failed collection', [{ name: 'reason', label: 'What happened?', required: false }], 'Report'); if (v) act(() => api('POST', '/requests/' + r.id + '/collection-failed', { reason: v.reason }), 'Recorded. Recovery has started.'); } }, 'Collection failed') : null)])));
  if (isDonor && pend.length) {
    const slot = el('select', {}, det.slots.map((s) => el('option', { value: s.id }, fmt(s.start))));
    const cons = el('input', { type: 'checkbox' });
    main.append(el('div', { class: 'card' }, el('h3', {}, 'Accept the selected requests'), el('div', { class: 'row' }, el('label', { class: 'inline' }, 'Pickup time', slot),
      el('label', { class: 'inline' }, cons, 'one volunteer collects and delivers to all'),
      el('button', { onclick: () => { const ids = pend.filter((r) => picks[r.id].checked).map((r) => r.id); if (!ids.length) return toast('Select at least one request', true); act(() => api('POST', '/donations/' + id + '/accept', { requestIds: ids, slotId: Number(slot.value), consolidate: cons.checked }), 'Accepted'); } }, 'Accept'))));
  }
  // plans
  main.append(el('h2', {}, 'Pickup plans'), table(['Plan', 'Type', 'Status', 'When', 'Items', 'Volunteer', ''], det.plans.map((p) => [
    '#' + p.planId, word(p.planType) + (p.pickupSource === 'VOLUNTEER_CUSTODY' ? ' (volunteer holds items)' : ''), badge(p.status), p.slotStart ? fmt(p.slotStart) : '—', p.totalRequested, p.volunteerName || '—',
    el('div', { class: 'row' },
      isDonor && p.status === 'PROPOSED' ? [el('button', { onclick: () => act(() => api('POST', '/recovery/plans/' + p.planId + '/approve'), 'Plan approved') }, 'Approve'), el('button', { class: 'danger', onclick: () => act(() => api('POST', '/recovery/plans/' + p.planId + '/decline', { reason: '' }), 'Plan declined') }, 'Decline')] : null,
      isDonor && p.planType === 'DIRECT' && p.status === 'APPROVED' ? el('button', { onclick: async () => { const v = await askForm('Items handed over', [{ name: 'q', label: 'How many items did you hand over?', type: 'number', min: 1 }]); if (v) act(() => api('POST', '/plans/' + p.planId + '/handover', { quantity: Number(v.q) }), 'Recorded. The organisation must confirm receipt.'); } }, 'I handed over') : null,
      isDonor && p.planType === 'VOLUNTEER_CONSOLIDATED' && p.status === 'COLLECTED' ? el('button', { class: 'ghost', onclick: () => act(() => api('POST', '/plans/' + p.planId + '/donor-confirm'), 'Confirmed') }, 'Confirm pickup') : null)])));
  if (isDonor && det.plans.some((p) => p.status === 'PROPOSED')) main.append(el('div', { class: 'notice' }, 'A proposed plan can be approved only after every organisation in it has agreed. Nothing changes about your pickup until you approve.'));
  const rec = recoverySection(cases, isDonor, det.plans); if (rec) main.append(rec);
  main.append(el('h2', {}, 'History'), table(['When', 'Event', 'By', 'Change', 'Qty'], tl.map((e) => [fmt(e.occurredAt), word(e.type), e.actorName || 'system', e.fromStatus || e.toStatus ? word(e.fromStatus) + ' → ' + word(e.toStatus) : '', e.quantity ?? ''])));
}

// ---------- NGO ----------
async function pageNgoBrowse(main) {
  const cat = el('select', {}, el('option', { value: '' }, 'All categories'), state.categories.map((c) => el('option', { value: c.id }, c.name)));
  const area = el('select', {}, el('option', { value: '' }, 'All areas'), state.areas.map((a) => el('option', { value: a.id }, a.name)));
  const results = el('div', {});
  const needs = await api('GET', '/ngo/needs');
  const run = async () => {
    const q = new URLSearchParams(); if (cat.value) q.set('categoryId', cat.value); if (area.value) q.set('areaId', area.value);
    const list = await api('GET', '/donations/browse?' + q); results.textContent = '';
    if (!list.length) results.append(el('p', { class: 'muted' }, 'No open donations match.'));
    results.append(el('div', { class: 'grid' }, list.map((d) => el('div', { class: 'card' }, el('div', { class: 'row spread' }, el('h3', {}, d.itemName), badge(d.status)),
      el('div', { class: 'muted' }, d.categoryName + ' · ' + d.areaName + ' · ' + (d.allowSplit ? 'can be shared' : 'one organisation only')), qtyBar(d),
      el('button', { disabled: d.availableQuantity < 1, onclick: async () => {
        const mine = needs.filter((n) => n.status === 'OPEN' && n.categoryId === d.categoryId && n.remainingQuantity > 0);
        const v = await askForm('Request ' + d.itemName, [{ name: 'q', label: 'Quantity (up to ' + d.availableQuantity + ')', type: 'number', min: 1, max: d.availableQuantity },
          { name: 'n', label: 'Link to one of your needs (optional)', type: 'select', options: [{ value: '', label: '— none —' }, ...mine.map((n) => ({ value: n.id, label: (n.description || 'Need #' + n.id) + ' (' + n.remainingQuantity + ' left)' }))] }], 'Send request');
        if (v) act(() => api('POST', '/donations/' + d.id + '/requests', { quantity: Number(v.q), needId: v.n ? Number(v.n) : null }), 'Request sent');
      } }, 'Request')))));
  };
  cat.addEventListener('change', run); area.addEventListener('change', run);
  main.append(el('h1', {}, 'Browse donations'), el('div', { class: 'row' }, cat, area), results); await run();
}

async function pageNgoRequests(main) {
  const list = await api('GET', '/requests/mine');
  main.append(el('h1', {}, 'My requests'), table(['Item', 'Quantity', 'Origin', 'Status', 'Requested', ''], list.map((r) => [r.itemName, r.quantity, word(r.origin), badge(r.status), fmt(r.requestedAt),
    el('div', { class: 'row' },
      r.status === 'PENDING' && r.origin === 'NGO_REQUEST' ? el('button', { class: 'ghost', onclick: () => act(() => api('POST', '/requests/' + r.id + '/cancel'), 'Cancelled') }, 'Cancel') : null,
      r.status === 'ACCEPTED' ? [el('button', { class: 'ghost', onclick: async () => { const d = await api('GET', '/donations/' + r.donationId); const p = d.donation; const plans = r.planId ? await api('GET', '/plans/' + r.planId).catch(() => null) : null; alert('Pickup address: ' + (p.pickupAddress || 'shown for direct pickups only') + (plans && plans.slotStart ? '\nTime: ' + fmt(plans.slotStart) + ' – ' + fmt(plans.slotEnd) : '') + '\nPlan type: ' + (plans ? word(plans.planType) : '')); } }, 'Pickup details'),
        el('button', { class: 'danger', onclick: async () => { const v = await askForm('We cannot collect / receive this', [{ name: 'reason', label: 'Reason', required: false }], 'Report'); if (v) act(() => api('POST', '/requests/' + r.id + '/collection-failed', { reason: v.reason }), 'Recorded. The donation will be re-matched.'); } }, "Can't collect")] : null)])));
}

async function pageNgoOffers(main) {
  const list = await api('GET', '/recovery/offers');
  main.append(el('h1', {}, 'Recovery offers'), el('p', { class: 'muted' }, 'These are donations that lost their first recipient and were matched to your needs. Agree or decline. The donor must also approve the plan.'));
  if (!list.length) main.append(el('p', { class: 'muted' }, 'No offers waiting for you.'));
  for (const r of list) main.append(el('div', { class: 'card' }, el('div', { class: 'row spread' }, el('strong', {}, r.quantity + ' × ' + r.itemName), el('span', { class: 'muted' }, 'answer before ' + fmt(r.expiresAt))),
    el('div', { class: 'row', style: 'margin-top:8px' }, el('button', { onclick: () => act(() => api('POST', '/recovery/offers/' + r.id + '/agree'), 'You agreed. Waiting for the donor.') }, 'Agree'),
      el('button', { class: 'danger', onclick: () => act(() => api('POST', '/recovery/offers/' + r.id + '/decline', { reason: '' }), 'Declined') }, 'Decline'))));
}

async function pageNgoDeliveries(main) {
  const list = await api('GET', '/deliveries/mine');
  main.append(el('h1', {}, 'Deliveries'), el('p', { class: 'muted' }, 'Confirm how many items you really received. If it differs from what was handed over, an administrator reviews it.'));
  main.append(table(['Item', 'Agreed', 'Handed over', 'Received', 'Status', ''], list.map((r) => [r.itemName, r.agreedQuantity, r.handedOverQty, r.receivedQty ?? '', badge(r.status),
    r.status === 'AWAITING_NGO_CONFIRMATION' ? el('button', { onclick: async () => { const v = await askForm('Confirm receipt', [{ name: 'q', label: 'Items you actually received', type: 'number', min: 1, value: r.handedOverQty }]); if (v) act(() => api('POST', '/deliveries/' + r.recordId + '/confirm', { quantity: Number(v.q) }), 'Thank you. Recorded.'); } }, 'Confirm') : ''])));
}

async function pageNgoNeeds(main) {
  const list = await api('GET', '/ngo/needs'); const cats = Object.fromEntries(state.categories.map((c) => [c.id, c.name]));
  main.append(el('div', { class: 'row spread' }, el('h1', {}, 'Our needs'), el('button', { onclick: async () => {
    const t = new Date(); t.setDate(t.getDate() + 30);
    const v = await askForm('Post a need', [{ name: 'c', label: 'Category', type: 'select', options: state.categories.map((c) => ({ value: c.id, label: c.name })) }, { name: 'd', label: 'Description', required: false },
      { name: 'q', label: 'Quantity needed', type: 'number', min: 1 }, { name: 'u', label: 'Urgency', type: 'select', options: ['HIGH', 'MEDIUM', 'LOW'].map((x) => ({ value: x, label: x })) }, { name: 'b', label: 'Needed by', type: 'date', value: t.toISOString().slice(0, 10) }], 'Post');
    if (v) act(() => api('POST', '/ngo/needs', { categoryId: Number(v.c), description: v.d, quantityNeeded: Number(v.q), urgency: v.u, neededBy: v.b }), 'Need posted. Waiting recovery cases were re-checked.');
  } }, 'Post a need')), table(['Category', 'Description', 'Needed', 'Covered', 'Urgency', 'By', 'Status', ''], list.map((n) => [cats[n.categoryId], n.description || '', n.quantityNeeded, n.committedQuantity, badge(n.urgency), n.neededBy, badge(n.status),
    n.status === 'OPEN' ? el('button', { class: 'ghost', onclick: () => act(() => api('POST', '/ngo/needs/' + n.id + '/close'), 'Closed') }, 'Close') : ''])));
}

// ---------- volunteer ----------
async function pageVolOpen(main) {
  const list = await api('GET', '/plans/open');
  main.append(el('h1', {}, 'Open pickups'), table(['Plan', 'Item', 'Type', 'Area', 'Items', 'Deadline', ''], list.map((p) => ['#' + p.planId, p.itemName, word(p.planType), p.areaName, p.totalRequested, fmt(p.collectionDeadline),
    el('button', { onclick: () => act(() => api('POST', '/plans/' + p.planId + '/claim'), 'Pickup claimed') }, 'Claim')])));
}

async function pageVolTasks(main) {
  const list = await api('GET', '/plans/mine'); main.append(el('h1', {}, 'My tasks'));
  if (!list.length) main.append(el('p', { class: 'muted' }, 'No tasks. Claim one from Open pickups.'));
  for (const p of list) {
    const reqs = await api('GET', '/plans/' + p.planId + '/requests').catch(() => []);
    main.append(el('div', { class: 'card' }, el('div', { class: 'row spread' }, el('h3', {}, p.itemName + ' · ' + word(p.planType)), badge(p.status)),
      el('div', {}, p.pickupSource === 'VOLUNTEER_CUSTODY' ? 'You already hold these items.' : 'Collect from: ' + (p.pickupAddress || '') + ' (' + p.areaName + ') · ' + fmt(p.slotStart) + ' – ' + fmt(p.slotEnd)),
      el('div', { class: 'row', style: 'margin:8px 0' },
        p.status === 'APPROVED' && !p.collectedAt ? [el('button', { onclick: async () => { const v = await askForm('Items collected', [{ name: 'q', label: 'How many items did you collect?', type: 'number', min: 1, max: p.totalRequested }]); if (v) act(() => api('POST', '/plans/' + p.planId + '/pickup', { quantity: Number(v.q) }), 'Pickup recorded'); } }, 'I collected the items'),
          el('button', { class: 'ghost', onclick: () => act(() => api('POST', '/plans/' + p.planId + '/release'), 'Task released') }, 'Give back')] : null),
      table(['Deliver to', 'Quantity', 'Status', ''], reqs.map((r) => [r.ngoName, r.quantity, badge(r.status), el('div', { class: 'row' },
        p.status === 'COLLECTED' && r.status === 'ACCEPTED' ? el('button', { onclick: async () => { const v = await askForm('Handed over to ' + r.ngoName, [{ name: 'q', label: 'Items handed over', type: 'number', min: 1, max: r.quantity, value: r.quantity }]); if (v) act(() => api('POST', '/requests/' + r.id + '/handover', { quantity: Number(v.q) }), 'Recorded. The organisation must confirm.'); } }, 'Handed over') : null,
        r.status === 'ACCEPTED' ? el('button', { class: 'danger', onclick: async () => { const v = await askForm('Delivery failed', [{ name: 'reason', label: 'What happened?', required: false }], 'Report'); if (v) act(() => api('POST', '/requests/' + r.id + '/collection-failed', { reason: v.reason }), 'Recorded. Recovery has started.'); } }, 'Failed') : null)]))));
  }
}

// ---------- admin ----------
async function pageAdminOverview(main) {
  const [don, rec, acc] = await Promise.all([api('GET', '/donations'), api('GET', '/admin/recovery'), api('GET', '/admin/accounts?status=PENDING')]);
  const count = (s) => don.filter((d) => d.status === s).length;
  main.append(el('h1', {}, 'Overview'), el('div', { class: 'grid' },
    [['Donations', don.length], ['Available', count('AVAILABLE')], ['In recovery', count('RECOVERY_PENDING')], ['Fully distributed', count('FULLY_DISTRIBUTED')], ['Open recovery cases', rec.length], ['Accounts waiting', acc.length]]
      .map(([l, n]) => el('div', { class: 'card' }, el('div', { class: 'muted' }, l), el('div', { style: 'font-size:28px;font-weight:700' }, n)))));
}

async function pageAdminApprovals(main) {
  const pend = await api('GET', '/admin/accounts?status=PENDING'); const act2 = await api('GET', '/admin/accounts?status=ACTIVE');
  const btn = (u, a, label, cls) => el('button', { class: cls || '', onclick: () => act(() => api('POST', '/admin/accounts/' + u.userId + '/' + a), label + ' done') }, label);
  main.append(el('h1', {}, 'Accounts waiting for approval'), table(['Name', 'Role', 'Organisation', 'Email', ''], pend.map((u) => [u.fullName, word(u.role), u.organisation || '', u.email, el('div', { class: 'row' }, btn(u, 'approve', 'Approve'), btn(u, 'reject', 'Reject', 'danger'))])),
    el('h2', {}, 'Active accounts'), table(['Name', 'Role', 'Email', ''], act2.map((u) => [u.fullName, word(u.role), u.email, u.demo ? el('span', { class: 'muted' }, 'demo') : btn(u, 'suspend', 'Suspend', 'danger')])));
}

async function pageAdminDonations(main) {
  const list = await api('GET', '/donations');
  main.append(el('h1', {}, 'All donations'), table(['Item', 'Donor', 'Status', 'Quantity', ''], list.map((d) => [d.itemName, d.donorName, badge(d.status), d.availableQuantity + ' available of ' + d.totalQuantity, el('a', { href: '#/donation/' + d.id }, 'Open')])));
}

async function pageAdminRecovery(main) {
  const cases = await api('GET', '/admin/recovery');
  main.append(el('div', { class: 'row spread' }, el('h1', {}, 'Recovery cases'), el('button', { onclick: async () => { try { const r = await api('POST', '/admin/recovery/run'); toast('Run complete: ' + r.expiredRequests + ' expired, ' + r.failedPlans + ' plans failed, ' + r.cancelledProposals + ' proposals cancelled, ' + r.attempts + ' attempts'); await route(); } catch (e) { toast(e.message, true); } } }, 'Run recovery now')),
    el('p', { class: 'muted' }, 'The background scheduler does this every minute. This button runs it immediately and ignores the one-hour wait between attempts.'));
  if (!cases.length) main.append(el('p', { class: 'muted' }, 'No unfinished cases.'));
  for (const v of cases) {
    const c = v.recoveryCase;
    main.append(el('div', { class: 'card' }, el('div', { class: 'row spread' }, el('strong', {}, 'Case #' + c.id + ' · donation #' + c.donationId + ' · ' + word(c.reason) + ' · ' + c.quantityReleased + ' items'), badge(c.status)),
      el('div', { class: 'row', style: 'margin:6px 0' }, el('a', { href: '#/donation/' + c.donationId }, 'Open donation'),
        c.status === 'OPEN' ? el('button', { class: 'ghost', onclick: () => act(() => api('POST', '/admin/recovery/cases/' + c.id + '/attempt'), 'Attempt finished') }, 'Try matching now') : null),
      v.attempts.slice(-1).map((a) => el('div', {}, el('span', { class: 'muted' }, 'Latest attempt ' + a.attemptNo + ': '), badge(a.outcome), a.rankingDetails ? explainRanking(a.rankingDetails) : null))));
  }
}

async function pageAdminDisputes(main) {
  const list = await api('GET', '/admin/disputes?openOnly=false');
  main.append(el('h1', {}, 'Delivery disputes'), table(['Item', 'Organisation', 'Handed over', 'Received', 'Status', ''], list.map((d) => [d.itemName, d.ngoName, d.handedOverQtySeen, d.receivedQtySeen, badge(d.status), d.status === 'OPEN' ?
    el('button', { onclick: async () => { const v = await askForm('Settle the quantity', [{ name: 'q', label: 'Final quantity', type: 'number', min: 1, value: d.receivedQtySeen }, { name: 'n', label: 'Note', required: false }]); if (v) act(() => api('POST', '/admin/disputes/' + d.recordId + '/resolve', { finalQuantity: Number(v.q), note: v.n }), 'Settled'); } }, 'Resolve') : (d.resolvedQty ?? '')])));
}

async function pageAdminPlans(main) {
  const list = await api('GET', '/plans/open');
  main.append(el('h1', {}, 'Pickups waiting for a volunteer'), el('p', { class: 'muted' }, 'Demo volunteer ids: 1 = Arun (carries 60), 2 = Divya (carries 25).'),
    table(['Plan', 'Item', 'Type', 'Items', 'Deadline', ''], list.map((p) => ['#' + p.planId, p.itemName, word(p.planType), p.totalRequested, fmt(p.collectionDeadline),
      el('button', { onclick: async () => { const v = await askForm('Assign a volunteer', [{ name: 'v', label: 'Volunteer id', type: 'number', min: 1 }]); if (v) act(() => api('POST', '/plans/' + p.planId + '/assign', { volunteerId: Number(v.v) }), 'Assigned'); } }, 'Assign')])));
}

// ---------- router ----------
const ROUTES = [
  [/^#\/login/, pageLogin, false], [/^#\/register/, pageRegister, false], [/^#\/inbox/, pageInbox, true],
  [/^#\/donor\/donations/, pageDonorList, true], [/^#\/donor\/new/, pageDonorNew, true], [/^#\/donation\/(\d+)/, pageDonation, true],
  [/^#\/ngo\/browse/, pageNgoBrowse, true], [/^#\/ngo\/requests/, pageNgoRequests, true], [/^#\/ngo\/offers/, pageNgoOffers, true],
  [/^#\/ngo\/deliveries/, pageNgoDeliveries, true], [/^#\/ngo\/needs/, pageNgoNeeds, true],
  [/^#\/volunteer\/open/, pageVolOpen, true], [/^#\/volunteer\/tasks/, pageVolTasks, true],
  [/^#\/admin\/overview/, pageAdminOverview, true], [/^#\/admin\/approvals/, pageAdminApprovals, true], [/^#\/admin\/donations/, pageAdminDonations, true],
  [/^#\/admin\/recovery/, pageAdminRecovery, true], [/^#\/admin\/disputes/, pageAdminDisputes, true], [/^#\/admin\/plans/, pageAdminPlans, true],
];

let routing = 0;
async function route() {
  const ticket = ++routing; const main = $('#main');
  const hash = location.hash || '#/';
  renderChrome();
  if (!state.user && !/^#\/(login|register)/.test(hash)) { location.hash = '#/login'; return; }
  if (state.user && (hash === '#/' || /^#\/(login|register)/.test(hash))) { location.hash = defaultRoute(); return; }
  const next = el('div', {});
  try {
    const hit = ROUTES.map(([re, fn]) => [hash.match(re), fn]).find(([m]) => m);
    if (!hit) { next.append(el('p', {}, 'Page not found.')); }
    else await hit[1](next, hit[0][1]);
  } catch (e) { next.append(el('div', { class: 'card err' }, e.message)); }
  if (ticket !== routing) return;
  main.textContent = ''; main.append(next); renderChrome(); window.scrollTo(0, 0);
}

async function start() {
  try { [state.areas, state.categories] = await Promise.all([api('GET', '/reference/areas'), api('GET', '/reference/categories')]); } catch (e) { /* shown by pages */ }
  const t = load('lb_token');
  if (t) { state.token = t; try { state.user = await api('GET', '/me'); await refreshBell(); } catch (e) { state.token = null; store('lb_token', null); } }
  window.addEventListener('hashchange', route); await route();
}
start();
