// MyBook web app: plain ES modules, no build step. All user data is rendered with textContent (no innerHTML).
import * as fb from './fb.js';
import { PALETTE } from './defaults.js';

const state = { user: null, profile: null, master: false, month: null };

// ---------- helpers ----------
function h(tag, props, ...children) {
  const el = document.createElement(tag);
  const late = {};
  for (const [k, v] of Object.entries(props || {})) {
    if (v === undefined || v === null || v === false) continue;
    if (k.startsWith('on')) el.addEventListener(k.slice(2), v);
    else if (k === 'value' || k === 'checked' || k === 'selected') late[k] = v;
    else if (k === 'class') el.className = v;
    else if (k === 'style') el.style.cssText = v; // CSP style-src 'self' blocks style attributes, not CSSOM
    else el.setAttribute(k, v === true ? '' : v);
  }
  for (const c of children.flat()) {
    if (c === undefined || c === null || c === false) continue;
    el.append(c instanceof Node ? c : document.createTextNode(String(c)));
  }
  Object.assign(el, late); // after children so <select> keeps its value
  return el;
}

function withToggle(input) {
  const btn = h('button', {
    type: 'button', 'aria-label': 'Show password',
    onclick: () => {
      const show = input.type === 'password';
      input.type = show ? 'text' : 'password';
      btn.textContent = show ? 'Hide' : 'Show';
      btn.setAttribute('aria-label', show ? 'Hide password' : 'Show password');
      input.focus();
    },
  }, 'Show');
  return h('span', { class: 'pw' }, input, btn);
}

let fieldSeq = 0;
function field(label, input, wide) {
  const cls = wide ? 'field wide' : 'field';
  if (input.type !== 'password') return h('label', { class: cls }, h('span', {}, label), input);
  input.id ||= `pw${++fieldSeq}`;
  return h('div', { class: cls }, h('label', { for: input.id }, label), withToggle(input));
}

const brand = (href) => h(href ? 'a' : 'div', { href, class: 'brand' },
  h('img', { src: '/logo.svg', alt: '', width: '32', height: '32' }),
  h('span', { class: 'brand-text' }, h('b', {}, 'MyBook'), h('small', {}, 'Track. Save. Grow.')));

let toastTimer;
function toast(text, error) {
  const el = document.getElementById('toast');
  el.textContent = text;
  el.className = error ? 'show error' : 'show';
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { el.className = ''; }, error ? 6000 : 3000);
}

/** Runs an action with a disabled button, shows errors, re-renders on success. */
async function act(button, fn, okMsg) {
  if (button) button.disabled = true;
  try {
    await fn();
    if (okMsg) toast(okMsg);
    await route();
  } catch (e) {
    toast(e.message, true);
    if (button) button.disabled = false;
  }
}

const money = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' });
const fmt = (paise) => money.format((paise || 0) / 100);
const toRupees = (paise) => (paise ? (paise / 100).toFixed(2).replace(/\.00$/, '') : '');

/** "1,234.5" -> 123450 paise, without floating point. */
function parseAmount(text, optional) {
  const v = String(text).trim().replace(/,/g, '');
  if (!v) {
    if (optional) return 0;
    throw new Error('Enter an amount');
  }
  if (!/^\d{1,10}(\.\d{1,2})?$/.test(v)) throw new Error('Enter a valid amount in ₹');
  const [r, p = ''] = v.split('.');
  return Number(r) * 100 + Number((p + '00').slice(0, 2));
}

function parseDays(text) {
  const n = Number(text);
  if (!Number.isInteger(n) || n < 0 || n > 365) throw new Error('Days before must be 0 to 365');
  return n;
}

const pad = (n) => String(n).padStart(2, '0');
const iso = (d) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
const today = () => iso(new Date());
const utc = (s) => { const [y, m, d] = s.split('-').map(Number); return Date.UTC(y, m - 1, d); };
const daysUntil = (s) => Math.round((utc(s) - utc(today())) / 86400000);
const showDate = (s) => new Date(utc(s)).toLocaleDateString('en-IN', { day: '2-digit', month: 'short', year: 'numeric', timeZone: 'UTC' });

/** Next due date for a repeating reminder; month-end dates are clamped (31 Jan -> 28/29 Feb). */
function nextDate(s, repeat) {
  const [y, m, d] = s.split('-').map(Number);
  if (repeat === 'WEEKLY') return iso(new Date(y, m - 1, d + 7));
  const months = { MONTHLY: 1, YEARLY: 12 }[repeat];
  if (!months) return null;
  const first = new Date(y, m - 1 + months, 1);
  const last = new Date(first.getFullYear(), first.getMonth() + 1, 0).getDate();
  return iso(new Date(first.getFullYear(), first.getMonth(), Math.min(d, last)));
}

function dueText(r, renewal) {
  const n = daysUntil(r.dueDate);
  if (n > 0) return `${renewal ? 'Expires' : 'Due'} in ${n} day${n === 1 ? '' : 's'}`;
  if (n === 0) return 'Due today';
  return `${renewal ? 'Expired' : 'Overdue'} ${-n} day${n === -1 ? '' : 's'} ago`;
}

const REPEATS = [['NONE', 'One time'], ['WEEKLY', 'Every week'], ['MONTHLY', 'Every month'], ['YEARLY', 'Every year']];
const roleLabel = { admin: 'Admin', user: 'User', master: 'Master' };

function catOptions(categories, kind, selected) {
  return categories.filter((c) => c.kind === kind)
    .map((c) => h('option', { value: c.id, selected: c.id === selected }, `${c.emoji} ${c.name}`));
}

// ---------- layout ----------
function shell(title, ...content) {
  const page = location.hash.split('/')[1] || 'books';
  const link = (href, label, on) => h('a', { href, class: on ? 'on' : '' }, label);
  const name = state.profile?.name || '';
  const initials = name.split(/\s+/).filter(Boolean).slice(0, 2).map((w) => w[0]).join('').toUpperCase() || '?';
  const top = h('header', { class: 'top' },
    brand('#/books'),
    h('nav', { class: 'links' },
      link('#/books', 'Books', page === 'books' || page === 'book'),
      state.master && link('#/users', 'Users', page === 'users')),
    h('div', { class: 'grow' }),
    h('div', { class: 'user' },
      h('span', { class: 'avatar', 'aria-hidden': 'true' }, initials),
      h('span', { class: 'who' }, h('b', {}, name), h('small', {}, state.master ? 'Master' : 'Member')),
      !state.profile?.mustChangePassword && h('a', { href: '#/password' }, 'Change password'),
      h('button', { class: 'secondary', onclick: () => fb.logOut() }, 'Sign out')));
  document.getElementById('app').replaceChildren(top, h('main', {}, h('div', { class: 'page-head' }, h('h1', {}, title)), ...content));
}

// ---------- login / password ----------
function renderLogin() {
  const login = h('input', { autocomplete: 'username', placeholder: 'Email, mobile number or admin2', required: true });
  const pw = h('input', { type: 'password', autocomplete: 'current-password', required: true });
  const btn = h('button', { type: 'submit' }, 'Sign in');
  const form = h('form', {
    class: 'card stack',
    onsubmit: async (e) => {
      e.preventDefault();
      btn.disabled = true;
      try {
        await fb.signIn(login.value, pw.value);
      } catch (err) {
        toast(err.message, true);
        btn.disabled = false;
      }
    },
  },
  brand(),
  h('h2', {}, 'Sign in'),
  h('p', { class: 'muted' }, 'Use your email or mobile number. Ask your book admin if you have no account.'),
  field('Email or mobile', login), field('Password', pw), btn);
  document.getElementById('app').replaceChildren(h('div', { class: 'auth' }, form));
  login.focus();
}

function renderPassword(forced) {
  const cur = h('input', { type: 'password', autocomplete: 'current-password', required: true });
  const next = h('input', { type: 'password', autocomplete: 'new-password', required: true, minlength: '8' });
  const again = h('input', { type: 'password', autocomplete: 'new-password', required: true });
  const btn = h('button', { type: 'submit' }, 'Change password');
  const form = h('form', {
    class: 'card stack', style: 'max-width:420px',
    onsubmit: (e) => {
      e.preventDefault();
      if (next.value.length < 8) return toast('New password needs at least 8 characters', true);
      if (next.value !== again.value) return toast('New passwords do not match', true);
      if (next.value === cur.value) return toast('Choose a different password', true);
      act(btn, async () => {
        await fb.changePassword(cur.value, next.value);
        state.profile.mustChangePassword = false;
        location.hash = '#/books';
      }, 'Password changed');
    },
  },
  forced && h('p', {}, 'Please set your own password before you continue.'),
  field(forced ? 'Current (temporary) password' : 'Current password', cur),
  field('New password (min 8 characters)', next), field('Repeat new password', again), btn);
  shell('Change password', form);
}

// ---------- books ----------
async function renderBooks() {
  const books = await fb.listBooks(state.user);
  const cards = books.map((b) => {
    const role = state.master ? 'master' : b.members?.[state.user.uid]?.role;
    return h('div', { class: 'card book', onclick: () => { location.hash = `#/book/${b.id}/entries`; } },
      h('h2', {}, b.name),
      h('span', { class: `pill ${role === 'user' ? '' : 'admin'}` }, roleLabel[role] || role),
      h('p', { class: 'muted' }, `${Object.keys(b.members || {}).length} member(s)`));
  });
  const content = [books.length ? h('div', { class: 'grid' }, cards)
    : h('div', { class: 'card' }, state.master ? 'No books yet. Create the first one below.' : 'You are not a member of any book yet. Ask your admin to add you.')];

  if (state.master) {
    const name = h('input', { required: true, maxlength: '60', placeholder: 'Home, Shop, Trip…' });
    const admin = h('input', { placeholder: 'Email or mobile (optional)' });
    const btn = h('button', { type: 'submit' }, 'Create book');
    content.push(h('form', {
      class: 'card row', style: 'margin-top:16px',
      onsubmit: (e) => {
        e.preventDefault();
        act(btn, async () => {
          let first = null;
          if (admin.value.trim()) {
            first = await fb.findLogin(admin.value);
            if (!first) throw new Error('No account for this login. Create it on the Users page first.');
          }
          const id = await fb.createBook(name.value.trim(), first);
          location.hash = `#/book/${id}/members`;
        }, 'Book created');
      },
    }, h('h2', { style: 'width:100%' }, 'New book'), field('Book name', name, true), field('First admin', admin, true), btn));
  }
  shell('My books', ...content);
}

async function renderBook(id, tab) {
  const book = await fb.getBook(id);
  if (!book) return shell('Book not found', h('a', { href: '#/books' }, 'Back to books'));
  const role = state.master ? 'master' : book.members?.[state.user.uid]?.role;
  const admin = role === 'admin' || role === 'master';
  const categories = await fb.listCategories(id);
  const ctx = { id, book, role, admin, categories, catMap: Object.fromEntries(categories.map((c) => [c.id, c])) };

  const tabs = [['entries', 'Entries'], ['reminders', 'Reminders']];
  if (admin) tabs.push(['members', 'Members'], ['categories', 'Categories'], ['settings', 'Settings']);
  if (!tabs.some(([k]) => k === tab)) tab = 'entries';
  const nav = h('div', { class: 'tabs' },
    tabs.map(([k, label]) => h('a', { href: `#/book/${id}/${k}`, class: k === tab ? 'on' : '' }, label)));

  const body = await { entries: entriesTab, reminders: remindersTab, members: membersTab, categories: categoriesTab, settings: settingsTab }[tab](ctx);
  shell(book.name, h('span', { class: 'role' }, `Your role: ${roleLabel[role] || role}`), nav, ...body);
}

// ---------- entries ----------
async function entriesTab(ctx) {
  const month = state.month || today().slice(0, 7);
  const entries = await fb.listEntries(ctx.id, `${month}-01`, `${month}-31`);
  const income = entries.filter((e) => e.type === 'INCOME').reduce((s, e) => s + e.amount, 0);
  const expense = entries.filter((e) => e.type === 'EXPENSE').reduce((s, e) => s + e.amount, 0);

  const monthInput = h('input', { type: 'month', value: month, onchange: () => { state.month = monthInput.value || null; route(); } });

  let editing = null;
  const type = h('select', {}, h('option', { value: 'EXPENSE' }, 'Expense'), h('option', { value: 'INCOME' }, 'Income'));
  const cat = h('select', { required: true });
  const fillCats = (selected) => cat.replaceChildren(...catOptions(ctx.categories, type.value, selected));
  type.addEventListener('change', () => fillCats());
  fillCats();
  const amount = h('input', { inputmode: 'decimal', placeholder: '0.00', required: true, size: '10' });
  const title = h('input', { maxlength: '120', required: true, placeholder: 'What was it?' });
  const date = h('input', { type: 'date', value: today(), required: true });
  const note = h('input', { maxlength: '500', placeholder: 'Optional' });
  // People = names used to split costs (same list as the Android app). New expenses are split equally.
  const people = ctx.book.people || [];
  const personName = Object.fromEntries(people.map((p) => [p.id, p.name]));
  const paidBy = h('select', {}, people.map((p) => h('option', { value: p.id }, p.name)));
  const save = h('button', { type: 'submit' }, 'Add');
  const cancel = h('button', { type: 'button', class: 'secondary', style: 'display:none', onclick: () => reset() }, 'Cancel');
  const reset = () => {
    editing = null; form.reset(); date.value = today(); fillCats();
    save.textContent = 'Add'; cancel.style.display = 'none';
  };
  const form = h('form', {
    class: 'card row',
    onsubmit: (e) => {
      e.preventDefault();
      act(save, async () => {
        const data = {
          type: type.value, categoryId: cat.value, amount: parseAmount(amount.value),
          title: title.value.trim(), date: date.value, note: note.value.trim(),
        };
        if (!data.title) throw new Error('Enter a title');
        if (people.length) data.paidBy = paidBy.value;
        if (!editing) {
          data.createdByName = state.profile.name;
          if (people.length) data.splitWith = data.type === 'EXPENSE' ? people.map((p) => p.id) : [];
        }
        await fb.saveEntry(ctx.id, editing, data);
      }, editing ? 'Entry updated' : 'Entry added');
    },
  }, field('Type', type), field('Category', cat), field('Amount (₹)', amount), field('Title', title, true),
  field('Date', date), people.length > 0 && field('Paid / received by', paidBy), field('Note', note, true), save, cancel);

  const canEdit = (e) => e.type !== 'SETTLEMENT' && (ctx.admin || e.createdBy === state.user.uid);
  const rows = entries.map((e) => {
    const c = ctx.catMap[e.categoryId];
    const settlement = e.type === 'SETTLEMENT';
    const del = h('button', { class: 'link bad', onclick: () => confirm(`Delete "${e.title}"?`) && act(del, () => fb.deleteEntry(ctx.id, e.id), 'Entry deleted') }, 'Delete');
    const by = settlement ? `${personName[e.paidBy] || '?'} paid ${personName[e.splitWith?.[0]] || '?'}`
      : (personName[e.paidBy] || e.createdByName || '');
    return h('tr', {},
      h('td', {}, showDate(e.date)),
      h('td', {}, settlement ? '🤝 Settlement' : (c ? `${c.emoji} ${c.name}` : '-')),
      h('td', {}, e.title, e.note && h('div', { class: 'muted' }, e.note)),
      h('td', { class: 'muted' }, by),
      h('td', { class: `num ${e.type === 'INCOME' ? 'in' : (settlement ? '' : 'out')}` },
        `${e.type === 'INCOME' ? '+' : (settlement ? '' : '-')} ${fmt(e.amount)}`),
      h('td', { class: 'actions' }, canEdit(e) ? [
        h('button', {
          class: 'link',
          onclick: () => {
            editing = e.id; type.value = e.type; fillCats(e.categoryId); amount.value = toRupees(e.amount);
            title.value = e.title; date.value = e.date; note.value = e.note || '';
            if (e.paidBy && personName[e.paidBy]) paidBy.value = e.paidBy;
            save.textContent = 'Update'; cancel.style.display = '';
            form.scrollIntoView({ behavior: 'smooth' }); title.focus();
          },
        }, 'Edit'), del] : (settlement && (ctx.admin || e.createdBy === state.user.uid) && del)));
  });

  return [
    h('div', { class: 'row', style: 'margin-bottom:12px' }, field('Month', monthInput)),
    h('div', { class: 'kpis' },
      h('div', { class: 'kpi in' }, h('div', {}, 'Income'), h('div', { class: 'v' }, fmt(income))),
      h('div', { class: 'kpi out' }, h('div', {}, 'Expense'), h('div', { class: 'v' }, fmt(expense))),
      h('div', { class: 'kpi' }, h('div', {}, 'Balance'), h('div', { class: 'v' }, fmt(income - expense)))),
    form,
    h('div', { class: 'card' }, entries.length ? h('table', {},
      h('thead', {}, h('tr', {}, ['Date', 'Category', 'Title', 'By', 'Amount', ''].map((t) => h('th', { class: t === 'Amount' ? 'num' : '' }, t)))),
      h('tbody', {}, rows)) : h('p', { class: 'muted' }, 'No entries in this month.')),
  ];
}

// ---------- reminders ----------
async function remindersTab(ctx) {
  const reminders = await fb.listReminders(ctx.id);
  const defaultDays = ctx.book.settings?.reminderDaysBefore ?? 7;
  const isRenewal = (r) => ctx.catMap[r.categoryId]?.kind === 'REMINDER';

  let editing = null;
  const kind = h('select', {}, h('option', { value: 'EXPENSE' }, 'Payment'), h('option', { value: 'REMINDER' }, 'Renewal / expiry'));
  const cat = h('select', { required: true });
  const fillCats = (selected) => cat.replaceChildren(...catOptions(ctx.categories, kind.value, selected));
  kind.addEventListener('change', () => fillCats());
  fillCats();
  const title = h('input', { maxlength: '120', required: true, placeholder: 'e.g. Car insurance, Electricity bill' });
  const amount = h('input', { inputmode: 'decimal', placeholder: 'Optional for renewals', size: '20' });
  const due = h('input', { type: 'date', value: today(), required: true });
  const repeat = h('select', {}, REPEATS.map(([v, l]) => h('option', { value: v }, l)));
  const days = h('input', { type: 'number', min: '0', max: '365', value: String(defaultDays), required: true, style: 'width:90px' });
  const note = h('input', { maxlength: '500', placeholder: 'Never store card numbers, PIN or CVV' });
  const save = h('button', { type: 'submit' }, 'Add');
  const cancel = h('button', { type: 'button', class: 'secondary', style: 'display:none', onclick: () => reset() }, 'Cancel');
  const reset = () => {
    editing = null; form.reset(); due.value = today(); days.value = String(defaultDays); fillCats();
    save.textContent = 'Add'; cancel.style.display = 'none';
  };
  const form = h('form', {
    class: 'card row',
    onsubmit: (e) => {
      e.preventDefault();
      act(save, async () => {
        const data = {
          title: title.value.trim(), categoryId: cat.value, amount: parseAmount(amount.value, kind.value === 'REMINDER'),
          dueDate: due.value, repeat: repeat.value, remindDaysBefore: parseDays(days.value), note: note.value.trim(),
        };
        if (!data.title) throw new Error('Enter a title');
        if (kind.value === 'EXPENSE' && data.amount <= 0) throw new Error('Enter the amount to pay');
        await fb.saveReminder(ctx.id, editing, data);
      }, editing ? 'Reminder updated' : 'Reminder added');
    },
  }, field('Kind', kind), field('Type', cat), field('Title', title, true), field('Amount (₹)', amount),
  field('Due / expiry date', due), field('Repeat', repeat), field('Remind days before', days), field('Note', note, true), save, cancel);

  const edit = (r, newDate) => {
    editing = r.id; kind.value = isRenewal(r) ? 'REMINDER' : 'EXPENSE'; fillCats(r.categoryId);
    title.value = r.title; amount.value = toRupees(r.amount); due.value = r.dueDate; repeat.value = r.repeat;
    days.value = String(r.remindDaysBefore ?? defaultDays); note.value = r.note || '';
    save.textContent = 'Update'; cancel.style.display = '';
    form.scrollIntoView({ behavior: 'smooth' });
    (newDate ? due : title).focus();
  };

  const row = (r) => {
    const renewal = isRenewal(r);
    const c = ctx.catMap[r.categoryId];
    const n = daysUntil(r.dueDate);
    const del = h('button', { class: 'link bad', onclick: () => confirm(`Delete "${r.title}"?`) && act(del, () => fb.deleteReminder(ctx.id, r.id), 'Reminder deleted') }, 'Delete');
    const pay = h('button', {
      class: 'link',
      onclick: () => confirm(`Record ${fmt(r.amount)} for "${r.title}" as paid today?`) && act(pay, () => fb.payReminder(ctx.id, r, {
        type: 'EXPENSE', title: r.title, amount: r.amount, categoryId: r.categoryId, date: today(),
        note: 'Paid from reminder', createdByName: state.profile.name,
        // Same as Android: paid by (and charged to) the first person of the book.
        ...(ctx.book.people?.length ? { paidBy: ctx.book.people[0].id, splitWith: [ctx.book.people[0].id] } : {}),
      }, nextDate(r.dueDate, r.repeat)), 'Marked as paid'),
    }, 'Mark paid');
    const action = renewal
      ? (r.repeat === 'NONE'
        ? h('button', { class: 'link', onclick: () => edit(r, true) }, 'Renewed · set new date')
        : h('button', { class: 'link', onclick: () => act(null, () => fb.saveReminder(ctx.id, r.id, { ...withoutId(r), dueDate: nextDate(r.dueDate, r.repeat) }), 'Moved to next date') }, 'Renewed'))
      : pay;
    return h('tr', { class: n <= (r.remindDaysBefore ?? 0) ? 'attention' : '' },
      h('td', {}, showDate(r.dueDate), h('div', { class: n < 0 ? 'due-bad' : 'muted' }, dueText(r, renewal))),
      h('td', {}, c ? `${c.emoji} ${c.name}` : '-'),
      h('td', {}, r.title, r.note && h('div', { class: 'muted' }, r.note)),
      h('td', { class: 'muted' }, REPEATS.find(([v]) => v === r.repeat)?.[1] || r.repeat),
      h('td', { class: 'num' }, r.amount ? fmt(r.amount) : ''),
      h('td', { class: 'actions' }, action, h('button', { class: 'link', onclick: () => edit(r) }, 'Edit'), del));
  };

  const attention = reminders.filter((r) => daysUntil(r.dueDate) <= (r.remindDaysBefore ?? 0));
  const upcoming = reminders.filter((r) => !attention.includes(r));
  const table = (list) => h('table', {},
    h('thead', {}, h('tr', {}, ['Due', 'Type', 'Title', 'Repeat', 'Amount', ''].map((t) => h('th', { class: t === 'Amount' ? 'num' : '' }, t)))),
    h('tbody', {}, list.map(row)));

  return [
    form,
    h('div', { class: 'card' }, h('h2', {}, `Needs attention (${attention.length})`),
      attention.length ? table(attention) : h('p', { class: 'muted' }, 'Nothing due. All good.')),
    h('div', { class: 'card' }, h('h2', {}, `Upcoming (${upcoming.length})`),
      upcoming.length ? table(upcoming) : h('p', { class: 'muted' }, 'No upcoming reminders.')),
  ];
}

const withoutId = ({ id, ...rest }) => rest;

// ---------- members (book admin) ----------
async function membersTab(ctx) {
  const members = ctx.book.members || {};
  const save = (next, button, msg) => act(button, () => fb.saveMembers(ctx.id, next), msg);
  const isSelf = (uid) => uid === state.user.uid && !state.master;

  const rows = Object.entries(members).sort((a, b) => a[1].name.localeCompare(b[1].name)).map(([uid, m]) => {
    const role = h('select', {
      disabled: isSelf(uid),
      onchange: () => save({ ...members, [uid]: { ...m, role: role.value } }, role, 'Role changed'),
    }, h('option', { value: 'user' }, 'User'), h('option', { value: 'admin' }, 'Admin'));
    role.value = m.role;
    const remove = h('button', {
      class: 'link bad', disabled: isSelf(uid),
      onclick: () => {
        if (!confirm(`Remove ${m.name} from this book?`)) return;
        const next = { ...members };
        delete next[uid];
        save(next, remove, 'Member removed');
      },
    }, 'Remove');
    return h('tr', {}, h('td', {}, m.name), h('td', { class: 'muted' }, m.login), h('td', {}, role), h('td', { class: 'actions' }, remove));
  });

  const login = h('input', { required: true, placeholder: 'Email or mobile number' });
  const role = h('select', {}, h('option', { value: 'user' }, 'User'), h('option', { value: 'admin' }, 'Admin'));
  const name = h('input', { maxlength: '60', placeholder: 'Only for a new account' });
  const temp = h('input', { type: 'password', autocomplete: 'new-password', placeholder: 'Only for a new account' });
  const btn = h('button', { type: 'submit' }, 'Add member');
  const form = h('form', {
    class: 'card row',
    onsubmit: (e) => {
      e.preventDefault();
      act(btn, async () => {
        let acc = await fb.findLogin(login.value);
        if (!acc) {
          if (!name.value.trim() || temp.value.length < 8) {
            throw new Error('No account for this login yet. Enter a name and a temporary password (min 8) to create it.');
          }
          acc = await fb.createAccount(login.value, name.value, temp.value);
          toast(`Account created. Share the temporary password with ${acc.name}; they must change it at first login.`);
        }
        if (members[acc.uid]) throw new Error('Already a member of this book');
        await fb.saveMembers(ctx.id, { ...members, [acc.uid]: { role: role.value, name: acc.name, login: fb.emailToLogin(acc.email) } });
      }, 'Member added');
    },
  }, h('h2', { style: 'width:100%' }, 'Add member'), field('Login', login, true), field('Role', role),
  field('Name', name), field('Temporary password', temp), btn);

  // People: names used to split costs (e.g. flatmates without a login). Same list as the Android app.
  const people = ctx.book.people || [];
  const personName = h('input', { maxlength: '40', required: true, placeholder: 'e.g. Durai' });
  const addPerson = h('button', { type: 'submit' }, 'Add person');
  const peopleCard = h('form', {
    class: 'card row',
    onsubmit: (e) => {
      e.preventDefault();
      act(addPerson, async () => {
        const clean = personName.value.trim().slice(0, 40);
        if (!clean) throw new Error('Enter a name');
        if (people.some((p) => p.name.toLowerCase() === clean.toLowerCase())) throw new Error(`${clean} is already in the list`);
        await fb.savePeople(ctx.id, [...people, { id: crypto.randomUUID(), name: clean }]);
      }, 'Person added');
    },
  }, h('h2', { style: 'width:100%' }, 'People for splitting costs'),
  h('div', { class: 'chips' }, people.length ? people.map((p) => {
    const rm = h('button', {
      type: 'button', class: 'link bad', 'aria-label': `Remove ${p.name}`,
      onclick: () => confirm(`Remove ${p.name}?`) && act(rm, async () => {
        if (await fb.personUsed(ctx.id, p.id)) throw new Error(`${p.name} has entries in this book and can't be removed`);
        await fb.savePeople(ctx.id, people.filter((x) => x.id !== p.id));
      }, 'Person removed'),
    }, '✕');
    return h('span', { class: 'chip' }, h('span', {}, p.name), rm);
  }) : h('p', { class: 'muted' }, 'No people yet.')),
  field('Name', personName, true), addPerson);

  return [
    h('div', { class: 'card' }, h('p', { class: 'muted' }, 'Admin: everything in this book, incl. members, categories and settings. User: add and update entries and reminders.'),
      rows.length ? h('table', {}, h('thead', {}, h('tr', {}, ['Name', 'Login', 'Role', ''].map((t) => h('th', {}, t)))), h('tbody', {}, rows))
        : h('p', { class: 'muted' }, 'No members yet.')),
    form,
    peopleCard,
  ];
}

// ---------- categories (book admin) ----------
async function categoriesTab(ctx) {
  let editing = null;
  const kind = h('select', {}, h('option', { value: 'EXPENSE' }, 'Expense'), h('option', { value: 'INCOME' }, 'Income'),
    h('option', { value: 'REMINDER' }, 'Renewal / expiry'));
  const emoji = h('input', { maxlength: '4', value: '📌', style: 'width:64px' });
  const name = h('input', { maxlength: '40', required: true });
  const color = h('input', { type: 'color', value: PALETTE[0] });
  const save = h('button', { type: 'submit' }, 'Add');
  const form = h('form', {
    class: 'card row',
    onsubmit: (e) => {
      e.preventDefault();
      act(save, async () => {
        if (!name.value.trim()) throw new Error('Enter a name');
        const old = editing && ctx.catMap[editing];
        const sortOrder = old ? old.sortOrder
          : Math.max(-1, ...ctx.categories.filter((c) => c.kind === kind.value).map((c) => c.sortOrder)) + 1;
        await fb.saveCategory(ctx.id, editing, { kind: kind.value, emoji: emoji.value.trim() || '📌', name: name.value.trim(), color: color.value, sortOrder });
      }, editing ? 'Category updated' : 'Category added');
    },
  }, field('Kind', kind), field('Emoji', emoji), field('Name', name, true), field('Colour', color), save);

  const group = (k, label) => {
    const list = ctx.categories.filter((c) => c.kind === k);
    return h('div', { class: 'card' }, h('h2', {}, `${label} (${list.length})`), h('table', {}, h('tbody', {}, list.map((c) => {
      const del = h('button', { class: 'link bad', onclick: () => confirm(`Delete ${c.name}?`) && act(del, () => fb.deleteCategory(ctx.id, c.id), 'Category deleted') }, 'Delete');
      return h('tr', {},
        h('td', { style: 'width:46px' }, h('span', { class: 'cat', style: `background:${/^#[0-9a-fA-F]{6}$/.test(c.color) ? c.color : '#94A3B8'}` }, c.emoji)),
        h('td', {}, c.name),
        h('td', { class: 'actions' }, h('button', {
          class: 'link',
          onclick: () => {
            editing = c.id; kind.value = c.kind; emoji.value = c.emoji; name.value = c.name; color.value = c.color;
            save.textContent = 'Update'; form.scrollIntoView({ behavior: 'smooth' }); name.focus();
          },
        }, 'Edit'), del));
    }))));
  };
  return [form, group('EXPENSE', 'Expense'), group('INCOME', 'Income'), group('REMINDER', 'Renewal / expiry')];
}

// ---------- settings (book admin; rename/delete = master) ----------
async function settingsTab(ctx) {
  const days = h('input', { type: 'number', min: '0', max: '365', value: String(ctx.book.settings?.reminderDaysBefore ?? 7), style: 'width:100px' });
  const saveBtn = h('button', { type: 'submit' }, 'Save');
  const out = [h('form', {
    class: 'card row',
    onsubmit: (e) => {
      e.preventDefault();
      act(saveBtn, () => fb.saveSettings(ctx.id, { ...(ctx.book.settings || {}), reminderDaysBefore: parseDays(days.value) }), 'Settings saved');
    },
  }, h('h2', { style: 'width:100%' }, 'Reminders'), field('Default "remind days before" for new reminders', days), saveBtn)];

  if (state.master) {
    const name = h('input', { maxlength: '60', required: true, value: ctx.book.name });
    const renameBtn = h('button', { type: 'submit' }, 'Rename');
    const delBtn = h('button', {
      type: 'button', class: 'danger',
      onclick: () => {
        const typed = prompt(`This deletes the book with all entries, reminders and categories.\nType the book name to confirm: ${ctx.book.name}`);
        if (typed !== ctx.book.name) return typed !== null && toast('Name did not match. Nothing deleted.', true);
        act(delBtn, async () => { await fb.deleteBook(ctx.id); location.hash = '#/books'; }, 'Book deleted');
      },
    }, 'Delete book');
    out.push(
      h('form', {
        class: 'card row',
        onsubmit: (e) => { e.preventDefault(); act(renameBtn, () => fb.renameBook(ctx.id, name.value.trim()), 'Book renamed'); },
      }, h('h2', { style: 'width:100%' }, 'Book name (master)'), field('Name', name, true), renameBtn),
      h('div', { class: 'card' }, h('h2', {}, 'Danger zone (master)'), delBtn));
  }
  return out;
}

// ---------- users (master) ----------
async function renderUsers() {
  const users = (await fb.listUsers()).sort((a, b) => a.name.localeCompare(b.name));
  const rows = users.map((u) => {
    const self = u.id === state.user.uid;
    const toggle = h('button', { class: 'link', disabled: self, onclick: () => act(toggle, () => fb.setUserFlags(u.id, { disabled: !u.disabled }), u.disabled ? 'User enabled' : 'User disabled') }, u.disabled ? 'Enable' : 'Disable');
    const force = h('button', { class: 'link', disabled: self || u.mustChangePassword, onclick: () => act(force, () => fb.setUserFlags(u.id, { mustChangePassword: true }), 'User must change password at next login') }, 'Force password change');
    const reset = fb.isRealEmail(u.login) && h('button', { class: 'link', onclick: () => act(reset, () => fb.sendReset(u.login), 'Reset email sent') }, 'Send reset email');
    return h('tr', {},
      h('td', {}, u.name),
      h('td', { class: 'muted' }, fb.emailToLogin(u.login)),
      h('td', {}, u.disabled ? h('span', { class: 'pill off' }, 'Disabled') : h('span', { class: 'pill' }, 'Active'),
        u.mustChangePassword && h('div', { class: 'muted' }, 'Must change password')),
      h('td', { class: 'muted' }, u.createdAt?.toDate ? u.createdAt.toDate().toLocaleDateString('en-IN') : ''),
      h('td', { class: 'actions' }, toggle, force, reset));
  });

  const login = h('input', { required: true, placeholder: 'Email or mobile number' });
  const name = h('input', { required: true, maxlength: '60' });
  const temp = h('input', { type: 'password', autocomplete: 'new-password', required: true, minlength: '8' });
  const btn = h('button', { type: 'submit' }, 'Create account');
  const form = h('form', {
    class: 'card row',
    onsubmit: (e) => {
      e.preventDefault();
      if (temp.value.length < 8) return toast('Temporary password needs at least 8 characters', true);
      act(btn, () => fb.createAccount(login.value, name.value, temp.value), 'Account created. User must change the password at first login.');
    },
  }, h('h2', { style: 'width:100%' }, 'New account'), field('Email or mobile', login, true), field('Name', name, true),
  field('Temporary password', temp), btn);

  shell('Users', form, h('div', { class: 'card' }, h('table', {},
    h('thead', {}, h('tr', {}, ['Name', 'Login', 'Status', 'Created', ''].map((t) => h('th', {}, t)))),
    h('tbody', {}, rows))));
}

// ---------- router ----------
async function route() {
  if (!state.user || !state.profile) return renderLogin();
  if (state.profile.mustChangePassword) return renderPassword(true);
  const [, page, id, tab] = location.hash.split('/');
  try {
    if (page === 'book' && id) await renderBook(id, tab || 'entries');
    else if (page === 'users' && state.master) await renderUsers();
    else if (page === 'password') renderPassword(false);
    else await renderBooks();
  } catch (e) {
    toast(e.message, true);
  }
}

window.addEventListener('hashchange', () => { if (state.user) route(); });

fb.init(async (user) => {
  state.user = user;
  state.master = fb.isMasterUser(user);
  state.profile = null;
  if (!user) return renderLogin();
  try {
    state.profile = await fb.ensureProfile(user);
    if (state.profile.disabled && !state.master) {
      await fb.logOut();
      toast('This account is disabled. Contact the MyBook master.', true);
      return;
    }
    await route();
  } catch (e) {
    toast(e.message, true);
  }
}).catch((e) => {
  document.getElementById('app').replaceChildren(h('div', { class: 'card narrow' }, e.message));
});
