// Left settings drawer: volume, subtitle offset, speech isolator, hotkey rebinding, tuner readout.
const el = (tag, props = {}, ...kids) => { const n = Object.assign(document.createElement(tag), props); n.append(...kids); return n; };

/** Same chord text the Rust side normalises (Ctrl+Alt+Shift+Key). */
export function chordOf(e) {
  const k = e.key === ' ' ? 'Space' : e.key;
  return (e.ctrlKey ? 'Ctrl+' : '') + (e.altKey ? 'Alt+' : '') + (e.shiftKey ? 'Shift+' : '') + k;
}
export const capturing = { on: false };

export function initSettings({ inv, listen }) {
  const note = el('div', { className: 'note', role: 'status' });
  const say = (e) => { note.textContent = e ? String(e) : ''; };
  const slider = (label, min, max, step, val, fmt, onInput) => {
    const out = el('output', { textContent: fmt(val) });
    const r = el('input', { type: 'range', min, max, step, value: val, ariaLabel: label });
    r.oninput = () => { out.textContent = fmt(+r.value); onInput(+r.value); };
    return { row: el('label', {}, el('span', { textContent: label }), r, out), r, set: (v) => { r.value = v; out.textContent = fmt(+v); } };
  };
  const call = (c, a) => inv(c, a).then(() => say(), say);
  let speechOn = false, speechDb = 8;
  const vol = slider('Volume', 0, 200, 5, 100, (v) => v + ' %', (v) => call('set_volume', { pct: v }));
  const sub = slider('Subtitle offset', 0, 250, 2, 48, (v) => v + ' px', (v) => call('set_sub_margin', { px: v }));
  const spDb = slider('Speech boost', 6.5, 12, 0.5, 8, (v) => '+' + v.toFixed(1) + ' dB', (v) => { speechDb = v; if (speechOn) call('set_speech', { on: true, db: v }); });
  const spBtn = el('button', { className: 't', textContent: 'Speech isolator', onclick: () => { speechOn = !speechOn; spBtn.setAttribute('aria-pressed', String(speechOn)); call('set_speech', { on: speechOn, db: speechDb }); } });
  let afr = true;
  const afrBtn = el('button', { className: 't', textContent: 'Auto frame rate', onclick: () => { afr = !afr; afrBtn.setAttribute('aria-pressed', String(afr)); call('set_afr', { on: afr }); } });
  afrBtn.setAttribute('aria-pressed', 'true');
  // Diagnostics: logging toggle, export package, error/auto-fix history.
  const logBtn = el('button', { className: 't', textContent: 'Logging', onclick: () => { logOn = !logOn; logBtn.setAttribute('aria-pressed', String(logOn)); call('diag_set', { on: logOn }).then(loadDiag); } });
  let logOn = false;
  const testOut = el('pre');
  const testBtn = el('button', { className: 't', textContent: 'Run self-test', onclick: () => { testOut.textContent = 'Running (about 5 s)...'; inv('self_test').then((t) => { testOut.textContent = t; }, (e) => { testOut.textContent = String(e); }); } });
  const diagInfo = el('pre'), expNote = el('div', { className: 'note' });
  const expBtn = el('button', { className: 't', textContent: 'Export diagnostic package', onclick: () => inv('diag_export').then((t) => {
    const a = el('a', { href: URL.createObjectURL(new Blob([t], { type: 'text/plain' })), download: 'nexus-diagnostics-' + new Date().toISOString().replace(/[:.]/g, '-') + '.txt' });
    a.click(); URL.revokeObjectURL(a.href); expNote.textContent = 'Exported (' + t.length + ' chars, secrets redacted).';
  }, say) });
  async function loadDiag() {
    try {
      const d = await inv('diag_get'); modeSel.value = d.mode; logOn = d.enabled; logBtn.setAttribute('aria-pressed', String(logOn));
      const last = (a, n) => a.slice(-n).join('\n') || '(none)';
      diagInfo.textContent = 'errors (last 5)\n' + last(d.errors, 5) + '\n\nauto-fixes (last 5)\n' + last(d.fixes, 5) + (d.crashes.length ? '\n\ncrash reports: ' + d.crashes.join(', ') : '');
    } catch (e) { diagInfo.textContent = String(e); }
  }
  const modeSel = el('select', { ariaLabel: 'Video mode' }, ...[['separate', 'Video: mpv window (default)'], ['overlay', 'Video: overlay on mpv (experimental)']].map(([v, t]) => el('option', { value: v, textContent: t })));
  modeSel.onchange = () => { say('Restarting to apply the video mode...'); inv('set_video_mode', { mode: modeSel.value }).catch(say); };
  // Updates (Windows): check GitHub Releases, one-click download + verify + install.
  const updInfo = el('pre'), updNote = el('div', { className: 'note', role: 'status' });
  let auto = true;
  const autoBtn = el('button', { className: 't', textContent: 'Check automatically', onclick: () => { auto = !auto; autoBtn.setAttribute('aria-pressed', String(auto)); call('update_prefs', { auto }); } });
  const instBtn = el('button', { className: 't', textContent: 'Install update', hidden: true, onclick: () => { instBtn.disabled = true; updNote.textContent = 'Downloading...'; inv('update_install').then((m) => { updNote.textContent = m; }, (e) => { updNote.textContent = String(e); instBtn.disabled = false; }); } });
  const showUpd = (i) => {
    auto = i.auto; autoBtn.setAttribute('aria-pressed', String(auto));
    updInfo.textContent = 'Version ' + i.current + (i.installed ? ' (installed)' : ' (portable)');
    instBtn.hidden = !i.available;
    updNote.textContent = i.available ? 'Update ' + i.available.version + ' available' + (i.available.sha256 ? '' : ' (no checksum published: cannot install)') : 'Up to date';
  };
  const chkBtn = el('button', { className: 't', textContent: 'Check for updates', onclick: () => { updNote.textContent = 'Checking...'; inv('update_check', { manual: true }).then(showUpd, (e) => { updNote.textContent = 'Check failed: ' + e; }); } });
  listen?.('nexus:update-progress', (e) => { const [d, t] = e.payload; updNote.textContent = 'Downloading ' + (d / 1048576).toFixed(1) + ' / ' + (t / 1048576).toFixed(1) + ' MB'; });
  const preset = el('select', { ariaLabel: 'Hotkey preset' }, ...['mpv', 'PotPlayer', 'VLC', 'Custom'].map((n) => el('option', { value: n, textContent: n })));
  const keys = el('div');
  // Backup: export the active preset + saved Custom profile as JSON; import validates before replacing anything.
  const expKeys = el('button', { className: 't', textContent: 'Export hotkeys', onclick: () => inv('keys_export').then((t) => {
    const a = el('a', { href: URL.createObjectURL(new Blob([t], { type: 'application/json' })), download: 'nexus-hotkeys-' + new Date().toISOString().slice(0, 10) + '.json' });
    a.click(); URL.revokeObjectURL(a.href); say('Hotkeys exported.');
  }, say) });
  const impFile = el('input', { type: 'file', accept: 'application/json,.json', hidden: true, ariaLabel: 'Hotkey backup file' });
  impFile.onchange = async () => {
    const f = impFile.files[0]; impFile.value = '';
    if (!f) return;
    try { renderKeys(await inv('keys_import', { json: await f.text() })); say('Hotkeys imported.'); } catch (e) { say(e); }
  };
  const impKeys = el('button', { className: 't', textContent: 'Import hotkeys', onclick: () => impFile.click() });
  const tuner = el('pre');
  const root = el('aside', { id: 'st', ariaLabel: 'Settings' },
    el('h2', { textContent: 'Playback' }), vol.row, sub.row, spBtn, spDb.row, afrBtn, modeSel,
    el('h2', { textContent: 'Hotkeys' }), el('label', {}, el('span', { textContent: 'Preset' }), preset), keys, expKeys, impKeys, impFile, note,
    el('h2', { textContent: 'Auto-tuner' }), tuner,
    el('h2', { textContent: 'Updates' }), updInfo, chkBtn, instBtn, autoBtn, updNote,
    el('h2', { textContent: 'Diagnostics' }), logBtn, expBtn, testBtn, testOut, expNote, diagInfo);
  document.body.append(root);

  function renderKeys(k) {
    preset.value = k.profile;
    keys.replaceChildren(...k.rows.map((r) => {
      const c = el('span', { className: 'c', textContent: r.chords.join(' / ') || 'unbound' });
      const b = el('button', { className: 't', textContent: 'Rebind', onclick: () => capture(r.label, c, b) });
      const clr = el('button', { className: 't', textContent: 'Clear', ariaLabel: 'Clear ' + r.label, onclick: () => inv('keys_bind', { label: r.label, chord: '' }).then(renderKeys, say) });
      return el('div', { className: 'keyrow' }, el('span', { className: 'a', textContent: r.label }), c, b, clr);
    }));
  }
  function capture(label, c, b) {
    capturing.on = true; b.textContent = 'Press key…'; c.textContent = '…';
    const done = (e) => {
      if (['Control', 'Alt', 'Shift', 'Meta'].includes(e.key)) return; // wait for the real key
      e.preventDefault(); e.stopPropagation();
      removeEventListener('keydown', done, true); capturing.on = false;
      if (e.key === 'Escape') { refresh(); return; }
      inv('keys_bind', { label, chord: chordOf(e) }).then(renderKeys, (m) => { say(m); refresh(); });
    };
    addEventListener('keydown', done, true);
  }
  const refresh = () => inv('keys_get').then(renderKeys, say);
  preset.onchange = () => inv('keys_preset', { name: preset.value }).then(renderKeys, say);

  async function loadTuner() {
    try {
      const t = await inv('tuner_info');
      tuner.textContent = `cores ${t.cores} · RAM ${t.ram_avail_mb}/${t.ram_total_mb} MB · refresh ${t.refresh_hz ?? '?'} Hz · VRAM ${t.vram_mb ?? '?'} MB · Vulkan ${t.vulkan ?? '?'}\n` + t.options.map(([k, v]) => `--${k}=${v}`).join('\n');
    } catch (e) { tuner.textContent = String(e); }
  }
  refresh(); loadTuner(); loadDiag(); inv('update_get').then(showUpd, () => {});
  // Restore the saved playback settings into the controls (the backend already applied them to mpv).
  inv('settings_get').then((s) => {
    vol.set(s.volume); sub.set(s.sub_margin); spDb.set(s.speech_db); speechDb = s.speech_db;
    speechOn = s.speech_on; spBtn.setAttribute('aria-pressed', String(speechOn));
    afr = s.afr; afrBtn.setAttribute('aria-pressed', String(afr));
  }, () => {});
  return {
    toggle: () => { root.classList.toggle('open'); loadDiag(); },
    reload: loadDiag,
    // Follow changes made elsewhere (mpv's own window, hotkeys): volume slider and speech state.
    sync: (s) => {
      if (document.activeElement !== vol.r) vol.set(Math.round(s.volume));
      if (s.speech !== speechOn) { speechOn = s.speech; spBtn.setAttribute('aria-pressed', String(speechOn)); }
    },
  };
}
