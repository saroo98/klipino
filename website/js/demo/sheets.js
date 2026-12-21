/* Sheets and questions of the main page (MainActivity.kt): the menu, selection actions, merge, folders, export,
   ordering pinned items, the recorder sheet, an image, the welcome. */
window.K = window.K || {};

K.sheets = (function () {
  var h = K.h, ui = K.ui;
  function S() { return K.store.state; }
  function connected() { return K.store.connected(); }

  var JOIN_LABELS = { blank: 'separator_blank', newline: 'separator_newline', bullet: 'separator_bullet', dash: 'separator_dash', number: 'separator_number', comma: 'separator_comma', space: 'separator_space' };

  /* ---------- The main menu ---------- */

  function mainMenu(anchor) {
    var paused = S().rec.paused;
    var images = S().images.length > 0;
    ui.menu(anchor, [
      { label: K.s(paused ? 'resume_recording' : 'pause_recording'), disabled: !connected(), run: function () { K.store.recorder.pause(!paused); } },
      { label: K.s('settings'), run: function () { K.settings.open(); } },
      { label: K.s('backup_export'), run: function () { K.pages.backup(); } },
      { label: K.s('diagnostics'), run: function () { K.pages.diagnostics(); } },
      { label: K.s('help_privacy'), run: function () { K.pages.help(); } },
      '-',
      { label: K.s('clear_history'), danger: true, run: function () {
        if (!connected()) { notConnected(); return; }
        ui.confirm(K.s('clear_title'), K.s(images ? 'clear_body_images' : 'clear_body'), K.s('clear_history'), true, function () {
          var gone = K.store.history.clear();
          K.home.clearSelection();
          var n = gone.text;
          ui.undoBar(K.s('cleared'), n > 1 ? K.p('deleted_count', n, n) : K.s('deleted'), n > 1 ? 8000 : 5000, restored, K.store.history.forgetUndo);
        });
      } }
    ]);
  }
  function notConnected() { ui.notice(K.s('connect_mutation')); }
  function restored() { if (K.store.history.restore()) ui.notice(K.s('port_restored')); }

  /** Deleting goes at once, with an Undo bar: 5 seconds for one item, 8 for several. */
  function deleteEntries(ids) {
    if (!connected()) { notConnected(); return; }
    var n = K.store.history.remove(ids);
    if (!n) return;
    K.home.view.selected = [];
    K.home.update('delete');
    ui.undoBar(n > 1 ? K.p('deleted_count', n, n) : K.s('deleted'), null, n > 1 ? 8000 : 5000, restored, K.store.history.forgetUndo);
  }

  /* ---------- Selection ---------- */

  /** [entries] are in the order they were chosen, as the texts are joined. */
  function joined(entries) {
    return K.text.join(entries.map(function (e) { return e.text; }), S().app.separator);
  }
  function selectionAction(kind, entries) {
    if (!entries.length) return;
    var ids = entries.map(function (e) { return e.id; });
    if (kind === 'copy') {
      K.app.clip(joined(entries), entries.some(function (e) { return e.sensitive; }));
      K.home.clearSelection();
      ui.notice(K.p('copied_count', ids.length, ids.length));
    } else if (kind === 'pin') {
      var pinnable = entries.filter(function (e) { return !e.sensitive; });
      if (!pinnable.length) { ui.notice(K.s('sensitive_not_pinnable')); return; }
      if (!connected()) { notConnected(); return; }
      var pin = !pinnable.every(function (e) { return e.pinned; }), pinIds = pinnable.map(function (e) { return e.id; });
      var apply = function () {
        K.store.history.setPinned(pinIds, pin);
        K.home.clearSelection();
        ui.notice(K.s(pin ? 'pinned_done' : 'unpinned_done'));
      };
      if (pin) apply(); else confirmUnprotect(pinIds, true, false, 'protect_unpin_title', 'unpin', apply);
    } else if (kind === 'share') {
      if (entries.some(function (e) { return e.sensitive; })) { ui.notice(K.s('sensitive_not_shareable')); return; }
      share(joined(entries));
    } else if (kind === 'delete') {
      deleteEntries(ids);
    }
  }
  function selectionMore(entries, anchor) {
    var ids = entries.map(function (e) { return e.id; });
    var single = entries.length === 1 ? entries[0] : null;
    var sensitive = entries.some(function (e) { return e.sensitive; });
    var on = connected();
    var pinnedCount = S().entries.filter(function (e) { return e.pinned; }).length;
    ui.sheet(K.s('selection_more_title'), function (box, close) {
      if (single && !single.sensitive) box.appendChild(ui.actionRow(K.s('edit'), { icon: 'edit', enabled: on }, function () { close(); K.editor.open(single); }));
      box.appendChild(ui.actionRow(K.s('move_to_folder'), { icon: 'folder', enabled: on }, function () { close(); folderSheet(ids); }));
      if (ids.length > 1) box.appendChild(ui.actionRow(K.s('merge'), { icon: 'merge', enabled: on && !sensitive }, function () { close(); mergeSheet(ids); }));
      if (single) box.appendChild(ui.actionRow(K.s('move_to_top'), { icon: 'top', enabled: on }, function () { close(); K.store.history.bump(single.id); K.home.clearSelection(); }));
      if (single && single.pinned && pinnedCount > 1) box.appendChild(ui.actionRow(K.s('order_pinned'), { icon: 'reorder', enabled: on }, function () { close(); K.home.view.selected = []; K.home.update(); orderPinned(); }));
      box.appendChild(ui.actionRow(K.s('export_selected'), { icon: 'export' }, function () { close(); exportSheet(ids); }));
      if (!on) box.appendChild(ui.paragraph(K.s('connect_mutation')));
      else if (ids.length > 1 && sensitive) box.appendChild(ui.paragraph(K.s('sensitive_not_mergeable')));
    });
  }
  function mergeSheet(ids) {
    var style = S().app.separator;
    var keys = Object.keys(JOIN_LABELS);
    ui.sheet(K.s('merge'), function (box, close, foot) {
      box.appendChild(ui.paragraph(K.s('merge_body')));
      box.appendChild(ui.title(K.s('separate_with'), 16, 'h4'));
      box.appendChild(ui.radios(keys.map(function (k) { return K.s(JOIN_LABELS[k]); }), keys.indexOf(style), function (i) { style = keys[i]; }, K.s('separate_with')));
      foot.appendChild(h('div', { class: 'k-actions-end' },
        ui.button(K.s('cancel'), { onClick: close }),
        ui.button(K.s('merge_action'), { level: 'primary', onClick: function () {
          close();
          var refused = K.store.history.merge(ids, style, K.home.view.folder);
          if (refused === 'no_room_kept') { noRoomSheet(); return; }
          if (refused) { ui.notice(K.s(refused)); return; }
          K.home.clearSelection(); ui.notice(K.s('merged'));
        } })));
    });
  }
  /** As MainActivity for EDIT_NO_ROOM and NOTE_NO_ROOM: nothing was saved, because an item being kept would have to go. */
  function noRoomSheet() {
    ui.sheet(K.s('port_undo_full_title'), function (box, close, foot) {
      box.appendChild(ui.paragraph(K.s('no_room_kept')));
      foot.appendChild(h('div', { class: 'k-actions-end' }, ui.button(K.s('done'), { onClick: close })));
    });
  }
  /**
   * Without a pin or a folder an entry follows the limits again, at once (MainActivity.confirmUnprotect): when taking them
   * away from [ids] would delete entries now, the person is asked first and told how many.
   */
  function confirmUnprotect(ids, unpin, unfile, title, label, action) {
    var count = (unpin || unfile) ? K.store.wouldUnprotect(ids, unpin, unfile) : 0;
    if (!count) { action(); return; }
    ui.confirm(K.s(title), K.p('protect_delete_body', count, count), K.s(label), true, action);
  }
  function folderSheet(ids) {
    var known = K.home.folders().concat(S().folderOrder.filter(function (f) { return K.home.folders().indexOf(f) < 0; }));
    ui.sheet(K.s('move_to_folder'), function (box, close) {
      function move(folder) {
        close();
        var apply = function () {
          K.store.history.moveToFolder(ids, folder); K.home.clearSelection();
          ui.notice(K.s('moved'));
        };
        /* Into another folder an item stays protected; out of every folder it may be past the limits. */
        if (folder) apply(); else confirmUnprotect(ids, false, true, 'protect_unfile_title', 'protect_unfile_action', apply);
      }
      /* A folder's icon has the folder's colour. */
      known.forEach(function (f) { box.appendChild(K.chipColor.paint(ui.actionRow(f, { icon: 'folder' }, function () { move(f); }), K.chipColor.get(K.chipColor.folderKey(f)))); });
      box.appendChild(ui.actionRow(K.s('no_folder'), { icon: 'close' }, function () { move(null); }));
      box.appendChild(ui.space(8));
      box.appendChild(ui.note(K.s('protect_folder_note')));
      box.appendChild(ui.space(16));
      var name = ui.field(K.s('new_folder'), '', { max: 60 });
      var note = h('p', { class: 'k-field-note', hidden: true, role: 'alert' });
      var color = K.colorSheet.row(function () { return name.value.replace(/\s+/g, ' ').trim().slice(0, 60); });
      var create = ui.button(K.s('create_folder'), { level: 'tonal', block: true, onClick: go });
      function go() {
        var typed = name.value.replace(/\s+/g, ' ').trim().slice(0, 60);
        if (!typed) { ui.fault(note, name, K.s('note_folder_name_missing')); return; }
        var same = known.filter(function (f) { return f.toLowerCase() === typed.toLowerCase(); })[0];
        K.chipColor.named(typed, known, color.picked());
        move(same || typed);
      }
      name.addEventListener('input', function () { create.className = 'k-btn k-block k-btn-' + (name.value.trim() ? 'primary' : 'tonal'); ui.fault(note, name, ''); });
      name.addEventListener('keydown', function (e) { if (e.key === 'Enter') { e.preventDefault(); go(); } });
      box.appendChild(name); box.appendChild(note); box.appendChild(color.el); box.appendChild(ui.space(4)); box.appendChild(create);
    });
  }
  /** Every pinned item with an up and a down button; in a folder view only that folder's. */
  function orderPinned() {
    var folder = K.home.view.folder;
    ui.sheet(K.s('order_pinned'), function (box, close, foot) {
      var list = h('div', { class: 'k-order' });
      function draw(focusId, up) {
        list.textContent = '';
        var pinned = S().entries.filter(function (e) { return e.pinned && (!folder || e.folder === folder); });
        pinned.forEach(function (e, i) {
          var name = e.title || e.text.replace(/\s+/g, ' ').slice(0, 60);
          var upBtn = ui.iconButton('up', K.s('move_up_item', name), function () { K.store.history.movePinned(e.id, true, folder); draw(e.id, true); });
          var downBtn = ui.iconButton('down', K.s('move_down_item', name), function () { K.store.history.movePinned(e.id, false, folder); draw(e.id, false); });
          if (i === 0) upBtn.disabled = true;
          if (i === pinned.length - 1) downBtn.disabled = true;
          list.appendChild(h('div', { class: 'k-order-row', 'data-id': e.id }, h('span', { class: 'k-order-text', text: name }), upBtn, downBtn));
        });
        if (focusId != null) {
          var r = list.querySelector('[data-id="' + focusId + '"]');
          if (r) { var b = r.querySelectorAll('button')[up ? 0 : 1]; if (b.disabled) b = r.querySelectorAll('button')[up ? 1 : 0]; b.focus(); }
        }
      }
      draw();
      box.appendChild(list);
      foot.appendChild(ui.button(K.s('done'), { onClick: close }));
    });
  }

  /* ---------- Export, share ---------- */

  /** The stamp in file names, "yyyy-MM-dd-HHmm" in the phone's zone (the browser's here). */
  function stamp(t) { return { file: K.text.fileStamp(t, -new Date(t).getTimezoneOffset()) }; }
  /**
   * An export of the demo history, written by the app's own rules (K.text.exportFile). Sensitive text stays out unless it is
   * turned on in a sheet that asks every time, starting off (Backups.kt); with no sensitive entry in scope nothing is asked.
   */
  function exportFile(format, ids) {
    var scope = S().entries.filter(function (e) { return !ids || ids.indexOf(e.id) >= 0; });
    if (!scope.length) { ui.notice(K.s('export_nothing')); return; }
    var sensitive = scope.filter(function (e) { return e.sensitive; }).length;
    function go(include) {
      var list = scope.filter(function (e) { return include || !e.sensitive; });
      var file = K.text.exportFile(format, list.slice().sort(function (x, y) { return y.time - x.time; }), Date.now());
      var a = h('a', { href: URL.createObjectURL(new Blob([file.body], { type: file.mime })), download: file.name });
      document.body.appendChild(a); a.click(); a.remove();
      setTimeout(function () { URL.revokeObjectURL(a.href); }, 4000);
      ui.notice(K.p('exported', list.length, list.length));
    }
    if (!sensitive) { go(false); return; }
    var ordinary = scope.length - sensitive;
    ui.sheet(K.s({ txt: 'export_title_text', csv: 'export_title_csv', json: 'export_title_json' }[format]), function (box, close, foot) {
      var count = ui.paragraph(''), left = h('p', { class: 'k-small' });
      box.appendChild(count); box.appendChild(left); box.appendChild(ui.space(8));
      var row = ui.switchRow(K.s('backup_sensitive'), K.s('export_sensitive_warning'), false, update);
      box.appendChild(row);
      var exportButton = ui.button(K.s('export_selected'), { level: 'primary', onClick: function () { var on = row.control.getAttribute('aria-checked') === 'true'; close(); go(on); } });
      foot.appendChild(h('div', { class: 'k-actions-end' }, ui.button(K.s('cancel'), { onClick: close }), exportButton));
      function update(on) {
        var total = ordinary + (on ? sensitive : 0);
        count.textContent = total ? K.p('export_count', total, total) : K.s('export_all_sensitive');
        left.textContent = K.p(on ? 'export_sensitive_included' : 'export_sensitive_excluded', sensitive, sensitive);
        row.querySelector('.k-switch-body').textContent = K.s(on ? 'export_sensitive_warning_on' : 'export_sensitive_warning');
        exportButton.disabled = !total;
      }
      count.setAttribute('aria-live', 'polite');
      update(false);
    });
  }
  function exportSheet(ids) {
    ui.sheet(K.s('export_selected'), function (box, close) {
      [['txt', 'export_text'], ['csv', 'export_csv'], ['json', 'export_json']].forEach(function (f) {
        box.appendChild(ui.actionRow(K.s(f[1]), {}, function () { close(); exportFile(f[0], ids); K.home.clearSelection(); }));
      });
      box.appendChild(ui.divider());
      box.appendChild(ui.prefRow(K.s('backup_create'), K.s('backup_create_summary'), function () { close(); K.pages.createBackup(ids); }));
    });
  }
  /** Android's share sheet, simulated: one target, the sample messaging app. */
  function share(text) {
    ui.sheet(K.s('share'), function (box, close) {
      box.appendChild(h('p', { class: 'k-share-preview', text: text.length > 200 ? text.slice(0, 200) + '…' : text }));
      box.appendChild(ui.actionRow('Messages', { icon: 'note' }, function () { close(); K.home.clearSelection(); K.phone.shareTo(text); }));
      box.appendChild(ui.note('Simulated share sheet. On a phone, Android lists your apps here.', 'k-sim-note'));
    }, { cls: 'k-sheet-system' });
  }

  /* ---------- Recorder, image, welcome ---------- */

  function recorder() {
    ui.sheet(K.s('recorder'), function (box, close) {
      function fill() {
        box.textContent = '';
        var state = K.store.situation(), w = K.words(state), s = S();
        box.appendChild(ui.title(w.name, 18, 'h4'));
        box.appendChild(ui.paragraph(w.meaning));
        if (w.action) { box.appendChild(ui.button(w.action, { level: 'primary', block: true, onClick: function () { close(); w.run(); } })); box.appendChild(ui.space(12)); }
        if (connected()) {
          box.appendChild(kv(K.s('last_saved'), s.sim.lastSaved ? K.when(s.sim.lastSaved) : K.s('not_yet')));
          box.appendChild(kv(K.s('connection_test'), testLabel()));
          box.appendChild(ui.space(12));
          /* A pass before any copy was saved: what is left is a real copy. */
          if (s.sim.test === 'PASS' && !s.sim.lastSaved) box.appendChild(ui.paragraph(K.s('guide_test_passed')));
          var run = ui.button(K.s('run_connection_test'), { level: 'tonal', block: true, onClick: function () { connectionTest(fill); } });
          run.disabled = s.sim.test === 'WAITING';
          box.appendChild(run);
          box.appendChild(ui.note(K.s('test_body'), 'k-center-note'));
        }
        box.appendChild(ui.button(K.s('view_diagnostics'), { block: true, onClick: function () { close(); K.pages.diagnostics(); } }));
        box.appendChild(ui.button(K.s('done'), { block: true, onClick: close }));
      }
      fill();
      listen(fill);
    }, { onClose: function () { stopListening(); } });
  }
  var listener = null;
  function listen(fn) { listener = fn; return stopListening; }
  function stopListening() { listener = null; }
  K.store.on(function (reason) { if (listener && (reason === 'recorder' || reason === 'history')) listener(); });

  function testLabel() {
    var t = S().sim.test;
    return K.s(t === 'PASS' ? 'passed' : t === 'WAITING' ? 'audit_test_waiting' : 'audit_test_not_run');
  }
  function kv(key, value) { return h('div', { class: 'k-kv' }, h('span', { class: 'k-kv-key', text: key }), h('span', { class: 'k-kv-value', text: value })); }
  /** Copies a short test text and watches for it; the test copy is not added to the history. */
  function connectionTest(after) {
    if (!connected()) { notConnected(); return; }
    K.phone.setClip({ text: 'Klipino self-test', from: 'test' });
    K.store.recorder.test(function () { ui.notice(K.s('passed')); if (after) after(); });
  }
  function image(img) {
    var p = K.PICTURES[img.kind];
    ui.sheet(K.s('image'), function (box, close, foot) {
      box.appendChild(h('div', { class: 'k-image-view' }, h('img', { src: K.picture(img.kind), alt: K.s('image') })));
      box.appendChild(ui.paragraph(K.when(img.time) + ' · ' + (p.size / 1e6).toFixed(p.size > 1e6 ? 1 : 2).replace(/\.0$/, '') + ' MB'));
      foot.appendChild(h('div', { class: 'k-actions-end' },
        ui.button(K.s('delete'), { level: 'danger', onClick: function () { close(); K.store.history.removeImage(img.id); ui.undoBar(K.s('image_deleted'), null, 5000, restored, K.store.history.forgetUndo); } }),
        ui.button(K.s('share'), { onClick: function () { close(); ui.notice('Shared (simulated)'); } }),
        ui.button(K.s('copy'), { level: 'primary', onClick: function () { close(); K.app.copyImage(img); } })));
    });
  }
  function welcome() {
    ui.sheet(K.s('welcome_title'), function (box, close) {
      box.appendChild(h('div', { class: 'k-brand-id' }, K.appIcon(48), h('span', { class: 'k-title k-t18', text: K.s('app_name') })));
      box.appendChild(ui.space(16));
      K.s('welcome_body').split('\n\n').forEach(function (p) { box.appendChild(ui.paragraph(p)); });
      box.appendChild(ui.button(K.s('port_welcome_setup'), { level: 'primary', block: true, onClick: function () { close(); K.pages.help(); } }));
      box.appendChild(ui.button(K.s('port_welcome_explore'), { block: true, onClick: close }));
    }, { onClose: function () { if (!S().sim.welcomeSeen) K.store.setSim({ welcomeSeen: true }); } });
  }

  return {
    mainMenu: mainMenu, deleteEntries: deleteEntries, selectionAction: selectionAction, selectionMore: selectionMore,
    mergeSheet: mergeSheet, folderSheet: folderSheet, orderPinned: orderPinned, exportSheet: exportSheet, exportFile: exportFile,
    share: share, recorder: recorder, connectionTest: connectionTest, image: image, welcome: welcome, kv: kv, testLabel: testLabel,
    restored: restored, JOIN_LABELS: JOIN_LABELS, stamp: stamp, notConnected: notConnected, noRoom: noRoomSheet,
    confirmUnprotect: confirmUnprotect
  };
})();
