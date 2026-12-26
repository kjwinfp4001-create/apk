// 따끔이 테이블 PC판: www 폴더의 게임을 창으로 띄운다
const { app, BrowserWindow, protocol, net, Menu } = require('electron');
const path = require('path'), fs = require('fs'), { pathToFileURL } = require('url');
const ROOT = path.join(__dirname, 'www'), TEST = process.env.CACTUS_TEST; // 시험할 때만 결과를 남길 폴더
protocol.registerSchemesAsPrivileged([{ scheme: 'app', privileges: { standard: true, secure: true, supportFetchAPI: true } }]);
if (TEST) app.setPath('userData', path.join(TEST, 'data'));
if (!TEST && !app.requestSingleInstanceLock()) app.quit();
app.commandLine.appendSwitch('disable-renderer-backgrounding'); // 창을 내려도 방이 안 멈추게
let win;
app.on('second-instance', () => { if (win) { if (win.isMinimized()) win.restore(); win.focus(); } });
app.whenReady().then(async () => {
  protocol.handle('app', r => {
    const f = path.normalize(path.join(ROOT, decodeURIComponent(new URL(r.url).pathname)));
    return f.startsWith(ROOT + path.sep) && fs.existsSync(f) ? net.fetch(pathToFileURL(f).toString()) : new Response('', { status: 404 });
  });
  Menu.setApplicationMenu(null);
  win = new BrowserWindow({ width: 1280, height: 720, minWidth: 720, minHeight: 420, backgroundColor: '#1d2440', title: '따끔이 테이블',
    webPreferences: { contextIsolation: true, sandbox: true, backgroundThrottling: false } });
  win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
  win.webContents.on('will-navigate', (e, u) => { if (!u.startsWith('app://game/')) e.preventDefault(); });
  win.webContents.on('before-input-event', (e, k) => { if (k.type === 'keyDown' && k.key === 'F11') win.setFullScreen(!win.isFullScreen()); });
  await win.loadURL('app://game/index.html');
  if (TEST) test();
});
app.on('window-all-closed', () => app.quit());
async function test() { // 방을 하나 열어 보고 사진과 결과를 남긴다
  const js = s => win.webContents.executeJavaScript(s), wait = t => new Promise(r => setTimeout(r, t)), out = {};
  try {
    await wait(1500); fs.writeFileSync(path.join(TEST, 'home.png'), (await win.webContents.capturePage()).toPNG());
    await js(`document.querySelector('[data-go=make]').click();document.getElementById('start').click()`); await wait(15000);
    out.toast = await js(`document.querySelector('iframe').contentDocument.getElementById('toast').textContent`);
    out.cards = await js(`document.querySelector('iframe').contentWindow.demo.cards.length`);
    fs.writeFileSync(path.join(TEST, 'room.png'), (await win.webContents.capturePage()).toPNG());
  } catch (e) { out.error = String(e); }
  fs.writeFileSync(path.join(TEST, 'result.json'), JSON.stringify(out)); app.quit();
}
