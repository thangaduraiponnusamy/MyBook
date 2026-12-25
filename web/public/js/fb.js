// Firebase access for the MyBook web app. Config comes from Firebase Hosting (/__/firebase/init.json).
import { initializeApp, deleteApp } from 'https://www.gstatic.com/firebasejs/11.0.2/firebase-app.js';
import {
  getAuth, initializeAuth, inMemoryPersistence, onAuthStateChanged, signInWithEmailAndPassword, signOut,
  createUserWithEmailAndPassword, updatePassword, reauthenticateWithCredential, EmailAuthProvider, sendPasswordResetEmail,
  connectAuthEmulator,
} from 'https://www.gstatic.com/firebasejs/11.0.2/firebase-auth.js';
import {
  getFirestore, doc, getDoc, getDocs, setDoc, updateDoc, deleteDoc, collection, query, where, orderBy, limit,
  writeBatch, serverTimestamp, connectFirestoreEmulator,
} from 'https://www.gstatic.com/firebasejs/11.0.2/firebase-firestore.js';
import { defaultCategories } from './defaults.js';

// Keep in sync with isMaster() in firestore.rules.
export const MASTER_EMAIL = 'admin2@mybook.local';
const PHONE_DOMAIN = 'phone.mybook.local';

let config, app, auth, db;

// Local tests: a page on localhost/127.0.0.1 talks to the Firebase emulators (project demo-mybook), never the cloud.
const LOCAL = ['localhost', '127.0.0.1'].includes(location.hostname);
const EMULATOR_CONFIG = { apiKey: 'demo-key', authDomain: 'localhost', projectId: 'demo-mybook' };

function connect(authInstance, dbInstance) {
  if (!LOCAL) return;
  connectAuthEmulator(authInstance, `http://${location.hostname}:9099`, { disableWarnings: true });
  connectFirestoreEmulator(dbInstance, location.hostname, 8080);
}

export async function init(onUser) {
  if (LOCAL) {
    config = EMULATOR_CONFIG;
  } else {
    const res = await fetch('/__/firebase/init.json');
    if (!res.ok) throw new Error('Firebase config not found. Open the app from Firebase Hosting.');
    config = await res.json();
  }
  app = initializeApp(config);
  auth = getAuth(app);
  db = getFirestore(app);
  connect(auth, db);
  onAuthStateChanged(auth, onUser);
}

/** "admin2", an email, or a mobile number (10 digits = India +91) -> Firebase login email. */
export function loginToEmail(input) {
  const v = String(input || '').trim().toLowerCase();
  if (!v) throw new Error('Enter email or mobile number');
  if (v === 'admin2') return MASTER_EMAIL;
  if (v.includes('@')) {
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(v)) throw new Error('Enter a valid email');
    return v;
  }
  let digits = v.replace(/[\s\-()+]/g, '');
  if (!/^\d{10,15}$/.test(digits)) throw new Error('Enter a valid email or mobile number');
  if (digits.length === 10) digits = `91${digits}`;
  return `${digits}@${PHONE_DOMAIN}`;
}

export function emailToLogin(email) {
  if (email === MASTER_EMAIL) return 'admin2';
  if (email.endsWith(`@${PHONE_DOMAIN}`)) return `+${email.split('@')[0]}`;
  return email;
}

export const isRealEmail = (email) => email !== MASTER_EMAIL && !email.endsWith(`@${PHONE_DOMAIN}`);
export const isMasterUser = (user) => user?.email === MASTER_EMAIL;

function friendly(e) {
  const code = e?.code || '';
  if (code.includes('invalid-credential') || code.includes('wrong-password') || code.includes('user-not-found')) return 'Wrong login or password';
  if (code.includes('too-many-requests')) return 'Too many attempts. Try again later.';
  if (code.includes('email-already-in-use')) return 'An account with this login already exists';
  if (code.includes('weak-password')) return 'Password is too weak';
  if (code.includes('permission-denied')) return 'You do not have permission for this';
  return e?.message || String(e);
}

async function run(fn) {
  try {
    return await fn();
  } catch (e) {
    throw new Error(friendly(e));
  }
}

export const signIn = (login, password) => run(() => signInWithEmailAndPassword(auth, loginToEmail(login), password));
export const logOut = () => signOut(auth);

/** Returns users/{uid}; creates it (and the login lookup) on first sign-in. */
export function ensureProfile(user) {
  return run(async () => {
    const ref = doc(db, 'users', user.uid);
    const snap = await getDoc(ref);
    if (snap.exists()) return snap.data();
    const profile = {
      login: user.email,
      name: isMasterUser(user) ? 'Master' : emailToLogin(user.email),
      mustChangePassword: true,
      disabled: false,
      createdAt: serverTimestamp(),
    };
    await setDoc(ref, profile);
    const loginRef = doc(db, 'logins', user.email);
    if (!(await getDoc(loginRef)).exists()) await setDoc(loginRef, { uid: user.uid, name: profile.name });
    return profile;
  });
}

export function changePassword(current, next) {
  return run(async () => {
    const user = auth.currentUser;
    await reauthenticateWithCredential(user, EmailAuthProvider.credential(user.email, current));
    await updatePassword(user, next);
    await updateDoc(doc(db, 'users', user.uid), { mustChangePassword: false });
  });
}

/** Creates an account without signing the current user out (separate in-memory Firebase app). */
export function createAccount(login, name, tempPassword) {
  return run(async () => {
    const email = loginToEmail(login);
    if (email === MASTER_EMAIL) throw new Error('This login is reserved');
    const second = initializeApp(config, `create-${Date.now()}`);
    try {
      const secondAuth = initializeAuth(second, { persistence: inMemoryPersistence });
      const secondDb = getFirestore(second);
      connect(secondAuth, secondDb);
      const { user } = await createUserWithEmailAndPassword(secondAuth, email, tempPassword);
      const cleanName = String(name || '').trim().slice(0, 60) || emailToLogin(email);
      await setDoc(doc(secondDb, 'users', user.uid), {
        login: email, name: cleanName, mustChangePassword: true, disabled: false, createdAt: serverTimestamp(),
      });
      await setDoc(doc(secondDb, 'logins', email), { uid: user.uid, name: cleanName });
      await signOut(secondAuth);
      return { uid: user.uid, email, name: cleanName };
    } finally {
      await deleteApp(second);
    }
  });
}

export function findLogin(login) {
  return run(async () => {
    const email = loginToEmail(login);
    const snap = await getDoc(doc(db, 'logins', email));
    return snap.exists() ? { email, ...snap.data() } : null;
  });
}

// ---- Users (master) ----
export const listUsers = () => run(async () => (await getDocs(collection(db, 'users'))).docs.map((d) => ({ id: d.id, ...d.data() })));
export const setUserFlags = (uid, flags) => run(() => updateDoc(doc(db, 'users', uid), flags));
export const sendReset = (email) => run(() => sendPasswordResetEmail(auth, email));

// ---- Books ----
export function listBooks(user) {
  return run(async () => {
    const q = isMasterUser(user)
      ? query(collection(db, 'books'))
      : query(collection(db, 'books'), where('memberIds', 'array-contains', user.uid));
    const books = (await getDocs(q)).docs.map((d) => ({ id: d.id, ...d.data() }));
    return books.sort((a, b) => a.name.localeCompare(b.name));
  });
}

export const getBook = (id) => run(async () => {
  const snap = await getDoc(doc(db, 'books', id));
  return snap.exists() ? { id: snap.id, ...snap.data() } : null;
});

export function createBook(name, firstAdmin) {
  return run(async () => {
    const ref = doc(collection(db, 'books'));
    const members = {};
    if (firstAdmin) members[firstAdmin.uid] = { role: 'admin', name: firstAdmin.name, login: emailToLogin(firstAdmin.email) };
    const people = firstAdmin ? [{ id: crypto.randomUUID(), name: firstAdmin.name }] : [];
    const batch = writeBatch(db);
    batch.set(ref, {
      name, members, memberIds: Object.keys(members), people, settings: { reminderDaysBefore: 7 }, createdAt: serverTimestamp(),
    });
    defaultCategories().forEach((c) => batch.set(doc(collection(db, 'books', ref.id, 'categories')), c));
    await batch.commit();
    return ref.id;
  });
}

export const renameBook = (id, name) => run(() => updateDoc(doc(db, 'books', id), { name }));
export const saveSettings = (id, settings) => run(() => updateDoc(doc(db, 'books', id), { settings }));
export const saveMembers = (id, members) => run(() => updateDoc(doc(db, 'books', id), { members, memberIds: Object.keys(members) }));
export const savePeople = (id, people) => run(() => updateDoc(doc(db, 'books', id), { people }));

/** True when a person (split name) is used by any entry of the book. */
export function personUsed(bookId, personId) {
  return run(async () => {
    const entries = collection(db, 'books', bookId, 'entries');
    for (const q of [where('paidBy', '==', personId), where('splitWith', 'array-contains', personId)]) {
      if (!(await getDocs(query(entries, q, limit(1)))).empty) return true;
    }
    return false;
  });
}

/** Deletes all sub-collections in batches, then the book (master only). */
export function deleteBook(id) {
  return run(async () => {
    for (const sub of ['entries', 'reminders', 'categories']) {
      const docs = (await getDocs(collection(db, 'books', id, sub))).docs;
      for (let i = 0; i < docs.length; i += 400) {
        const batch = writeBatch(db);
        docs.slice(i, i + 400).forEach((d) => batch.delete(d.ref));
        await batch.commit();
      }
    }
    await deleteDoc(doc(db, 'books', id));
  });
}

// ---- Book data ----
const sub = (bookId, name) => collection(db, 'books', bookId, name);

export const listCategories = (bookId) => run(async () =>
  (await getDocs(query(sub(bookId, 'categories'), orderBy('sortOrder')))).docs.map((d) => ({ id: d.id, ...d.data() })));

export const saveCategory = (bookId, id, data) => run(() =>
  (id ? setDoc(doc(db, 'books', bookId, 'categories', id), data) : setDoc(doc(sub(bookId, 'categories')), data)));

export function deleteCategory(bookId, id) {
  return run(async () => {
    for (const name of ['entries', 'reminders']) {
      const used = await getDocs(query(sub(bookId, name), where('categoryId', '==', id), limit(1)));
      if (!used.empty) throw new Error('This category is used and cannot be deleted');
    }
    await deleteDoc(doc(db, 'books', bookId, 'categories', id));
  });
}

export const listEntries = (bookId, from, to) => run(async () =>
  (await getDocs(query(sub(bookId, 'entries'), where('date', '>=', from), where('date', '<=', to), orderBy('date', 'desc'))))
    .docs.map((d) => ({ id: d.id, ...d.data() })));

export function saveEntry(bookId, id, data) {
  return run(() => {
    const now = serverTimestamp();
    if (id) return updateDoc(doc(db, 'books', bookId, 'entries', id), { ...data, updatedAt: now });
    const user = auth.currentUser;
    return setDoc(doc(sub(bookId, 'entries')), { ...data, createdBy: user.uid, createdAt: now, updatedAt: now });
  });
}

export const deleteEntry = (bookId, id) => run(() => deleteDoc(doc(db, 'books', bookId, 'entries', id)));

export const listReminders = (bookId) => run(async () =>
  (await getDocs(query(sub(bookId, 'reminders'), orderBy('dueDate')))).docs.map((d) => ({ id: d.id, ...d.data() })));

export const saveReminder = (bookId, id, data) => run(() =>
  setDoc(id ? doc(db, 'books', bookId, 'reminders', id) : doc(sub(bookId, 'reminders')), data));

export const deleteReminder = (bookId, id) => run(() => deleteDoc(doc(db, 'books', bookId, 'reminders', id)));

/** Records the payment as an expense and moves the reminder to its next date (or removes a one-time one). */
export function payReminder(bookId, reminder, entry, nextDate) {
  return run(async () => {
    const user = auth.currentUser;
    const now = serverTimestamp();
    const batch = writeBatch(db);
    batch.set(doc(sub(bookId, 'entries')), { ...entry, createdBy: user.uid, createdAt: now, updatedAt: now });
    const ref = doc(db, 'books', bookId, 'reminders', reminder.id);
    if (nextDate) batch.update(ref, { dueDate: nextDate }); else batch.delete(ref);
    await batch.commit();
  });
}
