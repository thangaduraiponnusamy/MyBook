// Firestore rules tests (run inside the emulator: npm test).
import { after, before, beforeEach, test } from 'node:test';
import { readFileSync } from 'node:fs';
import { assertFails, assertSucceeds, initializeTestEnvironment } from '@firebase/rules-unit-testing';
import { deleteDoc, doc, getDoc, setDoc, updateDoc } from 'firebase/firestore';

let env;
const MASTER = { uid: 'master', email: 'admin2@mybook.local' };
const ADMIN = { uid: 'admin', email: 'a@b.com' };
const USER = { uid: 'user', email: '919876543210@phone.mybook.local' };
const OUTSIDER = { uid: 'out', email: 'o@b.com' };

const db = (who) => env.authenticatedContext(who.uid, { email: who.email }).firestore();
const entry = (createdBy, extra = {}) => ({
  type: 'EXPENSE', title: 'Milk', amount: 4500, categoryId: 'food', date: '2026-01-02', note: '',
  paidBy: 'p1', splitWith: ['p1'], receipt: null, createdBy, ...extra,
});

before(async () => {
  const [host, port] = (process.env.FIRESTORE_EMULATOR_HOST || '127.0.0.1:8080').split(':');
  env = await initializeTestEnvironment({
    projectId: 'demo-mybook',
    firestore: { host, port: Number(port), rules: readFileSync(new URL('../firestore.rules', import.meta.url), 'utf8') },
  });
});

after(() => env.cleanup());

beforeEach(async () => {
  await env.clearFirestore();
  await env.withSecurityRulesDisabled(async (ctx) => {
    const d = ctx.firestore();
    for (const u of [ADMIN, USER, OUTSIDER]) {
      await setDoc(doc(d, 'users', u.uid), { login: u.email, name: u.uid, mustChangePassword: false, disabled: false });
    }
    await setDoc(doc(d, 'books', 'b1'), {
      name: 'Home',
      members: { admin: { role: 'admin', name: 'A', login: 'a@b.com' }, user: { role: 'user', name: 'U', login: '+919876543210' } },
      memberIds: ['admin', 'user'],
      people: [{ id: 'p1', name: 'Durai' }],
      settings: { reminderDaysBefore: 7 },
    });
    await setDoc(doc(d, 'books/b1/entries/e1'), entry('admin'));
  });
});

test('only the master creates and deletes books', async () => {
  const book = { name: 'New', members: {}, memberIds: [], people: [] };
  await assertSucceeds(setDoc(doc(db(MASTER), 'books', 'b2'), book));
  await assertFails(setDoc(doc(db(ADMIN), 'books', 'b3'), book));
  await assertFails(deleteDoc(doc(db(ADMIN), 'books', 'b1')));
  await assertSucceeds(deleteDoc(doc(db(MASTER), 'books', 'b1')));
});

test('members read their book, outsiders do not', async () => {
  await assertSucceeds(getDoc(doc(db(USER), 'books', 'b1')));
  await assertSucceeds(getDoc(doc(db(USER), 'books/b1/entries/e1')));
  await assertFails(getDoc(doc(db(OUTSIDER), 'books', 'b1')));
  await assertFails(getDoc(doc(db(OUTSIDER), 'books/b1/entries/e1')));
});

test('book admin changes settings, people and logins; user cannot', async () => {
  await assertSucceeds(updateDoc(doc(db(ADMIN), 'books', 'b1'), { 'settings.reminderDaysBefore': 3 }));
  await assertSucceeds(updateDoc(doc(db(ADMIN), 'books', 'b1'), { people: [{ id: 'p1', name: 'Durai' }, { id: 'p2', name: 'X' }] }));
  await assertFails(updateDoc(doc(db(ADMIN), 'books', 'b1'), { name: 'Renamed' }));
  await assertFails(updateDoc(doc(db(ADMIN), 'books', 'b1'), { memberIds: ['admin', 'user', 'out'] }));
  await assertFails(updateDoc(doc(db(USER), 'books', 'b1'), { 'settings.reminderDaysBefore': 1 }));
  await assertSucceeds(updateDoc(doc(db(MASTER), 'books', 'b1'), { name: 'Renamed' }));
});

test('categories: admin writes, user reads', async () => {
  const cat = { name: 'Food', emoji: 'F', color: '#EA580C', kind: 'EXPENSE', sortOrder: 1 };
  await assertSucceeds(setDoc(doc(db(ADMIN), 'books/b1/categories/c1'), cat));
  await assertFails(setDoc(doc(db(USER), 'books/b1/categories/c2'), cat));
  await assertSucceeds(getDoc(doc(db(USER), 'books/b1/categories/c1')));
});

test('entries: users add and edit only their own', async () => {
  const u = db(USER);
  await assertSucceeds(setDoc(doc(u, 'books/b1/entries/e2'), entry('user')));
  await assertFails(setDoc(doc(u, 'books/b1/entries/e3'), entry('admin')));
  await assertSucceeds(updateDoc(doc(u, 'books/b1/entries/e2'), { title: 'Bread' }));
  await assertFails(updateDoc(doc(u, 'books/b1/entries/e2'), { createdBy: 'admin' }));
  await assertFails(updateDoc(doc(u, 'books/b1/entries/e1'), { title: 'Hacked' }));
  await assertFails(deleteDoc(doc(u, 'books/b1/entries/e1')));
  await assertSucceeds(updateDoc(doc(db(ADMIN), 'books/b1/entries/e2'), { title: 'By admin' }));
  await assertSucceeds(deleteDoc(doc(u, 'books/b1/entries/e2')));
  await assertFails(setDoc(doc(u, 'books/b1/entries/e4'), entry('user', { amount: 0 })));
  await assertFails(setDoc(doc(u, 'books/b1/entries/e5'), entry('user', { date: 'soon' })));
  await assertSucceeds(setDoc(doc(u, 'books/b1/entries/e6'), entry('user', { type: 'SETTLEMENT', splitWith: ['p2'] })));
  await assertFails(setDoc(doc(db(OUTSIDER), 'books/b1/entries/e7'), entry('out')));
});

test('reminders: members manage, values checked', async () => {
  const r = { title: 'Rent', amount: 100, categoryId: 'c', dueDate: '2026-03-01', repeat: 'MONTHLY', remindDaysBefore: 5, note: '' };
  await assertSucceeds(setDoc(doc(db(USER), 'books/b1/reminders/r1'), r));
  await assertFails(setDoc(doc(db(USER), 'books/b1/reminders/r2'), { ...r, remindDaysBefore: 400 }));
  await assertSucceeds(deleteDoc(doc(db(USER), 'books/b1/reminders/r1')));
  await assertFails(setDoc(doc(db(OUTSIDER), 'books/b1/reminders/r3'), r));
});

test('disabled users lose access', async () => {
  await env.withSecurityRulesDisabled((ctx) => updateDoc(doc(ctx.firestore(), 'users', 'user'), { disabled: true }));
  await assertFails(getDoc(doc(db(USER), 'books/b1/entries/e1')));
});

test('profiles: own create with fixed fields; only master disables', async () => {
  const fresh = { uid: 'new', email: 'n@b.com' };
  const profile = { login: 'n@b.com', name: 'N', mustChangePassword: true, disabled: false };
  await assertFails(setDoc(doc(db(fresh), 'users', 'new'), { ...profile, disabled: true }));
  await assertFails(setDoc(doc(db(fresh), 'users', 'new'), { ...profile, login: 'admin2@mybook.local' }));
  await assertSucceeds(setDoc(doc(db(fresh), 'users', 'new'), profile));
  await assertSucceeds(setDoc(doc(db(fresh), 'logins', 'n@b.com'), { uid: 'new', name: 'N' }));
  await assertFails(setDoc(doc(db(fresh), 'logins', 'a@b.com'), { uid: 'new', name: 'N' }));
  await assertFails(updateDoc(doc(db(USER), 'users', 'user'), { disabled: true }));
  await assertSucceeds(updateDoc(doc(db(MASTER), 'users', 'user'), { disabled: true }));
  await assertFails(getDoc(doc(db(USER), 'users', 'admin')));
});
