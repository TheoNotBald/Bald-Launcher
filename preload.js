const { contextBridge, ipcRenderer, webUtils, clipboard } = require('electron');
const { generateThemeCss } = require('./src/shared/theme-css');

contextBridge.exposeInMainWorld('launcherAPI', {
  // state
  getState: () => ipcRenderer.invoke('launcher:get-state'),
  syncState: state => ipcRenderer.invoke('launcher:sync-state', state),

  // accounts
  setActiveAccount: accountId => ipcRenderer.invoke('launcher:set-active-account', accountId),
  addAccount: account => ipcRenderer.invoke('launcher:add-account', account),
  linkMicrosoftAccount: () => ipcRenderer.invoke('launcher:link-microsoft-account'),
  chooseSkin: () => ipcRenderer.invoke('launcher:choose-skin'),
  getCosmetics: payload => ipcRenderer.invoke('launcher:cosmetics:get', payload),
  getCurrentMinecraftAppearance: payload => ipcRenderer.invoke('launcher:cosmetics:get', payload),
  saveCosmeticSelection: payload => ipcRenderer.invoke('launcher:cosmetics:save-selection', payload),
  importCosmeticAsset: payload => ipcRenderer.invoke('launcher:cosmetics:import', payload),
  readCosmeticTexture: filePath => ipcRenderer.invoke('launcher:cosmetics:read-texture', filePath),
  saveCreatedCosmetic: payload => ipcRenderer.invoke('launcher:cosmetics:save-created', payload),
  exportCreatedCosmetic: payload => ipcRenderer.invoke('launcher:cosmetics:export-created', payload),
  renameCreatedCosmetic: payload => ipcRenderer.invoke('launcher:cosmetics:rename-created', payload),
  deleteCreatedCosmetic: payload => ipcRenderer.invoke('launcher:cosmetics:delete-created', payload),
  deleteAccount: accountId => ipcRenderer.invoke('launcher:delete-account', accountId),

  // profiles
  getRendererOptions: (mcVersion, loader) => ipcRenderer.invoke('launcher:get-renderer-options', { mcVersion, loader }),
  getLoaderVersions: (mcVersion, loader) => ipcRenderer.invoke('launcher:get-loader-versions', { mcVersion, loader }),
  getVersions: () => ipcRenderer.invoke('launcher:get-versions'),
  getJavaInstallations: () => ipcRenderer.invoke('launcher:get-java-installations'),
  resolveCustomSkinLoader: profileId => ipcRenderer.invoke('launcher:custom-skin-loader:resolve', { profileId }),
  diagnoseCustomSkinLoader: profileId => ipcRenderer.invoke('launcher:custom-skin-loader:diagnose', { profileId }),
  installCustomSkinLoader: profileId => ipcRenderer.invoke('launcher:custom-skin-loader:install', { profileId }),
  repairCustomSkinLoader: profileId => ipcRenderer.invoke('launcher:custom-skin-loader:repair', { profileId }),
  disableCustomSkinLoader: profileId => ipcRenderer.invoke('launcher:custom-skin-loader:disable', { profileId }),
  removeCustomSkinLoader: profileId => ipcRenderer.invoke('launcher:custom-skin-loader:remove', { profileId }),
  getCustomSkinLoaderOwnership: profileId => ipcRenderer.invoke('launcher:custom-skin-loader:ownership', { profileId }),
  createProfile: profile => ipcRenderer.invoke('launcher:create-profile', profile),
  updateProfile: profile => ipcRenderer.invoke('launcher:update-profile', profile),
  duplicateProfile: (profileId, name) => ipcRenderer.invoke('launcher:duplicate-profile', { profileId, name }),
  exportProfile: payload => ipcRenderer.invoke('launcher:export-profile', typeof payload === 'string' ? { profileId: payload, format: 'bald' } : payload),
  exportModpack: payload => ipcRenderer.invoke('launcher:export-modpack', payload),
  getProfileExportInventory: profileId => ipcRenderer.invoke('launcher:get-profile-export-inventory', { profileId }),
  importProfile: () => ipcRenderer.invoke('launcher:import-profile'),
  dropProfileFiles: payload => ipcRenderer.invoke('launcher:drop-profile-files', payload),
  getDroppedFilePaths: files => Array.from(files || []).map(file => webUtils.getPathForFile(file)),
  backupProfile: profileId => ipcRenderer.invoke('launcher:backup-profile', profileId),
  restoreProfile: profileId => ipcRenderer.invoke('launcher:restore-profile', profileId),
  revealProfile: profileId => ipcRenderer.invoke('launcher:reveal-profile', profileId),
  importLocalContent: profileId => ipcRenderer.invoke('launcher:import-local-content', profileId),
  deleteProfile: (profileId, deleteFiles) => ipcRenderer.invoke('launcher:delete-profile', { profileId, deleteFiles: deleteFiles === true }),
  importWorld: profileId => ipcRenderer.invoke('launcher:import-world', profileId),
  rollbackOptimization: profileId => ipcRenderer.invoke('launcher:rollback-optimization', profileId),
  ensureVanillaProfile: profileId => ipcRenderer.invoke('launcher:ensure-vanilla-profile', profileId),
  setActiveProfile: profileId => ipcRenderer.invoke('launcher:set-active-profile', profileId),
  previewBundle: params => ipcRenderer.invoke('launcher:preview-bundle', params),
  applyBundle: payload => ipcRenderer.invoke('launcher:apply-bundle', payload),
  previewProfileSync: payload => ipcRenderer.invoke('launcher:preview-profile-sync', payload),
  applyProfileSync: payload => ipcRenderer.invoke('launcher:apply-profile-sync', payload),
  configureProfileSync: payload => ipcRenderer.invoke('launcher:configure-profile-sync', payload),
  runProfileSync: () => ipcRenderer.invoke('launcher:run-profile-sync'),

  // content
  searchContent: params => ipcRenderer.invoke('launcher:search-content', params),
  getInstalledMods: params => ipcRenderer.invoke('launcher:get-installed-mods', params),
  getContentVersions: params => ipcRenderer.invoke('launcher:get-content-versions', params),
  getContentDetails: params => ipcRenderer.invoke('launcher:get-content-details', params),
  installContent: payload => ipcRenderer.invoke('launcher:install-content', payload),
  cancelDependencyInstall: installId => ipcRenderer.invoke('launcher:cancel-dependency-install', installId),
  updateContent: payload => ipcRenderer.invoke('launcher:update-content', payload),
  syncProfileContent: profileId => ipcRenderer.invoke('launcher:sync-profile-content', profileId),
  syncServerContent: serverId => ipcRenderer.invoke('launcher:sync-server-content', serverId),
  exportResourcePack: payload => ipcRenderer.invoke('launcher:export-resource-pack', payload),
  importResourcePack: () => ipcRenderer.invoke('launcher:import-resource-pack'),
  getResourcePackCatalog: version => ipcRenderer.invoke('launcher:get-resource-pack-catalog', version),
  getResourcePackAsset: (version, assetPath) => ipcRenderer.invoke('launcher:get-resource-pack-asset', version, assetPath),
  getResourcePackModel: (version, modelName) => ipcRenderer.invoke('launcher:get-resource-pack-model', version, modelName),
  getResourcePackItemDefinition: (version, itemName) => ipcRenderer.invoke('launcher:get-resource-pack-item-definition', version, itemName),
  getResourcePackBlockstate: (version, blockName) => ipcRenderer.invoke('launcher:get-resource-pack-blockstate', version, blockName),
  removeContent: payload => ipcRenderer.invoke('launcher:remove-content', payload),
  toggleContent: payload => ipcRenderer.invoke('launcher:toggle-content', payload),
  openFolder: folderType => ipcRenderer.invoke('launcher:open-folder', folderType),
  openProfileModsFolder: profileId => ipcRenderer.invoke('launcher:open-profile-mods-folder', { profileId }),

  // launch
  launch: payload => ipcRenderer.invoke('launcher:launch', payload),
  stopPrewarm: profileId => ipcRenderer.invoke('launcher:stop-prewarm', { profileId }),
  onPrewarmProfile: callback => {
    const handler = (_event, payload) => callback(payload);
    ipcRenderer.on('launcher:prewarm-profile', handler);
    return () => ipcRenderer.removeListener('launcher:prewarm-profile', handler);
  },
  stop: profileId => ipcRenderer.invoke('launcher:stop', { profileId }),
  getDiagnostics: () => ipcRenderer.invoke('launcher:get-diagnostics'),
  analyzeCrash: profileId => ipcRenderer.invoke('launcher:analyze-crash', profileId),
  analyzeServerCrash: serverId => ipcRenderer.invoke('server:analyze-crash', { serverId }),
  openCrashEvidence: payload => ipcRenderer.invoke('launcher:open-crash-evidence', payload),
  getPerformance: profileId => ipcRenderer.invoke('launcher:get-performance', profileId),
  getGpuPreference: profileId => ipcRenderer.invoke('launcher:get-gpu-preference', profileId),
  openWindowsGpuSettings: () => ipcRenderer.invoke('launcher:open-windows-gpu-settings'),
  runBenchmark: payload => ipcRenderer.invoke('launcher:run-benchmark', payload),

  // Horizon Rust client
  getHorizonStatus: accountId => ipcRenderer.invoke('horizon:get-status', { accountId }),
  syncHorizonAccount: accountId => ipcRenderer.invoke('horizon:sync-account', { accountId }),
  ensureHorizonInstalled: () => ipcRenderer.invoke('horizon:ensure-installed'),
  openHorizonDownload: () => ipcRenderer.invoke('horizon:open-download'),
  chooseHorizonLauncher: () => ipcRenderer.invoke('horizon:choose-launcher'),
  openHorizonSetup: () => ipcRenderer.invoke('horizon:open-setup'),
  listHorizonInstances: () => ipcRenderer.invoke('horizon:list-instances'),
  createHorizonInstance: name => ipcRenderer.invoke('horizon:create-instance', { name }),
  renameHorizonInstance: (instanceId, name) => ipcRenderer.invoke('horizon:rename-instance', { instanceId, name }),
  deleteHorizonInstance: instanceId => ipcRenderer.invoke('horizon:delete-instance', { instanceId }),
  setHorizonInstance: instanceId => ipcRenderer.invoke('horizon:set-instance', { instanceId }),
  setHorizonPrewarm: (instanceId, enabled) => ipcRenderer.invoke('horizon:set-prewarm', { instanceId, enabled: enabled === true }),
  prewarmEnabledHorizonInstances: () => ipcRenderer.invoke('horizon:prewarm-enabled'),
  launchHorizon: instanceId => ipcRenderer.invoke('horizon:launch', { instanceId }),
  stopHorizon: instanceId => ipcRenderer.invoke('horizon:stop', { instanceId }),
  getHorizonLogs: instanceId => ipcRenderer.invoke('horizon:get-logs', { instanceId }),
  searchHorizonMods: payload => ipcRenderer.invoke('horizon:search-mods', payload),
  listHorizonMods: instanceId => ipcRenderer.invoke('horizon:list-mods', { instanceId }),
  listHorizonWorlds: instanceId => ipcRenderer.invoke('horizon:list-worlds', { instanceId }),
  listHorizonDatapacks: payload => ipcRenderer.invoke('horizon:list-datapacks', payload),
  horizonDatapackAction: payload => ipcRenderer.invoke('horizon:datapack-action', payload),
  importHorizonPack: payload => ipcRenderer.invoke('horizon:import-pack', payload),
  listHorizonModpacks: () => ipcRenderer.invoke('horizon:list-modpacks'),
  installHorizonMod: payload => ipcRenderer.invoke('horizon:install-mod', payload),
  horizonModAction: payload => ipcRenderer.invoke('horizon:mod-action', payload),
  horizonPackAction: payload => ipcRenderer.invoke('horizon:pack-action', payload),
  importHorizonModpack: instanceId => ipcRenderer.invoke('horizon:import-modpack', { instanceId }),
  importJavaWorldToHorizon: payload => ipcRenderer.invoke('horizon:import-java-world', payload),
  onHorizonProcessState: callback => {
    const handler = (_event, status) => callback(status);
    ipcRenderer.on('horizon:process-state', handler);
    return () => ipcRenderer.removeListener('horizon:process-state', handler);
  },
  onHorizonSetupProgress: callback => {
    const handler = (_event, progress) => callback(progress);
    ipcRenderer.on('horizon:setup-progress', handler);
    return () => ipcRenderer.removeListener('horizon:setup-progress', handler);
  },

  createServer: server => ipcRenderer.invoke('launcher:create-server', server),
  searchModpacks: params => ipcRenderer.invoke('launcher:search-modpacks', params),
  getModpackDetails: params => ipcRenderer.invoke('launcher:get-modpack-details', params),
  getModpackUpdate: params => ipcRenderer.invoke('launcher:get-modpack-update', params),
  previewModpackUpdate: params => ipcRenderer.invoke('launcher:preview-modpack-update', params),
  cancelModpackUpdatePreview: params => ipcRenderer.invoke('launcher:cancel-modpack-update-preview', params),
  unlinkModpack: params => ipcRenderer.invoke('launcher:unlink-modpack', params),
  detachModpackItem: params => ipcRenderer.invoke('launcher:detach-modpack-item', params),
  createModpackCapsule: params => ipcRenderer.invoke('launcher:create-modpack-capsule', params),
  deleteModpack: params => ipcRenderer.invoke('launcher:delete-modpack', params),
  installModpackToServer: payload => ipcRenderer.invoke('launcher:install-modpack-to-server', payload),
  installModpackToProfile: payload => ipcRenderer.invoke('launcher:install-modpack-to-profile', payload),
  renameServer: payload => ipcRenderer.invoke('launcher:rename-server', payload),
  deleteServer: serverId => ipcRenderer.invoke('launcher:delete-server', { serverId }),
  startServer: serverId => ipcRenderer.invoke('launcher:start-server', { serverId }),
  stopServer: serverId => ipcRenderer.invoke('launcher:stop-server', { serverId }),
  chooseServerFolder: serverId => ipcRenderer.invoke('server:choose-folder', { serverId }),
  getServerConsoleHistory: serverId => ipcRenderer.invoke('server:get-console-history', { serverId, limit: 2000 }),
  listServerFiles: params => ipcRenderer.invoke('server:list-files', typeof params === 'string' ? { serverId: params } : params),
  readServerFile: params => ipcRenderer.invoke('server:read-file', params),
  writeServerFile: params => ipcRenderer.invoke('server:write-file', params),
  deleteServerFile: params => ipcRenderer.invoke('server:delete-file', params),
  renameServerFile: params => ipcRenderer.invoke('server:rename-file', params),
  backupServer: params => ipcRenderer.invoke('server:backup', params),
  listServerBackups: serverId => ipcRenderer.invoke('server:list-backups', { serverId }),
  deleteServerBackup: params => ipcRenderer.invoke('server:delete-backup', params),
  restoreServerBackup: params => ipcRenderer.invoke('server:restore-backup', params),
  sendServerCommand: params => ipcRenderer.invoke('server:send-command', params),
  getServerTps: serverId => ipcRenderer.invoke('server:get-tps', { serverId }),
  getServerMemory: serverId => ipcRenderer.invoke('server:get-memory', { serverId }),
  createServerFolder: params => ipcRenderer.invoke('server:create-folder', params),
  createServerFile: params => ipcRenderer.invoke('server:create-file', params),
  uploadServerFile: params => ipcRenderer.invoke('server:upload-file', params),
  dropServerFiles: params => ipcRenderer.invoke('server:drop-files', params),
  downloadServerFile: params => ipcRenderer.invoke('server:download-file', params),
  downloadServerArchive: params => ipcRenderer.invoke('server:download-archive', params),
  revealServerPath: params => ipcRenderer.invoke('server:reveal-path', params),
  writeServerSettings: params => ipcRenderer.invoke('server:write-settings', params),
  uploadServerIcon: params => ipcRenderer.invoke('server:upload-icon', params),
  getPlayitStatus: () => ipcRenderer.invoke('server:playit-status'),
  setPlayitPersistence: enabled => ipcRenderer.invoke('server:playit-persistence', enabled === true),
  installPlayitAgent: () => ipcRenderer.invoke('server:playit-install'),
  startPlayitAgent: () => ipcRenderer.invoke('server:playit-start'),
  stopPlayitAgent: () => ipcRenderer.invoke('server:playit-stop'),
  restartPlayitAgent: () => ipcRenderer.invoke('server:playit-restart'),
  writePlayitInput: data => ipcRenderer.invoke('server:playit-input', data),
  resizePlayit: (cols, rows) => ipcRenderer.invoke('server:playit-resize', { cols, rows }),
  clearPlayitTerminal: () => ipcRenderer.invoke('server:playit-clear'),
  copyText: text => {
    clipboard.writeText(String(text || ''));
    return true;
  },
  openPlayitLink: url => ipcRenderer.invoke('server:playit-open-link', url),
  openExternalUrl: url => ipcRenderer.invoke('launcher:open-external-url', url),
  applyUpdate: () => ipcRenderer.invoke('launcher:apply-update'),
  retryUpdate: () => ipcRenderer.invoke('launcher:retry-update'),
  getUpdateStatus: () => ipcRenderer.invoke('launcher:get-update-status'),
  controlWindow: action => ipcRenderer.invoke('launcher:window-control', action),
  onPlayitData: callback => {
    const handler = (_event, data) => callback(data);
    ipcRenderer.on('server:playit-data', handler);
    return () => ipcRenderer.removeListener('server:playit-data', handler);
  },
  onPlayitState: callback => {
    const handler = (_event, state) => callback(state);
    ipcRenderer.on('server:playit-state', handler);
    return () => ipcRenderer.removeListener('server:playit-state', handler);
  },
  onPlayitExit: callback => {
    const handler = (_event, state) => callback(state);
    ipcRenderer.on('server:playit-exit', handler);
    return () => ipcRenderer.removeListener('server:playit-exit', handler);
  },
  onPlayitClear: callback => {
    const handler = () => callback();
    ipcRenderer.on('server:playit-clear', handler);
    return () => ipcRenderer.removeListener('server:playit-clear', handler);
  },

  onStatus: callback => {
    const handler = (_event, message) => callback(message);
    ipcRenderer.on('launcher:status', handler);
    return () => ipcRenderer.removeListener('launcher:status', handler);
  },
  onExportProgress: callback => {
    const handler = (_event, progress) => callback(progress);
    ipcRenderer.on('launcher:export-progress', handler);
    return () => ipcRenderer.removeListener('launcher:export-progress', handler);
  },
  onProfileImportProgress: callback => {
    const handler = (_event, progress) => callback(progress);
    ipcRenderer.on('launcher:profile-import-progress', handler);
    return () => ipcRenderer.removeListener('launcher:profile-import-progress', handler);
  },
  onLog: callback => {
    const handler = (_event, entry) => callback(entry);
    ipcRenderer.on('launcher:log', handler);
    return () => ipcRenderer.removeListener('launcher:log', handler);
  },
  onProcessState: callback => {
    const handler = (_event, state) => callback(state);
    ipcRenderer.on('launcher:process-state', handler);
    return () => ipcRenderer.removeListener('launcher:process-state', handler);
  },
  onGameAction: callback => {
    const handler = (_event, action) => callback(action);
    ipcRenderer.on('launcher:game-action', handler);
    return () => ipcRenderer.removeListener('launcher:game-action', handler);
  },
  onUpdateAvailable: callback => {
    const handler = (_event, update) => callback(update);
    ipcRenderer.on('launcher:update-available', handler);
    return () => ipcRenderer.removeListener('launcher:update-available', handler);
  },
  onUpdateReady: callback => {
    const handler = (_event, update) => callback(update);
    ipcRenderer.on('launcher:update-ready', handler);
    return () => ipcRenderer.removeListener('launcher:update-ready', handler);
  },
  onUpdateProgress: callback => {
    const handler = (_event, progress) => callback(progress);
    ipcRenderer.on('launcher:update-progress', handler);
    return () => ipcRenderer.removeListener('launcher:update-progress', handler);
  },
  onUpdateNotAvailable: callback => {
    const handler = (_event, update) => callback(update);
    ipcRenderer.on('launcher:update-not-available', handler);
    return () => ipcRenderer.removeListener('launcher:update-not-available', handler);
  },
  onUpdateError: callback => {
    const handler = (_event, error) => callback(error);
    ipcRenderer.on('launcher:update-error', handler);
    return () => ipcRenderer.removeListener('launcher:update-error', handler);
  },
  onStateChanged: callback => {
    const handler = (_event, state) => callback(state);
    ipcRenderer.on('launcher:state-changed', handler);
    return () => ipcRenderer.removeListener('launcher:state-changed', handler);
  },
  onServerState: callback => {
    const handler = (_event, state) => callback(state);
    ipcRenderer.on('launcher:server-state', handler);
    return () => ipcRenderer.removeListener('launcher:server-state', handler);
  },
  onServerConsole: callback => {
    const handler = (_event, entry) => callback(entry);
    ipcRenderer.on('launcher:server-console', handler);
    return () => ipcRenderer.removeListener('launcher:server-console', handler);
  },

  // themes
  generateThemeCss: theme => generateThemeCss(theme),
  getThemes: () => ipcRenderer.invoke('launcher:get-themes'),
  setActiveTheme: themeId => ipcRenderer.invoke('launcher:set-active-theme', themeId),
  updateTheme: (themeId, updates) => ipcRenderer.invoke('launcher:update-theme', { themeId, updates }),
  duplicateTheme: (fromThemeId, toThemeId, name) => ipcRenderer.invoke('launcher:duplicate-theme', { fromThemeId, toThemeId, name }),
  renameTheme: (themeId, name) => ipcRenderer.invoke('launcher:rename-theme', { themeId, name }),
  deleteTheme: themeId => ipcRenderer.invoke('launcher:delete-theme', themeId),
  resetTheme: themeId => ipcRenderer.invoke('launcher:reset-theme', themeId),
  resetThemeCategory: (themeId, category) => ipcRenderer.invoke('launcher:reset-theme-category', { themeId, category }),
  exportTheme: themeId => ipcRenderer.invoke('launcher:export-theme', themeId),
  importTheme: (themeId, jsonString) => ipcRenderer.invoke('launcher:import-theme', { themeId, jsonString }),
  backupThemes: () => ipcRenderer.invoke('launcher:backup-themes'),
  restoreThemes: backup => ipcRenderer.invoke('launcher:restore-themes', backup),

  getLibProfiles: profileIds => ipcRenderer.invoke('launcher:lib:get-profiles', profileIds),
  setLibProfile: (profileId, enabled) => ipcRenderer.invoke('launcher:lib:set-profile', { profileId, enabled: enabled === true }),
  getLibStatus: profileIds => ipcRenderer.invoke('launcher:lib:get-status', profileIds),
});
