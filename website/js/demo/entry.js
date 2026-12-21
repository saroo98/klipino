/* The full text view (MainActivity.preview), its QR code, and the editor for a new note or an edit (ui/EntryEditor.kt). */
window.K = window.K || {};

K.entry = (function () {
  var h = K.h, ui = K.ui;
  var PART = { link: ['link', 'copy_part_link'], email: ['email', 'copy_part_email'], phone: ['phone', 'copy_part_phone'], code: ['code', 'copy_part_code'] };
  function S() { return K.store.state; }

  function dateTime(t) {
    var d = new Date(t);
    // As Android's medium date and short time: "Dec 15, 2026 10:00 AM", with no comma before the time.
    return d.toLocaleDateString('en-US', { month: 'short', day: 'numeric', year: 'numeric' }) + ' ' + d.toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit' });
  }
  function sensitiveLeft(e) {
    if (!e.expiry) return K.s(K.store.state.app.hideSensitive ? 'sensitive_page_kept' : 'sensitive_page');
    var left = e.expiry - Date.now();
    var minutes = Math.ceil(left / 60000);
    return left < 60000 ? K.s('sensitive_page_soon') : K.p('sensitive_page_left', minutes, minutes);
  }
  function marked(text, query) {
    var frag = document.createDocumentFragment();
    if (!query) { frag.appendChild(K.text.wrapped(text)); return frag; }
    var low = text.toLowerCase(), q = query.toLowerCase(), at = 0, i;
    while ((i = low.indexOf(q, at)) >= 0) {
      if (i > at) frag.appendChild(K.text.wrapped(text.slice(at, i)));
      frag.appendChild(h('mark', { class: 'k-mark', text: text.slice(i, i + q.length) }));
      at = i + q.length;
    }
    if (at < text.length) frag.appendChild(K.text.wrapped(text.slice(at)));
    return frag;
  }

  function open(id) {
    if (!K.store.find(id)) { ui.notice(K.s('entry_gone')); return; }
    var timer = 0;
    var page = K.pages.frame(K.s('saved_text'), function () {}, {
      cls: 'k-preview',
      update: function (reason, page) {
        var e = K.store.find(id);
        if (!e) { if (K.app.current() === page) { K.app.closePage(); ui.notice(K.s('entry_gone')); } return; }
        draw(page, e);
      },
      leave: function () { clearInterval(timer); }
    });
    /* The time left of a sensitive text; the timer ends with the page, however the page was closed. */
    timer = setInterval(function () {
      if (!document.contains(page.el)) { clearInterval(timer); return; }
      var left = page.el.querySelector('.k-sensitive-left'); var e = K.store.find(id); if (left && e) left.lastChild.textContent = sensitiveLeft(e);
    }, 10000);
    K.app.open('preview', page);
  }

  function draw(page, e) {
    var content = page.content, foot = page.foot;
    var scroll = page.scroll.scrollTop;
    var keep = content.querySelector('.k-preview-text') !== null && page.drawnFor === JSON.stringify([e.text, e.title, e.folder, e.pinned, S().app.copyParts, S().app.qrCode, S().app.returnAfterCopy, K.store.connected()]);
    if (keep) return;
    page.drawnFor = JSON.stringify([e.text, e.title, e.folder, e.pinned, S().app.copyParts, S().app.qrCode, S().app.returnAfterCopy, K.store.connected()]);
    page.titleEl.textContent = e.title || K.s('saved_text');
    content.textContent = ''; foot.textContent = '';
    var view = K.home.view;
    var meta = [dateTime(e.time)];
    if (e.pinned) meta.push(K.s('pinned'));
    if (e.folder) meta.push(e.folder);
    content.appendChild(h('p', { class: 'k-note k-preview-meta', text: meta.join(' · ') }));
    if (e.sensitive) content.appendChild(h('p', { class: 'k-note k-sensitive-left' }, K.icon('lock', 14), h('span', { text: sensitiveLeft(e) })));
    if (view.query || view.pinned || view.folder) content.appendChild(ui.button(K.s('show_in_timeline'), { cls: 'k-inline-btn', onClick: function () { K.home.showInTimeline(e.id); } }));
    content.appendChild(ui.space(20));
    var text = h('p', { class: 'k-preview-text' }, marked(e.text, e.sensitive ? '' : view.query));
    content.appendChild(text);

    var parts = e.sensitive ? [] : K.text.parts(e.text, S().app.copyParts);
    if (parts.length) {
      /* A quiet line over the chips says what they are for: each copies only its part, Copy copies the whole text. */
      var partsLabel = h('p', { class: 'k-parts-label', id: 'k-parts-label', text: K.s('copy_parts') });
      var strip = h('div', { class: 'k-parts', role: 'group', 'aria-labelledby': 'k-parts-label' });
      parts.forEach(function (p) { strip.appendChild(ui.chip(PART[p.kind][0], p.value, K.s(PART[p.kind][1], p.value), function () { K.app.copyPart(p.value); })); });
      foot.appendChild(partsLabel);
      foot.appendChild(strip);
    }
    var connected = K.store.connected();
    foot.appendChild(ui.button(K.s(S().app.returnAfterCopy ? 'copy_return' : 'copy'), { level: 'primary', block: true, onClick: function () { K.app.copyEntry(e.id); } }));
    var tools = h('div', { class: 'k-tools' });
    if (!e.sensitive) {
      /* Read where the person was when the press began: a press can clear the selection before the click arrives. */
      var pressed;
      var edit = ui.tool('edit', K.s('edit'), function () {
        var at = pressed !== undefined ? pressed : editStart(text, page.scroll, e.text, view.query);
        pressed = undefined;
        K.editor.open(e, at);
      }, { enabled: connected });
      edit.addEventListener('pointerdown', function () { pressed = editStart(text, page.scroll, e.text, view.query); });
      tools.appendChild(edit);
      tools.appendChild(ui.tool('pin', K.s(e.pinned ? 'unpin' : 'pin'), function () {
        var apply = function () {
          K.store.history.setPinned([e.id], !e.pinned);
          ui.notice(K.s(e.pinned ? 'pinned_done' : 'unpinned_done'));
          /* Past the limits without its pin, the entry is gone and so is its page. */
          if (!K.store.find(e.id)) K.app.closePage();
        };
        if (e.pinned) K.sheets.confirmUnprotect([e.id], true, false, 'protect_unpin_title', 'unpin', apply); else apply();
      }, { enabled: connected }));
    }
    tools.appendChild(ui.tool('share', K.s('share'), function () { K.sheets.share(e.text); }));
    if (S().app.qrCode) tools.appendChild(ui.tool('qr', K.s('qr_code'), function () { qr(e); }));
    tools.appendChild(ui.tool('delete', K.s('delete'), function () {
      K.app.closePage();
      K.sheets.deleteEntries([e.id]);
    }, { enabled: connected, danger: true }));
    foot.appendChild(tools);
    if (!connected) foot.appendChild(h('p', { class: 'k-note', text: K.s('connect_mutation') }));
    page.scroll.scrollTop = scroll;
    var first = text.querySelector('.k-mark');
    if (first && !scroll) setTimeout(function () { page.scroll.scrollTop = Math.max(0, first.offsetTop - text.offsetTop - 20); }, 0);
  }

  /** How many characters of [textEl] stand before the point (node, offset). */
  function offsetIn(textEl, node, offset) {
    var before = document.createRange();
    before.selectNodeContents(textEl);
    before.setEnd(node, offset);
    return before.toString().length;
  }
  /**
   * Where Edit puts the cursor, as MainActivity.editStart: the passage selected on the page; else right after the first
   * match while it is still in view; else, once scrolled, the start of the first line in view. Null: the editor opens as before.
   */
  function editStart(textEl, scrollEl, value, query) {
    var sel = window.getSelection();
    if (sel && sel.rangeCount && !sel.isCollapsed && textEl.contains(sel.anchorNode) && textEl.contains(sel.focusNode)) {
      var r = sel.getRangeAt(0), start = offsetIn(textEl, r.startContainer, r.startOffset);
      return [start, start + r.toString().length];
    }
    var view = scrollEl.getBoundingClientRect();
    var mark = textEl.querySelector('.k-mark');
    if (mark) {
      var m = mark.getBoundingClientRect();
      var after = value.toLowerCase().indexOf(query.toLowerCase()) + query.length;
      if (m.top >= view.top && m.bottom <= view.bottom) return [after, after];
    } else if (!scrollEl.scrollTop) return null;
    var box = textEl.getBoundingClientRect();
    /* The first line in view, kept inside the browser window (outside it neither lookup finds a point); a little lower
       while something of the site's own, such as its sticky header, covers that point. */
    var x = box.left + 1, bottom = Math.min(view.bottom, box.bottom, window.innerHeight);
    for (var y = Math.max(view.top, box.top, 0) + 2; y < bottom; y += 4) {
      var node = null, offset = 0;
      if (document.caretPositionFromPoint) { var pos = document.caretPositionFromPoint(x, y); if (pos) { node = pos.offsetNode; offset = pos.offset; } }
      else if (document.caretRangeFromPoint) { var range = document.caretRangeFromPoint(x, y); if (range) { node = range.startContainer; offset = range.startOffset; } }
      if (node && textEl.contains(node)) { var at = offsetIn(textEl, node, offset); return [at, at]; }
    }
    return [0, 0];
  }

  /** The text as a QR code, made on the device; another phone's camera can read it. */
  function qr(e) {
    if (K.text.bytes(e.text) > 1200) { ui.notice(K.s('qr_too_long')); return; }
    var code;
    try { code = K.qr.svg(e.text, K.s('qr_description')); } catch (err) { ui.notice(K.s('qr_too_long')); return; }
    // Sized as the app sizes it: large enough to scan, at most 320, and leaving room for the rest of the sheet.
    var screen = document.querySelector('.ph-screen');
    var side = Math.max(160, Math.min(320, Math.round((screen ? screen.clientHeight : 640) * .82 - 170)));
    code.style.width = side + 'px';
    ui.sheet(K.s('qr_code'), function (box) {
      box.appendChild(h('div', { class: 'k-qr' }, code));
      box.appendChild(ui.space(16));
      box.appendChild(h('p', { class: 'k-small k-center', text: K.s('qr_hint') }));
    });
  }

  return { open: open, dateTime: dateTime };
})();

K.editor = (function () {
  var h = K.h, ui = K.ui;
  function S() { return K.store.state; }

  /** [draft] is an entry or { id: null, ... } for a new note. [at]: where the cursor goes, [start, end], from the page of the text. */
  function open(draft, at) {
    if (draft.id != null && !K.store.connected()) { K.sheets.notConnected(); return; }
    var original = { id: draft.id, text: draft.text || '', title: draft.title || null, folder: draft.folder || null, pinned: !!draft.pinned };
    var folder = original.folder;
    var title, body, bodyNote, pin, folderValue;
    function current() {
      return { id: original.id, text: body.value, title: title.value.trim() || null, folder: folder, pinned: pin.control.getAttribute('aria-checked') === 'true' };
    }
    function changed() {
      var c = current();
      return c.text !== original.text || c.title !== original.title || c.folder !== original.folder || c.pinned !== original.pinned;
    }
    function submit(asCopy) {
      var c = current();
      if (!c.text.trim()) { ui.fault(bodyNote, body, K.s('note_empty')); return; }
      if (K.text.bytes(c.text) > 65536) { ui.fault(bodyNote, body, K.s('note_too_long')); return; }
      /* Saved with neither a pin nor a folder, the entry follows the limits again, and it or an older one may go: asked first. */
      if (c.id != null && !asCopy && !c.pinned && !c.folder && !confirmedBare) {
        K.sheets.confirmUnprotect([c.id], original.pinned, !!original.folder, 'protect_save_title', 'save', function () { confirmedBare = true; submit(asCopy); });
        return;
      }
      leaving = true;
      if (c.id == null && !K.store.connected()) { K.store.history.keep(c); K.app.closePage(); ui.notice(K.s('saved_offline')); return; }
      /* Refused: nothing changed, and the editor stays open with the app's reason. */
      var refused = K.store.history.save(c, asCopy);
      if (refused) { leaving = false; if (refused === 'no_room_kept') K.sheets.noRoom(); else ui.notice(K.s(refused)); return; }
      K.app.closePage();
      if (c.id == null || asCopy) { var list = K.home.page().el.querySelector('.k-list'); if (list) list.scrollTop = 0; }
      ui.notice(K.s('saved'));
    }
    var leaving = false, confirmedBare = false;
    var page = K.pages.frame(K.s(original.id == null ? 'new_note' : 'edit'), function (content, foot) {
      title = ui.field(K.s('title_optional'), original.title || '', { max: 200 });
      body = ui.field(K.s('note_hint'), original.text, { multiline: true, rows: 6, cls: 'k-note-field' });
      bodyNote = h('p', { class: 'k-field-note', hidden: true, role: 'alert' });
      content.appendChild(title);
      content.appendChild(ui.space(12));
      content.appendChild(body);
      content.appendChild(bodyNote);
      content.appendChild(ui.space(8));
      folderValue = h('span', { class: 'k-folder-value' });
      var row = h('button', { type: 'button', class: 'k-folder-row' }, h('span', { text: K.s('note_folder') }), folderValue, h('span', { class: 'k-chev' }, K.icon('chevron', 22)));
      row.addEventListener('click', chooseFolder);
      content.appendChild(row);
      /* Folder and Keep pinned are both about where the text is kept: one line between them makes them one group. */
      content.appendChild(h('div', { class: 'k-divider', 'aria-hidden': 'true' }));
      pin = ui.switchRow(K.s('keep_pinned'), null, original.pinned, function () {});
      content.appendChild(pin);
      var actions = h('div', { class: 'k-editor-actions' });
      if (original.id != null) actions.appendChild(ui.button(K.s('save_copy'), { level: 'tonal', onClick: function () { submit(true); } }));
      actions.appendChild(ui.button(K.s('save'), { level: 'primary', cls: 'k-grow', onClick: function () { submit(false); } }));
      foot.appendChild(actions);
      showFolder();
      body.addEventListener('input', function () { if (!bodyNote.hidden) ui.fault(bodyNote, body, ''); });
    }, {
      cls: 'k-editor',
      /* From the page of a text the cursor stands where the person was there; otherwise a saved text opens on its title. */
      focusEl: function () {
        if (!at) return original.text ? title : body;
        body.setSelectionRange(at[0], at[1]);
        setTimeout(function () { if (document.activeElement === body) body.setSelectionRange(at[0], at[1]); }, 0);
        return body;
      },
      /* [next]: where the person was going (a link in the page around the demo), once the note is discarded. */
      leave: function (next) {
        if (leaving || !changed()) return true;
        ui.confirm(K.s('discard_title'), K.s('discard_body'), K.s('discard'), true, function () { leaving = true; K.app.closePage(); if (next) next(); });
        return false;
      }
    });
    function showFolder() {
      var name = folder || K.s('no_folder');
      folderValue.textContent = name;
      folderValue.parentNode.setAttribute('aria-label', K.s('note_folder') + '. ' + name);
    }
    /** The folders there are, "No folder", and a field for a new one. A new folder comes to be when the text is saved in it. */
    function chooseFolder() {
      var known = K.home.folders().concat(S().folderOrder).concat(folder ? [folder] : []).filter(function (f, i, all) { return all.indexOf(f) === i; });
      ui.sheet(K.s('note_folder'), function (box, close) {
        function choose(name) { folder = name; showFolder(); close(); }
        /* A folder's icon has the folder's colour. */
        known.forEach(function (f) { box.appendChild(K.chipColor.paint(ui.actionRow(f, { icon: 'folder', selected: f === folder, check: f === folder }, function () { choose(f); }), K.chipColor.get(K.chipColor.folderKey(f)))); });
        if (known.length) box.appendChild(ui.actionRow(K.s('no_folder'), { icon: 'close', selected: folder == null, check: folder == null }, function () { choose(null); }));
        box.appendChild(ui.space(16));
        var name = ui.field(K.s('new_folder'), '', { max: 60 });
        var note = h('p', { class: 'k-field-note', hidden: true, role: 'alert' });
        var color = K.colorSheet.row(function () { return name.value.replace(/\s+/g, ' ').trim().slice(0, 60); });
        var use = ui.button(K.s('note_folder_use'), { level: 'tonal', block: true, onClick: create });
        function create() {
          var typed = name.value.replace(/\s+/g, ' ').trim();
          if (!typed) { ui.fault(note, name, K.s('note_folder_name_missing')); return; }
          K.chipColor.named(typed, known, color.picked());
          choose(known.filter(function (f) { return f.toLowerCase() === typed.toLowerCase(); })[0] || typed);
        }
        name.addEventListener('input', function () { use.className = 'k-btn k-block k-btn-' + (name.value.trim() ? 'primary' : 'tonal'); });
        name.addEventListener('keydown', function (e) { if (e.key === 'Enter') { e.preventDefault(); create(); } });
        box.appendChild(name); box.appendChild(note); box.appendChild(color.el); box.appendChild(ui.space(4)); box.appendChild(use);
      });
    }
    K.app.open('editor', page);
  }

  return { open: open };
})();
