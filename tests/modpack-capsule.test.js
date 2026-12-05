const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const root = path.join(__dirname, '..');
const html = fs.readFileSync(path.join(root, 'bald_launcher_v7.html'), 'utf8');
const main = fs.readFileSync(path.join(root, 'main.js'), 'utf8');

function getFunctionSource(source, start, end) {
  const startIndex = source.indexOf(start);
  assert.notEqual(startIndex, -1, `Missing function: ${start}`);
  const endIndex = source.indexOf(end, startIndex);
  assert.notEqual(endIndex, -1, `Missing function boundary: ${end}`);
  return source.slice(startIndex, endIndex);
}

function escapeHtml(value) {
  return String(value ?? '').replace(/[&<>"']/g, character => ({
    '&': '&amp;',
    '<': '&lt;',
    '>': '&gt;',
    '"': '&quot;',
    "'": '&#39;',
  })[character]);
}

test('description typography collapses source whitespace and tightens block spacing', () => {
  assert.match(html, /\.modpack-description\{[^}]*line-height:1\.55;[^}]*white-space:normal/);
  assert.match(html, /\.modpack-description p\{margin:0 0 8px;\}/);
  assert.match(html, /\.modpack-description ul,\.modpack-description ol\{margin:0 0 8px;/);
  assert.match(html, /\.modpack-description pre\{white-space:pre-wrap/);
});

test('profile library groups linked pack contents and excludes them from Update all', () => {
  const packId = 'modpack:modrinth:sample-pack';
  const profile = {
    id: 'profile-1',
    mcVersion: '1.21.1',
    loader: 'fabric',
    modpackIconUrl: null,
    modpacks: [{ id: packId, name: 'Sample Pack' }],
    mods: [
      { id: 'linked-mod', name: 'Linked Mod', type: 'mod', modpack: true, modpackBundleId: packId, updateAvailable: true, source: 'modrinth' },
      { id: 'linked-resource', name: 'Pack Texture', type: 'resourcepack', modpack: true, modpackBundleId: packId },
      { id: 'standalone', name: 'Standalone', type: 'mod', updateAvailable: true, source: 'modrinth' },
    ],
  };
  const elements = new Map([
    ['libraryList', { innerHTML: '' }],
    ['updateAllContentButton', { disabled: true, textContent: '' }],
    ['libraryInventoryStatus', { textContent: '' }],
  ]);
  const renderedCapsules = [];
  const renderedItems = [];
  const checkedPacks = [];
  const source = getFunctionSource(html, 'function setLibraryMarkup(', '\nasync function refreshProfileContent(');
  const context = {
    currentProfileId: profile.id,
    libraryTypeFilter: 'all',
    librarySearchTerm: '',
    profileContentUpdatesInProgress: false,
    setCapsuleSelectionControls: () => {},
    getProfile: () => profile,
    getModpackBundleId: item => item.modpackBundleId || '',
    checkModpackCapsuleUpdate: id => checkedPacks.push(id),
    renderModpackCapsule: (pack, items, _profile, _profileId, count) => {
      renderedCapsules.push({ pack, items, count });
      return `<capsule>${escapeHtml(pack.name)}</capsule>`;
    },
    renderLibraryItem: item => {
      renderedItems.push(item);
      return `<item>${escapeHtml(item.name)}</item>`;
    },
    document: { getElementById: id => elements.get(id) || null },
  };

  vm.runInNewContext(`${source}\nrenderLibrary();`, context);

  assert.equal(renderedCapsules.length, 1);
  assert.equal(renderedCapsules[0].count, 2);
  assert.deepEqual(Array.from(renderedCapsules[0].items, item => item.id), ['linked-mod', 'linked-resource']);
  assert.deepEqual(renderedItems.map(item => item.id), ['standalone']);
  assert.ok(elements.get('libraryList').innerHTML.indexOf('<capsule>') < elements.get('libraryList').innerHTML.indexOf('<item>'));
  assert.equal(elements.get('updateAllContentButton').disabled, false);
  assert.deepEqual(checkedPacks, [packId]);
  profile.mods[2].updateAvailable = false;
  vm.runInNewContext(`${source}\nrenderLibrary();`, context);
  assert.equal(elements.get('updateAllContentButton').disabled, true, 'pack-managed updates are not included in Update all');
});

test('local capsules group mods without excluding those mods from Update all', () => {
  const capsuleId = 'capsule:local-1';
  const profile = {
    id: 'profile-2',
    mcVersion: '1.21.1',
    loader: 'fabric',
    modpacks: [{ id: capsuleId, source: 'local', name: 'Local set' }],
    mods: [
      { id: 'capsule-mod', name: 'Capsule Mod', type: 'mod', capsuleId, updateAvailable: true, source: 'modrinth' },
      { id: 'standalone', name: 'Standalone', type: 'mod', updateAvailable: false },
    ],
  };
  const elements = new Map([
    ['libraryList', { innerHTML: '' }],
    ['updateAllContentButton', { disabled: true, textContent: '' }],
    ['libraryInventoryStatus', { textContent: '' }],
  ]);
  const renderedCapsules = [];
  const renderedItems = [];
  const source = getFunctionSource(html, 'function setLibraryMarkup(', '\nasync function refreshProfileContent(');
  const context = {
    currentProfileId: profile.id,
    libraryTypeFilter: 'all',
    librarySearchTerm: '',
    profileContentUpdatesInProgress: false,
    setCapsuleSelectionControls: () => {},
    getProfile: () => profile,
    getModpackBundleId: item => item.modpackBundleId || '',
    checkModpackCapsuleUpdate: () => assert.fail('Local capsules must not check for provider updates'),
    renderModpackCapsule: (pack, items) => {
      renderedCapsules.push({ pack, items });
      return '<capsule>Local set</capsule>';
    },
    renderLibraryItem: item => {
      renderedItems.push(item);
      return `<item>${escapeHtml(item.name)}</item>`;
    },
    document: { getElementById: id => elements.get(id) || null },
  };
  vm.runInNewContext(`${source}\nrenderLibrary();`, context);
  assert.equal(renderedCapsules.length, 1);
  assert.equal(renderedCapsules[0].pack.source, 'local');
  assert.deepEqual(Array.from(renderedCapsules[0].items, item => item.id), ['capsule-mod']);
  assert.deepEqual(renderedItems.map(item => item.id), ['standalone']);
  assert.equal(elements.get('updateAllContentButton').disabled, false);
});

test('linked pack rows get one manual capsule update action, not individual updates', () => {
  const capsuleSource = getFunctionSource(html, 'function renderModpackCapsule(', '\nfunction toggleModpackCapsule(');
  const itemSource = getFunctionSource(html, 'function renderLibraryItem(', '\nfunction renderModpackCapsule(');
  const pack = {
    id: 'bundle',
    name: 'Pack',
    version: '1.0',
    minecraftVersion: '1.21.1',
    loader: 'fabric',
  };
  const item = {
    id: 'member',
    name: 'Included Mod',
    type: 'mod',
    fileName: 'included.jar',
    enabled: true,
    source: 'modrinth',
    modpack: true,
    modpackName: 'Pack',
    modpackBundleId: 'bundle',
    updateAvailable: true,
  };
  const key = 'profile-1::bundle';
  const context = {
    modpackCapsuleUpdates: new Map([[key, { status: 'available', latestVersionId: '2', latestVersion: '2.0' }]]),
    expandedModpackCapsules: new Set([key]),
    modpackCapsuleUpdatesInProgress: new Set(),
    capsuleSelectionMode: false,
    selectedCapsuleItemIds: new Set(),
    getModpackCapsuleCacheKey: (profileId, id) => `${profileId}::${id}`,
    renderModpackCapsuleArt: () => '<art>',
    renderLibraryItem: () => '<included-mod>',
    escapeHtml,
    escapeInlineHandlerArg: value => String(value),
    getModpackBundleId: item => item.modpackBundleId || '',
    capitalize: value => String(value).toUpperCase(),
    buildThumbMarkup: () => '<icon>',
  };
  const capsule = vm.runInNewContext(`${capsuleSource}\nrenderModpackCapsule(pack, [item], { mcVersion: '1.21.1', loader: 'fabric' }, 'profile-1', 1);`, { ...context, pack, item });
  const member = vm.runInNewContext(`${itemSource}\nrenderLibraryItem(item, { modpackIconUrl: null });`, { ...context, item });

  assert.match(capsule, /onclick="updateModpackCapsule\('bundle'\)"/);
  assert.doesNotMatch(capsule, /onclick="updateAllProfileContent/);
  assert.match(capsule, /Pack updates are manual and are not included in Update all/);
  assert.doesNotMatch(member, /content-version-btn|content-update-btn/);
  assert.match(member, /class="li-toggle"/);
});

test('update previews classify added, changed, and removed files while excluding detached paths', () => {
  const normalizeSource = getFunctionSource(main, 'function normalizeModpackFileManifest(', '\nfunction classifyModpackFileChanges(');
  const classifySource = getFunctionSource(main, 'function classifyModpackFileChanges(', '\nconst pendingModpackUpdatePreviews');
  const result = JSON.parse(vm.runInNewContext(`${normalizeSource}\n${classifySource}\nJSON.stringify(classifyModpackFileChanges(current, next, ['mods/detached.jar']));`, {
    normalizeModpackRelativePath: value => String(value || '').replace(/\\/g, '/'),
    current: [
      { path: 'mods/sample.jar', sha1: 'a'.repeat(40), size: 10 },
      { path: 'config/old.json', size: 4 },
      { path: 'mods/detached.jar', size: 7 },
    ],
    next: [
      { path: 'mods/sample.jar', sha1: 'b'.repeat(40), size: 11 },
      { path: 'config/new.json', size: 8 },
      { path: 'mods/detached.jar', size: 9 },
    ],
  }));
  assert.deepEqual(result.added.map(file => file.path), ['config/new.json']);
  assert.deepEqual(result.changed.map(file => file.path), ['mods/sample.jar']);
  assert.deepEqual(result.removed.map(file => file.path), ['config/old.json']);
});

test('detaching a pack mod keeps its file path and excludes it from later pack ownership', () => {
  const source = getFunctionSource(main, 'function detachModpackItem(', '\nfunction createLocalModpackCapsule(');
  const profile = {
    mods: [{ id: 'one', type: 'mod', fileName: 'one.jar', modpack: true, modpackBundleId: 'bundle', modpackPath: 'mods/one.jar' }],
    modpacks: [{ id: 'bundle', source: 'modrinth', projectId: 'pack', files: ['mods/one.jar'], fileManifest: [{ path: 'mods/one.jar', size: 10 }] }],
  };
  const result = JSON.parse(vm.runInNewContext(`${source}\nJSON.stringify(detachModpackItem(profile, 'bundle', 'one'));`, {
    profile,
    getModpackContentRelativePath: entry => entry.modpackPath,
    normalizeInstalledContent: entry => ({ ...entry }),
  }));
  assert.equal(result.mods[0].modpack, false);
  assert.equal(result.mods[0].fileName, 'one.jar');
  assert.deepEqual(result.modpacks[0].files, []);
  assert.deepEqual(result.modpacks[0].detachedPaths, ['mods/one.jar']);
});

test('detached paths are removed from update staging so installed files are not overwritten', () => {
  const source = getFunctionSource(main, 'function removeDetachedModpackStagedFiles(', '\nfunction normalizeInstalledContent(');
  const tempRoot = fs.mkdtempSync(path.join(require('node:os').tmpdir(), 'bald-capsule-test-'));
  const staging = path.join(tempRoot, 'staging');
  const profileRoot = path.join(tempRoot, 'profile');
  fs.mkdirSync(path.join(staging, 'mods'), { recursive: true });
  fs.mkdirSync(path.join(profileRoot, 'mods'), { recursive: true });
  fs.writeFileSync(path.join(staging, 'mods', 'one.jar'), 'pack update');
  fs.writeFileSync(path.join(profileRoot, 'mods', 'one.jar'), 'detached local file');
  try {
    vm.runInNewContext(`${source}\nremoveDetachedModpackStagedFiles(staging, ['mods/one.jar']);`, {
      fs,
      path,
      staging,
      normalizeModpackRelativePath: value => String(value || '').replace(/\\/g, '/').replace(/^\/+/, ''),
    });
    fs.cpSync(staging, profileRoot, { recursive: true, force: true });
    assert.equal(fs.readFileSync(path.join(profileRoot, 'mods', 'one.jar'), 'utf8'), 'detached local file');
  } finally {
    fs.rmSync(tempRoot, { recursive: true, force: true });
  }
});

test('creating a local capsule groups selected standalone mods without marking files pack-managed', () => {
  const source = getFunctionSource(main, 'function createLocalModpackCapsule(', '\nfunction unlinkModpackFromProfile(');
  const profile = {
    mcVersion: '1.21.1',
    loader: 'fabric',
    mods: [
      { id: 'one', name: 'One', type: 'mod', fileName: 'one.jar', modpack: false },
      { id: 'two', name: 'Two', type: 'mod', fileName: 'two.jar', modpack: false },
    ],
    modpacks: [],
  };
  const result = JSON.parse(vm.runInNewContext(`${source}\nJSON.stringify(createLocalModpackCapsule(profile, ['one', 'two'], 'My tools'));`, {
    crypto: require('node:crypto'),
    profile,
    normalizeInstalledContent: entry => ({ ...entry }),
  }));
  assert.equal(result.mods.every(item => item.capsuleId === result.modpacks[0].id), true);
  assert.equal(result.mods.every(item => item.modpack === false), true);
  assert.equal(result.modpacks[0].source, 'local');
  assert.equal(result.modpacks[0].name, 'My tools');
  assert.deepEqual(result.modpacks[0].files, []);
});

test('unlinking a capsule keeps files and categories while clearing their pack association', () => {
  const source = getFunctionSource(main, 'function unlinkModpackFromProfile(', '\nfunction readResourcePackIcon(');
  const profile = {
    mods: [
      { id: 'mod', type: 'mod', fileName: 'example.jar', modpack: true, modpackBundleId: 'bundle', modpackProjectId: 'pack' },
      { id: 'resource', type: 'resourcepack', fileName: 'texture.zip', modpack: true, modpackBundleId: 'bundle', modpackProjectId: 'pack' },
      { id: 'other', type: 'shader', fileName: 'other.zip', modpack: false },
    ],
    modpacks: [{ id: 'bundle', source: 'modrinth', projectId: 'pack' }],
  };
  const context = { profile, normalizeInstalledContent: item => ({ ...item }) };
  const result = JSON.parse(vm.runInNewContext(`${source}\nJSON.stringify(unlinkModpackFromProfile(profile, 'bundle'));`, context));

  assert.deepEqual(result.mods.map(item => [item.id, item.type, item.fileName, item.modpack]), [
    ['mod', 'mod', 'example.jar', false],
    ['resource', 'resourcepack', 'texture.zip', false],
    ['other', 'shader', 'other.zip', false],
  ]);
  assert.deepEqual(result.modpacks, []);
});

test('older profiles infer linked capsules from their existing modpack content records', () => {
  const source = getFunctionSource(main, 'function normalizeProfileModpacks(', '\nfunction unlinkModpackFromProfile(');
  const result = JSON.parse(vm.runInNewContext(`${source}\nJSON.stringify(normalizeProfileModpacks([], mods));`, {
    mods: [
      { modpack: true, source: 'curseforge', modpackProjectId: 'legacy-pack', modpackName: 'Legacy Pack', type: 'mod' },
      { modpack: true, source: 'curseforge', modpackProjectId: 'legacy-pack', modpackName: 'Legacy Pack', type: 'resourcepack' },
      { modpack: false, source: 'modrinth', modpackProjectId: '', name: 'Standalone' },
    ],
  }));
  assert.equal(result.length, 1);
  assert.equal(result[0].id, 'modpack:curseforge:legacy-pack');
  assert.equal(result[0].name, 'Legacy Pack');
  assert.equal(result[0].source, 'curseforge');
});
