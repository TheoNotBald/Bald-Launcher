const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const html = fs.readFileSync(path.join(__dirname, '..', 'bald_launcher_v7.html'), 'utf8').replace(/\r\n/g, '\n');

function getFunctionSource(signature, nextSignature) {
  const start = html.indexOf(signature);
  const end = html.indexOf(nextSignature, start);
  assert.ok(start >= 0 && end > start, `${signature} should exist`);
  return html.slice(start, end);
}

function escapeContext() {
  const escapeHtml = value => String(value).replace(/[&<>"']/g, character => ({
    '&': '&amp;',
    '<': '&lt;',
    '>': '&gt;',
    '"': '&quot;',
    "'": '&#39;',
  })[character]);
  const escapeJsString = value => String(value ?? '').replace(/\\/g, '\\\\').replace(/'/g, "\\'").replace(/\r/g, '\\r').replace(/\n/g, '\\n').replace(/\u2028/g, '\\u2028').replace(/\u2029/g, '\\u2029');
  return { escapeHtml, escapeJsString, escapeInlineHandlerArg: value => escapeHtml(escapeJsString(value)) };
}

function browseErrorContext(searchContent) {
  const elements = new Map([
    ['browseSearch', { value: '' }],
    ['browseStatus', { textContent: '' }],
    ['browseResults', { innerHTML: '' }],
    ['browsePagination', { innerHTML: '' }],
  ]);
  return {
    ...escapeContext(),
    horizonModeActive: false,
    browseRequestId: 0,
    browsePage: 1,
    currentProfileId: 'qa-profile',
    currentServerId: null,
    browseTypeFilter: 'all',
    browseSource: 'modrinth',
    browseInstalledModInventory: { warning: '' },
    state: {},
    launcherBridge: { searchContent },
    document: { getElementById: id => elements.get(id) || null },
    getProfile: () => ({ id: 'qa-profile', loader: 'fabric', mcVersion: '1.21.1' }),
    getServer: () => null,
    elements,
  };
}

test('provider browse errors render as inert text for failures and thrown errors', async () => {
  const source = getFunctionSource('async function runBrowseSearch(){', '\nfunction closeModDetails(');
  const payload = '<img src=x onerror=window.name=1>';

  for (const searchContent of [
    async () => ({ ok: false, error: payload }),
    async () => { throw new Error(payload); },
  ]) {
    const context = browseErrorContext(searchContent);
    await vm.runInNewContext(`${source}\nrunBrowseSearch();`, context);
    const markup = context.elements.get('browseResults').innerHTML;
    assert.match(markup, /&lt;img src=x onerror=window\.name=1&gt;/);
    assert.doesNotMatch(markup, /<img src=/);
  }
});

test('modpack results escape provider-controlled fields and keep project links inert', async () => {
  const paginationSource = getFunctionSource('function renderModpackPagination(){', '\nfunction setModpackPage(');
  const source = `${paginationSource}\n${getFunctionSource('async function runModpackSearch(){', '\nfunction closeModpackDetails(')}`;
  const elements = new Map([
    ['modpackServerSelect', { value: '' }],
    ['modpackSearch', { value: '' }],
    ['modpackSort', { value: 'relevance' }],
    ['modpackPageSize', { value: '20' }],
    ['modpackStatus', { textContent: '' }],
    ['modpackResults', { innerHTML: '' }],
    ['modpackPagination', { innerHTML: '' }],
  ]);
  const context = {
    ...escapeContext(),
    modpackRequestId: 0,
    modpackSource: 'modrinth',
    modpackContext: 'profile',
    modpackTarget: 'new-profile',
    modpackPage: 1,
    modpackPageSize: 20,
    modpackTotalPages: 1,
    modpackTotalHits: 0,
    modpackByKey: {},
    modpackDetailRequestId: 0,
    activeModpackKey: '',
    activeModpackDetails: null,
    MODPACK_LOADERS: [{ id: 'fabric', label: 'Fabric' }],
    launcherBridge: {
      searchModpacks: async () => ({
        ok: true,
        hits: [{
          source: 'modrinth',
          id: `qa' onclick="window.name=1`,
          name: '<img src=x onerror=window.name=2>',
          author: 'Creator',
          desc: 'QA pack',
          downloads: 1,
          followers: 2,
          projectUrl: 'javascript:window.name=3',
          loaders: ['fabric'],
        }],
      }),
    },
    document: { getElementById: id => elements.get(id) || null },
    capitalize: value => String(value || '').replace(/^./, char => char.toUpperCase()),
    formatModpackUpdated: () => 'Updated today',
    getModpackLoaderLabel: loader => loader === 'fabric' ? 'Fabric' : String(loader),
    getServer: () => null,
  };

  await vm.runInNewContext(`${source}\nrunModpackSearch();`, context);
  const markup = elements.get('modpackResults').innerHTML;
  assert.doesNotMatch(markup, /href="javascript:/i);
  assert.match(markup, /&lt;img src=x onerror=window\.name=2&gt;/);
  assert.doesNotMatch(markup, /<img src=/);
  assert.doesNotMatch(markup, /onclick="openModpackDetails\('modrinth:qa' onclick=/);
});

test('modpack search is unfiltered and requests the selected result page and sort order', async () => {
  const paginationSource = getFunctionSource('function renderModpackPagination(){', '\nfunction setModpackPage(');
  const pageSource = getFunctionSource('function setModpackPage(', '\nfunction formatModpackUpdated(');
  const source = `${paginationSource}\n${pageSource}\n${getFunctionSource('async function runModpackSearch(){', '\nfunction closeModpackDetails(')}`;
  const elements = new Map([
    ['modpackServerSelect', { value: '' }],
    ['modpackSearch', { value: '' }],
    ['modpackSort', { value: 'downloads' }],
    ['modpackPageSize', { value: '20' }],
    ['modpackStatus', { textContent: '' }],
    ['modpackResults', { innerHTML: '' }],
    ['modpackPagination', { innerHTML: '' }],
  ]);
  const requests = [];
  const context = {
    ...escapeContext(),
    modpackRequestId: 0,
    modpackSource: 'modrinth',
    modpackContext: 'profile',
    modpackTarget: 'profile',
    modpackPage: 1,
    modpackPageSize: 20,
    modpackTotalPages: 1,
    modpackTotalHits: 0,
    modpackByKey: {},
    modpackRequestId: 0,
    MODPACK_LOADERS: [],
    launcherBridge: {
      searchModpacks: async params => {
        requests.push(params);
        return { ok: true, hits: [], totalHits: 61 };
      },
    },
    document: { getElementById: id => elements.get(id) || null },
    capitalize: value => String(value || ''),
    formatModpackUpdated: () => 'Updated today',
    getModpackLoaderLabel: String,
    getServer: () => null,
  };

  await vm.runInNewContext(`${source}\nrunModpackSearch();`, context);
  assert.match(elements.get('modpackPagination').innerHTML, /Page 1 of 4/);
  assert.deepEqual(Object.keys(requests[0]), ['query', 'source', 'page', 'sort', 'limit']);
  assert.equal(requests[0].sort, 'downloads');
  assert.equal(requests[0].limit, 20);
  await vm.runInNewContext('setModpackPage(2);', context);
  assert.equal(requests[0].page, 1);
  assert.equal(requests[1].page, 2);
  assert.match(elements.get('modpackPagination').innerHTML, /Page 2 of 4/);
});

test('modpack search has no compatibility filters while version filters default to All', () => {
  assert.doesNotMatch(html, /id="modpackLoaderFilter"/);
  assert.doesNotMatch(html, /id="modpackVersionFilter"/);
  assert.match(html, /id="modpackChannelFilter"[^>]*aria-label="Filter versions by release channel"[\s\S]*?<option value="">All channels<\/option>/);
  assert.match(html, /id="modpackGameVersionFilter"[^>]*aria-label="Filter versions by Minecraft version"[\s\S]*?<option value="">All game versions<\/option>/);
  assert.match(html, /#modpackInstallerModal \.search-box\{[^}]*-webkit-app-region:no-drag;user-select:text;-webkit-user-select:text/);
});

test('version rows stay installable across destinations and pass the exact selected release', () => {
  const source = getFunctionSource('function renderModpackVersionRows(){', '\nfunction renderModpackDetailContent(');
  const elements = new Map([
    ['modpackChannelFilter', { value: '' }],
    ['modpackGameVersionFilter', { value: '' }],
    ['modpackVersionRows', { innerHTML: '' }],
  ]);
  const context = {
    ...escapeContext(),
    activeModpackDetails: {
      versions: [
        { id: 'release-id', name: 'Release 2.0', channel: 'release', gameVersions: ['1.21.1'], loaders: ['fabric'], installable: true },
        { id: 'beta-id', name: 'Beta 2.1', channel: 'beta', gameVersions: ['1.21.5'], loaders: ['neoforge'], installable: true },
      ],
    },
    getModpackLoaderLabel: loader => loader === 'neoforge' ? 'NeoForge' : 'Fabric',
    formatModpackUpdated: () => 'Updated today',
    document: { getElementById: id => elements.get(id) || null },
  };
  vm.runInNewContext(`${source}\nrenderModpackVersionRows();`, context);
  const allRows = elements.get('modpackVersionRows').innerHTML;
  assert.match(allRows, /installModpackRelease\('release-id','1\.21\.1','fabric'\)/);
  assert.match(allRows, /installModpackRelease\('beta-id','1\.21\.5','neoforge'\)/);
  assert.doesNotMatch(allRows, /Incompatible/);
  assert.doesNotMatch(allRows, /disabled/);
  elements.get('modpackChannelFilter').value = 'beta';
  vm.runInNewContext('renderModpackVersionRows();', context);
  assert.match(elements.get('modpackVersionRows').innerHTML, /beta-id/);
  assert.doesNotMatch(elements.get('modpackVersionRows').innerHTML, /release-id/);
});

test('profile install choice presents create-new and add-existing as the only destinations', () => {
  const source = getFunctionSource('function renderModpackInstallChoiceOptions(){', '\nfunction installableModpackReleases(');
  const elements = new Map([
    ['modpackInstallChoiceTitle', { textContent: '' }],
    ['modpackInstallChoiceIntro', { textContent: '' }],
    ['modpackInstallChoiceOptions', { innerHTML: '', hidden: false }],
    ['modpackInstallChoiceForm', { hidden: false }],
    ['modpackInstallChoiceBack', { hidden: false }],
    ['modpackInstallChoiceConfirm', { disabled: false, textContent: '' }],
    ['modpackInstallChoiceStatus', { textContent: '' }],
  ]);
  const context = {
    modpackContext: 'profile',
    modpackInstallIntent: { hit: { name: 'Example Pack' } },
    document: { getElementById: id => elements.get(id) || null },
  };
  vm.runInNewContext(`${source}\nrenderModpackInstallChoiceOptions();`, context);
  const options = elements.get('modpackInstallChoiceOptions').innerHTML;
  assert.match(options, /Create a new profile/);
  assert.match(options, /Add to an existing profile/);
  assert.doesNotMatch(options, /Existing server|Create server/);
  assert.equal(elements.get('modpackInstallChoiceForm').hidden, true);
});

test('new-profile confirmation sends the exact release and chosen compatibility options', async () => {
  const source = getFunctionSource('async function confirmModpackInstallChoice(){', '\nfunction openModpackGalleryImage(');
  const elements = new Map([
    ['modpackInstallChoiceStatus', { textContent: '' }],
    ['modpackInstallChoiceConfirm', { disabled: false }],
    ['modpackInstallName', { value: 'Example Pack' }],
    ['modpackInstallMcVersion', { value: '1.21.5' }],
    ['modpackInstallLoader', { value: 'neoforge' }],
  ]);
  const calls = [];
  const context = {
    modpackInstallIntent: {
      hit: { source: 'modrinth', id: 'project-id', name: 'Example Pack' },
      release: { id: 'selected-version', gameVersions: ['1.21.5'], loaders: ['neoforge'] },
    },
    modpackInstallTarget: 'profile-new',
    modpackInstallBusy: false,
    document: { getElementById: id => elements.get(id) || null },
    launcherBridge: {
      installModpackToProfile: async payload => {
        calls.push(payload);
        return { ok: false, error: 'Test stop before state mutation.' };
      },
    },
  };
  await vm.runInNewContext(`${source}\nconfirmModpackInstallChoice();`, context);
  assert.equal(calls.length, 1);
  assert.equal(calls[0].versionId, 'selected-version');
  assert.equal(calls[0].mcVersion, '1.21.5');
  assert.equal(calls[0].loader, 'neoforge');
  assert.equal(calls[0].name, 'Example Pack');
  assert.match(elements.get('modpackInstallChoiceStatus').textContent, /Test stop/);
});

test('modpack descriptions sanitize embedded and entity-encoded HTML', () => {
  const source = getFunctionSource('function renderModpackDescription(', '\nfunction renderModpackVersionFilters(');
  const text = value => ({ nodeType: 3, nodeValue: value });
  const element = (tagName, children = [], href = '') => ({
    nodeType: 1,
    tagName: tagName.toUpperCase(),
    childNodes: children,
    getAttribute: name => name === 'href' ? href : null,
  });
  const roots = [
    element('p', [text('Useful '), element('strong', [text('description')])]),
    element('script', [text('window.compromised = true')]),
    element('a', [text('safe link')], 'https://example.test/'),
    element('a', [text('unsafe link')], 'javascript:alert(1)'),
    element('img', [], 'https://example.test/image.png'),
  ];
  const parsedMarkup = [];
  const context = {
    ...escapeContext(),
    URL,
    document: {
      createElement: () => ({
        content: { childNodes: roots, textContent: '<p>Decoded HTML</p>' },
        set innerHTML(value) { parsedMarkup.push(value); },
      }),
    },
    parsedMarkup,
  };
  const outputs = vm.runInNewContext(`${source}\nJSON.stringify([renderModpackDescription('<p>Raw</p>'),renderModpackDescription('&lt;p&gt;Entity encoded&lt;/p&gt;'),renderModpackDescription('[guide](https://example.test/guide)'),renderModpackDescription('[![How to install](https://example.test/preview.png)](https://example.test/install)')]);`, context);
  for (const output of JSON.parse(outputs).slice(0, 2)) {
    assert.match(output, /<p>Useful <strong>description<\/strong><\/p>/);
    assert.match(output, /href="https:\/\/example\.test\/" target="_blank" rel="noopener noreferrer"/);
    assert.doesNotMatch(output, /window\.compromised|javascript:|<img/);
  }
  assert.match(JSON.parse(outputs)[2], /<a href="https:\/\/example\.test\/guide" target="_blank" rel="noopener noreferrer">guide<\/a>/);
  assert.match(JSON.parse(outputs)[3], /<a href="https:\/\/example\.test\/install" target="_blank" rel="noopener noreferrer">How to install<\/a>/);
  assert.doesNotMatch(JSON.parse(outputs)[3], /preview\.png/);
  assert.ok(parsedMarkup.includes('<p>Decoded HTML</p>'));
});

test('gallery markup opens images in an enlarged lightbox', () => {
  assert.match(html, /class="modpack-gallery-image-button"[^>]+onclick="openModpackGalleryImage/);
  assert.match(html, /id="modpackGalleryLightbox"[^>]+role="dialog"/);
  assert.match(html, /function closeModpackGalleryImage\(\)/);
  assert.match(html, /if \(event\.key === 'Escape' && document\.getElementById\('modpackGalleryLightbox'\)[\s\S]*?closeModpackGalleryImage\(\)/);
});

test('modpack details use one main vertical scroll area and higher contrast colors', () => {
  assert.match(html, /\.modpack-detail-view\{overflow-x:hidden;overflow-y:auto/);
  assert.match(html, /\.modpack-detail-main\{[^}]*overflow:visible/);
  assert.match(html, /\.modpack-version-table-wrap\{[^}]*overflow-x:auto;overflow-y:hidden/);
  assert.match(html, /--text-secondary:#b3bfce;--text-muted:#8795a6/);
});

test('unavailable cosmetic textures do not stop other 3D thumbnail renders', async () => {
  const source = getFunctionSource('function updateCosmeticThumbnail(', '\nfunction renderCosmeticsPanel(){');
  const unavailableMessage = '3D preview unavailable. Check or re-import this texture.';
  const tiles = [
    { dataset: { cosmeticThumbnail: 'missing-skin' }, innerHTML: '<img>', textContent: '', title: '' },
    { dataset: { cosmeticThumbnail: 'valid-skin' }, innerHTML: '<img>', textContent: '', title: '' },
  ];
  const selectedSkinPreview = { innerHTML: '<img>', textContent: '' };
  const canvas = { toDataURL: () => 'data:image/png;base64,capture' };
  const cosmetics = {
    skin: { id: 'missing-skin', filePath: 'missing.png' },
    cape: null,
    model: 'classic',
  };
  const warnings = [];
  const context = {
    cosmeticThumbnailCache: new Map(),
    cosmeticThumbnailRequests: new Map([
      ['missing-skin', { kind: 'skin', item: { id: 'missing-skin', name: 'Missing skin', filePath: 'missing.png' } }],
      ['valid-skin', { kind: 'skin', item: { id: 'valid-skin', name: 'Valid skin', filePath: 'valid.png' } }],
    ]),
    cosmeticThumbnailRequestId: 0,
    cosmeticThumbnailRenderer: null,
    cosmeticThumbnailKey: (_kind, item) => item.id,
    getAccountCosmeticsSnapshot: () => cosmetics,
    capitalize: value => value,
    escapeHtml: value => String(value),
    console: { warn: (...args) => warnings.push(args) },
    window: {
      MinecraftPlayerPreview: class {
        constructor() {
          this.viewer = { playerObject: { rotation: { y: 0 } }, render() {} };
        }
        setVisible() {}
        async setAppearance(skin) {
          if (skin.filePath === 'missing.png') throw new Error('Texture file is unavailable.');
        }
      },
    },
    document: {
      querySelectorAll: () => tiles,
      getElementById: id => ({
        cosmeticThumbnailCanvas: canvas,
        selectedSkinPreview,
      })[id] || null,
    },
  };

  await vm.runInNewContext(`${source}\nrenderCosmeticLibraryThumbnails();`, context);

  assert.equal(tiles[0].textContent, unavailableMessage);
  assert.equal(selectedSkinPreview.textContent, unavailableMessage);
  assert.match(tiles[1].innerHTML, /data:image\/png;base64,capture/);
  assert.equal(warnings.length, 1);
});

test('profile library markup refresh preserves its scroll viewport', () => {
  const source = getFunctionSource('function setLibraryMarkup(', '\nfunction renderLibrary(){');
  const viewport = { scrollTop: 140, scrollHeight: 500, clientHeight: 200 };
  const list = {
    innerHTML: '<old-content>',
    closest: selector => selector === '.library-view' ? viewport : null,
  };
  vm.runInNewContext(`${source}\nsetLibraryMarkup(list, '<new-content>');`, { list });
  assert.equal(list.innerHTML, '<new-content>');
  assert.equal(viewport.scrollTop, 140);
});

test('wheel recovery routes stale targets to the scrollable area under the pointer only', () => {
  const scriptStart = html.lastIndexOf('<script>');
  const scriptEnd = html.lastIndexOf('</script>');
  assert.ok(scriptStart >= 0 && scriptEnd > scriptStart, 'wheel recovery script should exist');
  const source = html.slice(scriptStart + '<script>'.length, scriptEnd);
  class MockElement {
    constructor({ overflowY = 'visible', scrollHeight = 0, clientHeight = 0, scrollTop = 0, parentElement = null } = {}) {
      Object.assign(this, { overflowY, scrollHeight, clientHeight, scrollTop, parentElement });
    }
  }
  const root = new MockElement();
  const scrollArea = new MockElement({
    overflowY: 'auto',
    scrollHeight: 600,
    clientHeight: 200,
    parentElement: root,
  });
  const targetUnderPointer = new MockElement({ parentElement: scrollArea });
  let wheelHandler;
  const document = {
    documentElement: root,
    addEventListener(type, callback, options) {
      assert.equal(type, 'wheel');
      assert.equal(options.capture, true);
      assert.equal(options.passive, false);
      wheelHandler = callback;
    },
    elementFromPoint: () => targetUnderPointer,
  };
  vm.runInNewContext(source, {
    Element: MockElement,
    document,
    getComputedStyle: element => ({ overflowY: element.overflowY }),
  });

  let prevented = false;
  wheelHandler({
    defaultPrevented: false,
    ctrlKey: false,
    deltaY: 120,
    deltaMode: 0,
    clientX: 10,
    clientY: 10,
    target: new MockElement(),
    preventDefault() { prevented = true; },
  });
  assert.equal(scrollArea.scrollTop, 120);
  assert.equal(prevented, true);

  const outside = new MockElement();
  document.elementFromPoint = () => outside;
  prevented = false;
  wheelHandler({
    defaultPrevented: false,
    ctrlKey: false,
    deltaY: 120,
    deltaMode: 0,
    clientX: 10,
    clientY: 10,
    target: new MockElement(),
    preventDefault() { prevented = true; },
  });
  assert.equal(scrollArea.scrollTop, 120);
  assert.equal(prevented, false);
});

test('inline handler arguments escape both JavaScript string delimiters and HTML attributes', () => {
  const helper = getFunctionSource('function escapeHtml(value){', '\nfunction buildRaw(');
  const context = escapeContext();
  vm.runInNewContext(`${helper}\nthis.escapeInlineHandlerArg = escapeInlineHandlerArg;`, context);
  const escaped = context.escapeInlineHandlerArg(`a'\" onclick="x\n\u2028`);
  assert.match(escaped, /&#39;/);
  assert.match(escaped, /&quot;/);
  assert.match(escaped, /\\n/);
  assert.match(escaped, /\\u2028/);
});
