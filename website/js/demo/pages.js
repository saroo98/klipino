/* Pages with a Back button (ui/DetailPages.kt, Backups.kt): the page frame, Backup & export, Diagnostics,
   Help & privacy and the licences. */
window.K = window.K || {};

K.pages = (function () {
  var h = K.h, ui = K.ui;
  function S() { return K.store.state; }

  /** A page: Back and the title in a 64 px bar, content that scrolls, an optional foot that stays. */
  function frame(titleText, fill, opts) {
    opts = opts || {};
    var titleEl = h('h2', { class: 'k-title k-t22 k-page-title', text: titleText });
    var bar = h('div', { class: 'k-bar k-bar-page' }, ui.iconButton('back', K.s('back'), function () { K.app.closePage(); }, 'k-back'), titleEl);
    var content = h('div', { class: 'k-page-content' });
    var scroll = h('div', { class: 'k-page-scroll', tabindex: '-1' }, content);
    var foot = h('div', { class: 'k-page-foot' });
    var root = h('section', { class: 'k-page k-detail' + (opts.cls ? ' ' + opts.cls : ''), 'aria-label': titleText }, bar, scroll, foot);
    function edges() {
      root.classList.toggle('k-under-head', scroll.scrollTop > 0);
      root.classList.toggle('k-under-foot', foot.childNodes.length > 0 && scroll.scrollTop + scroll.clientHeight < scroll.scrollHeight - 1);
    }
    scroll.addEventListener('scroll', edges);
    var page = {
      el: root, content: content, foot: foot, scroll: scroll, titleEl: titleEl,
      update: function (reason) {
        if (opts.update) opts.update(reason, page);
        foot.hidden = !foot.childNodes.length;
        setTimeout(edges, 0);
      },
      focus: function () { ((opts.focusEl && opts.focusEl()) || bar.querySelector('.k-back')).focus({ preventScroll: true }); },
      leave: opts.leave
    };
    fill(content, foot, page);
    return page;
  }

  /* ---------- Backup & export ---------- */

  var session = { backups: [] };

  function backup() {
    K.app.open('backup', frame(K.s('backup_export'), function (content, foot, page) {
      function draw() {
        content.textContent = '';
        /* The encrypted backup and its restore first, with the backup's preferences, then the readable exports (Backups.page). */
        /* The two things to do with a backup on one surface, what goes into one on the next. */
        ui.section(content, K.s('backup_heading'));
        var box = ui.group(content);
        box.appendChild(ui.prefRow(K.s('backup_create'), K.s('backup_create_summary'), function () { createBackup(); }));
        box.appendChild(ui.prefRow(K.s('restore'), K.s('restore_summary'), restore));
        content.appendChild(ui.space(12));
        box = ui.group(content);
        if (S().app.imageLimit > 0) box.appendChild(ui.switchRow(K.s('backup_images'), K.s('backup_images_body'), S().app.backupImages, function (v) { K.store.setApp({ backupImages: v }); }));
        box.appendChild(ui.switchRow(K.s('backup_sensitive'), K.s('backup_sensitive_body'), S().app.backupSensitive, function (v) { K.store.setApp({ backupSensitive: v }); }));
        var auto = S().app.autoBackup;
        box.appendChild(ui.switchRow(K.s('auto_backup'), !auto ? K.s('auto_backup_summary') : S().sim.lastBackup ? K.s('auto_backup_last', K.when(S().sim.lastBackup).replace(/^./, function (c) { return c.toLowerCase(); })) : K.s('auto_backup_pending'), auto, function (v) {
          if (v) folderPicker(function () {
            password(true, null, function () { K.store.setApp({ autoBackup: true }); ui.notice(K.s('auto_backup_on')); draw(); });
          });
          else { K.store.setApp({ autoBackup: false }); draw(); }
        }, { controlled: true }));
        ui.section(content, K.s('export_heading'));
        box = ui.group(content);
        box.appendChild(ui.prefRow(K.s('export_text'), K.s('export_text_summary'), function () { K.sheets.exportFile('txt'); }));
        box.appendChild(ui.prefRow(K.s('export_csv'), K.s('export_csv_summary'), function () { K.sheets.exportFile('csv'); }));
        box.appendChild(ui.prefRow(K.s('export_json'), K.s('export_json_summary'), function () { K.sheets.exportFile('json'); }));
        ui.groupNote(content, K.s('export_privacy'));
        content.appendChild(ui.note('In this demo, exports download a real file made from the sample history. Backups and restores are simulated: no backup file is written or read.', 'k-sim-note'));
      }
      page.draw = draw;
      draw();
    }));
  }

  /** Android's folder and file pickers, simulated. */
  function folderPicker(done) {
    ui.sheet('Choose a folder', function (box, close) {
      box.appendChild(ui.note('Simulated Android folder picker.', 'k-sim-note'));
      ['Documents', 'Download', 'Backups'].forEach(function (f) { box.appendChild(ui.actionRow(f, { icon: 'folder' }, function () { close(); done(f); })); });
    }, { cls: 'k-sheet-system' });
  }

  /** Choose a password (8 characters or more, typed twice), then the backup is "written". Nothing leaves the page. */
  function createBackup(ids) {
    /* Chosen entries that would all stay out are said before the password (Backups.backup). */
    if (ids && !S().app.backupSensitive && !S().entries.some(function (e) { return !e.sensitive && ids.indexOf(e.id) >= 0; })) {
      ui.notice(K.s(S().entries.some(function (e) { return ids.indexOf(e.id) >= 0; }) ? 'backup_only_sensitive' : 'export_nothing')); return;
    }
    password(true, null, function (secret) {
      var s = session;
      /* Sensitive text goes in while Include sensitive text is on, with its deadline; a full backup takes the settings along. */
      var withSensitive = S().app.backupSensitive;
      var list = S().entries.filter(function (e) { return (withSensitive || !e.sensitive) && (!ids || ids.indexOf(e.id) >= 0); });
      var images = S().app.backupImages && !ids ? S().images.map(function (i) { return { kind: i.kind, time: i.time }; }) : [];
      if (!list.length && !images.length) { ui.notice(K.s('export_nothing')); return; }
      var folders = new Set(list.map(function (e) { return e.folder; }).filter(Boolean));
      var settings = ids ? null : { rec: Object.assign({}, S().rec), app: Object.assign({}, S().app), alerts: S().recovery.alerts,
        folders: S().folderOrder.filter(function (f) { return folders.has(f); }) };
      var colors = {};
      ['all', 'pinned'].concat(Array.from(folders, K.chipColor.folderKey)).forEach(function (key) {
        var color = K.chipColor.get(key); if (color) colors[key] = color;
      });
      var entries = list.map(function (e) { return { text: e.text, time: e.time, title: e.title, folder: e.folder, pinned: e.pinned, sensitive: e.sensitive, expires: e.expiry }; });
      ui.notice(K.s('backup_encrypting'), { ms: 900 });
      setTimeout(function () {
        /* Reset demo in the meantime: no backup is left behind. */
        if (session !== s) return;
        var name = 'Klipino-backup-' + K.sheets.stamp(Date.now()).file + '.chbackup';
        /* A size like the real file's: about the text, plus the images. */
        var size = 400 + JSON.stringify(entries).length * 1.1 + images.length * 180000;
        session.backups.unshift({ name: name, time: Date.now(), size: Math.round(size), password: secret, entries: entries, images: images, settings: settings, colors: colors });
        ui.notice(images.length ? K.p('exported', list.length, list.length) + ' · ' + K.p('images_count', images.length, images.length) : K.p('exported', list.length, list.length));
      }, 900);
    });
  }
  /** The name of a chosen file, then its time and size, as far as they are known (Backups.describe). */
  function describe(box, file) {
    if (file.name) box.appendChild(ui.paragraph(file.name, true));
    var details = [];
    if (file.time) details.push(new Date(file.time).toLocaleString('en-GB', { day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' }));
    if (file.size >= 0) details.push(file.size < 1000 ? file.size + ' B' : file.size < 1e6 ? Math.round(file.size / 1000) + ' kB' : (file.size / 1e6).toFixed(1) + ' MB');
    if (details.length) box.appendChild(ui.paragraph(details.join(' · ')));
  }
  /** The password of a chosen [file] is asked under its name, time and size, with a way to choose another one. */
  function password(confirm, verify, done, file) {
    ui.sheet(K.s(confirm ? 'backup_password_title' : 'restore_password_title'), function (box, close) {
      if (file) {
        describe(box, file);
        box.appendChild(ui.actionRow(K.s('restore_choose_other'), { icon: 'folder' }, function () { close(); restore(); }));
        box.appendChild(ui.space(12));
      }
      box.appendChild(ui.note(confirm ? 'Use a made-up password for this demo. No backup file is written.' : 'Use the made-up password you chose in this demo.', 'k-sim-note'));
      box.appendChild(ui.paragraph(K.s(confirm ? 'backup_password_body' : 'restore_password_body')));
      var first = ui.field(K.s('password'), '', { type: 'password' });
      var firstNote = h('p', { class: 'k-field-note', hidden: true, role: 'alert' });
      box.appendChild(first); box.appendChild(firstNote);
      var second = null, secondNote = null;
      if (confirm) {
        second = ui.field(K.s('password_again'), '', { type: 'password' });
        secondNote = h('p', { class: 'k-field-note', hidden: true, role: 'alert' });
        box.appendChild(ui.space(12)); box.appendChild(second); box.appendChild(secondNote);
      }
      box.appendChild(ui.space(12));
      var go = ui.button(K.s('continue_action'), { level: 'primary', onClick: submit });
      function submit() {
        var typed = first.value;
        ui.fault(firstNote, first, ''); if (second) ui.fault(secondNote, second, '');
        if (confirm && typed.length < 8) { ui.fault(firstNote, first, K.s('password_short')); return; }
        if (!typed) { first.focus(); return; }
        if (second && second.value !== typed) { ui.fault(secondNote, second, K.s('password_mismatch')); return; }
        if (!verify) { close(); done(typed); return; }
        go.disabled = true;
        firstNote.hidden = false; firstNote.textContent = K.s('restore_opening'); firstNote.classList.add('k-working');
        setTimeout(function () {
          if (!document.contains(go)) return;
          go.disabled = false; firstNote.classList.remove('k-working');
          var problem = verify(typed);
          if (problem) { ui.fault(firstNote, first, problem); first.select(); } else { close(); done(typed); }
        }, 700);
      }
      [first, second].forEach(function (f) { if (f) f.addEventListener('keydown', function (e) { if (e.key === 'Enter') { e.preventDefault(); submit(); } }); });
      box.appendChild(h('div', { class: 'k-actions-end' }, ui.button(K.s('cancel'), { onClick: close }), go));
    }, { focus: null });
  }

  /** A file from another clipboard app, as an import would find it. Synthetic. */
  var IMPORT = { name: 'clipboard-export.json', size: 1240, entries: [
    { text: 'Gym opens at 6 on weekdays', time: Date.now() - 12 * K.store.DAY },
    { text: 'https://example.net/manual.pdf', time: Date.now() - 15 * K.store.DAY, title: 'Router manual' },
    { text: 'Milk, eggs, coffee, bread', time: Date.now() - 18 * K.store.DAY },
    { text: 'Spare key is with the neighbours at number 9', time: Date.now() - 20 * K.store.DAY, pinned: true },
    { text: 'Conference room: Birch, third floor', time: Date.now() - 26 * K.store.DAY, folder: 'Work' }
  ] };

  function restore() {
    ui.sheet('Open from', function (box, close) {
      box.appendChild(ui.note('Simulated Android file picker. Pick a sample file.', 'k-sim-note'));
      session.backups.forEach(function (b) {
        box.appendChild(ui.prefRow(b.name, 'Encrypted backup made in this demo', function () {
          close();
          password(false, function (typed) { return typed === b.password ? null : K.s('restore_wrong_password'); }, function () { preview(b, b.entries, b.images.length, b.settings); }, b);
        }));
      });
      box.appendChild(ui.prefRow(IMPORT.name, 'Export from another clipboard app', function () { close(); preview(IMPORT, IMPORT.entries, 0, null); }));
      box.appendChild(ui.prefRow('notes.png', 'Image', function () { close(); ui.notice(K.s('restore_unknown_file')); }));
    }, { cls: 'k-sheet-system' });
  }
  /* Use the same image limit for preview and restore. Saving images can stay off, and
     a lower limit must have room for the existing pictures and all incoming ones. */
  function imageLimit(settings, incoming) {
    var current = S().app.imageLimit, wanted = settings ? settings.app.imageLimit : current;
    return !current || (wanted < current && wanted < S().images.length + incoming) ? current : wanted;
  }
  /** Nothing is added until the person has seen what the file holds and agreed. Sensitive text is counted there, never shown. */
  function preview(file, list, images, settings) {
    ui.sheet(K.s('restore_preview_title'), function (box, close, foot) {
      describe(box, file);
      function count(key, n) { return n > 0 ? K.p(key, n, n) : null; }
      var sensitive = list.filter(function (e) { return e.sensitive; }).length;
      var imageLine = null;
      if (images) {
        var kept = imageLimit(settings, images);
        /* The limit counts the images already saved too (Backups.kt). */
        var saved = S().images.length;
        imageLine = kept === 0 ? K.s('restore_preview_images_off') : kept < images ? K.s('restore_preview_images_kept', images, kept)
          : kept < images + saved ? K.p('restore_preview_images_kept_saved', images, images, kept) : K.p('images_count', images, images);
      }
      var folders = Object.create(null);
      list.forEach(function (e) { if (e.folder) folders[e.folder.toLowerCase()] = true; });
      box.appendChild(ui.paragraph([count('restore_summary_texts', list.length - sensitive), count('restore_summary_sensitive', sensitive), imageLine,
        count('restore_summary_folders', Object.keys(folders).length), count('restore_summary_pinned', list.filter(function (e) { return e.pinned; }).length),
        settings ? K.s('restore_summary_settings') : null].filter(Boolean).join('\n')));
      if (list.length) box.appendChild(ui.paragraph(K.s(file !== IMPORT && K.store.repeated(list) ? 'restore_summary_repeats' : 'restore_summary_duplicates')));
      var days = S().rec.maxAge;
      var old = days ? list.filter(function (e) { return !e.pinned && !e.folder && e.time < Date.now() - days * K.store.DAY; }).length : 0;
      if (old) box.appendChild(ui.paragraph(K.p('restore_preview_old', old, old, K.settings.ageLabel(days))));
      var plain = list.filter(function (e) { return !e.sensitive; });
      plain.slice(0, 3).forEach(function (e) {
        box.appendChild(h('p', { class: 'k-preview-line', text: (e.title ? e.title + ' · ' : '') + e.text.trim().replace(/\s+/g, ' ').slice(0, 200) }));
      });
      if (plain.length > 3) box.appendChild(h('p', { class: 'k-small', text: K.p('restore_preview_more', plain.length - 3, plain.length - 3) }));
      foot.appendChild(h('div', { class: 'k-actions-end' },
        ui.button(K.s('cancel'), { onClick: close }),
        ui.button(K.s('restore_now'), { level: 'primary', onClick: function () {
          close();
          if ((list.length || settings) && !K.store.connected()) { ui.notice(K.s('connect_mutation')); return; }
          /* Items the age or count limit turned away are counted apart, so the number restored is what is really there (Backups.kt). */
          var local = settings && restoreLocal(settings, images);
          var pictures = K.store.history.restoreImages(file.images || []);
          S().chipColors = Object.assign({}, file.colors, S().chipColors);
          var r = K.store.history.restoreFile(list, file !== IMPORT);
          /* Saved items the limits removed to make room are said too. */
          function part(key, n) { return n > 0 ? K.p(key, n, n) : null; }
          var unchanged = r.removed === 0 && r.expired === 0 && r.refused === 0 && !pictures.added && !pictures.removed;
          var counts = !list.length && unchanged ? (settings ? null : K.s('restore_nothing_new')) : r.added === 0 && r.skipped === 0 && unchanged ? K.s('restore_nothing_new')
            : r.added === 0 && r.merged === 0 && unchanged ? K.s('restore_all_skipped')
            : [part('restored', r.added), part('restored_images', pictures.added), part('already_saved', r.merged), part('restore_skipped', r.skipped), part('restore_expired', r.expired),
              r.refused ? K.p('restore_refused', r.refused, r.refused, K.s('skip_sensitive')) : null, part('restore_removed', r.removed), part('restore_removed_images', pictures.removed)]
              .filter(Boolean).join(' · ');
          if (r.keptRepeats) counts += '\n' + K.s('restore_kept_repeats');
          /* A restore with more items than the limit raises it rather than leave some out, and says so (Backups.report). */
          var raised = !r.limitRaised ? null : S().rec.limit ? K.s('restore_limit_raised', S().rec.limit) : K.s('restore_limit_unlimited');
          if (!settings) { ui.notice([counts, raised].filter(Boolean).join('\n')); return; }
          restoreSettings(settings.rec, local);
          var page = K.app.find('backup');
          if (page) page.draw();
          report(counts, local, raised);
        } })));
    });
  }
  /* A full backup brings preferences, leaving this phone's permissions and stronger
     privacy choices intact (SettingsBackup.restoreLocal and BackupSettings.mergeApp). */
  function restoreLocal(settings, images) {
    var here = S().app, app = Object.assign({}, settings.app), kept = [], limits = [], notes = [];
    delete app.tileEnabled;
    delete app.autoBackup;
    function protect(key, value, label) {
      if (here[key] === value && app[key] !== value) { delete app[key]; kept.push(label); }
    }
    protect('appLock', true, 'app_lock');
    protect('allowScreenshots', false, 'block_screenshots');
    protect('hideRecents', true, 'hide_recents');
    protect('hideSensitive', true, 'hide_sensitive');
    protect('excludeSensitiveSearch', true, 'exclude_sensitive_search');
    protect('backupSensitive', false, 'restore_name_backup_sensitive_off');
    if (here.appLock && app.lockAfter > here.lockAfter) { delete app.lockAfter; kept.push('lock_after'); }
    if (app.appLock && !S().sim.screenLock) { delete app.appLock; notes.push('restore_lock_needs_screen_lock'); }
    if (app.imageLimit !== imageLimit(settings, images)) { delete app.imageLimit; limits.push('restore_name_image_limit'); }
    if (settings.app.autoBackup && !here.autoBackup) notes.push('restore_auto_backup_again');
    if (settings.alerts && !S().sim.notifications) notes.push('restore_alerts_blocked');
    if (!S().folderOrder.length) S().folderOrder = settings.folders.slice();
    K.store.setApp(app);
    K.store.setRecovery({ alerts: settings.alerts });
    return { kept: kept, limits: limits, notes: notes };
  }
  /**
   * The recorder's settings from a backup, merged so that no protection on here is weakened (HistorySettings.restoredOver):
   * Skip sensitive text stays on, and Auto-delete stays on with the shorter timer. Turning either on stays off here when it would
   * delete this phone's sensitive text, now or later (HistoryRepository.restoreSettings).
   */
  function restoreSettings(incoming, result) {
    var here = S().rec, kept = result.kept, limits = result.limits;
    var sensitive = S().entries.filter(function (e) { return e.sensitive; });
    if (!here.capture && incoming.capture) kept.push('skip_sensitive');
    if (here.autoDelete && (!incoming.autoDelete || incoming.minutes > here.minutes)) kept.push('auto_delete_sensitive');
    var skipOff = here.capture && !incoming.capture && sensitive.length > 0;
    var autoDeleteOff = !here.autoDelete && incoming.autoDelete && sensitive.some(function (e) { return !e.expiry; });
    if (skipOff) limits.push('restore_name_skip_off');
    if (autoDeleteOff) limits.push('restore_name_auto_delete_off');
    var autoDelete = here.autoDelete || (incoming.autoDelete && !autoDeleteOff);
    var minutes = here.autoDelete && incoming.autoDelete ? Math.min(here.minutes, incoming.minutes) : here.autoDelete || autoDeleteOff ? here.minutes : incoming.minutes;
    var change = { capture: here.capture && (incoming.capture || skipOff), autoDelete: autoDelete, minutes: minutes,
      tidy: incoming.tidy, tracking: incoming.tracking, excluded: Array.from(new Set(here.excluded.concat(incoming.excluded))) };
    if (incoming.duplicates === 'unique' && K.store.repeated(S().entries)) kept.push('duplicate_handling');
    else change.duplicates = incoming.duplicates;
    function limit(key, label) {
      if (here[key] === incoming[key]) return;
      change[key] = incoming[key];
      if (K.store.wouldDelete(change) || (key === 'maxAge' && change.maxAge && S().images.some(function (i) { return i.time < Date.now() - change.maxAge * K.store.DAY; }))) {
        delete change[key]; limits.push(label);
      }
    }
    limit('limit', 'history_limit'); limit('maxAge', 'delete_after'); limit('storage', 'storage_limit');
    K.store.setRec(change);
  }
  /** What a restore of a backup with settings did, and what stayed as set on this phone. */
  function report(counts, result, raised) {
    ui.sheet(K.s('restore_done_title'), function (box, close, foot) {
      [counts, raised, K.s('restore_settings_done'),
        result.kept.length ? K.s('restore_kept', result.kept.map(function (k) { return K.s(k); }).join(', ')) : null,
        result.limits.length ? K.s('restore_kept_limits', result.limits.map(function (k) { return K.s(k); }).join(', ')) : null
      ].concat(result.notes.map(function (key) { return K.s(key); })).filter(Boolean).forEach(function (line) { box.appendChild(ui.paragraph(line)); });
      foot.appendChild(h('div', { class: 'k-actions-end' }, ui.button(K.s('ok'), { level: 'primary', onClick: close })));
    });
  }

  /* ---------- Diagnostics ---------- */

  function diagnostics() {
    var open = false;
    K.app.open('diagnostics', frame(K.s('diagnostics'), function (content, foot, page) {
      foot.appendChild(ui.button(K.s('copy_report'), { level: 'tonal', block: true, onClick: copyReport }));
      foot.appendChild(ui.note(K.s('copies_clipboard') + '\n' + K.s('report_privacy'), 'k-center-note'));
    }, { update: function (reason, page) {
      var content = page.content, s = S();
      var state = K.store.situation(), w = K.words(state), on = K.store.connected();
      content.textContent = '';
      var tested = s.sim.test === 'PASS';
      var healthTitle = on ? (tested ? w.name : w.name) : w.name;
      var healthBody = on ? (tested ? K.s('html_port_test_passed_body') : s.sim.test === 'WAITING' ? K.s('html_port_test_waiting_body') : K.s('html_port_test_advice')) : w.meaning;
      var box = h('div', { class: 'k-health' }, h('h3', { class: 'k-title k-t16', text: healthTitle, 'aria-live': 'polite' }), h('p', { class: 'k-small', text: healthBody }));
      if (on && !tested) {
        var test = ui.button(K.s('run_connection_test'), { level: 'primary', block: true, onClick: function () { K.sheets.connectionTest(); } });
        test.disabled = s.sim.test === 'WAITING';
        box.appendChild(test);
        box.appendChild(ui.note(K.s('test_boundary')));
      } else if (!on && w.action) box.appendChild(ui.button(w.action, { level: 'primary', block: true, onClick: w.run }));
      content.appendChild(box);
      content.appendChild(K.sheets.kv(K.s('connection_test'), on ? K.sheets.testLabel() : K.s('not_connected')));
      content.appendChild(K.sheets.kv(K.s('storage_check'), on ? (tested ? K.s('passed') : K.s('audit_test_not_run')) : K.s('not_confirmed')));
      content.appendChild(K.sheets.kv(K.s('issue'), K.s('none')));
      var extra = h('div', { class: 'k-disclosure-body', hidden: !open });
      var rows = [
        [K.s('recorder_connection'), on ? K.s('registered') : K.s('not_connected')],
        [K.s('service_mode'), K.s('service_mode_shell')],
        [K.s('daemon_uid'), on ? '2000' : '—'],
        [K.s('listener'), on ? K.s('registered') : K.s('not_registered')],
        [K.s('session_saved'), String(s.sim.saved)],
        [K.s('sensitive_skipped'), String(s.sim.sensitiveSkipped)],
        [K.s('oversized_skipped'), '0'],
        [K.s('unsupported_skipped'), '0'],
        [K.s('queue_drops'), '0'],
        [K.s('encryption_storage'), K.s('encryption_enabled')],
        [K.s('encryption_key_security'), 'Simulated'],
        [K.s('device'), 'Simulated phone'],
        [K.s('android_version'), '16']
      ];
      rows.forEach(function (r) { extra.appendChild(K.sheets.kv(r[0], r[1])); });
      var toggle = h('button', { type: 'button', class: 'k-disclosure', 'aria-expanded': open ? 'true' : 'false' },
        h('span', { class: 'k-title k-t16', text: K.s('advanced_details') }), h('span', { class: 'k-chev' + (open ? ' k-open' : '') }, K.icon('chevron', 20)));
      toggle.addEventListener('click', function () { open = !open; extra.hidden = !open; toggle.setAttribute('aria-expanded', open ? 'true' : 'false'); toggle.querySelector('.k-chev').classList.toggle('k-open', open); });
      content.appendChild(toggle);
      content.appendChild(extra);
      content.appendChild(ui.divider());
    } }));
  }
  function copyReport() {
    var s = S();
    var report = ['Klipino diagnostics (demo)', 'Recorder: ' + K.words(K.store.situation()).name, 'Connection test: ' + K.sheets.testLabel(),
      'Saved this session: ' + s.sim.saved, K.s('sensitive_skipped') + ': ' + s.sim.sensitiveSkipped, 'History encryption: AES-256-GCM', 'Device: simulated phone'].join('\n');
    K.app.clip(report, false);
    ui.notice(K.s('copied'));
  }

  /* ---------- Help & privacy ---------- */

  var openTopics = {};
  function help(fromSettings) {
    K.app.open('help', frame(K.s('help_privacy'), function (content, foot, page) {
      page.draw = function () { drawHelp(content); };
    }, { update: function (reason, page) { if (page.draw) page.draw(); } }));
  }
  /**
   * Shizuku-Next always runs in the demo, so steps 1 to 3 are done. Then connecting, checking recording (a passed test or a
   * copy saved since the recorder started), the battery choice of both apps, and what to set for after a restart, which is never marked done.
   */
  var RESTART_STEP = 7;
  function batteryDone() { var s = S().sim; return s.battery === 'unrestricted' && s.helperBattery === 'unrestricted'; }
  function batteryStatus() {
    var s = S().sim;
    return K.s('port_battery_status', K.s(s.battery === 'unrestricted' ? 'port_battery_off' : 'port_battery_on'),
      K.s(s.helperBattery === 'unrestricted' ? 'guide_helper_battery_off' : 'guide_helper_battery_on', K.SERVICE) + '\n' + K.s('port_background_allowed'));
  }
  function nextStep() {
    var s = S().sim;
    if (!K.store.connected()) return 4;
    if (s.test !== 'PASS' && !s.lastSaved) return 5;
    return batteryDone() ? RESTART_STEP : 6;
  }
  /**
   * How many steps, from step 1 on, fold into one "Completed steps" row (foldedSetupSteps): none for someone setting up for the
   * first time or while the next step is unknown, and never fewer than two. Only steps before [next] are confirmed, so the step
   * to do now, an unresolved battery step and the restart step never fold; a done step 5 that still has a line to read ends the run.
   */
  function foldedSteps(next, setUpBefore, verifyNote) {
    if (!setUpBefore || next == null) return 0;
    var run = 0;
    for (var n = 1; n < Math.min(next, RESTART_STEP); n++) { if (n === 5 && verifyNote) break; run++; }
    return run >= 2 ? run : 0;
  }
  function drawHelp(content) {
    var keepScroll = content.parentNode ? content.parentNode.scrollTop : 0;
    content.textContent = '';
    var questions;
    content.appendChild(ui.actionRow(K.s('html_port_clipboard_questions'), {}, function () { K.ui.scrollWithin(questions, 'start'); questions.focus({ preventScroll: true }); }));
    content.appendChild(h('h3', { class: 'k-title k-t18 k-help-setup', text: K.s('help_setup') }));
    var next = nextStep(), sim = S().sim;
    /* "Recording now" is what the phone confirms; what happens after a restart it can't, and step 7 says so. */
    if (K.store.situation() === 'RECORDING') content.appendChild(ui.paragraph(K.s('setup_all_done')));
    content.appendChild(ui.paragraph(K.s('help_shell_notice')));
    /* Shizuku-Next always runs in the demo and steps 1 to 3 are done, as for someone who has set Klipino up before: the steps
       the phone confirms fold into one row, so the step to do now and step 7, which the phone can't confirm, lead the guide.
       Opened, it shows each folded step with its "Done" and its directions to read again, without their buttons. Whether it is
       open is kept with the questions that are open. */
    var verifyNote = sim.test === 'PASS' && !sim.lastSaved;
    var folded = foldedSteps(next, true, verifyNote), foldBox = null;
    if (folded) {
      var shown = !!openTopics.completedSteps;
      foldBox = h('div', { class: 'k-completed', id: 'k-completed-steps', hidden: !shown });
      var summary = K.p('design_detail_completed_count', folded, folded);
      var fold = h('button', { type: 'button', class: 'k-disclosure k-completed-row', 'aria-expanded': shown ? 'true' : 'false', 'aria-controls': 'k-completed-steps' },
        h('span', { class: 'k-completed-words' }, h('span', { class: 'k-title k-t16', text: K.s('design_detail_completed_steps') }), h('span', { class: 'k-completed-sum', text: summary })),
        h('span', { class: 'k-chev' + (shown ? ' k-open' : '') }, K.icon('chevron', 20)));
      fold.addEventListener('click', function () {
        openTopics.completedSteps = !openTopics.completedSteps;
        foldBox.hidden = !openTopics.completedSteps;
        fold.setAttribute('aria-expanded', openTopics.completedSteps ? 'true' : 'false');
        fold.querySelector('.k-chev').classList.toggle('k-open', openTopics.completedSteps);
      });
      content.appendChild(h('h4', { class: 'k-disclosure-h k-completed-h' }, fold));
      content.appendChild(ui.divider());
      content.appendChild(foldBox);
    }
    /* A step the phone confirms keeps only its heading, and a line for what comes of it where there is one. */
    function step(n, headingKey, paragraphs, actions, o) {
      o = o || {};
      var done = n < next, now = n === next;
      var place = done && n <= folded ? foldBox : content;
      var status = o.status || (done ? K.s('setup_status_done') : now ? K.s('setup_status_next') : null);
      var wrap = h('div', { class: 'k-step' + (now ? ' k-step-next' : '') },
        h('h4', { class: 'k-title k-t16', text: K.s('html_port_setup_step', n, K.s(headingKey)) }),
        status ? h('p', { class: 'k-step-status' + (now ? ' k-strong' : ''), text: status }) : null);
      /* Under Completed steps a confirmed step can be read again, as how to pair once more after a reset. Its buttons stay with
         the steps that are not done. */
      if (done && place === foldBox) (o.again || paragraphs).forEach(function (p) { wrap.appendChild(ui.paragraph(p)); });
      else if (done) { if (o.doneText) wrap.appendChild(ui.paragraph(o.doneText)); }
      else {
        paragraphs.forEach(function (p) { wrap.appendChild(ui.paragraph(p)); });
        if (o.note) wrap.appendChild(h('p', { class: 'k-health k-status-box', text: o.note }));
        var row = h('div', { class: 'k-step-actions' + (o.stack ? ' k-step-stack' : '') });
        actions(row, now);
        wrap.appendChild(row);
      }
      place.appendChild(wrap);
      place.appendChild(ui.divider());
    }
    step(1, 'html_port_setup_install', [K.s('setup_install')], function (row) {
      row.appendChild(ui.button(K.s('download_shizuku'), { level: next <= 1 ? 'primary' : 'text', onClick: function () { K.phone.openLink(K.URLS.shizuku); } }));
    });
    step(2, 'html_port_setup_pair', (sim.developer ? [] : [K.s('setup_debugging')]).concat([K.s('setup_pair')]), function (row, now) {
      if (!sim.developer) row.appendChild(ui.button(K.s('open_about_phone'), { level: now ? 'tonal' : 'text', onClick: function () { K.phone.androidSettings('about'); } }));
      row.appendChild(ui.button(K.s('open_developer_options'), { level: now ? 'tonal' : 'text', onClick: function () { K.phone.androidSettings('developer'); } }));
    });
    step(3, 'html_port_setup_start', [K.s('setup_start', K.SERVICE), K.s('guide_pair', K.SERVICE), K.s('guide_running', K.SERVICE)], function (row, now) {
      row.appendChild(ui.button(K.s('state_open_service', K.SERVICE), { level: now ? 'tonal' : 'text', onClick: function () { K.phone.show('shizuku'); } }));
    }, { again: [K.s('guide_start_again', K.SERVICE), K.s('guide_pair_again', K.SERVICE)] });
    /* What the access is and how to take it back, before the button that asks for it. */
    step(4, 'html_port_setup_connect', [K.s('guide_access_why', K.SERVICE), K.s('setup_authorise')], function (row, now) {
      row.appendChild(ui.button(K.s('state_allow'), { level: now ? 'tonal' : 'text', onClick: function () { K.store.recorder.start(); } }));
    });
    /* What the test does to the clipboard is said before the tap. After a pass, a real copy is what is left to try. */
    step(5, 'guide_step_verify', [K.s('guide_test_before')], function (row, now) {
      row.appendChild(ui.button(K.s('run_connection_test'), { level: now ? 'tonal' : 'text', onClick: function () { K.sheets.connectionTest(); } }));
    }, { doneText: sim.test === 'PASS' && !sim.lastSaved ? K.s('guide_test_passed') : null });
    /* The demo phone runs Android 16, so the words beside "Allow background usage" are what to tap. */
    step(6, 'background_reliability', [K.s('setup_background', K.SERVICE), K.s('guide_battery_unrestricted')], function (row, now) {
      row.appendChild(ui.button(K.s('open_app_battery'), { level: now ? 'tonal' : 'text', onClick: function () { K.phone.androidSettings('battery'); } }));
      row.appendChild(ui.button(K.s('open_shizuku_battery'), { level: now ? 'tonal' : 'text', onClick: function () { K.phone.androidSettings('helperBattery'); } }));
    }, { note: batteryStatus(), stack: true });
    step(RESTART_STEP, 'help_restart', [K.s('setup_reboot', K.SERVICE), K.s('guide_restart_start', K.SERVICE)], function (row, now) {
      row.appendChild(ui.button(K.s('state_open_service', K.SERVICE), { level: now ? 'tonal' : 'text', onClick: function () { K.phone.show('shizuku'); } }));
    }, { status: K.s('guide_restart_status') });
    questions = h('h3', { class: 'k-title k-t18 k-group', text: K.s('html_port_using_clipboard'), tabindex: '-1' });
    content.appendChild(questions);
    function topics(list) {
      list.forEach(function (t) {
        var isOpen = !!openTopics[t[0]];
        var body = h('div', { class: 'k-disclosure-body', hidden: !isOpen });
        K.s(t[1]).split('\n\n').forEach(function (p) { body.appendChild(ui.paragraph(p)); });
        var toggle = h('button', { type: 'button', class: 'k-disclosure', 'aria-expanded': isOpen ? 'true' : 'false' },
          h('span', { class: 'k-title k-t16', text: K.s(t[0]) }), h('span', { class: 'k-chev' + (isOpen ? ' k-open' : '') }, K.icon('chevron', 20)));
        toggle.addEventListener('click', function () {
          openTopics[t[0]] = !openTopics[t[0]];
          body.hidden = !openTopics[t[0]];
          toggle.setAttribute('aria-expanded', openTopics[t[0]] ? 'true' : 'false');
          toggle.querySelector('.k-chev').classList.toggle('k-open', openTopics[t[0]]);
        });
        content.appendChild(h('h4', { class: 'k-disclosure-h' }, toggle));
        content.appendChild(body);
        content.appendChild(ui.divider());
      });
    }
    topics([['help_gboard', 'help_gboard_body'], ['help_restart', 'help_restart_body'], ['help_rooted', 'help_rooted_body'], ['help_helper_start', 'help_helper_start_body'], ['help_limits', 'help_limits_body']]);
    content.appendChild(h('h3', { class: 'k-title k-t18 k-group', text: K.s('html_port_privacy_saved_text') }));
    topics([['help_local', 'help_local_body'], ['help_sensitive', 'help_sensitive_body'], ['help_screen', 'help_screen_body']]);
    content.appendChild(ui.space(24));
    content.appendChild(ui.note(K.s('version_license', K.VERSION)));
    content.appendChild(ui.actionRow(K.s('source_code'), {}, function () { K.phone.openLink(K.URLS.source); }));
    content.appendChild(ui.actionRow(K.s('licenses'), {}, licences));
    if (content.parentNode) content.parentNode.scrollTop = keepScroll;
  }

  /* ---------- Background reliability ---------- */

  /** The sheet in Settings: the phone's words for the choice, what it reports now, and the way to each app's page. */
  var batteryReturn = false;
  function background() {
    ui.sheet(K.s('background_reliability'), function (box, close, foot) {
      box.appendChild(ui.paragraph(K.s('background_optional'), true));
      box.appendChild(ui.paragraph(K.s('guide_battery_unrestricted'), true));
      box.appendChild(h('p', { class: 'k-health k-status-box', text: batteryStatus() }));
      box.appendChild(ui.button(K.s('open_app_battery'), { level: 'primary', block: true, onClick: function () { close(true); batteryReturn = true; K.phone.androidSettings('battery'); } }));
      box.appendChild(ui.actionRow(K.s('open_shizuku_battery'), {}, function () { close(true); batteryReturn = true; K.phone.androidSettings('helperBattery'); }));
      foot.appendChild(ui.button(K.s('done'), { block: true, onClick: close }));
    });
  }
  /** Back in the app after the sheet sent the person to a battery page: it opens again with what the phone reports then. */
  function returned() { if (batteryReturn) { batteryReturn = false; background(); } }

  /* ---------- Licences ---------- */

  function licences() {
    K.app.open('licences', frame(K.s('licenses'), function (content) {
      content.appendChild(h('h3', { class: 'k-title k-t18', text: 'Klipino' }));
      [
        'Copyright (C) 2026 Saro Xizirnijad and Klipino contributors.',
        'This program is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, version 3 of the License.',
        'This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.',
        'Klipino 1.5.0 and later are licensed under the GNU General Public License version 3 only, with additional terms in the NOTICE file.',
        'The full texts, the additional terms and the notices of the libraries the app uses are in the app and in the source repository.'
      ].forEach(function (p) { content.appendChild(ui.paragraph(p)); });
      content.appendChild(ui.actionRow(K.s('source_code'), {}, function () { K.phone.openLink(K.URLS.source); }));
    }));
  }

  /** Reset demo: the backups made in this visit and their passwords are forgotten. */
  function reset() { session = { backups: [] }; openTopics = {}; }

  return { frame: frame, backup: backup, createBackup: createBackup, diagnostics: diagnostics, help: help, background: background, returned: returned, licences: licences, folderPicker: folderPicker, reset: reset };
})();
