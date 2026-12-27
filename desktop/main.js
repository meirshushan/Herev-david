const { app, BrowserWindow, protocol, net, session, shell } = require('electron');
const path = require('path');
const { pathToFileURL } = require('url');
/* ask for the strong graphics card on laptops that have two */
app.commandLine.appendSwitch('force_high_performance_gpu');
protocol.registerSchemesAsPrivileged([{ scheme: 'game', privileges: { standard: true, secure: true, supportFetchAPI: true, stream: true } }]);
app.whenReady().then(() => {
  const root = path.join(__dirname, 'www');
  protocol.handle('game', r => {
    const f = path.normalize(path.join(root, decodeURIComponent(new URL(r.url).pathname)));
    if (!f.startsWith(root + path.sep)) return new Response('', { status: 403 });
    return net.fetch(pathToFileURL(f).toString());
  });
  session.defaultSession.setPermissionRequestHandler((w, p, done) => done(['media', 'fullscreen', 'pointerLock'].includes(p)));
  const w = new BrowserWindow({ width: 1600, height: 900, backgroundColor: '#000', autoHideMenuBar: true, fullscreen: true, icon: path.join(__dirname, 'icon.png'), webPreferences: { contextIsolation: true, sandbox: true } });
  const out = u => { if (/^https:/.test(u)) shell.openExternal(u); };
  w.webContents.setWindowOpenHandler(({ url }) => { out(url); return { action: 'deny' }; });
  w.webContents.on('will-navigate', (e, u) => { if (!u.startsWith('game://')) { e.preventDefault(); out(u); } });
  w.webContents.on('before-input-event', (e, i) => { if (i.type === 'keyDown' && i.key === 'F11') w.setFullScreen(!w.isFullScreen()); });
  w.loadURL('game://app/index.html');
});
app.on('window-all-closed', () => app.quit());
