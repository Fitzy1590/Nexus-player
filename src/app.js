import { initPlaylist } from './components/playlist/playlist.js';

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
$('list').onclick = () => pl.toggle();

addEventListener('keydown', (e) => {
  if (e.target.tagName === 'INPUT') return;
  if (e.key === 'p' || e.key === 'P') { pl.toggle(); e.preventDefault(); return; }
  const m = (e.ctrlKey ? 'Ctrl+' : '') + (e.altKey ? 'Alt+' : '') + (e.shiftKey ? 'Shift+' : '');
  inv('hotkey', { chord: m + e.key }).then((hit) => { if (hit) e.preventDefault(); }, say);
});
