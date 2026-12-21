/* The Quick copy panel the Clipboard tile opens over any app (ui/QuickCopyDialog.kt): search, All / Pinned / folders,
   the recorder's line, images and up to 12 saved texts. A pick copies, closes and, if set, pastes. The notification, the
   app icon and the text selection menu open the same list in a floating window (ui/PickerActivity.kt). */
window.K = window.K || {};

K.quick = (function () {
  var h = K.h, ui = K.ui;
  var open = null;
  function S() { return K.store.state; }

  /**
   * [opts.route] says what opened it. 'tile': the tile's panel, up to 12 texts, pinned first, or 30 under a chip.
   * 'quick': Quick copy from the notification or the app icon, the same list up to 40, at the size and position chosen for Quick
   * copy; it opens with the tile switched off too. 'picker': the text selection menu's list, the newest 40 with no heading, hint
   * or images; the pick takes the selection's place.
   */
  function show(opts) {
    opts = opts || {};
    if (open) return;
    var a = S().app;
    var route = opts.route || 'tile';
    var picker = route === 'picker', tile = route === 'tile';
    var filter = { pinned: false, folder: null }, query = '';
    var opener = document.activeElement;
    var layer = K.phone.overlay();
    var short = layer.clientHeight <= 560;
    var kept = 0;
    var scrim = h('div', { class: 'q-scrim' });
    var lines = a.quickLines;
    var imagesOn = a.quickImages !== 'off' && !picker;
    var side = { small: 56, medium: 72, large: 96 }[a.quickImages] || 72;

    var close = ui.iconButton('close', K.s('quick_close'), function () { done(false); }, 'q-close');
    var head = picker ? null : h('div', { class: 'q-head' }, h('h2', { class: 'q-title', id: 'q-title', text: K.s('quick_copy') }), close);
    var search = h('input', { class: 'k-search-input', type: 'search', placeholder: K.s('picker_search'), 'aria-label': K.s('picker_search'), autocomplete: 'off', spellcheck: 'false' });
    var searchBox = h('div', { class: 'k-search q-search' }, h('span', { class: 'k-search-icon' }, K.icon('search', 20)), search);
    if (!a.quickSearch) searchBox.hidden = true;
    var chips = h('div', { class: 'k-chips', role: 'radiogroup', 'aria-label': 'Filter' });
    var chipScroll = h('div', { class: 'k-chip-scroll q-chips' }, chips);
    K.gestures.roving(chips);
    var stateLine = h('div', { class: 'q-state' });
    var notice = h('p', { class: 'q-notice', 'aria-live': 'polite' });
    var images = h('div', { class: 'k-strip q-strip', role: 'group', 'aria-label': K.s('save_images') });
    var rows = h('div', { class: 'q-rows' });
    var list = h('div', { class: 'q-list' }, notice, images, rows);
    /* Quick copy shares its size and position across routes. The text selection menu stays in the middle. */
    var panel = h('div', { class: 'q-panel ' + (picker ? 'q-picker q-middle' : 'q-' + a.quickPosition + ' q-' + a.quickSize), role: 'dialog', 'aria-modal': 'true',
      'aria-labelledby': picker ? null : 'q-title', 'aria-label': picker ? K.s('app_name') : null, tabindex: '-1' },
      head, searchBox, chipScroll, stateLine, list);
    layer.appendChild(scrim);
    layer.appendChild(panel);
    open = { panel: panel, close: function () { done(false); } };
    scrim.addEventListener('click', function () { done(false); });
    search.addEventListener('input', function () { query = search.value; draw(); });
    panel.addEventListener('keydown', function (e) {
      if (e.key === 'Escape') { e.stopPropagation(); done(false); return; }
      ui.cycle(panel, e);
    });
    var off = K.store.on(function () { if (open && open.panel === panel) draw(); });
    var sizeObserver = new ResizeObserver(function () {
      var now = layer.clientHeight <= 560;
      if (now !== short) { short = now; kept = 0; draw(); }
    });
    sizeObserver.observe(layer);

    function done(paste, payload) {
      if (!open) return;
      open = null;
      sizeObserver.disconnect();
      off();
      scrim.remove(); panel.remove();
      K.phone.quickClosed();
      if (opener && document.contains(opener)) opener.focus({ preventScroll: true });
      if (payload && picker) K.phone.afterPickerPick(payload);
      else if (payload) K.phone.afterQuickPick(payload, paste && pastes());
    }
    /* A pick also pastes when Paste after picking is on and the recorder, which pastes, is there. */
    function pastes() { return S().app.pasteAfterPick && K.store.connected(); }

    /** A chip in the colour the person gave it under [colorKey], as on the main page. */
    function chip(label, chosen, colorKey, onPick) {
      var c = h('button', { type: 'button', role: 'radio', class: 'k-chip' + (chosen ? ' k-on' : ''), 'aria-checked': chosen ? 'true' : 'false', tabindex: chosen ? '0' : '-1' }, h('span', { text: label }));
      K.chipColor.paint(c, K.chipColor.get(colorKey));
      c.addEventListener('click', function () { onPick(); var on = chips.querySelector('.k-on'); if (on) on.focus(); });
      return c;
    }
    function entries() {
      var all = S().entries;
      var q = query;
      /* The recorder's search: sensitive text too, unless Privacy leaves it out of searches. */
      function hit(e) { return !q || (!(e.sensitive && S().app.excludeSensitiveSearch) && (K.text.found(e.text, q) || (!!e.title && K.text.found(e.title, q)))); }
      var cap = tile ? 12 : 40;
      if (filter.pinned || filter.folder) return all.filter(function (e) { return (!filter.pinned || e.pinned) && (!filter.folder || e.folder === filter.folder) && hit(e); }).slice(0, tile ? 30 : 40);
      if (q) return all.filter(hit).slice(0, cap);
      if (picker) return all.slice(0, cap);
      /* QuickList.read: up to 6 pinned ones, then the newest without the pinned ones, [cap] in all. Pinned ones among
         the newest don't leave the list short: as many more of the newest are read as there are pinned ones. */
      var pinnedAll = all.filter(function (e) { return e.pinned; });
      var recent = all.slice(0, Math.min(200, cap + pinnedAll.length)).filter(function (e) { return !e.pinned; });
      return pinnedAll.slice(0, 6).concat(recent).slice(0, cap);
    }
    /**
     * What a pinned shortcut says, on one line (QuickList.label): its title, else the first line of its text that has words in
     * it. Sensitive text that Privacy hides says so, as its row would. Only ever shown, never copied.
     */
    function shortLabel(e) {
      if (e.title && e.title.trim()) return e.title.replace(/\n/g, ' ').trim();
      if (e.sensitive && S().app.hideSensitive) return K.s('sensitive_hidden');
      return e.text.split('\n').map(function (l) { return l.trim(); }).filter(Boolean)[0] || e.text;
    }
    /**
     * Quick copy's pinned shortcuts (QuickPins.kt): one row that scrolls sideways, each a one-line label with a pin, 38 px high
     * in a 48 px touch area, then "Recent" over the newest texts when there are any. A tap copies the whole text, exactly as a
     * tap on its row does, never the label.
     */
    function pinStrip(pins, recent, scrolled) {
      var strip = h('div', { class: 'q-pin-strip', role: 'group', 'aria-label': K.s('picker_pinned') });
      pins.forEach(function (e) {
        var b = h('button', { type: 'button', class: 'q-short', 'data-pin': e.id,
          'aria-label': shortLabel(e) + ', ' + K.s('picker_pinned') + (e.sensitive ? ', ' + K.s('sensitive_label') : '') },
          h('span', { class: 'q-short-in' }, h('span', { class: 'q-short-pin' }, K.icon('pin', 16)), h('span', { class: 'q-short-text', text: shortLabel(e) }),
            e.sensitive ? h('span', { class: 'q-short-lock' }, K.icon('lock', 16)) : null));
        b.addEventListener('click', function () { done(true, { text: e.text, sensitive: e.sensitive }); });
        strip.appendChild(b);
      });
      var box = h('div', { class: 'q-pins' }, strip, recent ? h('p', { class: 'q-recent', role: 'heading', 'aria-level': '3', text: K.s('quick_recent') }) : null);
      /* Drawn again with each change: stay where the row was scrolled to. */
      setTimeout(function () { strip.scrollLeft = scrolled; }, 0);
      return box;
    }
    function marked(text, q) {
      var frag = document.createDocumentFragment();
      if (!q) { frag.appendChild(K.text.wrapped(text)); return frag; }
      var low = text.toLowerCase(), at = 0, i; q = q.toLowerCase();
      while ((i = low.indexOf(q, at)) >= 0) {
        if (i > at) frag.appendChild(K.text.wrapped(text.slice(at, i)));
        frag.appendChild(h('mark', { class: 'k-mark', text: text.slice(i, i + q.length) }));
        at = i + q.length;
      }
      if (at < text.length) frag.appendChild(K.text.wrapped(text.slice(at)));
      return frag;
    }
    function draw() {
      if (tile && !S().app.tileEnabled) { done(false); return; }
      var s = S();
      if (head) {
        head.hidden = short && !searchBox.hidden;
        var closeRow = head.hidden ? searchBox : head;
        if (close.parentNode !== closeRow) closeRow.appendChild(close);
      }
      /* Chips: shown once something is pinned or filed, unless switched off. */
      var pinnedAny = s.entries.some(function (e) { return e.pinned; });
      var folders = K.home.folders();
      var wanted = s.app.quickFilters && (pinnedAny || folders.length > 0);
      if (!wanted || (filter.pinned && !pinnedAny) || (filter.folder && folders.indexOf(filter.folder) < 0)) filter = { pinned: false, folder: null };
      chipScroll.hidden = !wanted;
      var focusedChip = chips.contains(document.activeElement) ? document.activeElement.textContent : null;
      chips.textContent = '';
      if (wanted) {
        chips.appendChild(chip(K.s('filter_all'), !filter.pinned && !filter.folder, 'all', function () { filter = { pinned: false, folder: null }; draw(); }));
        if (pinnedAny) chips.appendChild(chip(K.s('filter_pinned'), filter.pinned, 'pinned', function () { filter = { pinned: true, folder: null }; draw(); }));
        folders.forEach(function (f) { chips.appendChild(chip(f, filter.folder === f, K.chipColor.folderKey(f), function () { filter = { pinned: false, folder: f }; draw(); })); });
        if (focusedChip) Array.prototype.forEach.call(chips.children, function (c) { if (c.textContent === focusedChip) c.focus(); });
      }
      /* The recorder's line, with its way out, when it needs the person. */
      var state = K.store.situation(), w = K.words(state);
      stateLine.textContent = '';
      stateLine.hidden = !w.needsPerson;
      if (w.needsPerson) {
        stateLine.appendChild(h('span', { class: 'q-state-name', text: w.name }));
        if (w.action) stateLine.appendChild(ui.button(w.action, { cls: 'q-state-way', onClick: function () {
          if (state === 'PAUSED') K.store.recorder.pause(false);
          else K.store.recorder.start();
        } }));
      }
      /* Images: with the plain list only. */
      var plain = !query && !filter.pinned && !filter.folder;
      var showImages = imagesOn && plain && (!short || !s.entries.length) && s.images.length > 0 && s.app.imageLimit > 0;
      var paste = pastes();
      images.hidden = !showImages;
      images.textContent = '';
      if (showImages) s.images.slice(0, 12).forEach(function (img, i) {
        var t = h('button', { type: 'button', class: 'k-pic', style: { width: side + 'px', height: side + 'px' }, 'aria-label': K.s(paste ? 'image_pick_paste' : 'image_pick', i + 1, K.when(img.time)) },
          h('img', { src: K.picture(img.kind), alt: '', draggable: 'false' }));
        t.addEventListener('click', function () { done(true, { image: img.kind }); });
        images.appendChild(t);
      });
      /* The texts. */
      var found = entries();
      var keepFocus = rows.contains(document.activeElement) ? document.activeElement.dataset.id : null;
      var keepPin = rows.contains(document.activeElement) ? document.activeElement.dataset.pin : null;
      var oldStrip = rows.querySelector('.q-pin-strip'), scrolled = oldStrip ? oldStrip.scrollLeft : 0;
      rows.textContent = '';
      /* One result: in the plain list of Quick copy (not the text selection menu's), the pinned texts that lead it become
         shortcuts and the rest stay rows. Pinned, a folder or a search keep one list. */
      var pins = [];
      if (plain && !picker) while (pins.length < found.length && found[pins.length].pinned) pins.push(found[pins.length]);
      var recent = found.slice(pins.length);
      if (pins.length) rows.appendChild(pinStrip(pins, recent.length > 0, scrolled));
      recent.forEach(function (e) {
        var n = e.title ? lines + 1 : lines;
        /* Hidden when Privacy hides sensitive text; shown, a lock at the end of the row marks it, where a pin marks a pinned one. */
        var hidden = e.sensitive && s.app.hideSensitive;
        var b = h('button', { type: 'button', class: 'q-entry' + (n === 1 ? ' q-one' : ''), 'data-id': e.id, style: { '--lines': lines } },
          h('span', { class: 'q-entry-body' },
            e.title ? h('span', { class: 'q-entry-title', text: e.title }) : null,
            h('span', { class: 'q-entry-text' }, hidden ? K.s('sensitive_hidden') : marked(K.text.snippet(e.text, query), query))),
          e.sensitive ? h('span', { class: 'q-pin q-lock', 'aria-label': K.s('sensitive_label') }, K.icon('lock', 16))
            : e.pinned && !filter.pinned ? h('span', { class: 'q-pin', 'aria-label': K.s('pinned') }, K.icon('pin', 16)) : null);
        b.addEventListener('click', function () { done(true, { text: e.text, sensitive: e.sensitive }); });
        rows.appendChild(b);
      });
      if (keepFocus) { var again = rows.querySelector('[data-id="' + keepFocus + '"]'); if (again) again.focus(); }
      if (keepPin) { var pin = rows.querySelector('[data-pin="' + keepPin + '"]'); if (pin) pin.focus(); }
      var said;
      if (found.length) said = picker || short ? '' : K.s((showImages ? 'quick_hint_images' : 'quick_hint') + (paste ? '_paste' : ''));
      else if (query) said = K.s('picker_no_matches');
      else if (filter.pinned) said = K.s('picker_no_pinned');
      else if (showImages) said = K.s(paste ? 'quick_only_images_paste' : 'quick_only_images');
      else said = K.s('quick_empty');
      notice.textContent = said;
      /* ClipViews.panel keeps the field in place while filtering. Compact allows two rows.
         The tile also includes its pinned shortcuts in the measurement. */
      if (picker) {
        kept = Math.max(kept, panel.offsetHeight);
        panel.style.height = kept + 'px';
      } else if (a.quickSize === 'compact' && (plain || !kept)) {
        var shortcuts = tile && rows.querySelector('.q-pins');
        var above = panel.offsetHeight - list.offsetHeight + notice.offsetHeight + images.offsetHeight;
        if (shortcuts) above += shortcuts.offsetHeight + 4;
        kept = Math.max(kept, above + 2 * (lines === 1 ? 52 : 64) + (tile ? 16 : 8));
        panel.style.setProperty('--rows-floor', kept + 'px');
      }
    }
    draw();
    // As in the app, nothing is typed into until the search field is tapped: the panel itself takes the focus.
    setTimeout(function () { panel.focus({ preventScroll: true }); }, 30);
  }

  function close() { if (open) open.close(); }
  function isOpen() { return !!open; }
  return { show: show, close: close, isOpen: isOpen };
})();
