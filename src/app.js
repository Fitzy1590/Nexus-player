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
$('list').onclick = () => pl.toggle();
$('settings').onclick = () => st.toggle();

addEventListener('keydown', (e) => {
  if (capturing.on || ['INPUT', 'SELECT'].includes(e.target.tagName)) return;
  if (e.key === 'p' || e.key === 'P') { pl.toggle(); e.preventDefault(); return; }
  inv('hotkey', { chord: chordOf(e) }).then((hit) => { if (hit) e.preventDefault(); }, say);
});
