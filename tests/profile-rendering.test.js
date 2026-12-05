const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const html = fs.readFileSync(path.join(__dirname, '..', 'bald_launcher_v7.html'), 'utf8').replace(/\r\n/g, '\n');

test('notification dismiss removes its history entry and associated toast', () => {
  const renderStart = html.indexOf('function renderNotifications(){');
  const removeStart = html.indexOf('function removeNotification(notificationId){', renderStart);
  const removeEnd = html.indexOf('\nfunction toggleNotificationCenter()', removeStart);
  assert.ok(renderStart >= 0 && removeStart > renderStart && removeEnd > removeStart, 'notification rendering and removal handlers should exist');

  const toast = {};
  const list = { innerHTML: '', onclick: null };
  const notificationHistory = [{
    id: 'notice-1',
    title: 'Prewarm complete',
    message: 'Profile is ready.',
    createdAt: new Date().toISOString(),
  }];
  let persistCount = 0;
  let dismissedToast = null;
  const context = {
    notificationHistory,
    baldToastByNotificationId: new Map([['notice-1', toast]]),
    document: { getElementById: id => id === 'notificationList' ? list : null },
    escapeHtml: value => String(value),
    persistNotifications: () => { persistCount += 1; },
    dismissBaldToast: value => { dismissedToast = value; },
  };
  vm.runInNewContext(
    `${html.slice(renderStart, removeEnd)}\nrenderNotifications();`,
    context,
  );

  assert.match(list.innerHTML, /data-dismiss-notification="notice-1"/);
  const button = { dataset: { dismissNotification: 'notice-1' } };
  list.onclick({ target: { closest: selector => selector === '[data-dismiss-notification]' ? button : null } });

  assert.equal(notificationHistory.length, 0);
  assert.equal(persistCount, 1);
  assert.equal(dismissedToast, toast);
  assert.match(list.innerHTML, /No notifications yet/);
});

test('notification history avoids DOM work while its popup is closed', () => {
  const start = html.indexOf('function renderNotifications(){');
  const end = html.indexOf('\nfunction removeNotification(notificationId)', start);
  assert.ok(start >= 0 && end > start, 'notification rendering handler should exist');

  const list = { innerHTML: 'unchanged' };
  let listLookups = 0;
  const context = {
    document: {
      getElementById(id) {
        if (id === 'notificationCenter') return { style: { display: 'none' } };
        if (id === 'notificationList') {
          listLookups += 1;
          return list;
        }
        return null;
      },
    },
  };
  vm.runInNewContext(`${html.slice(start, end)}\nrenderNotifications();`, context);

  assert.equal(listLookups, 0);
  assert.equal(list.innerHTML, 'unchanged');
});

test('notification preference toggle hides active toasts without clearing history', () => {
  const start = html.indexOf('function setNotificationToastsEnabled(enabled){');
  const end = html.indexOf('\nfunction setNotificationToastDuration', start);
  assert.ok(start >= 0 && end > start, 'notification visibility preference handler should exist');

  const toast = {};
  const notificationPreferences = { showToasts: true, toastDurationSeconds: 10 };
  const history = [{ id: 'notice-1' }];
  let persisted = 0;
  let rendered = 0;
  const dismissed = [];
  const context = {
    notificationPreferences,
    notificationHistory: history,
    persistNotificationPreferences: () => { persisted += 1; },
    renderNotificationSettings: () => { rendered += 1; },
    baldToastByNotificationId: new Map([['notice-1', toast]]),
    dismissBaldToast: value => dismissed.push(value),
  };
  vm.runInNewContext(`${html.slice(start, end)}\nsetNotificationToastsEnabled(false);`, context);

  assert.equal(notificationPreferences.showToasts, false);
  assert.equal(persisted, 1);
  assert.equal(rendered, 1);
  assert.deepEqual(dismissed, [toast]);
  assert.equal(history.length, 1);
});

test('notification duration preference reschedules visible toasts', () => {
  const start = html.indexOf('function setNotificationToastDuration(value){');
  const end = html.indexOf('\nfunction playErrorDing()', start);
  assert.ok(start >= 0 && end > start, 'notification duration preference handler should exist');

  const toast = {};
  const notificationPreferences = { showToasts: true, toastDurationSeconds: 10 };
  let persisted = 0;
  let rendered = 0;
  const scheduled = [];
  const context = {
    notificationPreferences,
    persistNotificationPreferences: () => { persisted += 1; },
    renderNotificationSettings: () => { rendered += 1; },
    baldToastByNotificationId: new Map([['notice-1', toast]]),
    scheduleBaldToastDismiss: value => scheduled.push(value),
  };
  vm.runInNewContext(`${html.slice(start, end)}\nsetNotificationToastDuration('2');`, context);

  assert.equal(notificationPreferences.toastDurationSeconds, 2);
  assert.equal(persisted, 1);
  assert.equal(rendered, 1);
  assert.deepEqual(scheduled, [toast]);
});

test('notification preference supports persisted short durations', () => {
  const start = html.indexOf('const notificationPreferences = (() => {');
  const end = html.indexOf('\nconst baldToastByNotificationId', start);
  assert.ok(start >= 0 && end > start, 'notification preferences should be initialized');
  const localStorage = { getItem: () => JSON.stringify({ showToasts: true, toastDurationSeconds: 1 }) };
  const preferences = vm.runInNewContext(`${html.slice(start, end)}\nnotificationPreferences`, { localStorage });
  assert.equal(preferences.toastDurationSeconds, 1);
});

test('toast close clicks dismiss the matching notification', () => {
  const start = html.indexOf('function showBaldToast(');
  const end = html.indexOf('\nwindow.alert =', start);
  assert.ok(start >= 0 && end > start, 'toast rendering and dismiss handler should exist');
  const listeners = {};
  const title = { textContent: '' };
  const message = { textContent: '' };
  const closeButton = {};
  const toast = {
    className: 'bald-toast',
    dataset: {},
    classList: { contains: () => false },
    innerHTML: '',
    addEventListener: (type, callback) => { listeners[type] = callback; },
    querySelector(selector) {
      if (selector === '.bald-toast-copy strong') return title;
      if (selector === '.bald-toast-copy span') return message;
      return closeButton;
    },
  };
  const stack = { appendChild() {} };
  let dismissedId = '';
  const context = {
    notificationPreferences: { showToasts: true, toastDurationSeconds: 10 },
    document: { getElementById: () => stack, createElement: () => toast },
    window: { setTimeout() { return 1; } },
    baldToastByNotificationId: new Map(),
    scheduleBaldToastDismiss() {},
    removeNotification: id => { dismissedId = id; },
    dismissBaldToast() {},
    playErrorDing() {},
  };
  vm.runInNewContext(`${html.slice(start, end)}\nshowBaldToast('Ready', 'Profile is ready.', 'info', 'notice-1');`, context);
  let prevented = false;
  let stopped = false;
  listeners.click({
    target: { closest: selector => selector === '.bald-toast-dismiss' ? closeButton : null },
    preventDefault() { prevented = true; },
    stopPropagation() { stopped = true; },
  });
  assert.equal(dismissedId, 'notice-1');
  assert.equal(prevented, true);
  assert.equal(stopped, true);
});

test('profile cards render profile-supplied text as escaped text', () => {
  const start = html.indexOf('function renderProfileGrid(){');
  const end = html.indexOf('\n// ---------------- New profile modal', start);
  assert.ok(start >= 0 && end > start, 'profile grid renderer should exist');
  const source = html.slice(start, end);
  const grid = { innerHTML: '' };
  const count = { textContent: '' };
  const context = {
    horizonModeActive: false,
    renderHorizonInstances() {},
    state: {
      profiles: [{
        id: 'profile-qa',
        name: '<img src=x onerror=window.name=1>',
        icon: '<svg/onload=window.name=2>',
        mcVersion: '<img src=y>',
        loader: 'vanilla',
        rendererMode: 'vanilla',
        playtimeMs: 0,
        lastPlayedAt: null,
      }],
    },
    document: {
      getElementById(id) {
        if (id === 'profileGrid') return grid;
        if (id === 'profileCount') return count;
        return { value: '' };
      },
    },
    escapeHtml(value) {
      return String(value).replace(/[&<>"']/g, character => ({
        '&': '&amp;',
        '<': '&lt;',
        '>': '&gt;',
        '"': '&quot;',
        "'": '&#39;',
      })[character]);
    },
    escapeJsString(value) {
      return String(value || '').replace(/\\/g, '\\\\').replace(/'/g, "\\'").replace(/\n/g, '\\n');
    },
    capitalize: value => String(value).charAt(0).toUpperCase() + String(value).slice(1),
    badgeClass: () => 'vanilla',
    badgeLabel: () => 'Vanilla',
    formatProfilePlaytime: () => '0 hours',
    formatProfileLastPlayed: () => 'Never played',
    profileModeLabel: profile => profile.optimizationKind === 'vanilla-fallback'
      ? 'True Vanilla'
      : profile.optimizationKind === 'sodium'
        ? 'Optimized Fabric · Sodium'
        : 'Vanilla',
  };
  vm.runInNewContext(`${source}\nrenderProfileGrid();`, context);

  assert.match(grid.innerHTML, /&lt;img src=x onerror=window\.name=1&gt;/);
  assert.match(grid.innerHTML, /&lt;svg\/onload=window\.name=2&gt;/);
  assert.match(grid.innerHTML, /&lt;img src=y&gt;/);
  assert.match(grid.innerHTML, /profile-card-activity/);
  assert.match(grid.innerHTML, /0 hours/);
  assert.match(grid.innerHTML, /Never played/);
  assert.doesNotMatch(grid.innerHTML, /<img src=/);
  assert.equal(count.textContent, '1 of 1 profile');
});

test('profile activity formatting reports cumulative hours and relative last-played time', () => {
  const start = html.indexOf('function formatProfilePlaytime');
  const end = html.indexOf('\n\n// ---------------- Profiles grid', start);
  assert.ok(start >= 0 && end > start, 'profile activity formatters should exist');
  const context = { Date };
  vm.runInNewContext(`${html.slice(start, end)}\nthis.formatProfilePlaytime=formatProfilePlaytime;this.formatProfileLastPlayed=formatProfileLastPlayed;`, context);

  assert.equal(context.formatProfilePlaytime(206 * 60 * 60 * 1000), '206 hours');
  assert.equal(context.formatProfilePlaytime(60 * 60 * 1000), '1 hour');
  assert.equal(context.formatProfilePlaytime(45 * 60 * 1000), '45 min');
  assert.equal(context.formatProfileLastPlayed(null), 'Never played');
  assert.equal(context.formatProfileLastPlayed(Date.now() - 6 * 24 * 60 * 60 * 1000), '6 days ago');
  assert.equal(context.formatProfileLastPlayed(Date.now() - 360 * 24 * 60 * 60 * 1000), '12 months ago');
});

test('server cards render server-supplied text as escaped text', () => {
  const start = html.indexOf('function renderServers(){');
  const end = html.indexOf('\nfunction openNewServerModal(', start);
  assert.ok(start >= 0 && end > start, 'server list renderer should exist');
  const source = html.slice(start, end);
  const list = { innerHTML: '' };
  const context = {
    state: {
      servers: [{
        id: 'server-qa',
        name: '<img src=x onerror=window.name=1>',
        mcVersion: '<img src=y>',
        serverType: '<svg/onload=window.name=2>',
        status: 'idle',
      }],
    },
    document: { getElementById: id => id === 'serverList' ? list : null },
    escapeHtml(value) {
      return String(value).replace(/[&<>"']/g, character => ({
        '&': '&amp;',
        '<': '&lt;',
        '>': '&gt;',
        '"': '&quot;',
        "'": '&#39;',
      })[character]);
    },
    escapeJsString(value) {
      return String(value || '').replace(/\\/g, '\\\\').replace(/'/g, "\\'").replace(/\n/g, '\\n');
    },
  };
  vm.runInNewContext(`${source}\nrenderServers();`, context);

  assert.match(list.innerHTML, /&lt;img src=x onerror=window\.name=1&gt;/);
  assert.match(list.innerHTML, /&lt;img src=y&gt;/);
  assert.match(list.innerHTML, /&lt;SVG\/ONLOAD=WINDOW\.NAME=2&gt;/);
  assert.doesNotMatch(list.innerHTML, /<img src=/);
  assert.doesNotMatch(list.innerHTML, /<svg\/onload=/);
});

test('account cards escape identity text, colors, and inline action IDs', () => {
  const start = html.indexOf('function renderAccounts(){');
  const end = html.indexOf('\nfunction getActiveAccount(', start);
  assert.ok(start >= 0 && end > start, 'account list renderer should exist');
  const source = html.slice(start, end);
  const elements = new Map([
    ['accountList', { innerHTML: '' }],
    ['acc-active-av', { style: {}, textContent: '' }],
    ['acc-active-name', { textContent: '' }],
    ['acc-active-type', { textContent: '' }],
    ['titlebarAv', { textContent: '' }],
    ['titlebarName', { textContent: '' }],
  ]);
  const context = {
    state: {
      activeAccountId: 'active',
      accounts: [
        {
          id: `qa' );window.name=3;//`,
          name: '<img src=x onerror=window.name=1>',
          type: '<svg/onload=window.name=2>',
          initials: '<img src=y>',
          accent: 'red" onmouseover="window.name=4',
          fg: 'blue',
        },
        { id: 'active', name: 'Active', type: 'Offline', initials: 'A', accent: '#000', fg: '#fff' },
      ],
    },
    document: { getElementById: id => elements.get(id) },
    escapeHtml(value) {
      return String(value).replace(/[&<>"']/g, character => ({
        '&': '&amp;',
        '<': '&lt;',
        '>': '&gt;',
        '"': '&quot;',
        "'": '&#39;',
      })[character]);
    },
    escapeJsString(value) {
      return String(value || '').replace(/\\/g, '\\\\').replace(/'/g, "\\'").replace(/\n/g, '\\n');
    },
    renderCosmeticsPanel() {},
  };
  vm.runInNewContext(`${source}\nrenderAccounts();`, context);
  const markup = elements.get('accountList').innerHTML;

  assert.match(markup, /&lt;img src=x onerror=window\.name=1&gt;/);
  assert.match(markup, /&lt;svg\/onload=window\.name=2&gt;/);
  assert.match(markup, /&lt;img src=y&gt;/);
  assert.match(markup, /red&quot; onmouseover=&quot;window\.name=4/);
  assert.match(markup, /qa\\&#39; \);window\.name=3;\/\//);
  assert.doesNotMatch(markup, /<img src=/);
  assert.doesNotMatch(markup, /<svg\/onload=/);
});
