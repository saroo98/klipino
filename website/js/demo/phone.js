/* The simulated phone around the app: status bar, home screen with widgets, sample apps to copy from, Quick Settings,
   the helper app, a few Android settings screens, Recents, and the controls under the phone. Everything outside the
   Klipino app is a stand-in and is labelled as one. */
window.K = window.K || {};

K.phone = (function () {
  var h = K.h, ui = K.ui;
  var el = {}, current = 'app', history = [], clip = null, otherTab = 'messages';
  var unlocked = false, leftAt = 0, clips = 0;
  var overlayTimer = 0, toastTimer = 0;
  function S() { return K.store.state; }

  /* ---------- Small helpers ---------- */

  function svg(paths, size, filled) {
    var s = document.createElementNS(K.svgNS, 'svg');
    s.setAttribute('viewBox', '0 0 24 24'); s.setAttribute('width', size); s.setAttribute('height', size); s.setAttribute('aria-hidden', 'true');
    paths.forEach(function (d) {
      var p = document.createElementNS(K.svgNS, 'path');
      p.setAttribute('d', d);
      if (filled) p.setAttribute('fill', 'currentColor');
      else { p.setAttribute('fill', 'none'); p.setAttribute('stroke', 'currentColor'); p.setAttribute('stroke-width', '2'); p.setAttribute('stroke-linecap', 'round'); p.setAttribute('stroke-linejoin', 'round'); }
      s.appendChild(p);
    });
    return s;
  }
  var GLYPH = {
    navBack: ['M15 5 8 12l7 7'],
    navHome: ['M12 4a8 8 0 1 0 0 16 8 8 0 0 0 0-16z'],
    navRecents: ['M6 6h12v12H6z'],
    wifi: ['M2 9a15 15 0 0 1 20 0L12 21z'],
    battery: ['M7 4h10v17H7zM10 2h4v2h-4z'],
    send: ['M4 12 20 4l-6 16-3-7z'],
    messages: ['M4 5h16v11H9l-5 4z'],
    browser: ['M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18z', 'M3 12h18', 'M12 3c3 3 3 15 0 18', 'M12 3c-3 3-3 15 0 18'],
    passwords: ['M14 4a5 5 0 1 0 1.2 9.9L17 16h2v2h2v-3l-5.1-5.1A5 5 0 0 0 14 4z', 'M14 8.5h.01'],
    gallery: ['M4 5h16v14H4z', 'M4 16l5-5 4 4 2-2 5 5', 'M15 9h.01'],
    settings: ['M4 7h10', 'M18 7h2', 'M4 17h4', 'M12 17h8', 'M14 5v4', 'M8 15v4'],
    shizuku: ['M12 3 4 7v5c0 4.5 3.4 8 8 9 4.6-1 8-4.5 8-9V7z']
  };
  function simNote(text) { return h('p', { class: 'ph-sim', text: text }); }
  function time() { var d = new Date(); return d.getHours() + ':' + String(d.getMinutes()).padStart(2, '0'); }
  function announce(text) { el.live.textContent = ''; setTimeout(function () { el.live.textContent = text; }, 30); }
  function explain(text) { el.explain.textContent = text; }

  /* ---------- Building ---------- */

  function mount(host, controls) {
    el.host = host;
    el.status = h('button', { type: 'button', class: 'ph-status', 'aria-label': 'Pull down Quick Settings' },
      el.clock = h('span', { class: 'ph-clock', text: time() }), h('span', { class: 'ph-status-icons' }, svg(GLYPH.wifi, 14, true), svg(GLYPH.battery, 14, true)));
    el.status.addEventListener('click', shade);
    setInterval(function () { el.clock.textContent = time(); }, 20000);

    el.app = h('div', { class: 'k-app', role: 'application', 'aria-roledescription': 'Klipino app', 'aria-label': 'Klipino' });
    el.views = {
      app: h('div', { class: 'ph-view ph-app' }, el.app),
      home: h('div', { class: 'ph-view ph-home', hidden: true, role: 'region', 'aria-label': 'Home screen' }),
      other: h('div', { class: 'ph-view ph-other', hidden: true, role: 'region', 'aria-label': 'Sample apps' }),
      shizuku: h('div', { class: 'ph-view ph-plain', hidden: true, role: 'region', 'aria-label': K.SERVICE }),
      settings: h('div', { class: 'ph-view ph-plain', hidden: true, role: 'region', 'aria-label': 'Android settings' }),
      link: h('div', { class: 'ph-view ph-plain', hidden: true, role: 'region', 'aria-label': 'Browser' }),
      recents: h('div', { class: 'ph-view ph-recents', hidden: true, role: 'region', 'aria-label': 'Recent apps' })
    };
    el.stage = h('div', { class: 'ph-stage' });
    Object.keys(el.views).forEach(function (k) { el.stage.appendChild(el.views[k]); });
    el.overlay = h('div', { class: 'ph-overlay' });
    el.nav = h('div', { class: 'ph-nav' },
      navButton('navBack', 'Back', back), navButton('navHome', 'Home', function () { show('home'); }), navButton('navRecents', 'Recent apps', recents));
    el.screen = h('div', { class: 'ph-screen' }, el.status, el.stage, el.overlay, el.nav);
    el.device = h('div', { class: 'ph-device' }, el.screen);
    /* Esc works as the phone's back button; sheets, menus and prompts handle it first. */
    el.screen.addEventListener('keydown', function (e) { if (e.key === 'Escape' && !e.defaultPrevented) { e.preventDefault(); back(); } });
    /* Holding a picture on the phone opens no browser image menu: in the app it opens nothing. The page's own pictures keep theirs. */
    el.screen.addEventListener('contextmenu', function (e) { if (e.target.closest('img')) e.preventDefault(); });
    host.appendChild(el.device);
    el.live = h('div', { class: 'k-vh', 'aria-live': 'polite' });
    host.appendChild(el.live);

    buildControls(controls);
    K.app.init(el.app);
    K.store.on(function (reason) { refresh(reason); });
    applyTheme();
    document.addEventListener('k-site-theme', applyTheme);
    if (window.matchMedia) window.matchMedia('(prefers-reduced-motion: reduce)').addEventListener('change', function () { el.host.classList.toggle('ph-still', K.app.reducedMotion()); });
    el.host.classList.toggle('ph-still', K.app.reducedMotion());
    unlocked = !S().app.appLock;
    if (!unlocked) lockCover();
    history = ['other'];
    /* The home screen and the sample apps are drawn when they are first shown (show), not while the page loads. */
    drawControls();
  }
  function navButton(glyph, label, onClick) {
    var b = h('button', { type: 'button', class: 'ph-nav-btn', 'aria-label': label, title: label }, svg(GLYPH[glyph], 20));
    b.addEventListener('click', onClick);
    return b;
  }

  function buildControls(box) {
    el.seg = {};
    var seg = h('div', { class: 'ph-seg', role: 'group', 'aria-label': 'Show on the phone' });
    [['app', 'Klipino'], ['home', 'Home screen'], ['other', 'Other apps']].forEach(function (s) {
      var b = h('button', { type: 'button', class: 'ph-seg-btn', 'aria-pressed': 'false', text: s[1] });
      b.addEventListener('click', function () { if (s[0] === 'app') openApp(); else show(s[0]); });
      el.seg[s[0]] = b;
      seg.appendChild(b);
    });
    /* The helper app always runs here, since the recorder needs it: a status, not a switch. */
    var service = h('p', { class: 'ph-service' },
      h('span', { class: 'ph-service-name', text: K.SERVICE }),
      h('span', { class: 'ph-service-on' }, h('span', { class: 'ph-service-dot', 'aria-hidden': 'true' }), h('span', { class: 'k-vh', text: ': ' }), 'On'));
    var row = h('div', { class: 'ph-ctl-row', role: 'group', 'aria-label': 'The phone (simulated)' },
      ctl('Quick Settings', shade), ctl('Reset demo', resetDemo), service);
    el.explain = h('p', { class: 'ph-explain', 'aria-live': 'polite', text: 'Copy something in another app, or tap a saved text to copy it.' });
    box.appendChild(seg);
    box.appendChild(row);
    box.appendChild(el.explain);
  }
  function ctl(label, onClick) { var b = h('button', { type: 'button', class: 'ph-ctl', text: label }); b.addEventListener('click', onClick); return b; }
  function drawControls() {
    Object.keys(el.seg).forEach(function (k) { el.seg[k].setAttribute('aria-pressed', current === k ? 'true' : 'false'); });
  }

  /* ---------- Theme ---------- */

  function siteDark() {
    return document.documentElement.getAttribute('data-theme') !== 'light';
  }
  /** Appearance in the demo's settings: System follows this page's theme. */
  function applyTheme() {
    if (!el.device) return;
    var mode = S().app.appearance;
    var dark = mode === 'dark' || (mode === 'system' && siteDark());
    el.device.classList.toggle('theme-dark', dark);
    el.device.classList.toggle('theme-light', !dark);
    el.host.classList.toggle('ph-still', K.app.reducedMotion());
  }

  /* ---------- Screens ---------- */

  function show(name, opts) {
    opts = opts || {};
    closeShade();
    if (K.quick.isOpen()) K.quick.close();
    if (name === current && !opts.force) return;
    if (current === 'app' && name !== 'app') left();
    if (name === 'home') history = [];
    else if (!opts.back && current !== 'recents') history.push(current);
    Object.keys(el.views).forEach(function (k) { el.views[k].hidden = k !== name; });
    var prev = current;
    if (el.shortcutsOpen) el.shortcutsOpen(true);
    current = name;
    if (name === 'home') drawHome();
    if (name === 'other') drawOther();
    if (name === 'shizuku') drawShizuku();
    drawControls();
    if (!K.app.reducedMotion() && prev !== name) { el.views[name].classList.add('ph-enter'); setTimeout(function () { el.views[name].classList.remove('ph-enter'); }, 220); }
    if (!opts.keepFocus) setTimeout(function () {
      if (name === 'app') { K.app.focusHome(); return; }
      var f = el.views[name].querySelector('h2, h3, button, input, textarea');
      if (f) { if (!f.matches('button, input, textarea')) f.setAttribute('tabindex', '-1'); f.focus({ preventScroll: true }); }
    }, 40);
  }
  function back() {
    if (K.quick.isOpen()) { K.quick.close(); return; }
    if (el.shade) { closeShade(); return; }
    if (el.prompt) { el.prompt.cancel(); return; }
    if (current === 'app') { if (!K.app.back()) leaveApp(false); return; }
    if (current === 'other' && el.viewer) { el.viewer = null; drawOther(); return; }
    var to = history.pop();
    while (to === current) to = history.pop();
    if (to === 'app') { openApp(true); return; }
    show(to || 'home', { back: true });
  }
  /** Back to the app the person came from: after a copy with Return after copying, or with Back on the main page. */
  function leaveApp() {
    var to = 'home';
    for (var i = history.length - 1; i >= 0; i--) if (history[i] !== 'app' && history[i] !== 'recents') { to = history[i]; history = history.slice(0, i); break; }
    show(to, { back: true });
  }
  /** A screen of Klipino that shows saved text went away (AppLock.left): the time away counts from the last one. */
  function left() { leftAt = Date.now(); }
  /**
   * AppLock.locked: the one check before any saved text shows, in the app and in Quick copy alike. Unlocked stays unlocked
   * while a Klipino screen is showing, and until the time chosen in "Lock again" has passed since the last one went away.
   */
  function locked() {
    var a = S().app;
    if (!a.appLock) return false;
    var showing = current === 'app' || K.quick.isOpen();
    if (unlocked && !showing && leftAt && Date.now() - leftAt >= a.lockAfter * 60000) unlocked = false;
    return !unlocked;
  }
  /** Klipino comes to the front: locked first if App lock asks for it, then the welcome or a one-time suggestion. */
  function openApp(fromBack) {
    var lock = locked();
    if (current !== 'app') show('app', { back: !!fromBack });
    if (lock) {
      lockCover();
      askUnlock(function (ok) { if (ok) { unlocked = true; removeCover(); K.app.focusHome(); opened(); } else focusCover(); });
      return;
    }
    removeCover();
    opened();
  }
  function opened() {
    var s = S();
    K.pages.returned();
    if (s.app.welcome === 'once' && !s.sim.welcomeSeen) K.store.setSim({ welcomeSeen: true });
    if (s.app.welcome === 'each') K.app.opened();
  }
  /** The locked screen: the app behind it is inert, so neither Tab nor a screen reader reaches saved text. */
  function lockCover() {
    if (el.cover) return;
    el.cover = h('div', { class: 'ph-lock' }, K.appIcon(56), h('h2', { class: 'k-title k-t22', text: K.s('locked_title') }),
      ui.button(K.s('unlock'), { level: 'primary', onClick: function () { askUnlock(function (ok) { if (ok) { unlocked = true; removeCover(); K.app.focusHome(); } }); } }));
    el.views.app.appendChild(el.cover);
    el.app.inert = true;
  }
  function removeCover() { if (el.cover) { el.cover.remove(); el.cover = null; } el.app.inert = false; }
  function focusCover() { if (el.cover && current === 'app') el.cover.querySelector('button').focus({ preventScroll: true }); }

  /* ---------- System overlays ---------- */

  function overlay() { return el.overlay; }
  /** While Quick Settings, Quick copy, the unlock prompt or the app's shortcuts are open, the rest of the phone is inert. */
  function modal() {
    var on = !!(el.shade || el.prompt || el.shortcutsOpen || K.quick.isOpen());
    [el.status, el.stage, el.nav].forEach(function (n) { n.inert = on; });
  }
  /** Android's unlock prompt, simulated: the app never sees the fingerprint or the screen lock. */
  function askUnlock(done) {
    if (el.prompt) return;
    var opener = document.activeElement;
    var scrim = h('div', { class: 'q-scrim' });
    function finish(ok) { scrim.remove(); card.remove(); el.prompt = null; modal(); if (opener && document.contains(opener)) opener.focus(); done(ok); }
    var card = h('div', { class: 'ph-prompt', role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': 'ph-prompt-title' },
      h('h2', { class: 'k-title k-t22', id: 'ph-prompt-title', text: K.s('unlock_title') }),
      h('span', { class: 'ph-prompt-icon' }, K.icon('lock', 32)),
      h('p', { class: 'k-small', text: 'Touch the fingerprint sensor or use your screen lock.' }),
      h('div', { class: 'k-actions-end' },
        ui.button(K.s('cancel'), { onClick: function () { finish(false); } }),
        ui.button('Unlock', { level: 'primary', onClick: function () { finish(true); } })),
      simNote('Simulated Android unlock prompt.'));
    card.addEventListener('keydown', function (e) { if (e.key === 'Escape') { e.stopPropagation(); finish(false); return; } ui.cycle(card, e); });
    el.overlay.appendChild(scrim); el.overlay.appendChild(card);
    el.prompt = { cancel: function () { finish(false); } };
    modal();
    setTimeout(function () { card.querySelector('.k-btn-primary').focus(); }, 30);
  }
  function toast(text) {
    clearTimeout(toastTimer);
    if (el.toast) el.toast.remove();
    el.toast = h('div', { class: 'ph-toast', role: 'status', text: text });
    el.overlay.appendChild(el.toast);
    toastTimer = setTimeout(function () { if (el.toast) { el.toast.remove(); el.toast = null; } }, 2600);
  }
  /** Android 13 and later confirm every copy with a small preview in the corner. */
  function clipOverlay(c) {
    clearTimeout(overlayTimer);
    if (el.clipCard) el.clipCard.remove();
    var body = c.image ? h('img', { src: K.picture(c.image), alt: 'Image' })
      : h('span', { text: c.sensitive ? '••••••••' : c.text.replace(/\s+/g, ' ').slice(0, 60) });
    el.clipCard = h('div', { class: 'ph-clip', role: 'status', 'aria-label': 'Copied' + (c.image ? ' image' : '') }, body);
    el.overlay.appendChild(el.clipCard);
    overlayTimer = setTimeout(function () { if (el.clipCard) { el.clipCard.remove(); el.clipCard = null; } }, 3000);
  }

  /* ---------- Clipboard ---------- */

  /**
   * Something is copied on the phone. The recorder sees it (unless it is the connection test) and the demo says
   * what Klipino did with it.
   */
  function setClip(c) {
    clip = c;
    clips++;
    clipOverlay(c);
    if (c.from === 'test') return;
    var app = c.from;
    var recent = c.image ? S().images : S().entries;
    var depth = -1;
    if (app === 'Klipino') {
      depth = recent.slice(0, 3).findIndex(function (e) { return c.image ? e.kind === c.image : e.text === c.text; });
      if (depth < 0) depth = 2;
    }
    document.dispatchEvent(new CustomEvent('k-copy', { detail: depth }));
    var result = K.store.capture({ text: c.text, image: c.image, sensitive: c.sensitive, app: app });
    if (c.from === 'Klipino') return;
    var s = S();
    /* A text already saved as sensitive keeps its earlier deadline: the time said is the time left. */
    var top = s.entries[0], minutesLeft = top && top.expiry ? Math.max(1, Math.ceil((top.expiry - Date.now()) / 60000)) : s.rec.minutes;
    var said = {
      saved: c.sensitive ? 'Klipino saved it as sensitive text' + (top && top.expiry ? ', to be deleted after ' + K.p('sensitive_minutes', minutesLeft, minutesLeft) + '.' : ', kept like other copies.') : c.image ? 'Klipino saved the image.' : 'Klipino saved this copy.',
      pinned: 'An entry with the same text is pinned or in a folder. Klipino kept it as it was.',
      offline: 'Not saved: the recorder isn’t running.',
      paused: 'Not saved: recording is paused.',
      excluded: 'Not saved: ' + app + ' is in “Don’t record from”.',
      unknown: 'Android didn’t identify the app. Klipino skipped this copy because you exclude some apps.',
      'images-off': 'Not saved: Save images is off.',
      sensitive: c.image ? 'Not saved: the image was marked sensitive.' : 'Skipped: the app marked it as sensitive, and Skip passwords and other sensitive text is on in Privacy.',
      empty: 'Not saved: there was no text after tidying.',
      oversized: 'Not saved: the text is over 64 KiB.',
      repeat: 'Not saved again: it matches the newest copy.'
    }[result];
    /* Remove link tracking cleans the saved copy only: the clipboard keeps the link as it was copied. */
    if (result === 'saved' && c.text && !c.sensitive && s.rec.tracking && K.text.stripTracking(c.text) !== c.text)
      said = 'Klipino saved the link without its tracking tags. The clipboard keeps the original until you copy the cleaned one from history or Quick copy.';
    explain(said || '');
  }
  /** Quick copy picked something: it is on the clipboard, and pasted into the field you were in when that is set. */
  function afterQuickPick(payload, paste) {
    setClip({ text: payload.text, image: payload.image, sensitive: payload.sensitive, from: 'Klipino' });
    if (!paste) return;
    if (current === 'other' && otherTab === 'messages' && !el.viewer) { pasteInto(payload); explain('Quick copy pasted it into the message field.'); }
    else explain('Copied. Paste after picking only pastes into a text field; open Messages under “Copy in another app” to try it.');
  }
  /** The text selection menu's list: the pick replaces the selected text, and is copied too. */
  function afterPickerPick(payload) {
    setClip({ text: payload.text, image: payload.image, sensitive: payload.sensitive, from: 'Klipino' });
    var f = el.compose;
    if (f && payload.text != null) {
      var a = f.selectionStart, b = f.selectionEnd;
      f.value = f.value.slice(0, a) + payload.text + f.value.slice(b);
      f.focus(); f.selectionStart = f.selectionEnd = a + payload.text.length;
      sizeCompose();
    }
  }
  function widgetCopy(payload) { setClip({ text: payload.text, image: payload.image, from: 'Klipino' }); explain('Copied from the widget.'); }

  /* ---------- Quick Settings and Recents ---------- */

  function shade() {
    if (el.shade) { closeShade(); return; }
    if (K.quick.isOpen()) K.quick.close();
    var opener = document.activeElement;
    var a = S().app;
    var tiles = h('div', { class: 'ph-tiles' },
      tile('Internet', 'On', true), tile('Bluetooth', 'Off', false), tile('Flashlight', 'Off', false));
    if (a.tileEnabled) {
      var t = tile(K.s('tile_name'), a.tileMode === 'history' ? K.s('tile_subtitle') : K.s('quick_copy'), false, true);
      t.addEventListener('click', function () { closeShade(); openTile(); });
      tiles.insertBefore(t, tiles.firstChild);
    }
    var panel = el.shade = h('div', { class: 'ph-shade', role: 'dialog', 'aria-modal': 'true', 'aria-label': 'Quick Settings' },
      h('p', { class: 'ph-shade-time', text: time() }), tiles,
      a.tileEnabled ? null : h('p', { class: 'ph-shade-note', text: 'The Clipboard tile is off in Klipino’s settings.' }),
      notification(),
      simNote('Simulated Quick Settings. Only the Clipboard tile and Klipino’s notification work.'));
    el.shadeScrim = h('div', { class: 'q-scrim' });
    el.shadeScrim.addEventListener('click', closeShade);
    panel.addEventListener('keydown', function (e) { if (e.key === 'Escape') { e.stopPropagation(); closeShade(); return; } ui.cycle(panel, e); });
    el.shade.opener = opener;
    el.overlay.appendChild(el.shadeScrim);
    el.overlay.appendChild(el.shade);
    modal();
    setTimeout(function () { var f = el.shade && el.shade.querySelector('.ph-tile-live') || (el.shade && el.shade.querySelector('button')); if (f) f.focus(); }, 30);
  }
  /**
   * The ongoing notification of automatic recovery (client/RecordingRecoveryService.kt): the state's name, what it means when
   * it needs you, its way out (Resume while paused), Pause while recording, Quick copy while recording or paused, and Stop
   * recorder. None once you stop the recorder. Pause sets the state, so a second tap keeps it paused.
   */
  function notification() {
    var s = S(), state = K.store.situation();
    if (!s.recovery.automatic || !s.sim.notifications || state === 'STOPPED_BY_YOU') return null;
    var w = K.words(state);
    var open = h('button', { type: 'button', class: 'ph-notif-open' }, K.appIcon(32, true),
      h('span', {}, h('small', { text: K.s('app_name') }), h('strong', { text: w.name }), w.needsPerson ? h('span', { text: w.meaning }) : null));
    open.addEventListener('click', function () { closeShade(); openApp(); });
    var actions = h('div', { class: 'ph-notif-actions' });
    function action(label, run) {
      var b = h('button', { type: 'button', class: 'ph-notif-action', text: label });
      b.addEventListener('click', function () { closeShade(); run(); });
      actions.appendChild(b);
    }
    if (w.action) action(w.action, w.run);
    if (w.working) action(K.s('notice_pause'), function () { K.store.recorder.pause(true); });
    if (w.working || state === 'PAUSED') action(K.s('shortcut_quick_copy'), function () { openQuick({ route: 'quick' }); });
    action(K.s('stop_recorder'), function () { K.store.recorder.stop(); explain(K.s('user_stopped_body')); });
    return h('div', { class: 'ph-notif-group' }, h('p', { class: 'ph-notif-label', text: 'Silent' }), h('div', { class: 'ph-notif' }, open, actions));
  }
  function tile(label, state, on, live) {
    return h('button', { type: 'button', class: 'ph-tile' + (on ? ' ph-tile-on' : '') + (live ? ' ph-tile-live' : ''), 'aria-disabled': live ? null : 'true', tabindex: live ? null : '-1' },
      live ? K.icon('klipino', 20) : null, h('span', {}, h('strong', { text: label }), h('span', { text: state })));
  }
  function closeShade() {
    if (!el.shade) return;
    var opener = el.shade.opener;
    el.shade.remove(); el.shadeScrim.remove(); el.shade = null;
    modal();
    if (opener && document.contains(opener)) opener.focus({ preventScroll: true });
  }
  /** As ClipboardTileService: the tile's own panel, or the floating Quick copy, which can ask for the unlock, while the app is locked. */
  function openTile() {
    var a = S().app;
    if (a.tileMode === 'history') { openApp(); return; }
    openQuick({ route: locked() ? 'quick' : 'tile' });
  }
  /** Only the tile's own panel needs the tile switched on; the notification, the app icon and the selection menu do not. */
  function openQuick(opts) {
    opts = opts || {};
    if ((opts.route || 'tile') === 'tile' && !S().app.tileEnabled) { toast(K.s('tile_disabled_notice')); return; }
    if (locked()) { askUnlock(function (ok) { if (ok) { unlocked = true; removeCover(); K.quick.show(opts); modal(); } }); return; }
    K.quick.show(opts);
    modal();
  }
  /** Quick copy closed: the phone behind it can be used again. */
  function quickClosed() { left(); modal(); }
  /** Recents: Klipino's preview is hidden while screenshots are blocked or Hide history in Recents is on. */
  function recents() {
    closeShade();
    if (current === 'recents') { back(); return; }
    var v = el.views.recents;
    v.textContent = '';
    var a = S().app;
    var hidden = a.hideRecents || !a.allowScreenshots;
    var cards = h('div', { class: 'ph-cards' });
    var klipino = h('button', { type: 'button', class: 'ph-card' }, h('span', { class: 'ph-card-name' }, K.appIcon(20, true), 'Klipino'));
    var shot = h('div', { class: 'ph-card-shot' + (hidden ? ' ph-card-hidden' : '') });
    if (hidden) shot.appendChild(K.appIcon(48));
    else { var copy = el.app.cloneNode(true); copy.setAttribute('inert', ''); copy.setAttribute('aria-hidden', 'true'); copy.removeAttribute('role'); shot.appendChild(copy); }
    klipino.appendChild(shot);
    klipino.setAttribute('aria-label', 'Klipino' + (hidden ? ', preview hidden' : ''));
    klipino.addEventListener('click', function () { openApp(); });
    var other = h('button', { type: 'button', class: 'ph-card', 'aria-label': 'Messages' }, h('span', { class: 'ph-card-name' }, 'Messages'), h('div', { class: 'ph-card-shot ph-card-other' }, h('span', { text: 'Messages' })));
    other.addEventListener('click', function () { otherTab = 'messages'; show('other'); });
    cards.appendChild(klipino); cards.appendChild(other);
    v.appendChild(cards);
    v.appendChild(h('p', { class: 'ph-recents-note', text: hidden ? 'Klipino’s preview is hidden because Hide history in Recents or Block screenshots is on.' : 'Klipino’s preview shows because Hide history in Recents and Block screenshots are off.' }));
    v.appendChild(simNote('Simulated Recents screen.'));
    show('recents');
  }
  /** Everything back to its first state: the history and settings, and what was typed, sent or opened in the sample apps. */
  function resetDemo() {
    if (el.prompt) el.prompt.cancel();
    if (el.shortcutsOpen) el.shortcutsOpen(true);
    ui.closeAll();
    if (K.quick.isOpen()) K.quick.close();
    closeShade();
    K.home.resetView();
    K.store.reset();
    if (K.pages) K.pages.reset();
    clip = null;
    el.sent = []; el.viewer = null; otherTab = 'messages';
    if (el.compose) el.compose.value = '';
    clearTimeout(overlayTimer); clearTimeout(toastTimer);
    [el.clipCard, el.toast].forEach(function (n) { if (n) n.remove(); });
    el.clipCard = el.toast = null;
    unlocked = true; leftAt = 0;
    removeCover();
    K.app.home(null, true);
    show('app', { force: true });
    history = ['other'];
    explain('The demo is back to its first state.');
  }

  /* ---------- The home screen ---------- */

  function drawHome() {
    var v = el.views.home;
    var keep = v.contains(document.activeElement) ? document.activeElement.getAttribute('data-key') : null;
    v.textContent = '';
    var grid = h('div', { class: 'ph-home-grid' });
    grid.appendChild(K.widget.render('large'));
    var apps = h('div', { class: 'ph-apps' });
    [['messages', 'Messages'], ['browser', 'Browser'], ['passwords', 'Passwords'], ['gallery', 'Gallery']].forEach(function (a) {
      var b = h('button', { type: 'button', class: 'ph-app-icon', 'data-key': a[0] }, h('span', { class: 'ph-glyph ph-glyph-' + a[0] }, svg(GLYPH[a[0]], 24)), h('span', { text: a[1] }));
      b.addEventListener('click', function () { otherTab = a[0]; el.viewer = null; show('other'); });
      apps.appendChild(b);
    });
    grid.appendChild(h('div', { class: 'ph-home-row' }, K.widget.render('small'), apps));
    var klipino = h('button', { type: 'button', class: 'ph-app-icon', 'data-key': 'klipino', 'aria-haspopup': 'menu', 'aria-label': 'Klipino. Hold for shortcuts' }, K.appIcon(48, true), h('span', { text: 'Klipino' }));
    K.gestures.press(klipino, function () { openApp(); }, function () { shortcuts(klipino); });
    klipino.addEventListener('contextmenu', function (e) { e.preventDefault(); shortcuts(klipino); });
    var shizuku = h('button', { type: 'button', class: 'ph-app-icon', 'data-key': 'shizuku' }, h('span', { class: 'ph-glyph ph-glyph-shizuku' }, svg(GLYPH.shizuku, 24)), h('span', { text: K.SERVICE }));
    shizuku.addEventListener('click', function () { show('shizuku'); });
    var settings = h('button', { type: 'button', class: 'ph-app-icon', 'data-key': 'settings' }, h('span', { class: 'ph-glyph ph-glyph-settings' }, svg(GLYPH.settings, 24)), h('span', { text: 'Settings' }));
    settings.addEventListener('click', function () { androidSettings('home'); });
    grid.appendChild(h('div', { class: 'ph-dock' }, klipino, shizuku, settings));
    v.appendChild(grid);
    if (keep) { var again = v.querySelector('[data-key="' + keep + '"]'); if (again) again.focus(); }
  }
  /** The launcher's app shortcuts: Quick copy and New note. */
  function shortcuts(anchor) {
    /* A long press can arrive twice, as the hold and as the browser's menu: the shortcuts open once. */
    if (el.shortcutsOpen) return;
    var list = h('div', { class: 'k-menu ph-shortcuts', role: 'menu' });
    var scrim = h('div', { class: 'k-scrim k-scrim-clear' });
    function close(quiet) { list.remove(); scrim.remove(); el.shortcutsOpen = null; modal(); if (quiet !== true && document.contains(anchor)) anchor.focus(); }
    el.shortcutsOpen = close;
    [[K.s('shortcut_quick_copy'), function () { openQuick({ route: 'quick' }); }], [K.s('shortcut_new_note'), function () { openApp(); setTimeout(function () { K.home.newNote(); }, 60); }]].forEach(function (it) {
      var b = h('button', { type: 'button', role: 'menuitem', class: 'k-menu-item', text: it[0] });
      b.addEventListener('click', function () { close(true); it[1](); });
      list.appendChild(b);
    });
    list.addEventListener('keydown', function (e) { if (e.key === 'Escape') { e.stopPropagation(); close(); return; } ui.cycle(list, e); });
    scrim.addEventListener('click', close);
    el.overlay.appendChild(scrim); el.overlay.appendChild(list);
    modal();
    var r = anchor.getBoundingClientRect(), base = el.overlay.getBoundingClientRect();
    list.style.left = Math.max(8, r.left - base.left) + 'px';
    list.style.bottom = (base.bottom - r.top + 8) + 'px';
    setTimeout(function () { list.querySelector('button').focus(); }, 20);
  }

  /* ---------- Sample apps to copy from ---------- */

  var MESSAGES = [
    { me: false, text: 'Are we still on for Saturday? It’s at 12 Harbour Street.' },
    { me: false, text: 'Menu is here: https://example.org/menu?utm_source=chat&utm_medium=share' },
    { me: true, text: 'Yes, see you at 7!' }
  ];
  var PASSWORDS = [
    { name: 'Library', user: 'reader@example.org', secret: 'Tq7-mosaic-Ferns' },
    { name: 'Home Wi-Fi', user: 'Network: Harbour-5G', secret: 'lantern-Quay-84' },
    { name: 'Cloud storage', user: 'me@example.net', secret: 'R9!copper-Birch' }
  ];
  function drawOther() {
    var v = el.views.other;
    var keep = v.contains(document.activeElement) ? document.activeElement.getAttribute('data-key') : null;
    var composeValue = el.compose ? el.compose.value : '';
    v.textContent = '';
    var tabs = h('div', { class: 'ph-tabs', role: 'tablist', 'aria-label': 'Sample apps' });
    [['messages', 'Messages'], ['browser', 'Browser'], ['passwords', 'Passwords'], ['gallery', 'Gallery']].forEach(function (t) {
      var b = h('button', { type: 'button', role: 'tab', class: 'ph-tab', 'aria-selected': otherTab === t[0] ? 'true' : 'false', tabindex: otherTab === t[0] ? '0' : '-1', 'data-key': 'tab-' + t[0], text: t[1] });
      b.addEventListener('click', function () { otherTab = t[0]; el.viewer = null; drawOther(); v.querySelector('[data-key="tab-' + t[0] + '"]').focus(); });
      tabs.appendChild(b);
    });
    tabs.addEventListener('keydown', function (e) {
      if (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight') return;
      var all = Array.prototype.slice.call(tabs.children), at = all.indexOf(document.activeElement);
      if (at < 0) return;
      e.preventDefault();
      all[(at + (e.key === 'ArrowLeft' ? -1 : 1) + all.length) % all.length].click();
    });
    v.appendChild(tabs);
    var body = h('div', { class: 'ph-app-body', role: 'tabpanel' });
    v.appendChild(body);
    v.appendChild(simNote('Sample apps for trying the recorder. Copies here go to the phone’s clipboard, where Klipino records them.'));
    if (otherTab === 'messages') messages(body, composeValue);
    if (otherTab === 'browser') browser(body);
    if (otherTab === 'passwords') passwords(body);
    if (otherTab === 'gallery') gallery(body);
    if (keep) { var again = v.querySelector('[data-key="' + keep + '"]'); if (again) again.focus(); }
  }
  function copyFrom(app, payload) { setClip({ text: payload.text, image: payload.image, sensitive: payload.sensitive, from: app }); }
  function messages(body, composeValue) {
    body.appendChild(h('h2', { class: 'ph-app-title', text: 'Sam' }));
    var thread = h('ul', { class: 'ph-thread' });
    MESSAGES.forEach(function (m, i) {
      var copy = h('button', { type: 'button', class: 'ph-bubble-copy', 'data-key': 'msg-' + i, 'aria-label': 'Copy message: ' + m.text, text: 'Copy' });
      copy.addEventListener('click', function () { copyFrom('Messages', { text: m.text }); });
      thread.appendChild(h('li', { class: 'ph-bubble' + (m.me ? ' ph-me' : '') }, h('span', {}, K.text.wrapped(m.text)), copy));
    });
    (el.sent || []).forEach(function (m) { thread.appendChild(h('li', { class: 'ph-bubble ph-me' }, h('span', {}, K.text.wrapped(m)))); });
    body.appendChild(thread);
    el.attach = h('div', { class: 'ph-attach', hidden: true });
    el.compose = h('textarea', { class: 'ph-compose', rows: '1', placeholder: 'Text message', 'aria-label': 'Message to Sam', 'data-key': 'compose' });
    el.compose.value = composeValue || '';
    el.compose.addEventListener('input', sizeCompose);
    var paste = h('button', { type: 'button', class: 'ph-pill', 'data-key': 'paste', text: 'Paste' });
    paste.addEventListener('click', function () { if (clip) pasteInto(clip); else toast('Clipboard is empty'); });
    var pick = h('button', { type: 'button', class: 'ph-pill', 'data-key': 'pick', text: 'Klipino', title: 'From the text selection menu' });
    pick.addEventListener('click', function () { openQuick({ route: 'picker' }); });
    var send = h('button', { type: 'button', class: 'ph-send', 'aria-label': 'Send', 'data-key': 'send' }, svg(GLYPH.send, 20));
    send.addEventListener('click', function () {
      var t = el.compose.value.trim();
      if (!t && el.attach.hidden) return;
      el.sent = (el.sent || []).concat([t || '[image]']);
      el.compose.value = '';
      drawOther();
      el.compose.focus();
    });
    body.appendChild(h('div', { class: 'ph-compose-bar' },
      h('div', { class: 'ph-pills', role: 'group', 'aria-label': 'Text menu' }, paste, pick),
      el.attach,
      h('div', { class: 'ph-compose-row' }, el.compose, send)));
    sizeCompose();
  }
  function sizeCompose() { if (!el.compose) return; el.compose.style.height = 'auto'; el.compose.style.height = Math.min(120, el.compose.scrollHeight) + 'px'; }
  function pasteInto(c) {
    if (!el.compose || !document.contains(el.compose)) return;
    if (c.image) { el.attach.hidden = false; el.attach.textContent = ''; el.attach.appendChild(h('img', { src: K.picture(c.image), alt: 'Pasted image' })); return; }
    var f = el.compose, a = f.selectionStart, b = f.selectionEnd;
    f.value = f.value.slice(0, a) + c.text + f.value.slice(b);
    f.selectionStart = f.selectionEnd = a + c.text.length;
    sizeCompose();
    f.focus();
  }
  function browser(body) {
    var link = 'https://example.org/recipes/sourdough-starter?utm_source=newsletter&utm_campaign=spring';
    body.appendChild(h('p', { class: 'ph-address', text: 'example.org/recipes/sourdough-starter' }));
    body.appendChild(h('h2', { class: 'ph-app-title', text: 'A sourdough starter in five days' }));
    var para = 'Mix  equal weights of flour and water.   Feed it  once a day,\n\n\nand keep it somewhere warm.';
    body.appendChild(h('p', { class: 'ph-article', text: para }));
    var copyLink = h('button', { type: 'button', class: 'k-btn k-btn-tonal', 'data-key': 'copy-link', text: 'Copy link' });
    copyLink.addEventListener('click', function () { copyFrom('Browser', { text: link }); });
    var copyText = h('button', { type: 'button', class: 'k-btn k-btn-text', 'data-key': 'copy-text', text: 'Copy paragraph' });
    copyText.addEventListener('click', function () { copyFrom('Browser', { text: para }); });
    var share = h('button', { type: 'button', class: 'k-btn k-btn-text', 'data-key': 'share-link', text: 'Share' });
    share.addEventListener('click', function () { shareSheet(link); });
    body.appendChild(h('div', { class: 'ph-row-btns' }, copyLink, copyText, share));
    body.appendChild(h('p', { class: 'ph-hint', text: 'The link carries tracking tags and the paragraph has extra spaces: try Clean up copied text in Klipino’s settings.' }));
  }
  /** Android's share sheet over another app. Klipino is one of its targets (ui/ShareActivity.kt): it saves the text without a screen. */
  function shareSheet(text) {
    K.ui.sheet(null, function (box, close) {
      box.appendChild(h('p', { class: 'k-share-preview', text: text }));
      var klipino = h('button', { type: 'button', class: 'k-action' }, K.appIcon(22, true), h('span', { class: 'k-action-text', text: K.s('app_name') }));
      klipino.addEventListener('click', function () { close(); shareIntoKlipino(text); });
      box.appendChild(klipino);
      box.appendChild(K.ui.actionRow('Messages', { icon: 'note' }, function () { close(); shareTo(text); }));
      box.appendChild(K.ui.note('Simulated share sheet. On a phone, Android lists your apps here.', 'k-sim-note'));
    }, { cls: 'k-sheet-system', label: 'Share', host: el.overlay });
  }
  /** Saved like a new note: straight away while the recorder runs, otherwise kept until it connects. Not a copy, so pausing does not stop it. */
  function shareIntoKlipino(text) {
    var draft = { id: null, text: text, title: null, folder: null, pinned: false };
    var now = K.store.connected();
    if (now) K.store.history.save(draft, false); else K.store.history.keep(draft);
    toast(K.s('share_saved'));
    explain(now ? 'Shared into Klipino: it saved the link without opening a screen. Nothing was copied.'
      : 'Shared into Klipino: the recorder isn’t running, so the link waits, encrypted, and is saved once it connects.');
  }
  function passwords(body) {
    body.appendChild(h('h2', { class: 'ph-app-title', text: 'Passwords' }));
    var list = h('ul', { class: 'ph-list' });
    PASSWORDS.forEach(function (p, i) {
      var b = h('button', { type: 'button', class: 'k-btn k-btn-tonal', 'data-key': 'pw-' + i, 'aria-label': 'Copy password for ' + p.name, text: 'Copy password' });
      b.addEventListener('click', function () { copyFrom('Passwords', { text: p.secret, sensitive: true }); });
      list.appendChild(h('li', { class: 'ph-list-row' }, h('span', {}, h('strong', { text: p.name }), h('span', { text: p.user })), b));
    });
    body.appendChild(list);
    body.appendChild(h('p', { class: 'ph-hint', text: 'Like real password managers, this app marks the copy as sensitive.' }));
  }
  function gallery(body) {
    body.appendChild(h('h2', { class: 'ph-app-title', text: 'Gallery' }));
    if (el.viewer) {
      var kind = el.viewer;
      body.appendChild(h('div', { class: 'ph-viewer' }, h('img', { src: K.picture(kind), alt: kind + ' picture' })));
      var copy = h('button', { type: 'button', class: 'k-btn k-btn-primary', 'data-key': 'copy-image', text: 'Copy image' });
      copy.addEventListener('click', function () { copyFrom('Gallery', { image: kind }); });
      var backBtn = h('button', { type: 'button', class: 'k-btn k-btn-text', 'data-key': 'gallery-back', text: 'All pictures' });
      backBtn.addEventListener('click', function () { el.viewer = null; drawOther(); });
      body.appendChild(h('div', { class: 'ph-row-btns' }, backBtn, copy));
      return;
    }
    var grid = h('div', { class: 'ph-gallery' });
    ['hills', 'leaf', 'receipt', 'plan'].forEach(function (kind) {
      var b = h('button', { type: 'button', class: 'ph-photo', 'data-key': 'photo-' + kind, 'aria-label': 'Open ' + kind + ' picture' }, h('img', { src: K.picture(kind), alt: '' }));
      b.addEventListener('click', function () { el.viewer = kind; drawOther(); var c = el.views.other.querySelector('[data-key="copy-image"]'); if (c) c.focus(); });
      grid.appendChild(b);
    });
    body.appendChild(grid);
  }
  /** Sharing a text from Klipino: the simulated share sheet hands it to Messages. */
  function shareTo(text) {
    otherTab = 'messages'; el.viewer = null;
    show('other');
    setTimeout(function () { if (el.compose) { el.compose.value = text; sizeCompose(); el.compose.focus(); } }, 50);
  }

  /* ---------- The helper app and Android settings ---------- */

  function plainScreen(v, title, fill, note) {
    v.textContent = '';
    var bar = h('div', { class: 'ph-plain-bar' }, navButton('navBack', 'Back', back), h('h2', { class: 'ph-plain-title', text: title }));
    var body = h('div', { class: 'ph-plain-body' });
    v.appendChild(bar); v.appendChild(body);
    fill(body);
    body.appendChild(simNote(note));
  }
  /** The helper app keeps running in this demo: the recorder needs it, so it has no Stop here. */
  function drawShizuku() {
    plainScreen(el.views.shizuku, K.SERVICE, function (body) {
      body.appendChild(h('div', { class: 'k-health' }, h('h3', { class: 'k-title k-t16', text: K.SERVICE + ' is running' }),
        h('p', { class: 'k-small', text: 'Started with wireless debugging. Apps you allowed can use it.' })));
      body.appendChild(h('p', { class: 'k-small', text: 'Authorised apps: Klipino (allowed)' }));
    }, 'Simulated screen of the helper app. The real ' + K.SERVICE + ' is a separate app you install and start yourself; here it is always running.');
  }
  function androidSettings(kind) {
    var v = el.views.settings, s = S();
    var titles = { home: 'Settings', security: 'Security', notifications: 'Notifications', about: 'About phone', developer: 'Developer options',
      battery: 'Battery', helperBattery: 'Battery', batteryChoice: 'Battery', helperBatteryChoice: 'Battery' };
    plainScreen(v, titles[kind], function (body) {
      if (kind === 'home') {
        ['about', 'developer', 'security', 'notifications'].forEach(function (k) {
          body.appendChild(ui.actionRow(titles[k], { opens: true }, function () { androidSettings(k); }));
        });
      }
      if (kind === 'security') {
        body.appendChild(h('h3', { class: 'k-title k-t16', text: 'Screen lock' }));
        body.appendChild(ui.radios(['None', 'PIN'], s.sim.screenLock ? 1 : 0, function (i) {
          K.store.setSim({ screenLock: i === 1 });
          if (i === 0 && S().app.appLock) K.store.setApp({ appLock: false });
        }, 'Screen lock'));
      }
      if (kind === 'notifications') {
        body.appendChild(ui.switchRow('Klipino notifications', null, s.sim.notifications, function (val) { K.store.setSim({ notifications: val }); }));
        body.appendChild(ui.paragraph(K.s('alert_channel') + ': ' + K.s('alert_channel_body')));
        body.appendChild(ui.paragraph(K.s('recovery_channel') + ': ' + K.s('recovery_channel_body')));
      }
      if (kind === 'about') {
        body.appendChild(K.sheets.kv('Device name', 'Demo phone'));
        body.appendChild(K.sheets.kv('Android version', '16'));
        var taps = 0;
        var build = h('button', { type: 'button', class: 'k-kv ph-build' }, h('span', { class: 'k-kv-key', text: 'Build number' }), h('span', { class: 'k-kv-value', text: 'DEMO.2026' }));
        build.addEventListener('click', function () {
          if (S().sim.developer) { toast('You are already a developer'); return; }
          taps++;
          if (taps >= 7) { K.store.setSim({ developer: true }); toast('You are now a developer!'); }
          else if (taps >= 3) toast('You are now ' + (7 - taps) + ' steps away from being a developer');
        });
        body.appendChild(build);
      }
      /* Android 14 and later: the switch stays on while the app is still optimized; the words beside it lead to the choice. */
      var key = /^helper/.test(kind) ? 'helperBattery' : 'battery', choice = s.sim[key] === 'unrestricted' ? 'Unrestricted' : 'Optimized';
      if (kind === 'battery' || kind === 'helperBattery') {
        body.appendChild(h('h3', { class: 'k-title k-t16', text: key === 'battery' ? 'Klipino' : K.SERVICE }));
        var usage = ui.switchRow('Allow background usage', choice, true, function () { androidSettings(kind + 'Choice'); }, { controlled: true });
        body.appendChild(usage);
      }
      if (kind === 'batteryChoice' || kind === 'helperBatteryChoice') {
        body.appendChild(h('h3', { class: 'k-title k-t16', text: 'Allow background usage' }));
        body.appendChild(ui.radios([['Optimized', 'Recommended for most apps'], ['Unrestricted', 'Allow battery usage in background without restrictions']],
          choice === 'Unrestricted' ? 1 : 0, function (i) { var change = {}; change[key] = i === 1 ? 'unrestricted' : 'optimized'; K.store.setSim(change); }, 'Battery usage'));
      }
      if (kind === 'developer') {
        if (!s.sim.developer) body.appendChild(ui.paragraph('Developer options are hidden. Tap Build number seven times in About phone.'));
        else body.appendChild(ui.switchRow('Wireless debugging', 'Needed to start ' + K.SERVICE + ' without root.', s.sim.debugging, function (val) { K.store.setSim({ debugging: val }); }));
      }
    }, 'Simulated Android settings.');
    if (current !== 'settings') show('settings'); else setTimeout(function () { var f = v.querySelector('h2'); if (f) { f.setAttribute('tabindex', '-1'); f.focus(); } }, 20);
  }
  /** A link from the app: the demo does not leave the page by itself; it offers the link. */
  function openLink(url) {
    plainScreen(el.views.link, 'Browser', function (body) {
      body.appendChild(ui.paragraph('Klipino opens this in your browser:'));
      body.appendChild(h('a', { class: 'ph-link', href: url, target: '_blank', rel: 'noopener noreferrer' }, K.text.wrapped(url.replace(/^https:\/\//, ''))));
    }, 'Simulated browser. The link opens in a new tab only if you follow it.');
    show('link');
  }

  /* ---------- Refresh ---------- */

  function refresh(reason) {
    applyTheme();
    drawControls();
    if (current === 'home') drawHome();
    if (reason === 'reset') { unlocked = true; removeCover(); }
    if (!S().app.appLock) { unlocked = true; removeCover(); }
  }

  return {
    mount: mount, show: show, back: back, openApp: openApp, leaveApp: leaveApp, setClip: setClip, overlay: overlay,
    applyTheme: applyTheme, announce: announce, askUnlock: askUnlock, openQuick: openQuick, afterQuickPick: afterQuickPick,
    afterPickerPick: afterPickerPick, widgetCopy: widgetCopy, shareTo: shareTo, androidSettings: androidSettings,
    openLink: openLink, toast: toast, explain: explain, unlock: function () { unlocked = true; }, quickClosed: quickClosed,
    copies: function () { return clips; }
  };
})();
