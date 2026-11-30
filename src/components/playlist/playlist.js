// Right-side playlist drawer. Logic (allowlist, shuffle, M3U) lives in Rust; this only renders and forwards.
const el = (tag, props = {}, ...kids) => { const n = Object.assign(document.createElement(tag), props); n.append(...kids); return n; };

export function initPlaylist({ inv, onDrop }) {
  const q = el('input', { type: 'search', placeholder: 'Filter', ariaLabel: 'Filter playlist' });
  const add = el('input', { type: 'text', placeholder: 'Paste URL or magnet', ariaLabel: 'Add URL or magnet' });
  const list = el('ul'), note = el('div', { className: 'note', role: 'status' });
  const btn = (label, fn, cls = 't') => el('button', { className: cls, textContent: label, onclick: fn });
  const loopBtn = btn('Loop: Off', () => { opts.looping = { off: 'one', one: 'all', all: 'off' }[opts.looping]; push(); });
  const shufBtn = btn('Shuffle', () => { opts.shuffle = !opts.shuffle; push(); });
  const root = el('aside', { id: 'pl', ariaLabel: 'Playlist' },
    el('div', { className: 'row' }, q),
    el('div', { className: 'row' }, add, btn('Add', () => addInputs([add.value]).then(() => (add.value = '')), '')),
    el('div', { className: 'row' }, loopBtn, shufBtn,
      btn('Export', exportList), btn('Clear', () => inv('pl_clear').then(render))),
    list, note);
  document.body.append(root);

  const opts = { looping: 'off', shuffle: false };
  const say = (m) => { note.textContent = m || ''; };
  const push = () => inv('pl_opts', { looping: opts.looping, shuffle: opts.shuffle }).then(render, say);

  async function render() {
    const s = await inv('pl_state', { query: q.value });
    opts.looping = s.looping; opts.shuffle = s.shuffle;
    loopBtn.textContent = 'Loop: ' + { off: 'Off', one: 'One', all: 'All' }[s.looping];
    shufBtn.setAttribute('aria-pressed', String(s.shuffle));
    list.replaceChildren(...s.visible.map((i) => {
      const it = s.items[i];
      return el('li', { className: i === s.cur ? 'cur' : '' },
        el('button', { className: 'go', onclick: () => inv('pl_play', { index: i }).then(render, say) },
          el('span', { className: 'badge', textContent: it.badge }), el('span', { className: 'ttl', textContent: it.title, title: it.uri })),
        el('button', { className: 'rm', ariaLabel: 'Remove', textContent: '×', onclick: () => inv('pl_remove', { index: i }).then(render) }));
    }));
  }

  async function addInputs(inputs) {
    const errs = await inv('pl_add', { inputs: inputs.map((s) => s.trim()).filter(Boolean) });
    say(errs.join(' · '));
    await render();
  }
  function exportList() {
    inv('pl_export').then((t) => {
      const a = el('a', { href: URL.createObjectURL(new Blob([t], { type: 'audio/x-mpegurl' })), download: 'nexus-playlist.m3u8' });
      a.click(); URL.revokeObjectURL(a.href);
    }, say);
  }

  q.oninput = render;
  add.onkeydown = (e) => { if (e.key === 'Enter') addInputs([add.value]).then(() => (add.value = '')); };
  // Text pasted/dropped anywhere outside inputs: one entry per line.
  addEventListener('paste', (e) => { if (e.target.tagName !== 'INPUT') addInputs((e.clipboardData.getData('text') || '').split(/\r?\n/)); });
  // Auto-play next: poll end-of-file (no mpv event loop bound yet).
  let advanced = false;
  setInterval(async () => {
    try {
      const eof = await inv('mpv_eof');
      if (eof && !advanced) { advanced = true; if (await inv('pl_next')) advanced = false; render(); }
      else if (!eof) advanced = false;
    } catch (_) { /* mpv not ready */ }
  }, 500);

  onDrop({ over: (on) => root.classList.toggle('drop', on), paths: (p) => { root.classList.add('open'); return addInputs(p); } });
  render().catch(say);

  return { toggle: () => root.classList.toggle('open') };
}
