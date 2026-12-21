/* Settings (ui/SettingsPage.kt), every sheet it opens (MainActivity.kt) and the widget and Quick copy pages (OptionPages.kt). */
window.K = window.K || {};

K.settings = (function () {
  var h = K.h, ui = K.ui;
  function S() { return K.store.state; }
  function on() { return K.store.connected(); }

  var LIMITS = [50, 100, 250, 500, 1000, 5000, 10000, 0];
  var AGES = [0, 1, 7, 30, 90, 365];
  var STORAGES = [5, 10, 20, 32, 64];
  var IMAGE_LIMITS = [0, 10, 20, 50, 100, 200];
  var SIZES = ['small', 'medium', 'large'];
  var SIZE_LABELS = ['custom_small', 'custom_medium', 'custom_large'];
  var IMAGE_CHOICES = ['off'].concat(SIZES);
  var IMAGE_LABELS = ['setting_off'].concat(SIZE_LABELS);
  var BACKGROUNDS = ['solid', 'soft', 'clear'];
  var QUICK_SIZES = ['compact', 'standard', 'tall'];
  var POSITIONS = ['top', 'middle', 'bottom'];
  var WIDGET_SHOWS = ['all', 'pinned', 'recent'];
  var WIDGET_LABELS = ['widget_all', 'widget_pinned_only', 'widget_recent_only'];
  var PARTS = [['link', 'part_links'], ['email', 'part_emails'], ['phone', 'part_phones'], ['code', 'part_codes']];
  var QUALITIES = [['original', 'custom_quality_original'], ['high', 'custom_quality_high'], ['smaller', 'custom_quality_smaller']];
  /** Apps on the simulated phone, for "Don't record from". */
  var APPS = ['Browser', 'Calculator', 'Camera', 'Files', 'Gallery', 'Messages', 'Passwords', 'Phone', 'Settings'];

  function limitLabel(v) { return v === 0 ? K.s('limit_unlimited') : K.n(v); }
  function ageLabel(days) { return days === 0 ? K.s('age_never') : days === 365 ? K.s('age_year') : K.p('age_days', days, days); }
  function storageLabel(mb) { return mb === 0 ? K.s('storage_max', 128) : K.s('storage_mb', mb); }
  function lines(n) { return K.p('custom_lines_count', n, n); }
  function lower(s) { return s.charAt(0).toLowerCase() + s.slice(1); }

  /* ---------- Sheet patterns ---------- */

  /** Choices that apply and close on a pick; a question the pick leads to comes back here when cancelled. */
  function radioSheet(title, body, labels, selected, pick) {
    ui.sheet(title, function (box, close, foot) {
      if (body) box.appendChild(ui.paragraph(body));
      box.appendChild(ui.radios(labels, selected, function (i) {
        close(true);
        pick(i, function back() { radioSheet(title, body, labels, selected, pick); });
      }, title, { focusOnly: true }));
      foot.appendChild(ui.button(K.s('done'), { onClick: close }));
    });
  }
  /** Choices that apply at once and stay open until Done. */
  function choiceSheet(title, labels, selected, changed) {
    ui.sheet(title, function (box, close, foot) {
      box.appendChild(ui.radios(labels, selected, changed, title));
      foot.appendChild(ui.button(K.s('done'), { onClick: close }));
    });
  }
  /** A stricter limit deletes at once and can't be undone, so one tap in a list is not enough. */
  function confirmTrim(deletes, items, images, title, action, back) {
    if (!deletes) { action(); return; }
    var parts = [];
    if (items > 0) parts.push(K.p('trim_items', items, items));
    if (images > 0) parts.push(K.p('trim_images', images, images));
    var body = parts.length === 2 ? K.s('trim_body_two', parts[0], parts[1]) : parts.length === 1 ? K.s('trim_body_count', parts[0]) : K.s('trim_body');
    ui.confirm(title || K.s('trim_title'), body, K.s('delete'), true, action, { onCancel: back });
  }
  function needsRecorder() { if (!on()) { K.sheets.notConnected(); return true; } return false; }

  /* ---------- The sheets ---------- */

  function limitSheet() {
    if (needsRecorder()) return;
    var cur = S().rec.limit;
    var values = LIMITS.indexOf(cur) >= 0 ? LIMITS : LIMITS.slice(0, -1).concat([cur]).sort(function (a, b) { return a - b; }).concat([0]);
    radioSheet(K.s('history_limit'), K.s('limit_choice_body'), values.map(limitLabel), values.indexOf(cur), function (i, back) {
      var v = values[i];
      /* Pinned and filed items do not count towards the limit: what goes is every other item past it. */
      var kept = S().entries.filter(K.store.kept).length;
      var over = v === 0 ? 0 : S().entries.length - kept - v;
      confirmTrim(over > 0, over, 0, null, function () { K.store.setRec({ limit: v }); }, back);
    });
  }
  function ageSheet() {
    if (needsRecorder()) return;
    var cur = S().rec.maxAge;
    var values = AGES.indexOf(cur) >= 0 ? AGES : AGES.concat([cur]).sort(function (a, b) { return a - b; });
    radioSheet(K.s('delete_after'), K.s('age_body'), values.map(ageLabel), values.indexOf(cur), function (i, back) {
      var v = values[i];
      var apply = function () { K.store.setRec({ maxAge: v }); };
      var cutoff = Date.now() - v * K.store.DAY + 60000;
      var items = S().entries.filter(function (e) { return !K.store.kept(e) && e.time < cutoff; }).length;
      var images = S().images.filter(function (img) { return img.time < cutoff; }).length;
      if (v === 0 || (cur !== 0 && v >= cur) || (!items && !images)) { apply(); return; }
      confirmTrim(true, items, images, K.s('age_trim_title', ageLabel(v)), apply, back);
    });
  }
  function storageSheet() {
    if (needsRecorder()) return;
    var cur = S().rec.storage;
    var values = STORAGES.concat(cur > 0 && STORAGES.indexOf(cur) < 0 ? [cur] : []).sort(function (a, b) { return a - b; }).concat([0]);
    radioSheet(K.s('storage_limit'), K.s('retention_body'), values.map(storageLabel), values.indexOf(cur), function (i, back) {
      var v = values[i];
      var apply = function () { K.store.setRec({ storage: v }); };
      if (v === 0 || (cur !== 0 && v >= cur)) { apply(); return; }
      var count = K.store.wouldDelete({ storage: v });
      confirmTrim(count !== 0, count, 0, null, apply, back);
    });
  }
  function duplicatesSheet() {
    if (needsRecorder()) return;
    var modes = ['unique', 'consecutive'];
    ui.sheet(K.s('duplicate_handling'), function (box, close, foot) {
      box.appendChild(ui.paragraph(K.s('duplicates_body')));
      box.appendChild(ui.radios([K.s('duplicates_unique'), K.s('duplicates_consecutive')], modes.indexOf(S().rec.duplicates), function (i) { K.store.setRec({ duplicates: modes[i] }); }, K.s('duplicate_handling')));
      foot.appendChild(ui.button(K.s('done'), { onClick: close }));
    });
  }
  function excludedSheet() {
    if (needsRecorder()) return;
    var chosen = S().rec.excluded.slice();
    var list = APPS.slice().sort(function (a, b) { return (chosen.indexOf(a) < 0) - (chosen.indexOf(b) < 0) || a.localeCompare(b); });
    ui.sheet(K.s('skip_apps'), function (box) {
      box.appendChild(ui.paragraph(K.s('skip_apps_body')));
      box.appendChild(ui.checks(list, list.map(function (a) { return chosen.indexOf(a) >= 0; }), function (i, v) {
        var app = list[i];
        if (v && chosen.indexOf(app) < 0) chosen.push(app);
        if (!v) chosen = chosen.filter(function (a) { return a !== app; });
        K.store.setRec({ excluded: chosen.slice() });
      }));
    });
  }
  function imagesSheet() {
    var cur = S().app.imageLimit;
    radioSheet(K.s('save_images'), K.s('save_images_body'), IMAGE_LIMITS.map(function (v) { return v ? K.s('images_last', v) : K.s('images_off'); }), IMAGE_LIMITS.indexOf(cur), function (i, back) {
      var v = IMAGE_LIMITS[i];
      var apply = function () { K.store.setApp({ imageLimit: v }); };
      var extra = S().images.length - v;
      if (extra > 0) ui.confirm(K.s('images_trim_title'), K.p('images_trim_body', extra, extra), K.s('delete'), true, apply, { onCancel: back });
      else apply();
    });
  }
  function qualitySheet() {
    var keys = QUALITIES.map(function (q) { return q[0]; });
    ui.sheet(K.s('custom_image_quality'), function (box, close, foot) {
      box.appendChild(ui.paragraph(K.s('custom_image_quality_body')));
      box.appendChild(ui.radios(QUALITIES.map(function (q) { return [K.s(q[1]), K.s(q[1] + '_body')]; }), keys.indexOf(S().app.imageQuality), function (i) {
        close(); K.store.setApp({ imageQuality: keys[i] });
      }, K.s('custom_image_quality'), { focusOnly: true }));
      box.appendChild(ui.note(K.s('custom_quality_note')));
      foot.appendChild(ui.button(K.s('done'), { onClick: close }));
    });
  }
  function stopQuestion() {
    ui.confirm(K.s('stop_recording_question'), K.s('stop_recorder_body'), K.s('stop_recorder'), false, function () { K.store.recorder.stop(); });
  }
  function sensitiveDuration() {
    if (needsRecorder()) return;
    var choices = [1, 5, 15, 30, 60];
    ui.sheet(K.s('sensitive_delete_after'), function (box, close, foot) {
      box.appendChild(ui.paragraph(K.s('sensitive_duration_body')));
      box.appendChild(ui.radios(choices.map(function (m) { return K.p('sensitive_minutes', m, m); }), choices.indexOf(S().rec.minutes), function (i) {
        close(); K.store.setRec({ minutes: choices[i] });
      }, K.s('sensitive_delete_after'), { focusOnly: true }));
      box.appendChild(ui.actionRow(K.s('sensitive_custom'), {}, function () { close(true); customDuration(); }));
      foot.appendChild(ui.button(K.s('done'), { onClick: close }));
    });
  }
  function customDuration() {
    ui.sheet(K.s('sensitive_custom'), function (box, close) {
      var field = ui.field(K.s('sensitive_minutes_label'), String(S().rec.minutes), { type: 'text', max: 4, label: K.s('sensitive_minutes_label') });
      field.setAttribute('inputmode', 'numeric');
      var note = h('p', { class: 'k-field-note k-field-help', text: K.s('sensitive_custom_body') });
      box.appendChild(field); box.appendChild(note); box.appendChild(ui.space(12));
      function save() {
        var m = /^\d+$/.test(field.value.trim()) ? parseInt(field.value, 10) : NaN;
        if (!(m >= 1 && m <= 1440)) { note.classList.add('k-fault'); ui.fault(note, field, K.s('sensitive_duration_invalid')); return; }
        close(); K.store.setRec({ minutes: m });
      }
      field.addEventListener('keydown', function (e) { if (e.key === 'Enter') { e.preventDefault(); save(); } });
      box.appendChild(h('div', { class: 'k-actions-end' },
        ui.button(K.s('cancel'), { onClick: function () { close(true); sensitiveDuration(); } }),
        ui.button(K.s('save'), { level: 'primary', onClick: save })));
      setTimeout(function () { field.select(); }, 40);
    });
  }
  function copyPartsSheet() {
    ui.sheet(K.s('copy_parts'), function (box, close, foot) {
      box.appendChild(ui.paragraph(K.s('copy_parts_body')));
      box.appendChild(ui.checks(PARTS.map(function (p) { return K.s(p[1]); }), PARTS.map(function (p) { return S().app.copyParts.indexOf(p[0]) >= 0; }), function (i, v) {
        var kind = PARTS[i][0];
        var next = S().app.copyParts.filter(function (k) { return k !== kind; });
        if (v) next.push(kind);
        K.store.setApp({ copyParts: PARTS.map(function (p) { return p[0]; }).filter(function (k) { return next.indexOf(k) >= 0; }) });
      }));
      foot.appendChild(ui.button(K.s('done'), { onClick: close }));
    });
  }
  function partsSummary() {
    var chosen = S().app.copyParts;
    if (!chosen.length) return K.s('setting_off');
    if (chosen.length === PARTS.length) return K.s('copy_parts_all');
    return PARTS.filter(function (p) { return chosen.indexOf(p[0]) >= 0; }).map(function (p, i) { var l = K.s(p[1]); return i ? lower(l) : l; }).join(', ');
  }
  function appearanceSheet() {
    var modes = ['system', 'light', 'dark'];
    ui.sheet(K.s('appearance'), function (box, close, foot) {
      box.appendChild(ui.paragraph(K.s('appearance_body')));
      box.appendChild(ui.radios([K.s('system'), K.s('light'), K.s('dark')], modes.indexOf(S().app.appearance), function (i) { K.store.setApp({ appearance: modes[i] }); }, K.s('appearance')));
      box.appendChild(ui.space(12));
      box.appendChild(ui.paragraph(K.s('system_hint')));
      foot.appendChild(ui.button(K.s('done'), { onClick: close }));
    });
  }
  function addTileSheet() {
    ui.sheet(K.s('open_faster'), function (box, close) {
      box.appendChild(ui.paragraph(K.s('tile_body')));
      box.appendChild(ui.button(K.s('add_tile'), { level: 'primary', block: true, onClick: function () { close(true); requestTile(); } }));
      box.appendChild(ui.button(K.s('not_now'), { block: true, onClick: close }));
      box.appendChild(ui.paragraph(K.s('tile_manual')));
    });
  }
  /** Android's own "Add tile" question, simulated. */
  function requestTile() {
    if (!S().app.tileEnabled) { ui.notice(K.s('tile_disabled_notice')); return; }
    ui.sheet(null, function (box, close) {
      box.appendChild(h('div', { class: 'k-system-tile' }, h('span', { class: 'k-system-tile-icon' }, K.icon('klipino', 24)), h('span', {}, h('strong', { text: K.s('tile_name') }), h('span', { text: K.s('app_name') }))));
      box.appendChild(ui.paragraph('Add this tile to Quick Settings?'));
      box.appendChild(h('div', { class: 'k-actions-end' },
        ui.button("Don’t add tile", { onClick: close }),
        ui.button('Add tile', { level: 'primary', onClick: function () { close(); K.store.setSim({ tileAdded: true }); ui.notice(K.s('tile_available')); } })));
      box.appendChild(ui.note('Simulated Android question.', 'k-sim-note'));
    }, { cls: 'k-sheet-system', label: 'Add tile' });
  }
  /* The demo phone has no such Android setting, so the button does what the app does when the phone cannot open it. */
  function clipboardNotices() {
    ui.sheet(K.s('clipboard_access_notices'), function (box, close) {
      box.appendChild(ui.paragraph(K.s('clipboard_access_notices_body')));
      box.appendChild(ui.button(K.s('open_android_privacy'), { level: 'primary', block: true, onClick: function () { close(); ui.notice(K.s('clipboard_access_open_failed')); } }));
      box.appendChild(ui.button(K.s('cancel'), { block: true, onClick: close }));
    });
  }
  /** The switch shows what is in force; turning the lock on or off takes the phone's unlock. */
  function toggleAppLock() {
    if (!S().sim.screenLock) {
      K.store.setApp({ appLock: false });
      ui.sheet(K.s('app_lock_setup_title'), function (box, close) {
        box.appendChild(ui.paragraph(K.s('app_lock_setup_body')));
        box.appendChild(ui.button(K.s('open_security_settings'), { level: 'primary', block: true, onClick: function () { close(true); K.phone.androidSettings('security'); } }));
        box.appendChild(ui.button(K.s('cancel'), { block: true, onClick: close }));
      });
      return;
    }
    K.phone.askUnlock(function (ok) {
      if (!ok) return;
      K.phone.unlock();
      K.store.setApp({ appLock: !S().app.appLock });
    });
  }
  function support() {
    ui.sheet(K.s('support_project'), function (box, close) {
      box.appendChild(ui.paragraph(K.s('support_optional')));
      box.appendChild(ui.actionRow(K.s('leave_feedback'), {}, function () { close(); K.phone.openLink(K.URLS.issues); }));
      box.appendChild(ui.actionRow(K.s('star_github'), {}, function () { close(); K.phone.openLink(K.URLS.source); }));
      box.appendChild(ui.actionRow(K.s('share_app'), {}, function () { close(); K.sheets.share(K.URLS.source); }));
    });
  }
  function tileModeSheet() {
    choiceSheet(K.s('html_port_tile_opens'), [K.s('quick_copy'), K.s('open_full_history')], S().app.tileMode === 'quick' ? 0 : 1, function (i) { K.store.setApp({ tileMode: i === 0 ? 'quick' : 'history' }); });
  }

  /* ---------- Search at the top of Settings (ui/SettingsSearch.kt, core/SettingsMatch.kt) ---------- */

  /** Other words people use for a setting, by its name as Settings shows it (case ignored); the same table as the app's. */
  var KEYWORDS = {
    'skip passwords and other sensitive text': 'private secret',
    'auto-delete sensitive text': 'password automatic deletion expire timer',
    'delete sensitive text after': 'password automatic deletion timer minutes',
    'hide sensitive text': 'password conceal private',
    'exclude sensitive text from search': 'password private',
    'include sensitive text': 'backup password',
    'delete after': 'automatic deletion age old cleanup',
    'history limit': 'entries maximum count cleanup',
    'storage limit': 'space size megabytes cleanup',
    'save images': 'image limit pictures photos screenshots',
    'image quality': 'pictures photos compression',
    'image size': 'pictures photos thumbnails',
    'duplicate handling': 'duplicates repeated copies',
    'don\u2019t record from': 'exclude apps ignore',
    'remove link tracking': 'url links utm clean parameters',
    'tidy spaces': 'whitespace clean trim',
    'backup & export': 'restore import',
    'create backup': 'encrypted password',
    'back up automatically': 'backup automatic folder',
    'include images': 'backup pictures',
    'restore or import': 'backup load',
    'text file (.txt)': 'export plain',
    'spreadsheet (.csv)': 'export excel',
    'data file (.json)': 'export',
    'automatic recovery': 'restart reboot recorder resume',
    'resume after reboot': 'restart boot start on boot recovery',
    'alert if recording stops': 'notification warning stopped',
    'background reliability': 'battery optimisation optimization unrestricted power saving background usage',
    'suggest background setup once': 'battery',
    'recovery notification': 'notifications permission',
    'setup guide': 'help shizuku wireless debugging pairing restart',
    'app lock': 'fingerprint biometric unlock secure',
    'lock again': 'lock after timeout',
    'block screenshots': 'lock screen capture privacy',
    'hide history in recents': 'recent apps overview privacy',
    'appearance': 'theme dark light night mode colour color',
    'motion': 'animation reduce',
    'clipboard tile in quick settings': 'tile shade',
    'position': 'top middle bottom',
    'search field': 'search find',
    'quick copy': 'picker panel paste',
    'between several items': 'separator join merge combine',
    'copy a part': 'links emails phone numbers codes',
    'qr code': 'share scan',
    'pause recording': 'stop resume',
    'stop recorder': 'turn off quit',
    'open-source licenses': 'license licence legal',
    'support the project': 'donate feedback star share'
  };
  /* The simulated phone has no maker, so the makers' names (Xiaomi, Samsung) find nothing here, as on such a phone. */

  function words(text) { return String(text || '').toLowerCase().split(/[^\p{L}\p{N}]+/u).filter(Boolean); }
  /** The rows every typed word finds as the start of a word: name first, then the other words, then the section. */
  function findSettings(entries, query) {
    var typed = words(query), whole = query.toLowerCase().trim();
    if (!typed.length) return [];
    function found(token, list) {
      var short = token.length > 3 && token.charAt(token.length - 1) === 's' ? token.slice(0, -1) : null;
      return list.some(function (w) { return w.indexOf(token) === 0 || (short && w.indexOf(short) === 0); });
    }
    function all(lists) { return typed.every(function (t) { return lists.some(function (l) { return found(t, l); }); }); }
    var ranked = [];
    entries.forEach(function (e) {
      var rank = e.title.toLowerCase().trim().indexOf(whole) === 0 ? 0 : all([e.titleWords]) ? 1 : all([e.titleWords, e.otherWords]) ? 2 :
        all([e.titleWords, e.otherWords, e.categoryWords]) ? 3 : -1;
      if (rank >= 0) ranked.push({ rank: rank, entry: e });
    });
    return ranked.sort(function (a, b) { return a.rank - b.rank || a.entry.order - b.entry.order; }).map(function (r) { return r.entry; });
  }
  /** The rows of a page as it shows them, with the section each stands in; hidden rows are left out. */
  function rowsOf(content, page, category) {
    var found = [];
    (function visit(node) {
      Array.prototype.forEach.call(node.children, function (el) {
        if (el.hidden) return;
        var title = null, about = '';
        if (el.matches('h3.k-section')) { if (page === 'settings') category = el.textContent; return; }
        if (el.matches('.k-switch-wrap')) { title = el.querySelector('.k-switch-label').textContent; about = (el.querySelector('.k-switch-body') || {}).textContent || ''; }
        else if (el.matches('.k-pref')) { title = el.querySelector('.k-pref-title').textContent; about = el.querySelector('.k-pref-sum').textContent; }
        else if (el.matches('.k-action')) title = el.querySelector('.k-action-text').textContent;
        else if (!el.matches('button')) { visit(el); return; }
        if (!title) return;
        var key = title.toLowerCase().trim();
        found.push({ title: title, category: category, page: page, ordinal: found.length, el: el,
          titleWords: words(title), otherWords: words(about + ' ' + (KEYWORDS[key] || '')), categoryWords: words(category) });
      });
    })(content);
    return found;
  }
  /** Builds a page the way its own code does, without showing it, so search reads the rows the page will show. */
  function offscreen(show) {
    var open = K.app.open, built = null;
    K.app.open = function (name, page) { built = page; return page; };
    try { show(); } finally { K.app.open = open; }
    if (built && built.update) built.update('open');
    return built;
  }
  var NESTED = { backup: function () { K.pages.backup(); }, 'widget-options': widgetPage, 'quick-options': quickPage };
  /** Brings a row into view and marks it for a moment, as the app does. */
  function reveal(row) {
    K.ui.scrollWithin(row, 'center');
    row.classList.add('k-mark-row');
    setTimeout(function () { row.classList.remove('k-mark-row'); }, 1800);
    (row.control || row).focus({ preventScroll: true });
  }
  function pickRow(rows, entry) {
    var at = rows[entry.ordinal];
    return at && at.title === entry.title ? at : rows.filter(function (r) { return r.title === entry.title; })[0];
  }

  var search = null;

  /** The field under the title of Settings; its results take the place of the rows while something is typed. */
  function addSearch(page) {
    var entries = null, returnTo = null, contentScroll = 0;
    var results = h('div', { class: 'k-page-content k-settings-results' });
    var input = h('input', { class: 'k-search-input', type: 'search', placeholder: K.s('settings_search_hint'), 'aria-label': K.s('settings_search_hint'), maxlength: 100, autocomplete: 'off', spellcheck: 'false', enterkeyhint: 'search' });
    var clear = ui.iconButton('close', K.s('clear_search'), function () { set(''); input.focus(); }, 'k-search-clear');
    clear.hidden = true;
    page.el.insertBefore(h('div', { class: 'k-settings-find' }, h('div', { class: 'k-search' }, h('span', { class: 'k-search-icon' }, K.icon('search', 22)), input, clear)), page.scroll);
    function index() {
      if (entries) return entries;
      var all = rowsOf(page.content, 'settings', K.s('settings'));
      Object.keys(NESTED).forEach(function (name) {
        var built = offscreen(NESTED[name]);
        if (built) all = all.concat(rowsOf(built.content, name, built.titleEl.textContent));
      });
      all.forEach(function (e, i) { e.order = i; });
      return (entries = all);
    }
    function show(query) {
      clear.hidden = !query;
      var searching = results.parentNode === page.scroll;
      if (!query.trim()) {
        if (searching) { page.scroll.replaceChild(page.content, results); entries = null; page.scroll.scrollTop = contentScroll; }
        return;
      }
      if (!searching) { contentScroll = page.scroll.scrollTop; page.scroll.replaceChild(results, page.content); page.scroll.scrollTop = 0; }
      results.textContent = '';
      var found = findSettings(index(), query);
      if (!found.length) { results.appendChild(h('p', { class: 'k-small k-settings-none', 'aria-live': 'polite', text: K.s('settings_search_none') })); return; }
      /* The results on one surface, as the rows they stand for. */
      var box = ui.group(results);
      found.forEach(function (entry) { box.appendChild(ui.prefRow(entry.title, entry.category, function () { pick(entry); })); });
    }
    function set(query) { input.value = query; returnTo = null; show(query); }
    function pick(entry) {
      input.blur();
      if (entry.page !== 'settings') {
        NESTED[entry.page]();
        var opened = K.app.current();
        var row = opened && pickRow(rowsOf(opened.content, entry.page, ''), entry);
        if (row) setTimeout(function () { reveal(row.el); }, 60);
        return;
      }
      /* A row of Settings itself: the rows come back with it in view, and Back returns to the results. */
      var query = input.value;
      set('');
      returnTo = query;
      var row = pickRow(rowsOf(page.content, 'settings', ''), entry);
      if (row) setTimeout(function () { reveal(row.el); }, 0);
    }
    input.addEventListener('input', function () { returnTo = null; show(input.value); });
    input.addEventListener('keydown', function (e) { if (e.key === 'Enter') { e.preventDefault(); input.blur(); } });
    search = {
      back: function () { if (returnTo == null) return false; var q = returnTo; set(q); return true; }
    };
  }

  /* ---------- The page ---------- */

  var refs = null;

  function open(section) {
    /* Back after a row was opened from the search results shows the results again. */
    var page = K.pages.frame(K.s('settings'), build, { update: update, cls: 'k-settings', leave: function (proceed) { if (!proceed && search && search.back()) return false; } });
    page.titleEl.prepend(K.appIcon(32));
    addSearch(page);
    K.app.open('settings', page);
    if (section && refs[section]) setTimeout(function () {
      var el = refs[section];
      /* A single setting (the link-tracking switch from the page) is brought to the middle and marked for a moment. */
      if (el.control) {
        K.ui.scrollWithin(el, 'center');
        el.classList.add('k-mark-row');
        setTimeout(function () { el.classList.remove('k-mark-row'); }, 1800);
        el.control.focus({ preventScroll: true });
        return;
      }
      /* A section: its heading at the top, and the focus on its first control that is shown. */
      K.ui.scrollWithin(el, 'start');
      for (var f = el.nextElementSibling; f; f = f.nextElementSibling) {
        var c = Array.prototype.filter.call(f.matches('button') ? [f] : f.querySelectorAll('button'), function (b) { return b.offsetParent && !b.disabled; })[0];
        if (c) { c.focus({ preventScroll: true }); break; }
      }
    }, 60);
  }

  function build(content) {
    refs = {};
    /* Each section: a heading over one surface, or a few under smaller headings, of the settings it names (SettingsPage.kt). */
    var box = null;
    function section(key, name, beside) {
      var line = ui.section(content, K.s(key), beside);
      if (name) refs[name] = line;
      return line;
    }
    function sub(key) { ui.subheading(content, K.s(key)); }
    function surface() { box = ui.group(content); }
    function add(el) { box.appendChild(el); return el; }
    /** What is said under a setting inside the surface: it belongs to what stands above it. */
    function explain(text) { return ui.attach(add(h('p', { class: 'k-small k-explain', text: text }))); }
    function pref(key, onClick, summary) { return add(ui.prefRow(K.s(key), summary || '', onClick)); }
    function toggle(key, bodyKey, get, set, opts) {
      var row = add(ui.switchRow(K.s(key), bodyKey ? K.s(bodyKey) : null, get(), set, opts));
      row.get = get;
      return row;
    }

    /* The section is named after the recorder; its state stands beside the heading, or under it when both do not fit. */
    refs.dot = h('span', { class: 'k-dot' });
    refs.recLabel = h('span', { class: 'k-small' });
    section('recorder', 'recorder', h('div', { class: 'k-rec-line' }, refs.dot, refs.recLabel));
    /* What the state means, and its one way out directly under the sentence that asks for it. */
    refs.recNote = ui.groupNote(content, '');
    refs.recNote.classList.add('k-rec-note');
    refs.start = content.appendChild(ui.button('', { level: 'primary', block: true, cls: 'k-rec-start', onClick: function () { var w = K.words(K.store.situation()); if (w.run) w.run(); } }));
    refs.offline = ui.groupNote(content, K.s('audit_offline_controls'));
    refs.offline.classList.add('k-offline');
    /* Pause and Stop side by side: the two ways to make the recorder stop saving. */
    surface();
    refs.paused = toggle('pause_recording', 'html_port_pause_body', function () { return on() && S().rec.paused; }, function (v) { K.store.recorder.pause(v); });
    refs.stop = add(ui.actionRow(K.s('stop_recorder'), {}, stopQuestion));

    section('settings_history_backup'); surface();
    refs.duplicates = pref('duplicate_handling', duplicatesSheet);
    refs.limit = pref('history_limit', limitSheet);
    refs.age = pref('delete_after', ageSheet);
    refs.storage = pref('storage_limit', storageSheet);
    explain(K.s('pinned_always_kept'));
    pref('backup_export', function () { K.pages.backup(); }, K.s('backup_export_summary'));

    section('custom_images'); surface();
    refs.images = pref('save_images', imagesSheet);
    refs.quality = pref('custom_image_quality', qualitySheet);

    section('clean_heading'); surface();
    refs.tidy = toggle('clean_whitespace', 'clean_whitespace_body', function () { return S().rec.tidy; }, function (v) { K.store.setRec({ tidy: v }); });
    refs.tracking = toggle('clean_tracking', 'clean_tracking_body', function () { return S().rec.tracking; }, function (v) { K.store.setRec({ tracking: v }); });

    section('audit_recovery_heading', 'recovery'); surface();
    refs.automatic = toggle('automatic_recovery', 'automatic_recovery_body', function () { return S().recovery.automatic; }, function (v) { K.store.setRecovery({ automatic: v }); });
    refs.afterBoot = toggle('resume_after_boot', 'resume_after_boot_body', function () { return S().recovery.afterBoot; }, function (v) { K.store.setRecovery({ afterBoot: v }); });
    refs.alerts = toggle('recorder_alerts', 'recorder_alerts_body', function () { return S().recovery.alerts; }, function (v) { K.store.setRecovery({ alerts: v }); });
    sub('settings_setup_battery'); surface();
    pref('background_reliability', function () { K.pages.background(); }, K.s('html_port_battery_summary'));
    pref('recovery_notification', function () { K.phone.androidSettings('notifications'); }, K.s('html_port_notification_summary'));
    add(ui.actionRow(K.s('always_on_guide'), { opens: true }, function () { K.pages.help(); }));

    section('quick_access', 'quick'); surface();
    refs.tile = toggle('tile_enabled', null, function () { return S().app.tileEnabled; }, function (v) { K.store.setApp({ tileEnabled: v }); });
    refs.tileAdd = pref('add_tile_menu', addTileSheet);
    refs.quickCopy = pref('quick_copy', quickPage);
    refs.widget = pref('widget_shows', widgetPage);

    /* What happens when a text is copied from the app, and how a saved text is shown. */
    section('settings_copying_viewing'); surface();
    refs.returnAfter = toggle('return_after_copy', 'return_body', function () { return S().app.returnAfterCopy; }, function (v) { K.store.setApp({ returnAfterCopy: v }); });
    refs.join = pref('join_items', function () {
      var keys = Object.keys(K.sheets.JOIN_LABELS);
      radioSheet(K.s('join_items'), K.s('join_items_body'), keys.map(function (k) { return K.s(K.sheets.JOIN_LABELS[k]); }), keys.indexOf(S().app.separator), function (i) { K.store.setApp({ separator: keys[i] }); });
    });
    refs.parts = pref('copy_parts', copyPartsSheet);
    refs.qr = toggle('qr_code', 'qr_code_body', function () { return S().app.qrCode; }, function (v) { K.store.setApp({ qrCode: v }); });

    section('privacy', 'privacy'); surface();
    pref('clipboard_access_notices', clipboardNotices, K.s('clipboard_access_notices_summary'));
    refs.excluded = pref('skip_apps', excludedSheet);
    sub('settings_sensitive_text'); surface();
    /* The switch is the opt-in, as in the app: on means the recorder skips text that apps mark as sensitive (capture off).
       Turning it on deletes the sensitive text already saved, including filed items: that is asked first. */
    refs.skip = toggle('skip_sensitive', 'skip_sensitive_body', function () { return !S().rec.capture; }, function (v) {
      if (!v) { K.store.setRec({ capture: true }); return; }
      ui.confirm(K.s('design_skip_title'), K.s('design_skip_body'), K.s('design_skip_confirm'), true, function () { K.store.setRec({ capture: false }); });
    }, { controlled: true });
    refs.autoDelete = toggle('auto_delete_sensitive', 'auto_delete_sensitive_body', function () { return S().rec.autoDelete; }, function (v) {
      if (v) { K.store.setRec({ autoDelete: true }); return; }
      ui.confirm(K.s('sensitive_indefinite_title'), K.s('sensitive_indefinite_body'), K.s('sensitive_indefinite_confirm'), false, function () { K.store.setRec({ autoDelete: false }); });
    }, { controlled: true });
    refs.duration = pref('sensitive_delete_after', sensitiveDuration);
    refs.hide = toggle('hide_sensitive', 'hide_sensitive_body', function () { return S().app.hideSensitive; }, function (v) { K.store.setApp({ hideSensitive: v }); });
    /* A row of the list with made-up text, drawn by the list itself, as it looks with the switch above on or off. Nothing in it is tapped. */
    refs.preview = ui.attach(add(h('ul', { class: 'k-sensitive-preview', role: 'img' })));
    refs.exclude = toggle('exclude_sensitive_search', 'exclude_sensitive_search_body', function () { return S().app.excludeSensitiveSearch; }, function (v) { K.store.setApp({ excludeSensitiveSearch: v }); });
    sub('settings_screen_access'); surface();
    refs.screenshots = toggle('block_screenshots', 'block_screenshots_body', function () { return !S().app.allowScreenshots; }, function (v) { K.store.setApp({ allowScreenshots: !v }); });
    refs.recents = toggle('hide_recents', 'html_port_recents_body', function () { return S().app.hideRecents; }, function (v) { K.store.setApp({ hideRecents: v }); });
    refs.lock = toggle('app_lock', 'app_lock_body', function () { return S().app.appLock; }, toggleAppLock, { controlled: true });
    refs.lockAfter = pref('lock_after', function () {
      var delays = [0, 1, 5];
      choiceSheet(K.s('lock_after'), [K.s('lock_now'), K.s('lock_1'), K.s('lock_5')], delays.indexOf(S().app.lockAfter), function (i) { K.store.setApp({ lockAfter: delays[i] }); });
    });
    ui.groupNote(content, K.s('privacy_mandatory'));

    /* "Appearance" is the row for light and dark; the section it stands in has a name of its own. */
    section('settings_display', 'display'); surface();
    refs.appearance = pref('appearance', appearanceSheet);
    refs.motion = pref('html_port_motion_preference', function () {
      choiceSheet(K.s('html_port_motion_preference'), [K.s('motion_system'), K.s('html_port_motion_reduced')], S().app.motion ? 0 : 1, function (i) { K.store.setApp({ motion: i === 0 }); });
    });
    refs.imageSize = pref('custom_image_size', function () {
      radioSheet(K.s('custom_image_size'), K.s('custom_image_size_body'), SIZE_LABELS.map(function (k) { return K.s(k); }), SIZES.indexOf(S().app.homeImages), function (i) { K.store.setApp({ homeImages: SIZES[i] }); });
    });
    sub('html_port_welcome_heading'); surface();
    refs.welcome = pref('html_port_welcome_frequency', function () {
      var ways = ['once', 'each', 'never'];
      choiceSheet(K.s('html_port_welcome_frequency'), [K.s('welcome_once'), K.s('welcome_each'), K.s('welcome_off')], ways.indexOf(S().app.welcome), function (i) { K.store.setApp({ welcome: ways[i] }); });
    });
    add(ui.actionRow(K.s('show_welcome'), { opens: true }, function () { K.sheets.welcome(); }));

    section('about'); surface();
    add(h('div', { class: 'k-brand-id' }, K.appIcon(48), h('span', { class: 'k-title k-t18', text: K.s('app_name') })));
    ui.attach(add(h('p', { class: 'k-small k-version', text: K.s('version_license', K.VERSION) })));
    add(ui.actionRow(K.s('github_updates'), { opens: true }, function () { K.phone.openLink(K.URLS.latest); }));
    add(ui.actionRow(K.s('source_code'), { opens: true }, function () { K.phone.openLink(K.URLS.source); }));
    add(ui.actionRow(K.s('licenses'), { opens: true }, function () { K.pages.licences(); }));
    add(ui.actionRow(K.s('support_project'), { opens: true }, support));
  }

  function setSwitch(row, enabled) {
    row.set(row.get());
    if (enabled != null) row.control.disabled = !enabled;
  }
  function update() {
    if (!refs || !refs.limit) return;
    var s = S(), state = K.store.situation(), w = K.words(state), connected = on();
    refs.recLabel.textContent = w.name;
    refs.recLabel.classList.toggle('k-ink', !w.working);
    refs.dot.className = 'k-dot' + (w.working ? ' k-dot-on' : '');
    refs.recNote.textContent = w.meaning;
    refs.recNote.hidden = w.working;
    var way = state === 'PAUSED' ? null : w.action;
    refs.start.hidden = !way;
    refs.start.textContent = way || '';
    refs.offline.hidden = connected;
    refs.stop.hidden = !connected;
    setSwitch(refs.paused, connected);
    [refs.duplicates, refs.limit, refs.age, refs.storage, refs.excluded].forEach(function (r) { r.disabled = !connected; });
    refs.duplicates.summary.textContent = K.s(s.rec.duplicates === 'consecutive' ? 'duplicates_consecutive' : 'duplicates_unique');
    refs.limit.summary.textContent = s.rec.limit ? K.s('audit_limit_summary', s.rec.limit) : K.s('limit_unlimited');
    refs.age.summary.textContent = ageLabel(s.rec.maxAge);
    /* Pinned and filed items are kept past the limit; when they alone take more, the limit says so. */
    refs.storage.summary.textContent = storageLabel(s.rec.storage) + (K.store.keptBytes() > (s.rec.storage || 128) * 1024 * 1024 ? '\n' + K.s('protect_storage_over') : '');
    refs.excluded.summary.textContent = s.rec.excluded.length ? K.p('apps_count', s.rec.excluded.length, s.rec.excluded.length) : K.s('skip_apps_none');
    refs.images.summary.textContent = s.app.imageLimit ? K.s('images_last', s.app.imageLimit) : K.s('images_off');
    refs.quality.summary.textContent = K.s(QUALITIES.filter(function (q) { return q[0] === s.app.imageQuality; })[0][1]);
    setSwitch(refs.tidy, connected);
    setSwitch(refs.tracking, connected);
    setSwitch(refs.automatic, true);
    setSwitch(refs.afterBoot, s.recovery.automatic);
    refs.afterBoot.querySelector('.k-switch-body').textContent = K.s(s.recovery.automatic ? 'resume_after_boot_body' : 'html_port_boot_disabled');
    setSwitch(refs.alerts);
    setSwitch(refs.tile);
    refs.tileAdd.disabled = !s.app.tileEnabled;
    refs.tileAdd.summary.textContent = K.s(s.app.tileEnabled ? 'html_port_tile_add_summary' : 'html_port_tile_disabled_summary');
    setSwitch(refs.returnAfter);
    refs.join.summary.textContent = K.s(K.sheets.JOIN_LABELS[s.app.separator]);
    refs.quickCopy.summary.textContent = K.s('custom_pair', K.s('custom_' + s.app.quickSize), lower(K.s('custom_' + s.app.quickPosition)));
    refs.widget.summary.textContent = K.s(WIDGET_LABELS[WIDGET_SHOWS.indexOf(s.app.widgetShows)]);
    refs.parts.summary.textContent = partsSummary();
    setSwitch(refs.qr);
    setSwitch(refs.skip, connected);
    setSwitch(refs.autoDelete, connected && s.rec.capture);
    refs.duration.disabled = !(connected && s.rec.capture && s.rec.autoDelete);
    /* How long is asked only once there is a timer. */
    refs.duration.hidden = !s.rec.autoDelete;
    refs.duration.summary.textContent = K.p('sensitive_minutes', s.rec.minutes, s.rec.minutes);
    setSwitch(refs.hide);
    setSwitch(refs.exclude);
    var sample = { id: -1, text: K.s('sensitive_preview_text'), time: Date.now() - 3 * K.store.MIN, title: null, folder: null, pinned: false, sensitive: true, expiry: 0 };
    var shown = K.home.sampleRow(sample);
    shown.setAttribute('inert', '');
    refs.preview.textContent = '';
    refs.preview.appendChild(shown);
    refs.preview.setAttribute('aria-label', K.s('sensitive_preview') + ': ' + (s.app.hideSensitive ? K.s('sensitive_hidden') + ' · ' + K.when(sample.time) : sample.text + ' · ' + K.s('sensitive_tag', K.when(sample.time))));
    setSwitch(refs.screenshots);
    setSwitch(refs.recents);
    setSwitch(refs.lock);
    refs.lockAfter.hidden = !s.app.appLock;
    refs.lockAfter.summary.textContent = K.s(s.app.lockAfter === 1 ? 'lock_1' : s.app.lockAfter === 5 ? 'lock_5' : 'lock_now');
    refs.appearance.summary.textContent = K.s(s.app.appearance);
    refs.motion.summary.textContent = K.s(s.app.motion ? 'motion_system' : 'html_port_motion_reduced');
    refs.imageSize.summary.textContent = K.s('custom_' + s.app.homeImages);
    refs.welcome.summary.textContent = K.s(s.app.welcome === 'each' ? 'welcome_each' : s.app.welcome === 'never' ? 'welcome_off' : 'welcome_once');
  }

  /* ---------- Widget and Quick copy pages ---------- */

  /** A page of rows in sections, a heading over one surface each: each row shows the current choice and opens a sheet to pick another. */
  function optionPage(name, titleKey, fill) {
    var rows = [];
    var page = K.pages.frame(K.s(titleKey), function (content) {
      var box = null;
      var o = {
        section: function (key) { ui.section(content, K.s(key)); box = ui.group(content); },
        row: function (row) { rows.push(row); box.appendChild(row); return row; },
        choice: function (key, labels, values, field, bodyKey) {
          var row = ui.prefRow(K.s(key), '', function () {
            radioSheet(K.s(key), bodyKey ? K.s(bodyKey) : null, labels, values.indexOf(S().app[field]), function (i) { var c = {}; c[field] = values[i]; K.store.setApp(c); });
          });
          row.refresh = function () { row.summary.textContent = labels[values.indexOf(S().app[field])]; };
          o.row(row);
        },
        toggle: function (key, bodyKey, field) {
          var row = ui.switchRow(K.s(key), bodyKey ? K.s(bodyKey) : null, S().app[field], function (v) { var c = {}; c[field] = v; K.store.setApp(c); });
          row.refresh = function () { row.set(S().app[field]); };
          o.row(row);
        },
        refresh: function (fn) { rows.push({ refresh: fn }); }
      };
      fill(content, o);
    }, { update: function () { rows.forEach(function (r) { r.refresh(); }); } });
    K.app.open(name, page);
  }

  /**
   * A small widget with made-up text, drawn by the rules the home screen widget follows (OptionPages.WidgetExample): what it
   * shows and in which order, its pictures, text size, lines per item and background, over a striped backdrop in place of a
   * wallpaper. It reads nothing of the history, does nothing when touched and is silent to a screen reader: the rows under it
   * say each choice. Settings search passes over it, as it holds no setting.
   */
  function widgetExample(content) {
    var card = h('div', { class: 'w-card k-wex-card' });
    var wrap = h('div', { class: 'k-wex', 'aria-hidden': 'true', inert: '' },
      h('p', { class: 'k-small k-wex-label', text: K.s('widget_example') }),
      h('div', { class: 'k-wex-backdrop' }, card));
    content.appendChild(wrap);
    var TONES = [['--accent', '--selected', 135], ['--outline', '--surface-2', 0], ['--muted', '--divider', 135], ['--selected', '--accent', 0]];
    var pinned = { title: K.s('widget_example_pinned_title'), text: K.s('widget_example_pinned_text'), pinned: true };
    var recent = { title: null, text: K.s('widget_example_recent'), pinned: false };
    function update() {
      var a = S().app;
      card.className = 'w-card k-wex-card w-bg-' + a.widgetBackground;
      card.textContent = '';
      card.appendChild(h('div', { class: 'w-head' }, h('span', { class: 'w-name', text: K.s('widget_name') }), h('span', { class: 'w-chev' }, K.icon('chevron', 24))));
      /* Images cannot be pinned, so a widget of pinned texts has none. Three large ones fit the narrowest widget, four of the others. */
      if (a.widgetImages !== 'off' && a.widgetShows !== 'pinned') {
        var side = { small: 36, medium: 48, large: 64 }[a.widgetImages], edge = Math.max(4, Math.floor((48 - side + 1) / 2));
        var pics = h('div', { class: 'k-wex-pics' });
        TONES.slice(0, a.widgetImages === 'large' ? 3 : 4).forEach(function (t) {
          pics.appendChild(h('span', { class: 'k-wex-pic', style: { width: side + 'px', height: side + 'px', margin: edge + 'px', borderRadius: (side / 5) + 'px',
            backgroundImage: 'linear-gradient(' + (t[2] ? '135deg' : '0deg') + ', var(' + t[0] + '), var(' + t[1] + '))' } }));
        });
        card.appendChild(pics);
      }
      /* Pinned texts first, then the rest; or only one of the two. "Recent" keeps the history's order, the newer text first. */
      var items = a.widgetShows === 'pinned' ? [pinned] : a.widgetShows === 'recent' ? [recent, pinned] : [pinned, recent];
      var list = h('ul', { class: 'w-rows', style: { '--w-text': { small: 12, medium: 14, large: 16 }[a.widgetText] + 'px' } });
      items.forEach(function (e) {
        var left = e.title ? a.widgetLines - 1 : a.widgetLines;
        list.appendChild(h('li', {}, h('span', { class: 'w-row' },
          h('span', { class: 'w-row-body' },
            e.title ? h('span', { class: 'w-row-title', text: e.title }) : null,
            left > 0 ? h('span', { class: 'w-row-text', style: { '-webkit-line-clamp': String(left) }, text: e.text }) : null),
          e.pinned ? h('span', { class: 'w-pin' }, K.icon('widgetPin', 16)) : null)));
      });
      card.appendChild(list);
    }
    update();
    return update;
  }
  function widgetPage() {
    optionPage('widget-options', 'widget_shows', function (content, o) {
      o.refresh(widgetExample(content));
      o.section('widget_options_content');
      o.choice('custom_shows', WIDGET_LABELS.map(function (k) { return K.s(k); }), WIDGET_SHOWS, 'widgetShows');
      o.choice('custom_images', IMAGE_LABELS.map(function (k) { return K.s(k); }), IMAGE_CHOICES, 'widgetImages');
      o.section('appearance');
      o.choice('custom_text_size', SIZE_LABELS.map(function (k) { return K.s(k); }), SIZES, 'widgetText');
      o.choice('custom_lines', [1, 2, 3].map(lines), [1, 2, 3], 'widgetLines', 'custom_widget_lines_body');
      o.choice('custom_background', ['custom_solid', 'custom_soft', 'custom_clear'].map(function (k) { return K.s(k); }), BACKGROUNDS, 'widgetBackground', 'custom_background_body');
      content.appendChild(ui.space(16));
      content.appendChild(ui.button('See the widget on the home screen', { level: 'tonal', block: true, cls: 'k-sim-btn', onClick: function () { K.phone.show('home'); } }));
    });
  }
  function quickPage() {
    optionPage('quick-options', 'quick_copy', function (content, o) {
      o.section('quick_options_behaviour');
      var tile = o.row(ui.prefRow(K.s('html_port_tile_opens'), '', tileModeSheet));
      tile.refresh = function () { tile.summary.textContent = K.s(S().app.tileMode === 'history' ? 'open_full_history' : 'quick_copy'); };
      o.toggle('paste_after_pick', 'paste_after_pick_body', 'pasteAfterPick');
      o.section('quick_options_layout');
      o.choice('custom_size', ['custom_compact', 'custom_standard', 'custom_tall'].map(function (k) { return K.s(k); }), QUICK_SIZES, 'quickSize', 'custom_size_body');
      o.choice('custom_position', ['custom_top', 'custom_middle', 'custom_bottom'].map(function (k) { return K.s(k); }), POSITIONS, 'quickPosition');
      o.choice('custom_images', IMAGE_LABELS.map(function (k) { return K.s(k); }), IMAGE_CHOICES, 'quickImages');
      o.choice('custom_lines', [1, 2, 3].map(lines), [1, 2, 3], 'quickLines');
      o.section('quick_options_search');
      o.toggle('custom_search', null, 'quickSearch');
      o.toggle('custom_filters', 'quick_filters_body', 'quickFilters');
      ui.groupNote(content, K.s('custom_picker_note'));
      content.appendChild(ui.space(16));
      content.appendChild(ui.button('Try Quick copy', { level: 'tonal', block: true, cls: 'k-sim-btn', onClick: function () { K.phone.openQuick(); } }));
    });
  }

  return { open: open, ageLabel: ageLabel, toggleAppLock: toggleAppLock, requestTile: requestTile, storageLabel: storageLabel };
})();
