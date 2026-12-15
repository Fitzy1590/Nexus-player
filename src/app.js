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

const pl = initPlaylist({ inv, onDrop, listen: T.event?.listen });
const st = initSettings({ inv, listen: T.event?.listen });

// Errors become diagnostics (auto-diagnosis runs in Rust); auto-fix notices show as a toast.
const toast = $('toast');
const show = (m) => { toast.textContent = m; toast.hidden = false; clearTimeout(show.t); show.t = setTimeout(() => { toast.hidden = true; }, 8000); st.reload(); };
T.event?.listen('nexus:fix', (e) => show(e.payload));
// Seek message: right edge for forward, left edge for backward; consecutive same-direction seeks sum.
const seekEl = $('seek');
let seekSum = 0;
T.event?.listen('nexus:seek', (e) => {
  const s = Number(e.payload);
  seekSum = seekEl.hidden || Math.sign(seekSum) !== Math.sign(s) ? s : seekSum + s;
  seekEl.className = s >= 0 ? 'fwd' : 'back';
  seekEl.textContent = `${seekSum >= 0 ? '+' : '\u2212'}${Math.abs(seekSum)}s`;
  seekEl.hidden = false;
  clearTimeout(seekEl.t); seekEl.t = setTimeout(() => { seekEl.hidden = true; }, 800);
});
// Startup problems (e.g. libmpv missing) happen before the UI listens: surface the latest.
setTimeout(() => inv('diag_get').then((d) => { if (d.errors.length) show('Startup problem: ' + d.errors[d.errors.length - 1].slice(0, 220)); }).catch(() => {}), 1500);
// Transport bar: poll player state; dark backdrop while nothing is playing / in separate-window mode.
const fmt = (s) => { s = Math.max(0, Math.floor(s || 0)); const h = Math.floor(s / 3600), m = Math.floor(s % 3600 / 60), x = s % 60; return (h ? h + ':' + String(m).padStart(2, '0') : m) + ':' + String(x).padStart(2, '0'); };
let dur = 0, dragging = false;
const seek = $('seekbar');
T.event?.listen('nexus:aisubs', (e) => st.aiStatus?.(e.payload));
seek.oninput = () => { dragging = true; $('t').textContent = fmt(seek.value / 1000 * dur); };
seek.onchange = () => { inv('player_cmd', { cmd: 'seek_abs', value: seek.value / 1000 * dur }).catch(say); dragging = false; };
$('pp').onclick = () => inv('player_cmd', { cmd: 'toggle_pause' }).catch(say);
$('b10').onclick = () => inv('player_cmd', { cmd: 'seek_rel', value: -10 }).catch(say);
$('f10').onclick = () => inv('player_cmd', { cmd: 'seek_rel', value: 10 }).catch(say);
$('mute').onclick = () => inv('player_cmd', { cmd: 'mute' }).catch(say);
$('fs').onclick = () => inv('player_cmd', { cmd: 'fullscreen' }).catch(say);
document.documentElement.classList.add('idle');
setInterval(() => inv('player_status').then((s) => {
  dur = s.dur;
  if (!dragging) { seek.value = s.dur > 0 ? Math.round(s.pos / s.dur * 1000) : 0; $('t').textContent = fmt(s.pos); }
  // Single bar: played (accent) over buffered-ahead (buffer colour) over the dim remaining track; label rides under the buffer edge.
  const pc = s.dur > 0 ? Math.min(100, s.pos / s.dur * 100) : 0, bc = s.dur > 0 ? Math.min(100, Math.max(pc, s.buffered_to / s.dur * 100)) : 0;
  const sb = $('sb'); sb.querySelector('.ply').style.width = pc + '%'; sb.querySelector('.buf').style.width = bc + '%';
  const ed = sb.querySelector('.edge'); ed.style.display = bc > pc ? 'block' : 'none'; ed.style.left = bc + '%';
  const bl = $('bl'); bl.textContent = s.buf_label || ''; bl.style.left = Math.min(88, Math.max(12, bc)) + '%';
  sb.classList.toggle('warn', !!s.stall_target);
  $('d').textContent = fmt(s.dur);
  $('pp').textContent = s.paused ? 'Play' : 'Pause';
  $('mute').setAttribute('aria-pressed', String(s.mute));
  document.documentElement.classList.toggle('idle', s.backdrop);
  document.documentElement.classList.toggle('overlay', s.overlay);
  if (s.loaded) st.sync(s);
}, () => document.documentElement.classList.add('idle')), 500);
addEventListener('error', (e) => inv('diag_report', { tag: 'js', msg: `${e.message} @${e.filename}:${e.lineno}` }).catch(() => {}));
addEventListener('unhandledrejection', (e) => inv('diag_report', { tag: 'promise', msg: String(e.reason) }).catch(() => {}));
$('list').onclick = () => pl.toggle();
$('settings').onclick = () => st.toggle();

addEventListener('keydown', (e) => {
  if (capturing.on || ['INPUT', 'SELECT'].includes(e.target.tagName)) return;
  if (e.key === 'p' || e.key === 'P') { pl.toggle(); e.preventDefault(); return; }
  if (e.key === ' ') e.preventDefault(); // synchronous: a focused button would otherwise also toggle on Space (double toggle = no pause)
  inv('hotkey', { chord: chordOf(e) }).then((hit) => { if (hit) e.preventDefault(); }, say);
});

addEventListener('keyup', (e) => { if (e.key === ' ' && !['INPUT', 'SELECT'].includes(e.target.tagName)) e.preventDefault(); });
// Overlay mode: the backend shows/hides the controls (mouse movement) and toggles click-through; keep them while the pointer is over them or a drawer is open.
T.event?.listen('nexus:ui', (e) => document.documentElement.classList.toggle('hide-ui', !e.payload));
let over = 0;
const hold = () => inv('overlay_hold', { on: over > 0 || !!document.querySelector('#st.open, #pl.open') }).catch(() => {});
for (const sel of ['#bar', '#st', '#pl']) {
  const n = document.querySelector(sel);
  n?.addEventListener('pointerenter', () => { over++; hold(); });
  n?.addEventListener('pointerleave', () => { over = Math.max(0, over - 1); hold(); });
}
$('settings').addEventListener('click', () => setTimeout(hold, 0));
$('list').addEventListener('click', () => setTimeout(hold, 0));
