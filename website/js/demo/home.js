/* The main page (ui/HistoryHome.kt, HistoryAdapter.kt): title bar, search, filter chips, the recorder's line, the count,
   the images, the rows and the selection bar. */
window.K = window.K || {};

K.home = (function () {
  var h = K.h, ui = K.ui;
  var view = { query: '', pinned: false, folder: null, selected: [], shown: 40, typing: false, rove: null, back: null };
  var el = {};
  var page;
  /* Rows drawn at once while a search is typed; the rest follow once that frame is on screen (renderRows). */
  var FIRST = 12, restFrame = 0, restTimer = 0;

  function S() { return K.store.state; }
  function filtered() { return view.pinned || !!view.folder; }

  /* ---------- What the list shows ---------- */

  function matches(e) {
    if (view.pinned && !e.pinned) return false;
    if (view.folder && e.folder !== view.folder) return false;
    if (!view.query) return true;
    /* Privacy > Exclude sensitive text from search: a search leaves it out; the plain list still has it. */
    if (e.sensitive && S().app.excludeSensitiveSearch) return false;
    return K.text.found(e.text, view.query) || (!!e.title && K.text.found(e.title, view.query));
  }
  function rows() { return S().entries.filter(matches); }
  function folders() {
    var used = {};
    S().entries.forEach(function (e) { if (e.folder) used[e.folder] = true; });
    if (view.folder) used[view.folder] = true;
    var order = S().folderOrder.filter(function (f) { return used[f]; });
    Object.keys(used).forEach(function (f) { if (order.indexOf(f) < 0) order.push(f); });
    return order;
  }

  /* ---------- Building ---------- */

  function build() {
    var root = h('section', { class: 'k-page k-home', 'aria-label': K.s('app_name') });

    el.bar = h('div', { class: 'k-bar k-bar-main' },
      h('h2', { class: 'k-brand' }, K.appIcon(32), K.s('app_name')),
      ui.iconButton('add', K.s('new_note'), newNote),
      el.more = ui.iconButton('more', K.s('more_options'), function () { K.sheets.mainMenu(el.more); }));

    el.selBar = h('div', { class: 'k-bar k-bar-sel', hidden: true },
      ui.iconButton('close', K.s('cancel_selection'), clearSelection, 'k-sel-close'),
      el.selCount = h('span', { class: 'k-sel-count', 'aria-live': 'polite' }),
      ui.button(K.s('select_all'), { onClick: selectAll }));

    el.search = h('input', { class: 'k-search-input', type: 'search', placeholder: K.s('search_hint'), 'aria-label': K.s('search_hint'), maxlength: 512, autocomplete: 'off', spellcheck: 'false', enterkeyhint: 'search' });
    el.clear = ui.iconButton('close', K.s('clear_search'), function () { setQuery(''); el.search.focus(); }, 'k-search-clear');
    el.results = ui.iconButton('keyboardDown', K.s('show_results'), function () { el.search.blur(); var first = el.list.querySelector('.k-row-copy'); if (first) first.focus(); }, 'k-search-results');
    el.searchBox = h('div', { class: 'k-search' }, h('span', { class: 'k-search-icon' }, K.icon('search', 22)), el.search, el.clear, el.results);
    el.search.addEventListener('input', function () { setQuery(el.search.value); });
    el.search.addEventListener('focus', function () { view.typing = true; showSearchButtons(); });
    el.search.addEventListener('blur', function () { setTimeout(function () { view.typing = false; showSearchButtons(); }, 120); });
    el.search.addEventListener('keydown', function (e) { if (e.key === 'Enter') { e.preventDefault(); el.search.blur(); } });

    el.chips = h('div', { class: 'k-chips', role: 'radiogroup', 'aria-label': 'Filter' });
    el.chipScroll = h('div', { class: 'k-chip-scroll' }, el.chips);
    el.chipHint = h('span', { class: 'k-vh', id: 'k-chip-color-hint', text: K.s('chip_color_action') });
    K.gestures.roving(el.chips);
    el.pinnedStatus = h('div', { class: 'k-pinned-status' });
    el.edge = h('div', { class: 'k-edge' });

    el.status = h('div', { class: 'k-status-area' });
    el.count = h('p', { class: 'k-count', 'aria-live': 'polite' });
    el.hint = h('div', { class: 'k-skip-hint-area' });
    el.images = h('div', { class: 'k-strip', role: 'group', 'aria-label': K.s('save_images') });
    el.header = h('div', { class: 'k-list-head' }, el.status, el.count, el.hint, el.images);
    /* The count is fitted again when the line's width changes, as when the phone first appears or the window narrows. */
    if (window.ResizeObserver) {
      var fitWidth = -1;
      new ResizeObserver(function () { var w = el.status.clientWidth; if (w !== fitWidth) { fitWidth = w; fitCount(); } }).observe(el.status);
    }
    el.rows = h('ul', { class: 'k-rows', role: 'list', 'aria-describedby': document.getElementById('demo-keys') ? 'demo-keys' : null });
    /* One saved text at a time is in the Tab order; the arrow keys move between them (the page around the phone stays a few Tab presses away). */
    el.rows.addEventListener('focusin', function (e) {
      var r = e.target.closest('.k-row');
      if (!r || r.dataset.id === view.rove) return;
      view.rove = r.dataset.id;
      Array.prototype.forEach.call(el.rows.querySelectorAll('.k-row-copy[tabindex="0"]'), function (b) { b.setAttribute('tabindex', '-1'); });
      var c = r.querySelector('.k-row-copy'); if (c) c.setAttribute('tabindex', '0');
    });
    el.rows.addEventListener('keydown', function (e) {
      var t = e.target, r = t.closest('.k-row');
      if (!r || e.altKey || e.ctrlKey || e.metaKey) return;
      if (e.key === 'ArrowRight' && t.classList.contains('k-row-copy')) { var v = r.querySelector('.k-row-view'); if (v) { e.preventDefault(); v.focus(); } }
      else if (t.classList.contains('k-row-view') && (e.key === 'ArrowLeft' || e.key === 'ArrowUp' || e.key === 'ArrowDown')) {
        var to = e.key === 'ArrowLeft' ? r : e.key === 'ArrowUp' ? r.previousElementSibling : r.nextElementSibling;
        var c = to && to.querySelector('.k-row-copy'); if (c) { e.preventDefault(); c.focus(); }
      }
    });
    el.empty = h('div', { class: 'k-empty', hidden: true });
    el.loadMore = ui.button(K.s('load_more'), { cls: 'k-load-more', onClick: function () { view.shown += 40; renderRows(); } });
    el.list = h('div', { class: 'k-list', tabindex: '-1' }, el.header, el.rows, el.empty, el.loadMore);
    el.list.addEventListener('scroll', function () { el.edge.classList.toggle('k-on', el.list.scrollTop > 0); });

    el.gestureHint = h('p', { class: 'k-gesture-hint' });
    el.selNote = h('p', { class: 'k-sel-note', hidden: true });
    el.actions = h('div', { class: 'k-sel-actions', hidden: true },
      ui.tool('copy', K.s('copy'), function () { K.sheets.selectionAction('copy', selectedEntries()); }),
      el.pinTool = ui.tool('pin', K.s('pin'), function () { K.sheets.selectionAction('pin', selectedEntries()); }),
      el.shareTool = ui.tool('share', K.s('share'), function () { K.sheets.selectionAction('share', selectedEntries()); }),
      ui.tool('delete', K.s('delete'), function () { K.sheets.selectionAction('delete', selectedEntries()); }, { danger: true }),
      el.moreTool = ui.tool('more', K.s('more'), function () { K.sheets.selectionMore(selectedEntries(), el.moreTool); }));

    root.appendChild(el.bar);
    root.appendChild(el.selBar);
    root.appendChild(el.searchBox);
    root.appendChild(el.chipScroll);
    root.appendChild(el.chipHint);
    root.appendChild(el.pinnedStatus);
    root.appendChild(el.edge);
    root.appendChild(el.list);
    root.appendChild(el.gestureHint);
    root.appendChild(el.selNote);
    root.appendChild(el.actions);
    el.root = root;
    K.gestures.list(el.rows, api);
    return root;
  }

  function setQuery(q) {
    view.query = q;
    if (el.search.value !== q) el.search.value = q;
    view.shown = 40;
    showSearchButtons();
    update('search');
  }
  function showSearchButtons() {
    el.clear.hidden = !view.query;
    el.results.hidden = !(view.typing && view.query);
  }

  /* ---------- Rendering ---------- */

  function update(reason) {
    if (!el.root) return;
    var all = rows();
    view.selected = view.selected.filter(function (id) { return K.store.find(id); });
    var selecting = view.selected.length > 0;
    el.bar.hidden = selecting;
    el.selBar.hidden = !selecting;
    renderChips();
    renderStatus(all);
    renderCount(all);
    renderImages();
    renderRows(all, reason);
    renderSelection();
    renderHint();
    showSearchButtons();
  }

  /** A chip in the colour the person gave it under [colorKey]. Holding it, or Shift+F10, opens that colour. */
  function chip(label, chosen, colorKey, onPick) {
    var c = h('button', { type: 'button', role: 'radio', class: 'k-chip' + (chosen ? ' k-on' : ''), 'aria-checked': chosen ? 'true' : 'false', tabindex: chosen ? '0' : '-1',
      'aria-describedby': 'k-chip-color-hint', 'aria-keyshortcuts': 'Shift+F10', 'data-color-key': colorKey }, h('span', { text: label }));
    K.chipColor.paint(c, K.chipColor.get(colorKey));
    c.addEventListener('click', onPick);
    return c;
  }
  function chooseColor(key, label) {
    return function () { K.colorSheet.open(label, K.chipColor.get(key), null, function (seed) { K.chipColor.set(key, seed); }); };
  }
  function renderChips() {
    var pinnedCount = S().entries.filter(function (e) { return e.pinned; }).length;
    var fs = folders();
    var wanted = pinnedCount > 0 || view.pinned || fs.length > 0;
    el.chipScroll.hidden = !wanted;
    var key = JSON.stringify([pinnedCount > 0, fs, view.pinned, view.folder]);
    /* Only a colour changed: the chips stay, so the one whose colour is open keeps its place and its focus. */
    if (el.chips.dataset.key === key) {
      Array.prototype.forEach.call(el.chips.children, function (c) { K.chipColor.paint(c, K.chipColor.get(c.dataset.colorKey)); });
      return;
    }
    var focused = el.chips.contains(document.activeElement) ? document.activeElement.textContent : null;
    el.chips.dataset.key = key;
    el.chips.textContent = '';
    if (!wanted) return;
    var all = chip(K.s('filter_all'), !filtered(), 'all', function () { pick(false, null); });
    el.chips.appendChild(all);
    K.gestures.hold(all, chooseColor('all', K.s('filter_all')));
    if (pinnedCount > 0 || view.pinned) {
      var pinned = chip(K.s('filter_pinned'), view.pinned, 'pinned', function () { pick(true, null); });
      el.chips.appendChild(pinned);
      K.gestures.hold(pinned, chooseColor('pinned', K.s('filter_pinned')));
    }
    var folderChips = fs.map(function (f) {
      var c = chip(f, view.folder === f, K.chipColor.folderKey(f), function () { pick(false, f); });
      c.dataset.folder = f;
      el.chips.appendChild(c);
      return c;
    });
    /* With two folders or more, a held folder chip can be moved; held and let go without a move, it opens its colour. */
    if (folderChips.length > 1) K.gestures.chips(folderChips, fs, function (order) {
      var rest = S().folderOrder.filter(function (f) { return order.indexOf(f) < 0; });
      K.store.history.reorderFolders(order.concat(rest));
    }, function (i) { chooseColor(K.chipColor.folderKey(fs[i]), fs[i])(); });
    else folderChips.forEach(function (c, i) { K.gestures.hold(c, chooseColor(K.chipColor.folderKey(fs[i]), fs[i])); });
    if (focused) Array.prototype.forEach.call(el.chips.children, function (c) { if (c.textContent === focused) c.focus(); });
    var on = el.chips.querySelector('.k-on');
    if (on) setTimeout(function () { var r = on.offsetLeft - 20; if (r < el.chipScroll.scrollLeft || on.offsetLeft + on.offsetWidth + 20 > el.chipScroll.scrollLeft + el.chipScroll.clientWidth) el.chipScroll.scrollLeft = Math.max(0, r); }, 0);
  }
  function pick(pinned, folder) {
    if (view.pinned === pinned && view.folder === folder) return;
    view.pinned = pinned; view.folder = folder; view.shown = 40;
    update('filter');
    el.list.scrollTop = 0;
    var on = el.chips.querySelector('.k-on'); if (on) on.focus();
  }

  /** The recorder's line: a quiet row while it records, a holder with its way out when it needs the person. */
  function renderStatus(all) {
    var state = K.store.situation();
    var words = K.words(state);
    var hasHistory = S().entries.length > 0;
    el.shareRow = null;
    el.status.textContent = '';
    el.pinnedStatus.textContent = '';
    el.hint.textContent = '';
    if (!hasHistory && state !== 'RECORDING' && state !== 'PAUSED') {
      var card = h('div', { class: 'k-state-card' },
        h('button', { type: 'button', class: 'k-state-card-open', onclick: K.sheets.recorder, 'aria-label': words.name + '. ' + K.s('recorder') },
          h('span', { class: 'k-title k-t16', text: words.name }), h('span', { class: 'k-small', text: words.meaning })));
      var acts = h('div', { class: 'k-state-card-actions' });
      if (state === 'CONNECTING') acts.appendChild(h('span', { class: 'k-spinner', role: 'progressbar', 'aria-label': K.s('connecting') }));
      if (words.action) acts.appendChild(ui.button(words.action, { level: 'primary', onClick: words.run }));
      card.appendChild(acts);
      el.status.appendChild(card);
      return;
    }
    var mark = state === 'PAUSED' ? h('span', { class: 'k-state-pause' }, K.icon('pause', 18))
      : h('span', { class: 'k-dot' + (words.working ? ' k-dot-on' : '') });
    var line = h('button', { type: 'button', class: 'k-state-line', 'aria-label': words.name + '. ' + K.s('recorder'), onclick: K.sheets.recorder }, mark, h('span', { class: 'k-state-name', text: words.name }));
    if (!words.needsPerson) {
      var plainLine = el.status.appendChild(h('div', { class: 'k-state' }, line));
      /* While it records, the count may join this line (fitCount). */
      if (words.working) el.shareRow = plainLine;
      skippedHint();
      return;
    }
    var holder = h('div', { class: 'k-state k-state-holder' }, line, words.action ? ui.button(words.action, { cls: 'k-state-way', onClick: words.run }) : null);
    (hasHistory ? el.pinnedStatus : el.status).appendChild(holder);
    if (state === 'PAUSED') skippedHint();
  }
  /** Sensitive text that was skipped is explained instead of failing silently. */
  function skippedHint() {
    var n = S().sim.skippedHint;
    if (!n || S().rec.capture || !S().sim.sensitiveHint || !K.store.connected()) return;
    el.hint.appendChild(h('div', { class: 'k-skip-hint' },
      h('p', { class: 'k-small', text: K.p('sensitive_skipped_hint', n, n) }),
      h('div', { class: 'k-skip-actions' },
        ui.button(K.s('sensitive_hint_settings'), { onClick: function () { K.settings.open('privacy'); } }),
        ui.button(K.s('sensitive_hint_hide'), { onClick: function () { K.store.setSim({ sensitiveHint: false }); } }))));
  }
  function renderCount(all) {
    var s = S();
    var total = s.entries.length, pinned = s.entries.filter(function (e) { return e.pinned; }).length;
    /* Pinned and filed items don't count towards the limit; filed ones that aren't pinned are counted on their own. */
    var filed = s.entries.filter(function (e) { return !e.pinned && e.folder; }).length;
    var word = view.query.length > 24 ? view.query.slice(0, 24) + '…' : view.query;
    var place = view.folder || K.s('filter_pinned');
    var text;
    if (!view.query && !filtered()) {
      var saved = s.rec.limit ? K.p('saved_count', total - pinned - filed, total - pinned - filed, s.rec.limit) : K.p('count_saved', total, total);
      text = [saved, pinned ? K.p('pinned_count', pinned, pinned) : null, filed && s.rec.limit ? K.p('protect_in_folders', filed, filed) : null]
        .filter(Boolean).join(' · ');
    } else if (!view.query && view.pinned) text = K.p('pinned_count', all.length, all.length);
    else if (!view.query) text = K.p('in_folder', all.length, all.length, view.folder);
    else if (!filtered()) text = K.p('matches_for', all.length, all.length, word);
    else text = K.p('matches_for_in', all.length, all.length, word, place);
    el.count.textContent = text;
    el.count.hidden = !all.length && !!view.query;
    fitCount();
  }
  /**
   * While recording works, the count stands at the end of the recorder's line when both fit there whole, with 16 px to spare,
   * at their real text and font size (HistoryHome.fitCount); otherwise it keeps its own line under it, as in every other state.
   */
  function fitCount() {
    var row = el.shareRow, count = el.count;
    if (row && !count.hidden && count.textContent && row.isConnected) {
      if (count.parentNode !== row) { row.appendChild(count); count.classList.add('k-count-beside'); }
      if (row.scrollWidth <= row.clientWidth && row.firstChild.offsetWidth + count.offsetWidth + 12 + 16 <= row.clientWidth - 40) return;
    }
    if (count.parentNode !== el.header) { el.header.insertBefore(count, el.hint); count.classList.remove('k-count-beside'); }
  }
  function renderImages() {
    var s = S();
    var show = s.images.length > 0 && !view.query && !filtered() && s.app.imageLimit > 0;
    el.images.hidden = !show;
    var key = JSON.stringify([show, s.images.map(function (i) { return i.id; }), s.app.homeImages, view.selected.length > 0]);
    if (el.images.dataset.key === key) return;
    el.images.dataset.key = key;
    el.images.textContent = '';
    if (!show) return;
    /* Medium and large fill the row's width, four or three to a row (about 72 and 96 dp on a 360 dp screen); small is
       56 dp. More than fit scroll sideways, as in the app. */
    el.images.className = 'k-strip k-strip-fit k-fit-' + ({ small: 'small', large: 'large' }[s.app.homeImages] || 'medium');
    s.images.forEach(function (img, i) {
      /* Space is the hold on a keyboard (gestures.press). Its place in the row tells apart two images of the same minute. */
      var t = h('button', { type: 'button', class: 'k-pic', 'aria-label': K.s('image_row', i + 1, K.when(img.time)), 'aria-keyshortcuts': 'Space' },
        h('img', { src: K.picture(img.kind), alt: '', draggable: 'false' }));
      if (view.selected.length) t.disabled = true;
      K.gestures.press(t, function () { K.app.copyImage(img); }, function () { K.sheets.image(img); });
      el.images.appendChild(t);
    });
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
  /** A row of the list. [sample] is the made-up row under Privacy > Hide sensitive text: drawn the same way, with nothing to tap. */
  function row(e, sample) {
    var s = S();
    var selecting = !sample && view.selected.length > 0;
    var chosen = !sample && view.selected.indexOf(e.id) >= 0;
    /* Privacy > Hide sensitive text: the row says so instead of the text; View still shows it. */
    var hidden = e.sensitive && s.app.hideSensitive;
    var query = sample ? '' : view.query;
    var preview = hidden ? K.s('sensitive_hidden') : K.text.snippet(e.text, query);
    var time = K.when(e.time);
    var meta = [e.sensitive && !hidden ? K.s('sensitive_tag', time) : time];
    if (e.folder && view.folder !== e.folder) meta.push(e.folder);
    var label = hidden ? K.s('sensitive_hidden') : (e.title ? e.title + ', ' : '') + e.text.slice(0, 120);
    var copy = h('button', { type: 'button', class: 'k-row-copy', tabindex: String(e.id) === view.rove ? '0' : '-1', 'aria-label': selecting ? label + ' · ' + time + (chosen ? ', ' + K.s('selected') : ', ' + K.s('not_selected')) : K.s('port_copy_entry', label, time),
      'aria-keyshortcuts': 'Space Delete Alt+ArrowUp Alt+ArrowDown V', 'aria-pressed': selecting ? (chosen ? 'true' : 'false') : null },
      selecting ? h('span', { class: 'k-check-circle' + (chosen ? ' k-on' : ''), 'aria-hidden': 'true' }, chosen ? K.icon('check', 16) : null) : null,
      h('span', { class: 'k-row-body' },
        e.title ? h('span', { class: 'k-row-title', text: e.title }) : null,
        h('span', { class: 'k-row-text' + (e.title ? ' k-two' : '') + (hidden ? ' k-hidden-text' : '') }, marked(preview, hidden ? '' : query)),
        h('span', { class: 'k-row-meta' },
          e.sensitive ? h('span', { class: 'k-meta-lock' }, K.icon('lock', 14)) : e.pinned ? h('span', { class: 'k-meta-pin', title: K.s('pinned') }, K.icon('pin', 14)) : null,
          h('span', { text: meta.join(' · ') }),
          e.pinned ? h('span', { class: 'k-vh', text: ', ' + K.s('pinned') }) : null)));
    var viewBtn = selecting ? null : h('button', { type: 'button', class: 'k-row-view', tabindex: '-1', 'aria-label': K.s('port_view_entry', label, time) }, K.icon('eye', 22), h('span', { text: K.s('port_view') }));
    if (viewBtn && !sample) viewBtn.addEventListener('click', function () { openEntry(e.id, true); });
    var li = h('li', { class: 'k-row' + (chosen ? ' k-sel' : ''), 'data-id': e.id },
      h('div', { class: 'k-row-strip', 'aria-hidden': 'true' }, h('span', { class: 'k-row-strip-in' }, K.icon('delete', 22), h('span', { text: K.s('delete') }))),
      h('div', { class: 'k-row-main' }, h('span', { class: 'k-row-bg' }), copy, viewBtn));
    return li;
  }
  /**
   * The rows, up to [view.shown]. While a search is typed only the first screen of them is drawn at once; the rest follow
   * as soon as that frame is painted, so a key press does not wait for forty rows. The count and Load more go by every match.
   */
  function renderRows(all, reason) {
    all = all || rows();
    cancelAnimationFrame(restFrame); clearTimeout(restTimer);
    var focusedId = null, focusedView = false, focusedAt = -1;
    var a = document.activeElement;
    if (a && el.rows.contains(a)) {
      var r = a.closest('.k-row');
      if (r) { focusedId = r.dataset.id; focusedView = a.classList.contains('k-row-view'); focusedAt = Array.prototype.indexOf.call(el.rows.children, r); }
    }
    var scroll = el.list.scrollTop;
    var list = all.slice(0, view.shown);
    var now = reason === 'search' && !focusedId ? list.slice(0, FIRST) : list;
    el.rows.textContent = '';
    now.forEach(function (e) { el.rows.appendChild(row(e)); });
    el.loadMore.hidden = all.length <= view.shown;
    /* One row is in the Tab order: the one last focused while it is on show, otherwise the first. */
    var rove = list.some(function (e) { return String(e.id) === view.rove; });
    if (!rove) { var lead = el.rows.querySelector('.k-row-copy'); if (lead) { lead.setAttribute('tabindex', '0'); view.rove = lead.closest('.k-row').dataset.id; } }
    renderEmpty(all);
    el.list.scrollTop = scroll;
    if (now.length < list.length) restFrame = requestAnimationFrame(function () {
      restTimer = setTimeout(function () { list.slice(now.length).forEach(function (e) { el.rows.appendChild(row(e)); }); el.list.scrollTop = scroll; }, 0);
    });
    if (focusedId) {
      var back = el.rows.querySelector('.k-row[data-id="' + focusedId + '"] ' + (focusedView ? '.k-row-view' : '.k-row-copy')) || el.rows.querySelector('.k-row[data-id="' + focusedId + '"] .k-row-copy');
      /* The focused row is gone (deleted): the focus goes to the row now in its place, or the one before it at the end. */
      if (!back && el.rows.children.length) back = el.rows.children[Math.min(focusedAt, el.rows.children.length - 1)].querySelector('.k-row-copy');
      if (back) back.focus({ preventScroll: true });
    }
  }
  function renderEmpty(all) {
    el.empty.hidden = all.length > 0;
    if (all.length) return;
    var state = K.store.situation();
    var titleText, body, icon = view.query ? 'search' : 'clipboard';
    var word = view.query.length > 24 ? view.query.slice(0, 24) + '…' : view.query;
    if (view.query) { titleText = K.s('no_matches'); body = filtered() ? K.s('no_match_in', word, view.folder || K.s('filter_pinned')) : K.s('no_match_all', word); }
    else if (view.pinned) { titleText = K.s('empty_pinned'); body = K.s('empty_pinned_body'); }
    else if (view.folder) { titleText = K.s('empty_folder'); body = K.s('empty_folder_body'); }
    else { titleText = K.s('empty_title'); body = state === 'PAUSED' ? K.s('port_empty_paused') : state === 'RECORDING' ? K.s('empty_body') : K.s('port_empty_setup'); }
    el.empty.textContent = '';
    el.empty.appendChild(h('span', { class: 'k-empty-icon' }, K.icon(icon, 40)));
    el.empty.appendChild(h('p', { class: 'k-title k-t18', text: titleText }));
    el.empty.appendChild(h('p', { class: 'k-small', text: body }));
    if (view.query) el.empty.appendChild(ui.button(K.s('clear_search'), { onClick: function () { setQuery(''); el.search.focus(); } }));
  }
  function renderSelection() {
    var chosen = selectedEntries();
    var n = chosen.length;
    el.selCount.textContent = K.p('selected_count', n, n);
    el.actions.hidden = n === 0;
    el.gestureHint.hidden = n > 0 || !showHint();
    var pinnable = chosen.some(function (e) { return !e.sensitive; });
    var shareable = !chosen.some(function (e) { return e.sensitive; });
    el.pinTool.disabled = !pinnable;
    el.shareTool.disabled = !shareable;
    var allPinned = chosen.filter(function (e) { return !e.sensitive; }).every(function (e) { return e.pinned; }) && pinnable;
    el.pinTool.querySelector('span').textContent = K.s(allPinned ? 'unpin' : 'pin');
    var notes = [];
    if (n && !pinnable) notes.push(K.s('sensitive_not_pinnable'));
    if (n && !shareable) notes.push(K.s('sensitive_not_shareable'));
    el.selNote.textContent = notes.join(' ');
    el.selNote.hidden = !notes.length;
  }
  function showHint() { var s = S(); return !(s.sim.hintTap && s.sim.hintHold) && rows().length > 0; }
  function renderHint() {
    el.gestureHint.textContent = K.s(S().app.returnAfterCopy ? 'copy_hint' : 'stay_hint');
    el.gestureHint.hidden = view.selected.length > 0 || !showHint();
  }

  /* ---------- Selection ---------- */

  /** In the order they were chosen (HistoryAdapter.selectedRows): Copy, Share and Merge join them so. */
  function selectedEntries() {
    return view.selected.map(function (id) { return K.store.find(id); }).filter(Boolean);
  }
  /** The rows not chosen yet follow the chosen ones, oldest first (HistoryAdapter.selectAll). */
  function selectAll() {
    rows().slice().sort(function (a, b) { return a.time - b.time; }).forEach(function (e) { if (view.selected.indexOf(e.id) < 0) view.selected.push(e.id); });
    update();
  }
  function toggle(id) {
    var i = view.selected.indexOf(id);
    if (i >= 0) view.selected.splice(i, 1); else view.selected.push(id);
    if (!S().sim.hintHold) K.store.setSim({ hintHold: true });
    update('select');
    /* The bottom bar can take the place of the row just selected. Scroll only the list. */
    if (i < 0) {
      var chosen = el.rows.querySelector('.k-row[data-id="' + id + '"]');
      if (chosen) {
        var row = chosen.getBoundingClientRect(), list = el.list.getBoundingClientRect();
        el.list.scrollTop += Math.max(0, Math.min(row.bottom - list.bottom, row.top - list.top));
      }
    }
  }
  function clearSelection() {
    view.selected = [];
    update('select');
    var first = el.list.querySelector('.k-row-copy'); if (first) first.focus({ preventScroll: true });
  }
  function handleBack() {
    if (view.selected.length) { clearSelection(); return true; }
    if (view.query) { setQuery(''); return true; }
    return false;
  }

  /* ---------- Gesture targets (used by gestures.js) ---------- */

  var api = {
    tap: function (id) {
      if (view.selected.length) { toggle(id); return; }
      K.app.copyEntry(id);
    },
    hold: function (id) { toggle(id); },
    beginMove: function () { if (view.selected.length) { view.selected = []; update('select'); } },
    canDelete: function () { return K.store.connected() && view.selected.length === 0; },
    canMove: function (id) {
      return K.store.connected() && !view.query && (view.selected.length === 0 || (view.selected.length === 1 && view.selected[0] === id));
    },
    remove: function (id) { K.sheets.deleteEntries([id]); },
    move: function (id, targetId) {
      view.selected = [];
      K.store.history.move(id, targetId, { pinned: view.pinned, folder: view.folder });
    },
    moveBy: function (id, step) {
      if (!api.canMove(id)) { if (!K.store.connected()) K.ui.notice(K.s('connect_mutation')); return; }
      var list = rows();
      var i = list.findIndex(function (e) { return e.id === id; });
      var j = i + step;
      if (i < 0 || j < 0 || j >= list.length) return;
      api.move(id, list[j].id);
      K.phone.announce(K.s('moved'));
      setTimeout(function () { var b = el.rows.querySelector('.k-row[data-id="' + id + '"] .k-row-copy'); if (b) b.focus(); }, 0);
    },
    view: function (id) { if (!view.selected.length) openEntry(id, false); },
    scroller: function () { return el.list; }
  };

  /** Opens a saved text, remembering the row and the button it was opened from for the way back. */
  function openEntry(id, fromView) {
    var r = el.rows.querySelector('.k-row[data-id="' + id + '"]');
    view.back = { id: String(id), view: fromView, at: r ? Array.prototype.indexOf.call(el.rows.children, r) : 0 };
    K.entry.open(id);
  }

  function page() {
    if (!page.made) page.made = {
      el: build(), update: update,
      focus: function () { var t = el.list.querySelector('.k-row-copy[tabindex="0"]') || el.list.querySelector('.k-row-copy') || el.search; t.focus({ preventScroll: true }); },
      /* Back from a saved text: the row and button it was opened from, or the row in its place once it was deleted. */
      restoreFocus: function (closed) {
        var b = closed === 'preview' ? view.back : null; view.back = null;
        var r = b && (el.rows.querySelector('.k-row[data-id="' + b.id + '"]') || el.rows.children[Math.min(b.at, el.rows.children.length - 1)]);
        var t = r && ((b.view && r.dataset.id === b.id && r.querySelector('.k-row-view')) || r.querySelector('.k-row-copy'));
        if (t) t.focus({ preventScroll: true }); else page.made.focus();
      }
    };
    return page.made;
  }

  /** Back to the plain list, scrolled to an entry (Show in timeline). */
  function showInTimeline(id) {
    view.query = ''; el.search.value = ''; view.pinned = false; view.folder = null; view.back = null;
    var i = S().entries.findIndex(function (e) { return e.id === id; });
    if (i >= view.shown) view.shown = i + 10;
    K.app.home();
    update('timeline');
    var r = el.rows.querySelector('.k-row[data-id="' + id + '"]');
    if (r) { K.ui.scrollWithin(r, 'center'); r.querySelector('.k-row-copy').focus({ preventScroll: true }); K.app.flash(id); }
  }

  function resetView() {
    view.query = ''; view.pinned = false; view.folder = null; view.selected = []; view.shown = 40;
    if (el.search) el.search.value = '';
    if (el.list) el.list.scrollTop = 0;
  }

  /** A new note starts in the folder on show and with "Keep pinned" on, as in the app. */
  function newNote() { K.editor.open({ id: null, text: '', title: null, folder: view.folder, pinned: true }); }

  return {
    page: page, newNote: newNote, update: update, view: view, clearSelection: clearSelection, handleBack: handleBack,
    selectedEntries: selectedEntries, showInTimeline: showInTimeline, resetView: resetView, rows: rows, folders: folders,
    sampleRow: function (e) { return row(e, true); }
  };
})();
