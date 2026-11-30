const inv = window.__TAURI__.core.invoke, $ = (id) => document.getElementById(id);
const say = (e) => { $('msg').textContent = e ? String(e) : ''; };
$('open').onclick = () => inv('mpv_load', { path: $('src').value }).then(() => say(), say);
addEventListener('keydown', (e) => {
  if (e.target.tagName === 'INPUT') return;
  const m = (e.ctrlKey ? 'Ctrl+' : '') + (e.altKey ? 'Alt+' : '') + (e.shiftKey ? 'Shift+' : '');
  inv('hotkey', { chord: m + e.key }).then((hit) => { if (hit) e.preventDefault(); }, say);
});
