import AxeBuilder from '@axe-core/playwright';
import { createServer } from 'node:http';
import type { AddressInfo } from 'node:net';
import { expect, type Page } from '@playwright/test';
import { setLink } from '../../src/linkControl.ts';
import { codeFrom, PASSWORD, SECRET_KEY, test } from './server.ts';

const row = (page: Page, text: string) => page.getByRole('row').filter({ hasText: text });
const accessible = async (page: Page) => expect((await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21aa', 'wcag22aa']).analyze()).violations.map((v) => [v.id, v.nodes.map((n) => n.html)])).toEqual([]);

test('a new administrator signs in for the first time', async ({ page, world }) => {
  await world.addAdministrator('morgan@example.gov.au', 'A. Morgan', true);
  await page.goto(world.url);
  await accessible(page);
  await page.getByLabel('Organisation code').fill('example');
  await page.getByLabel('Email').fill('morgan@example.gov.au');
  await page.getByLabel('Password', { exact: true }).fill('not the password');
  await page.getByRole('button', { name: 'Continue' }).click();
  await expect(page.getByRole('alert')).toContainText('Those details are not right');
  await page.getByLabel('Password', { exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Continue' }).click();

  await page.getByLabel('New password', { exact: true }).fill('four plain words here');
  await page.getByLabel('New password again').fill('four plain words her');
  await page.getByRole('button', { name: 'Save and continue' }).click();
  await expect(page.getByRole('alert')).toContainText('The two passwords are different');
  await page.getByLabel('New password again').fill('four plain words here');
  await page.getByRole('button', { name: 'Save and continue' }).click();

  await expect(page.getByRole('img', { name: 'Code to scan' })).toBeVisible();
  await accessible(page);
  await page.screenshot({ path: 'test-results/authenticator.png' });
  await page.getByText('Cannot scan it?').click();
  const secret = await page.getByTestId('secret').innerText();
  const uri = `otpauth://totp/x?secret=${secret.replaceAll(' ', '')}`;
  await page.getByLabel('6-digit code').fill('000000');
  await page.getByRole('button', { name: 'Finish and sign in' }).click();
  await expect(page.getByRole('alert')).toContainText('That code is not right');
  await page.getByLabel('6-digit code').fill(codeFrom(uri));
  await page.getByRole('button', { name: 'Finish and sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Officers' })).toBeVisible();
  await expect(page.getByText('EXAMPLE COUNCIL')).toBeVisible();

  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page.getByLabel('Email')).toBeVisible();
});

test('a phone appears as ready without reloading, and a problem is explained', async ({ page, world }) => {
  await world.addOfficer('4821', 'SMITH');
  await world.addOfficer('5190', 'TAYLOR');
  await world.signIn(page);
  await expect(row(page, 'SMITH')).toContainText('SIGNED OFF');
  await world.phone('4821');
  await expect(row(page, 'SMITH')).toContainText('READY', { timeout: 10_000 });
  await world.phone('5190', ['doNotDisturb', 'overlay']);
  await expect(row(page, 'TAYLOR')).toContainText('NOT READY', { timeout: 10_000 });
  await expect(row(page, 'TAYLOR')).toContainText('Appear on top is off, and 1 more');
  await expect(page.getByRole('row').nth(1)).toContainText('TAYLOR');
  await accessible(page);
  await page.screenshot({ path: 'test-results/officers.png' });
  await row(page, 'TAYLOR').getByRole('link', { name: 'Manage' }).click();
  await expect(page.getByText('Do Not Disturb can block alarms')).toBeVisible();
  await expect(page.getByText('6 other checks passed')).toBeVisible();
  await accessible(page);
  await page.screenshot({ path: 'test-results/officer.png' });
});

test('adding an officer shows the temporary password once', async ({ page, world }) => {
  await world.addOfficer('4821', 'SMITH');
  await world.signIn(page);
  await page.getByRole('link', { name: 'Add officer' }).click();
  await accessible(page);
  await page.getByLabel('Last name').fill('Patel');
  await page.getByLabel('Officer number').fill('4821');
  await page.getByLabel('Work email').fill('patel@example.gov.au');
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByRole('alert')).toContainText('Officer number 4821 is already used');
  await page.getByLabel('Officer number').fill('7718');
  await page.screenshot({ path: 'test-results/add-officer.png' });
  await page.getByRole('button', { name: 'Create account' }).click();
  const shown = page.getByTestId('temporary-password');
  await expect(shown).toHaveText(/^\S{16}$/);
  const password = await shown.innerText();
  await accessible(page);
  await page.getByRole('link', { name: 'Done' }).click();
  await expect(row(page, 'PATEL')).toContainText('7718');
  await page.goBack();
  await expect(page.getByText(password)).toHaveCount(0);
});

test('search and pages', async ({ page, world }) => {
  for (let i = 0; i < 60; i++) await world.addOfficer(String(3000 + i), `OFFICER${String(i).padStart(2, '0')}`);
  await world.signIn(page);
  await expect(page.getByText('1 to 25 of 60')).toBeVisible();
  await page.getByRole('button', { name: 'Next' }).click();
  await page.getByRole('button', { name: 'Next' }).click();
  await expect(page.getByText('51 to 60 of 60')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Next' })).toBeDisabled();
  await page.getByLabel('Search by name or number').fill('3007');
  await expect(page.getByText('1 to 1 of 1')).toBeVisible();
  await expect(row(page, 'OFFICER07')).toBeVisible();
  await page.getByLabel('Search by name or number').fill('zzz');
  await expect(page.getByText('No officers match')).toBeVisible();
});

test('reset and disable are confirmed first', async ({ page, world }) => {
  await world.addOfficer('4821', 'SMITH');
  await world.signIn(page);
  await row(page, 'SMITH').getByRole('link', { name: 'Manage' }).click();
  await page.getByRole('button', { name: 'Reset password' }).click();
  await expect(page.getByRole('dialog')).toContainText('will not receive alarms');
  await accessible(page);
  await page.getByRole('dialog').getByRole('button', { name: 'Keep' }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await page.getByRole('button', { name: 'Reset password' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Reset password' }).click();
  await expect(page.getByTestId('temporary-password')).toHaveText(/^\S{16}$/);
  await page.getByRole('button', { name: 'Disable account' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Disable account' }).click();
  await expect(page.getByText('DISABLED')).toBeVisible();
  await page.getByRole('button', { name: 'Enable account' }).click();
  await expect(page.getByText('SIGNED OFF')).toBeVisible();
});

test('details can be corrected', async ({ page, world }) => {
  await world.addOfficer('4821', 'SMITH');
  await world.signIn(page);
  await row(page, 'SMITH').getByRole('link', { name: 'Manage' }).click();
  await page.getByLabel('Last name').fill('Smythe');
  await page.getByRole('button', { name: 'Save details' }).click();
  await expect(page.getByRole('heading', { name: /SMYTHE/ })).toBeVisible();
});

test('an ended session returns to sign-in and says so', async ({ page, world }) => {
  await world.signIn(page);
  await world.client.pool.query("update sessions set ended_at = now(), ended_reason = 'expired' where role = 'administrator'");
  await expect(page.getByText('You were signed out')).toBeVisible({ timeout: 10_000 });
  await expect(page.getByLabel('Email')).toBeVisible();
});

test('old information is never shown as current', async ({ page, world }) => {
  await world.addOfficer('4821', 'SMITH');
  await world.signIn(page);
  await expect(row(page, 'SMITH')).toBeVisible();
  await world.stop();
  await expect(page.getByRole('alert')).toContainText(/Not updating since \d{2}:\d{2}/, { timeout: 15_000 });
});

test('a server that stops answering is noticed too', async ({ page, world }) => {
  await world.addOfficer('4821', 'SMITH');
  await world.signIn(page);
  await expect(row(page, 'SMITH')).toBeVisible();
  await page.route('**/api/admin/phones?*', () => undefined);
  await expect(page.getByRole('alert')).toContainText(/Not updating since \d{2}:\d{2}/, { timeout: 20_000 });
});

test('a search that is never answered does not leave the old list looking current', async ({ page, world }) => {
  await world.addOfficer('4821', 'SMITH');
  await world.signIn(page);
  await expect(row(page, 'SMITH')).toBeVisible();
  await page.route('**/api/admin/phones?*', () => undefined);
  await page.getByLabel('Search by name or number').fill('nobody');
  await expect(page.getByRole('alert')).toContainText(/Not updating since \d{2}:\d{2}/, { timeout: 20_000 });
  await expect(row(page, 'SMITH')).toBeVisible();
});

test('settings ask for a second administrator and a recovery contact', async ({ page, world }) => {
  await world.signIn(page);
  await expect(page.getByText('Finish setting up')).toBeVisible();
  await page.getByRole('link', { name: 'Settings' }).click();
  await expect(page.getByText('Not linked. CivicMAPS can link your PlateWatch.')).toBeVisible();
  await expect(page.getByRole('switch')).toBeDisabled();
  await accessible(page);
  await page.screenshot({ path: 'test-results/settings.png' });
  await page.getByLabel('Recovery contact name').fill('J. Hughes');
  await page.getByLabel('Recovery contact email or phone').fill('recovery@example.gov.au');
  await page.getByRole('button', { name: 'Save contact' }).click();
  await expect(page.getByText('Saved')).toBeVisible();
  await page.getByRole('link', { name: 'Add administrator' }).click();
  await page.getByLabel('Name', { exact: true }).fill('R. Clarke');
  await page.getByLabel('Work email').fill('clarke@example.gov.au');
  await page.getByRole('button', { name: 'Create account' }).click();
  await page.getByRole('link', { name: 'Done' }).click();
  await expect(page.getByText('R. Clarke')).toBeVisible();
  await expect(page.getByText('SIGN-IN NOT SET UP')).toBeVisible();
});

test('the PlateWatch link is switched on and off, and warns of trouble on every page', async ({ page, world }) => {
  let up = false;
  const plateWatch = createServer((req, res) => {
    req.resume().on('end', () => res.writeHead(up ? 200 : 503).end(JSON.stringify({ linked: [], closed: [], open: [{ id: 'x', officerNumber: '9999', alarm: null }] })));
  });
  await new Promise<void>((r) => { plateWatch.listen(0, '127.0.0.1', r); });
  try {
    await world.signIn(page);
    await world.db.control.query('update clients set licensed_platewatch = true');
    await link(page, 'Settings').click();
    await expect(page.getByText('Not linked. CivicMAPS can link your PlateWatch.')).toBeVisible();
    await expect(page.getByRole('switch')).toBeDisabled();
    await setLink(world.client, SECRET_KEY, `http://127.0.0.1:${(plateWatch.address() as AddressInfo).port}/`, 'k'.repeat(43));
    const share = page.getByRole('switch', { name: 'Share Code 1 with PlateWatch' });
    await expect(share).toBeEnabled({ timeout: 10_000 });
    await share.click();
    await expect(page.getByRole('alert')).toContainText('PlateWatch did not answer, so the link stays off');
    await expect(share).not.toBeChecked();
    up = true;
    await share.click();
    await expect(share).toBeChecked();
    await link(page, 'Officers').click();
    await expect(page.getByText('PlateWatch has a Code 1 for officer 9999, who has no account here')).toBeVisible({ timeout: 10_000 });
    await accessible(page);
    await page.screenshot({ path: 'test-results/platewatch.png' });
    up = false;
    await world.client.pool.query("update platewatch_link set heard_at = now() - interval '31 seconds'");
    await expect(page.getByText('PlateWatch is not answering')).toBeVisible({ timeout: 10_000 });
    await link(page, 'Settings').click();
    await accessible(page);
    await page.screenshot({ path: 'test-results/settings-linked.png' });
    await share.click();
    await expect(share).not.toBeChecked();
    await expect(page.getByText('PlateWatch is not answering')).toHaveCount(0, { timeout: 10_000 });
  } finally {
    plateWatch.closeAllConnections();
    plateWatch.close();
  }
});

test('raising the lowest version says how many phones it affects', async ({ page, world }) => {
  await world.addOfficer('4821', 'SMITH');
  await world.signIn(page);
  await world.phone('4821');
  await page.getByRole('link', { name: 'Settings' }).click();
  await page.getByLabel('Lowest version allowed').fill('2.0.0');
  await page.getByRole('button', { name: 'Save version' }).click();
  await expect(page.getByRole('dialog')).toContainText('1 signed-on phone will show Not ready');
  await page.getByRole('dialog').getByRole('button', { name: 'Save version' }).click();
  await page.getByRole('link', { name: 'Officers' }).click();
  await expect(row(page, 'SMITH')).toContainText('App is too old');
});

test('the page cannot be framed or load code from elsewhere', async ({ page, world }) => {
  const errors: string[] = [];
  page.on('console', (m) => { if (m.type() === 'error' && !m.text().includes('401')) errors.push(m.text()); });
  const r = await page.goto(world.url);
  expect(r!.headers()['content-security-policy']).toContain("default-src 'self'");
  expect(r!.headers()['content-security-policy']).toContain("frame-ancestors 'none'");
  await page.getByLabel('Email').waitFor();
  expect(errors).toEqual([]);
});

test('another administrator can be given a new authenticator, but not yourself', async ({ page, world }) => {
  await world.addAdministrator('clarke@example.gov.au', 'R. Clarke');
  await world.client.pool.query("update accounts set totp_secret = 'sealed' where email = 'clarke@example.gov.au'");
  await world.signIn(page);
  await page.getByRole('link', { name: 'Settings' }).click();
  await expect(page.getByRole('link', { name: /^Manage/ })).toHaveCount(1);
  await page.getByRole('link', { name: 'Manage clarke@example.gov.au' }).click();
  await page.getByRole('button', { name: 'Reset authenticator' }).click();
  await expect(page.getByRole('dialog')).toContainText('make sure it is really R. Clarke');
  await page.getByRole('dialog').getByRole('button', { name: 'Reset authenticator' }).click();
  await expect(page.getByText('SIGN-IN NOT SET UP')).toBeVisible();
  await accessible(page);
});

const link = (page: Page, name: string) => page.getByRole('navigation').getByRole('link', { name });

test('an alarm appears on every page without reloading, and can be closed with a reason', async ({ page, world }) => {
  for (const [number, name] of [['4821', 'SMITH'], ['3307', 'JONES']] as const) { await world.addOfficer(number, name); await world.phone(number); }
  await world.signIn(page);
  await link(page, 'Settings').click();
  await expect(link(page, 'Alarms')).toHaveText('Alarms');
  const { alarm } = await world.officer('4821', 'alarms', { by: 'button' });
  await expect(link(page, 'Alarms')).toHaveText('Alarms1', { timeout: 10_000 });
  await link(page, 'Alarms').click();
  await expect(page.getByText('SMITH 4821. Active for')).toBeVisible();
  await expect(page.getByText('By SOS button')).toBeVisible();
  await expect(page.getByText('No one responding')).toBeVisible();
  await world.officer('3307', `alarms/${alarm.id}/acknowledge`);
  await expect(page.getByText('1 responding')).toBeVisible({ timeout: 10_000 });
  await expect(page.getByText(/^JONES 3307 at \d\d:\d\d:\d\d$/)).toBeVisible();
  await expect(page.getByText('Close it only when you have confirmed SMITH is safe. Everyone is told it was closed by an administrator.')).toBeVisible();
  await expect(page.getByText('Do not write an address or location')).toBeVisible();
  await accessible(page);
  await page.screenshot({ path: 'test-results/alarm.png', fullPage: true });
  await page.getByLabel('How was the officer confirmed safe?').fill('JONES is with the officer, by radio');
  await page.getByRole('button', { name: 'Close alarm' }).click();
  await expect(page.getByText('This alarm has ended')).toBeVisible();
  await expect(link(page, 'Alarms')).toHaveText('Alarms');

  await link(page, 'Records').click();
  await expect(row(page, 'SMITH')).toContainText('Closed by administrator');
  await expect(row(page, 'SMITH')).toContainText('A. Morgan');
  await expect(row(page, 'SMITH')).toContainText('JONES is with the officer, by radio');
  await accessible(page);
  await page.screenshot({ path: 'test-results/records.png' });
});

test('an alarm the officer ends while the reason is being written says so', async ({ page, world }) => {
  await world.addOfficer('4821', 'SMITH');
  await world.phone('4821');
  await world.officer('4821', 'alarms', { by: 'volume' });
  await world.signIn(page);
  await link(page, 'Alarms').click();
  await page.getByLabel('How was the officer confirmed safe?').fill('Half a reas');
  await world.officer('4821', 'alarms/cancel', { outcome: 'threat_resolved' });
  await expect(page.getByText('This alarm has ended')).toBeVisible({ timeout: 10_000 });
  await expect(page.getByText(/Threat resolved. Ended by SMITH 4821 at/)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Close alarm' })).toHaveCount(0);
  await link(page, 'Records').click();
  await link(page, 'Alarms').click();
  await expect(page.getByText('No active alarms')).toBeVisible();
});

test('records use the time zone of the client', async ({ page, world }) => {
  const id = await world.addOfficer('4821', 'SMITH');
  await world.client.pool.query(
    `insert into alarms (account_id, phone_id, raised_by, raised_at, ended_at, outcome, ended_by)
     values ($1, gen_random_uuid(), 'button', '2026-12-31T04:36:08Z', '2026-12-31T04:49:31Z', 'threat_resolved', $1)`, [id]);
  await world.signIn(page);
  await link(page, 'Records').click();
  await expect(row(page, 'SMITH')).toContainText('31/12/2026 14:36:08');
  await expect(row(page, 'SMITH')).toContainText('14:49:31');
  await expect(row(page, 'SMITH')).toContainText('Threat resolved');
  await expect(page.getByText('1 to 1 of 1')).toBeVisible();
});

/** Counts the tones the page really starts. Playwright's own calls count as clicks, so sound is held off as after a real reload. */
const listen = (page: Page) => page.addInitScript(() => {
  window.AudioContext = class extends AudioContext {
    constructor() { super(); void this.suspend(); }
  };
  const w = window as unknown as { tones: number };
  w.tones = 0;
  const start = OscillatorNode.prototype.start;
  OscillatorNode.prototype.start = function (when?: number) { w.tones++; start.call(this, when); };
});
const tones = (page: Page) => page.evaluate(() => (window as unknown as { tones: number }).tones);
const sounding = async (page: Page) => { const before = await tones(page); await expect.poll(() => tones(page), { timeout: 10_000 }).toBeGreaterThan(before); };
const silent = async (page: Page) => { const before = await tones(page); await page.waitForTimeout(2_500); expect(await tones(page)).toBe(before); };
const SOUND_OFF = 'Sound is off. A new alarm will be silent here.';

test('a new alarm shows a banner and sounds on every page until it is opened', async ({ page, world }) => {
  await world.addOfficer('4821', 'SMITH');
  await world.phone('4821');
  await listen(page);
  await world.signIn(page);
  await expect(page.getByText(SOUND_OFF)).toBeVisible();
  await accessible(page);
  await page.getByRole('button', { name: 'Turn sound on' }).click();
  await expect(page.getByText(SOUND_OFF)).toHaveCount(0);
  await link(page, 'Settings').click();
  expect(await tones(page)).toBe(0);

  await world.officer('4821', 'alarms', { by: 'button' });
  const banner = page.getByRole('alert').filter({ hasText: 'CODE 1' });
  await expect(banner).toContainText('SMITH 4821', { timeout: 10_000 });
  await sounding(page);
  await accessible(page);
  await page.screenshot({ path: 'test-results/banner.png' });
  await page.setViewportSize({ width: 412, height: 800 });
  await page.evaluate(() => scrollTo(0, document.body.scrollHeight));
  await expect(banner.getByRole('button', { name: 'Open alarm' })).toBeInViewport();
  await page.screenshot({ path: 'test-results/banner-phone.png' });
  await page.setViewportSize({ width: 1440, height: 900 });
  await link(page, 'Officers').click();
  await expect(banner).toBeVisible();
  await sounding(page);

  await banner.getByRole('button', { name: 'Open alarm' }).click();
  await expect(page.getByRole('heading', { name: 'Active alarms' })).toBeVisible();
  await expect(banner).toHaveCount(0);
  await silent(page);
  await link(page, 'Settings').click();
  await expect(banner).toBeVisible();
  await silent(page);
});

test('the sound stops by itself when the alarm ends, and a second alarm sounds again', async ({ page, world }) => {
  for (const [number, name] of [['4821', 'SMITH'], ['3307', 'JONES']] as const) { await world.addOfficer(number, name); await world.phone(number); }
  await listen(page);
  await world.signIn(page);
  await page.getByRole('button', { name: 'Turn sound on' }).click();
  await world.officer('4821', 'alarms', { by: 'button' });
  await sounding(page);
  await world.officer('4821', 'alarms/cancel', { outcome: 'false_alarm' });
  await expect(page.getByRole('button', { name: 'Open alarm' })).toHaveCount(0, { timeout: 10_000 });
  await silent(page);

  // Already on the Alarms page, nobody has opened this one: it sounds until someone stops it.
  await link(page, 'Alarms').click();
  await world.officer('3307', 'alarms', { by: 'volume' });
  await sounding(page);
  await page.getByRole('button', { name: 'Stop sound' }).click();
  await expect(page.getByRole('button', { name: 'Stop sound' })).toHaveCount(0);
  await silent(page);
});

test('an alarm already active when the page opens sounds at the first click', async ({ page, world }) => {
  await world.addOfficer('4821', 'SMITH');
  await world.phone('4821');
  await world.officer('4821', 'alarms', { by: 'button' });
  await listen(page);
  await world.signIn(page);
  await expect(page.getByRole('button', { name: 'Open alarm' })).toBeVisible();
  await expect(page.getByText(SOUND_OFF)).toBeVisible();
  await page.screenshot({ path: 'test-results/sound-off.png' });
  await silent(page);
  await page.getByRole('heading', { name: 'Officers' }).click();
  await expect(page.getByText(SOUND_OFF)).toHaveCount(0);
  await sounding(page);
});

test('an alarm sounds while the page is in the background', async ({ page, world }) => {
  await world.addOfficer('4821', 'SMITH');
  await world.phone('4821');
  await listen(page);
  await world.signIn(page);
  await page.getByRole('button', { name: 'Turn sound on' }).click();
  await page.evaluate(() => {
    Object.defineProperty(document, 'hidden', { value: true });
    document.dispatchEvent(new Event('visibilitychange'));
  });
  await world.officer('4821', 'alarms', { by: 'button' });
  await sounding(page);
});

test('every page says when new alarms would not show or sound', async ({ page, world }) => {
  await world.signIn(page);
  await link(page, 'Settings').click();
  await page.route('**/api/admin/alarms', (r) => r.abort());
  await expect(page.getByText('A new alarm may not show or sound here.')).toBeVisible({ timeout: 20_000 });
  await accessible(page);
});
