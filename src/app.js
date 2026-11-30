import { initPlaylist } from './components/playlist/playlist.js';
import { capturing, chordOf, initSettings } from './components/settings/settings.js';

const T = window.__TAURI__, inv = T.core.invoke, $ = (id) => document.getElementById(id);
const say = (e) => { $('msg').textContent = e ? String(e) : ''; };

// Tauri delivers dropped file paths (DOM file drops are intercepted by the webview).
const onDrop = (h) => T.webview?.getCurrentWebview().onDragDropEvent((e) => {
  const t = e.payload.type;
  if (t === 'over' || t === 'enter') h.over(true);
  else if (t === 'leave') h.over(false);
  else if (t === 'drop') { h.over(false); h.paths(e.payload.paths); }
});

const pl = initPlaylist({ inv, onDrop });
const st = initSettings({ inv });

// Errors become diagnostics (auto-diagnosis runs in Rust); auto-fix notices show as a toast.
const toast = $('toast');
const show = (m) => { toast.textContent = m; toast.hidden = false; clearTimeout(show.t); show.t = setTimeout(() => { toast.hidden = true; }, 8000); st.reload(); };
T.event?.listen('nexus:fix', (e) => show(e.payload));
// Startup problems (e.g. libmpv missing) happen before the UI listens: surface the latest.
setTimeout(() => inv('diag_get').then((d) => { if (d.errors.length) show('Startup problem: ' + d.errors[d.errors.length - 1].slice(0, 220)); }).catch(() => {}), 1500);
addEventListener('error', (e) => inv('diag_report', { tag: 'js', msg: `${e.message} @${e.filename}:${e.lineno}` }).catch(() => {}));
addEventListener('unhandledrejection', (e) => inv('diag_report', { tag: 'promise', msg: String(e.reason) }).catch(() => {}));
$('list').onclick = () => pl.toggle();
$('settings').onclick = () => st.toggle();

addEventListener('keydown', (e) => {
  if (capturing.on || ['INPUT', 'SELECT'].includes(e.target.tagName)) return;
  if (e.key === 'p' || e.key === 'P') { pl.toggle(); e.preventDefault(); return; }
  inv('hotkey', { chord: chordOf(e) }).then((hit) => { if (hit) e.preventDefault(); }, say);
});
