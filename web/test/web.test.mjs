// Browser test of the web app against the Firebase emulators (run inside: npm test).
import { after, before, test } from 'node:test';
import assert from 'node:assert/strict';
import { chromium } from 'playwright';

const BASE = process.env.WEB_URL || 'http://127.0.0.1:5000';
const AUTH = `http://${process.env.FIREBASE_AUTH_EMULATOR_HOST || '127.0.0.1:9099'}`;
const MASTER_PW = 'master-web-123';
const PHONE = '9123456780';
let browser;
let page;
const logs = [];

before(async () => {
  // Master account (the real project gets it once in the Firebase console).
  const res = await fetch(`${AUTH}/identitytoolkit.googleapis.com/v1/accounts:signUp?key=demo-key`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email: 'admin2@mybook.local', password: MASTER_PW }),
  });
  assert.ok(res.ok || (await res.text()).includes('EMAIL_EXISTS'));
  browser = await chromium.launch();
  // The site CSP allows only the real Firebase servers; the emulators run on other local ports.
  page = await browser.newPage({ bypassCSP: true });
  page.on('dialog', (d) => d.accept());
  page.on('console', (m) => logs.push(`${m.type()}: ${m.text()}`));
  page.on('requestfailed', (r) => logs.push(`request failed: ${r.url()} ${r.failure()?.errorText}`));
  page.on('pageerror', (e) => assert.fail(`page error: ${e.message}`));
});

after(() => browser?.close());

const toast = () => page.locator('#toast');

async function signIn(login, password) {
  await page.goto(BASE);
  await page.getByPlaceholder('Email, mobile number or admin2').fill(login);
  await page.locator('input[type=password]').fill(password);
  await page.getByRole('button', { name: 'Sign in' }).click();
}

async function forcedPasswordChange(current, next) {
  await page.getByLabel('Current (temporary) password').fill(current);
  await page.getByLabel('New password (min 8 characters)').fill(next);
  await page.getByLabel('Repeat new password').fill(next);
  await page.getByRole('button', { name: 'Change password' }).click();
  await page.getByRole('heading', { name: 'My books' }).waitFor();
}

test('master and user flow in the browser', async () => {
  await signIn('admin2', 'wrong-password');
  // On failure, show what the browser saw (toast text, console, failed requests).
  await toast().getByText('Wrong login or password').waitFor().catch(async (e) => {
    throw new Error(`${e.message}\ntoast: ${await toast().textContent()}\n${logs.join('\n')}`);
  });

  await signIn('admin2', MASTER_PW);
  await forcedPasswordChange(MASTER_PW, 'master-web-456');

  // Book, people, a new login with user role, an entry.
  await page.getByPlaceholder('Home, Shop, Trip…').fill('Web book');
  await page.getByRole('button', { name: 'Create book' }).click();
  await page.getByRole('heading', { name: 'People for splitting costs' }).waitFor();
  await page.getByPlaceholder('e.g. Durai').fill('Durai');
  await page.getByRole('button', { name: 'Add person' }).click();
  await page.getByText('Durai', { exact: true }).waitFor();

  await page.getByPlaceholder('Email or mobile number').fill(PHONE);
  await page.getByLabel('Name', { exact: true }).first().fill('Thanga');
  await page.getByLabel('Temporary password').fill('temp-pass-123');
  await page.getByRole('button', { name: 'Add member' }).click();
  await page.getByRole('cell', { name: '+91' + PHONE }).waitFor();

  await page.getByRole('link', { name: 'Entries' }).click();
  await page.getByPlaceholder('0.00').fill('45.50');
  await page.getByPlaceholder('What was it?').fill('Milk');
  await page.getByRole('button', { name: 'Add', exact: true }).click();
  const milk = page.getByRole('row').filter({ hasText: 'Milk' });
  await milk.waitFor();
  assert.match(await milk.textContent(), /45\.50/);
  assert.match(await milk.textContent(), /Durai/);
  await page.getByRole('button', { name: 'Sign out' }).click();

  // User: forced password change, sees the book as User, cannot edit the master's entry, edits own entry.
  await signIn(PHONE, 'temp-pass-123');
  await forcedPasswordChange('temp-pass-123', 'user-pass-456');
  await page.getByRole('heading', { name: 'Web book' }).click();
  await page.getByText('Your role: User').waitFor();
  await milk.waitFor();
  assert.equal(await milk.getByRole('button', { name: 'Edit' }).count(), 0);
  assert.equal(await page.getByRole('link', { name: 'Members' }).count(), 0);
  await page.getByPlaceholder('0.00').fill('10');
  await page.getByPlaceholder('What was it?').fill('Bread');
  await page.getByRole('button', { name: 'Add', exact: true }).click();
  const bread = page.getByRole('row').filter({ hasText: 'Bread' });
  await bread.waitFor();
  assert.equal(await bread.getByRole('button', { name: 'Edit' }).count(), 1);
});
