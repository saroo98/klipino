/* The app's building blocks (ui/Ui.kt): buttons, rows, switches, sheets, dialogs, the message bar and the Undo bar. */
window.K = window.K || {};

/** "%1$s"-style formatting as Android does it; "%,d" groups the digits (4,820). */
K.f = function (template) {
  var args = Array.prototype.slice.call(arguments, 1), next = 0;
  return String(template).replace(/%(\d+\$)?(,)?([sd])/g, function (m, pos, group) {
    var v = pos ? args[parseInt(pos, 10) - 1] : args[next++];
    return v == null ? '' : group ? Number(v).toLocaleString('en-US') : String(v);
  });
};
/** A string from the app's resources. */
K.s = function (name) {
  var v = K.S[name];
  if (v == null) { if (window.console) console.warn('missing string', name); return name; }
  return arguments.length > 1 ? K.f.apply(null, [v].concat(Array.prototype.slice.call(arguments, 1))) : v;
};
/** A plural from the app's resources, with Android's English rule. */
/** A plural string, as Android's getQuantityString(id, quantity, args...): [n] picks the form, the rest fill it. */
K.p = function (name, n) {
  var v = K.S[name];
  var t = v[n === 1 ? 'one' : 'other'] || v.other;
  return K.f.apply(null, [t].concat(Array.prototype.slice.call(arguments, 2)));
};
K.n = function (n) { return Number(n).toLocaleString('en-US'); };

/** A relative time as Android's DateUtils writes it, minute resolution. */
K.when = function (time) {
  var d = Date.now() - time;
  if (d < 60000) return K.s('just_now');
  var m = Math.floor(d / 60000);
  if (m < 60) return m === 1 ? '1 minute ago' : m + ' minutes ago';
  var h = Math.floor(m / 60);
  if (h < 24) return h === 1 ? '1 hour ago' : h + ' hours ago';
  var days = Math.floor(h / 24);
  if (days === 1) return 'Yesterday';
  if (days < 7) return days + ' days ago';
  return new Date(time).toLocaleDateString('en-US', { month: 'short', day: 'numeric' });
};

K.h = function (tag, attrs) {
  var el = document.createElement(tag);
  if (attrs) for (var k in attrs) {
    var v = attrs[k];
    if (v == null || v === false) continue;
    if (k === 'class') el.className = v;
    else if (k === 'text') el.textContent = v;
    else if (k.slice(0, 2) === 'on' && typeof v === 'function') el.addEventListener(k.slice(2), v);
    else if (k === 'style' && typeof v === 'object') Object.assign(el.style, v);
    else el.setAttribute(k, v === true ? '' : v);
  }
  for (var i = 2; i < arguments.length; i++) K.add(el, arguments[i]);
  return el;
};
K.add = function (el, child) {
  if (child == null || child === false) return el;
  if (Array.isArray(child)) child.forEach(function (c) { K.add(el, c); });
  else el.appendChild(typeof child === 'string' || typeof child === 'number' ? document.createTextNode(String(child)) : child);
  return el;
};

K.ui = (function () {
  var h = K.h;

  /** Filled (the one main action), tonal (a second step that matters), text (everything else); danger is red text. */
  function button(label, opts) {
    opts = opts || {};
    var level = opts.level || 'text';
    var b = h('button', { type: 'button', class: 'k-btn k-btn-' + level + (opts.block ? ' k-block' : '') + (opts.cls ? ' ' + opts.cls : ''), text: label });
    if (opts.disabled) b.disabled = true;
    if (opts.onClick) b.addEventListener('click', opts.onClick);
    return b;
  }
  function iconButton(icon, label, onClick, cls) {
    var b = h('button', { type: 'button', class: 'k-icon-btn' + (cls ? ' ' + cls : ''), 'aria-label': label, title: label }, K.icon(icon, 24));
    if (onClick) b.addEventListener('click', onClick);
    return b;
  }
  /** Icon over a 12 px label, as in the full text view and the selection bar. */
  function tool(icon, label, onClick, opts) {
    opts = opts || {};
    var b = h('button', { type: 'button', class: 'k-tool' + (opts.danger ? ' k-danger' : '') }, K.icon(icon, 24), h('span', { text: label }));
    if (opts.enabled === false) b.disabled = true;
    b.addEventListener('click', onClick);
    return b;
  }
  /** A part of a text that can be copied on its own: 40 px high in a 48 px touch area. */
  function chip(icon, value, description, onClick) {
    return h('button', { type: 'button', class: 'k-part', 'aria-label': description, onclick: onClick },
      h('span', { class: 'k-part-in' }, K.icon(icon, 18), h('span', { class: 'k-part-text', text: value })));
  }
  function title(text, size, tag) {
    return h(tag || 'h3', { class: 'k-title k-t' + (size || 22), text: text });
  }
  function paragraph(text, strong) { return h('p', { class: 'k-para' + (strong ? ' k-strong' : ''), text: text }); }
  function note(text, cls) { return h('p', { class: 'k-note' + (cls ? ' ' + cls : ''), text: text }); }
  function divider() { return h('div', { class: 'k-divider', role: 'presentation' }); }
  function space(px) { return h('div', { class: 'k-space', style: { height: px + 'px' } }); }

  /** A row that does something, with an optional icon and a chevron when it opens a page. */
  function actionRow(label, opts, onClick) {
    opts = opts || {};
    var b = h('button', { type: 'button', class: 'k-action' + (opts.danger ? ' k-danger' : '') + (opts.selected ? ' k-chosen' : '') },
      opts.icon ? K.icon(opts.icon, 22) : null,
      h('span', { class: 'k-action-text', text: label }),
      opts.check ? h('span', { class: 'k-action-check' }, K.icon('check', 22)) : null,
      opts.opens ? h('span', { class: 'k-chev' }, K.icon('chevron', 22)) : null);
    if (opts.enabled === false) b.disabled = true;
    b.addEventListener('click', onClick);
    return b;
  }
  /** A title, a summary under it and a chevron: a setting that opens its choices. */
  function prefRow(titleText, summary, onClick, opts) {
    opts = opts || {};
    var sum = h('span', { class: 'k-pref-sum', text: summary || '' });
    var b = h('button', { type: 'button', class: 'k-pref' },
      h('span', { class: 'k-pref-body' }, h('span', { class: 'k-pref-title', text: titleText }), sum),
      h('span', { class: 'k-chev' }, K.icon('chevron', 22)));
    if (opts.enabled === false) b.disabled = true;
    b.addEventListener('click', onClick);
    b.summary = sum;
    return b;
  }
  /** A switch with its label and, under it, the line that explains it. */
  function switchRow(label, body, checked, onChange, opts) {
    opts = opts || {};
    var id = 'k-sw-' + Math.random().toString(36).slice(2, 8);
    var sw = h('button', { type: 'button', role: 'switch', class: 'k-switch-row', 'aria-checked': checked ? 'true' : 'false', 'aria-describedby': body ? id : null },
      h('span', { class: 'k-switch-label', text: label }),
      h('span', { class: 'k-switch', 'aria-hidden': 'true' }, h('span', { class: 'k-thumb' })));
    if (opts.enabled === false) sw.disabled = true;
    sw.addEventListener('click', function () {
      var next = sw.getAttribute('aria-checked') !== 'true';
      if (opts.controlled) { onChange(next, sw); return; }
      sw.setAttribute('aria-checked', next ? 'true' : 'false');
      onChange(next, sw);
    });
    var wrap = h('div', { class: 'k-switch-wrap' + (body ? ' k-has-body' : '') }, sw, body ? h('p', { class: 'k-switch-body', id: id, text: body }) : null);
    wrap.control = sw;
    wrap.set = function (v) { sw.setAttribute('aria-checked', v ? 'true' : 'false'); };
    return wrap;
  }

  /* ---------- Sections of a page of settings (Ui.sectionHeading, Ui.subheading, Ui.Group, Ui.note) ---------- */

  /**
   * One surface for several related settings, set off from the page by its colour. Each setting keeps its own control; the
   * surface takes no click and no focus. A thin line stands between two settings that are shown, never between a setting and
   * what is attached under it, and gives way while either is pointed at, focused or marked (demo.css).
   */
  function group(parent) { var g = h('div', { class: 'k-gbox' }); parent.appendChild(g); return g; }
  /** [el], already in a group, belongs to the setting above it: its explanation, a warning or a sample. */
  function attach(el) { el.classList.add('k-attached'); return el; }
  /**
   * The heading of a section of a page, in the accent colour, with more room above it than below. [beside] is a short state
   * that stands on the heading's line when both fit, else under it. Returns the heading's line.
   */
  function section(parent, text, beside) {
    var heading = h('h3', { class: 'k-title k-t18 k-section', text: text });
    var line = beside ? h('div', { class: 'k-section-line' }, heading, beside) : heading;
    parent.appendChild(line);
    return line;
  }
  /** A smaller heading inside a section, over a group of its own. */
  function subheading(parent, text) { var el = h('h4', { class: 'k-title k-sub', text: text }); parent.appendChild(el); return el; }
  /** A quiet line under a group, about the whole section, on the same edge as the words in the group. */
  function groupNote(parent, text) { var el = h('p', { class: 'k-small k-gnote', text: text }); parent.appendChild(el); return el; }

  /**
   * Radio buttons, one per line, 52 px high. A label may be [name, explanation]. Arrow keys move the choice, as in a radio
   * group; in a sheet that closes on a pick ([opts.focusOnly]) they only move the focus, and Enter or Space picks.
   */
  function radios(labels, selected, onPick, name, opts) {
    opts = opts || {};
    var group = h('div', { class: 'k-radios', role: 'radiogroup', 'aria-label': name || null });
    var items = labels.map(function (label, i) {
      var text = Array.isArray(label)
        ? h('span', { class: 'k-radio-text' }, h('span', { text: label[0] }), h('span', { class: 'k-radio-body', text: label[1] }))
        : h('span', { class: 'k-radio-text', text: label });
      var r = h('button', { type: 'button', role: 'radio', class: 'k-radio', 'aria-checked': i === selected ? 'true' : 'false', tabindex: (i === selected || (selected < 0 && i === 0)) ? '0' : '-1' },
        h('span', { class: 'k-radio-mark', 'aria-hidden': 'true' }), text);
      r.addEventListener('click', function () { choose(i, true); });
      return r;
    });
    function choose(i, picked) {
      items.forEach(function (r, k) { r.setAttribute('aria-checked', k === i ? 'true' : 'false'); r.tabIndex = k === i ? 0 : -1; });
      items[i].focus();
      if (picked) onPick(i);
    }
    group.addEventListener('keydown', function (e) {
      var at = items.indexOf(document.activeElement);
      if (at < 0) return;
      var next = e.key === 'ArrowDown' || e.key === 'ArrowRight' ? at + 1 : e.key === 'ArrowUp' || e.key === 'ArrowLeft' ? at - 1 : null;
      if (next == null) return;
      e.preventDefault();
      next = (next + items.length) % items.length;
      if (opts.focusOnly) { items.forEach(function (r, k) { r.tabIndex = k === next ? 0 : -1; }); items[next].focus(); }
      else choose(next, true);
    });
    items.forEach(function (r) { group.appendChild(r); });
    return group;
  }
  function checks(labels, checked, onChange) {
    var group = h('div', { class: 'k-checks' });
    labels.forEach(function (label, i) {
      var c = h('button', { type: 'button', role: 'checkbox', class: 'k-check', 'aria-checked': checked[i] ? 'true' : 'false' },
        h('span', { class: 'k-check-mark', 'aria-hidden': 'true' }, K.icon('check', 18)), h('span', { class: 'k-check-text', text: label }));
      c.addEventListener('click', function () {
        var v = c.getAttribute('aria-checked') !== 'true';
        c.setAttribute('aria-checked', v ? 'true' : 'false');
        onChange(i, v);
      });
      group.appendChild(c);
    });
    return group;
  }
  function field(hint, value, opts) {
    opts = opts || {};
    var input = h(opts.multiline ? 'textarea' : 'input', { class: 'k-field' + (opts.cls ? ' ' + opts.cls : ''), placeholder: hint, 'aria-label': opts.label || hint,
      maxlength: opts.max || null, type: opts.multiline ? null : (opts.type || 'text'), rows: opts.rows || null, autocomplete: 'off', spellcheck: 'false' });
    input.value = value || '';
    return input;
  }
  /** The line under a field that says what is wrong with it. */
  function fault(noteEl, input, text) {
    noteEl.textContent = text;
    noteEl.hidden = !text;
    input.setAttribute('aria-invalid', text ? 'true' : 'false');
    if (text) input.focus();
  }

  /* ---------- Layers: sheets, dialogs, menus, notices ---------- */

  function layer() { return K.app.layer(); }
  function reduced() { return K.app.reducedMotion(); }

  /**
   * Tab and Shift+Tab go round the controls of a modal [panel] and never leave it, also from the panel itself or a field
   * outside the Tab order. Every dialog, sheet and system overlay of the demo uses it.
   */
  function cycle(panel, e) {
    if (e.key !== 'Tab') return;
    var f = Array.prototype.filter.call(panel.querySelectorAll('button, input, textarea, [tabindex="0"], a[href]'), function (el) {
      return !el.disabled && el.offsetParent !== null && el.tabIndex >= 0;
    });
    var at = f.indexOf(document.activeElement);
    if (!f.length) { e.preventDefault(); return; }
    if (e.shiftKey && at <= 0) { e.preventDefault(); f[f.length - 1].focus(); }
    else if (!e.shiftKey && (at < 0 || at === f.length - 1)) { e.preventDefault(); f[0].focus(); }
  }

  var trapStack = [];
  function trap(panel, close, opener) {
    var entry = { panel: panel, close: close, opener: opener };
    trapStack.push(entry);
    panel.addEventListener('keydown', function (e) {
      if (e.key === 'Escape') { e.stopPropagation(); close(); return; }
      cycle(panel, e);
    });
    return function release() {
      var i = trapStack.indexOf(entry);
      if (i >= 0) trapStack.splice(i, 1);
      if (opener && document.contains(opener) && !opener.disabled) opener.focus({ preventScroll: true });
      else K.app.focusHome();
    };
  }
  function closeAll() { trapStack.slice().reverse().forEach(function (t) { t.close(true); }); }
  function topOpen() { return trapStack.length > 0; }

  /**
   * A bottom sheet: 24 px top corners, a handle that closes it, a title, scrolling content and buttons kept at the foot.
   * [build] fills it and gets (box, close, foot).
   */
  function sheet(titleText, build, opts) {
    opts = opts || {};
    var opener = document.activeElement;
    var id = 'k-sheet-' + Math.random().toString(36).slice(2, 8);
    var scrim = h('div', { class: 'k-scrim' });
    var handle = h('button', { type: 'button', class: 'k-handle', 'aria-label': K.s('dismiss_panel') }, h('span'));
    var head = h('div', { class: 'k-sheet-head' }, handle, titleText ? h('h3', { class: 'k-title k-t22', id: id, text: titleText }) : null);
    var box = h('div', { class: 'k-sheet-box' });
    var foot = h('div', { class: 'k-sheet-foot' });
    var panel = h('div', { class: 'k-sheet' + (opts.cls ? ' ' + opts.cls : ''), role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': titleText ? id : null, 'aria-label': titleText ? null : (opts.label || null), tabindex: '-1' },
      head, h('div', { class: 'k-sheet-scroll' }, box), foot);
    var closed = false, release;
    function close(now) {
      if (closed) return;
      closed = true;
      if (opts.onClose) opts.onClose();
      var done = function () { scrim.remove(); panel.remove(); };
      if (now === true || reduced()) done();
      else { panel.classList.add('k-out'); scrim.classList.add('k-out'); setTimeout(done, 180); }
      release();
    }
    build(box, close, foot);
    if (!foot.childNodes.length) foot.remove();
    scrim.addEventListener('click', function () { close(); });
    handle.addEventListener('click', function () { close(); });
    dragToClose(panel, head, close);
    var root = opts.host || layer();
    root.appendChild(scrim);
    root.appendChild(panel);
    edges(panel);
    if (!reduced()) { panel.classList.add('k-in'); scrim.classList.add('k-in'); }
    release = trap(panel, close, opener);
    var first = panel.querySelector('[aria-checked="true"][role="radio"]') || panel.querySelector('.k-sheet-box button:not(:disabled), .k-sheet-box input, .k-sheet-box textarea') || handle;
    setTimeout(function () { (opts.focus || first).focus({ preventScroll: true }); }, 30);
    return { close: close, panel: panel, box: box };
  }
  /** Lines appear at the head and the foot once content has scrolled under them. */
  function edges(panel) {
    var scroll = panel.querySelector('.k-sheet-scroll');
    function update() {
      panel.classList.toggle('k-under-head', scroll.scrollTop > 0);
      panel.classList.toggle('k-under-foot', scroll.scrollTop + scroll.clientHeight < scroll.scrollHeight - 1);
    }
    scroll.addEventListener('scroll', update);
    setTimeout(update, 0);
  }
  /** Dragging the head down past min(96, a quarter of the sheet) closes it. */
  function dragToClose(panel, head, close) {
    var start = null;
    head.addEventListener('pointerdown', function (e) {
      if (e.button !== 0) return;
      start = { y: e.clientY, id: e.pointerId };
      head.setPointerCapture(e.pointerId);
    });
    head.addEventListener('pointermove', function (e) {
      if (!start || e.pointerId !== start.id) return;
      var dy = Math.max(0, e.clientY - start.y);
      panel.style.transform = 'translateY(' + dy + 'px)';
    });
    function end(e) {
      if (!start) return;
      var dy = Math.max(0, e.clientY - start.y);
      start = null;
      if (dy > Math.min(96, panel.offsetHeight / 4)) close();
      else panel.style.transform = '';
    }
    head.addEventListener('pointerup', end);
    head.addEventListener('pointercancel', end);
  }

  /** A centred question: title, text, Cancel and the action (red when it deletes). */
  function confirm(titleText, body, action, danger, onConfirm, opts) {
    opts = opts || {};
    var opener = document.activeElement;
    var id = 'k-dlg-' + Math.random().toString(36).slice(2, 8);
    var scrim = h('div', { class: 'k-scrim k-scrim-dialog' });
    var ok = button(action, { level: danger ? 'danger' : 'text' });
    var cancel = button(opts.cancel || K.s('cancel'));
    var card = h('div', { class: 'k-dialog', role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': id, tabindex: '-1' },
      h('h3', { class: 'k-title k-t22', id: id, text: titleText }),
      body ? paragraph(body) : null,
      h('div', { class: 'k-dialog-actions' }, cancel, ok));
    var closed = false, release;
    function close() {
      if (closed) return;
      closed = true; scrim.remove(); card.remove(); release();
      if (opts.onCancel && !confirmed) opts.onCancel();
    }
    var confirmed = false;
    cancel.addEventListener('click', close);
    ok.addEventListener('click', function () { confirmed = true; close(); onConfirm(); });
    scrim.addEventListener('click', close);
    var root = layer();
    root.appendChild(scrim);
    root.appendChild(card);
    release = trap(card, close, opener);
    setTimeout(function () { cancel.focus({ preventScroll: true }); }, 30);
    return close;
  }

  /** The popup menu of the main page: 280 px, surface, 16 px corners. */
  function menu(anchor, items) {
    var opener = anchor;
    var scrim = h('div', { class: 'k-scrim k-scrim-clear' });
    var list = h('div', { class: 'k-menu', role: 'menu' });
    var closed = false, release;
    function close() { if (closed) return; closed = true; scrim.remove(); list.remove(); release(); }
    items.forEach(function (it) {
      if (it === '-') { list.appendChild(h('div', { class: 'k-divider', role: 'separator' })); return; }
      var b = h('button', { type: 'button', role: 'menuitem', class: 'k-menu-item' + (it.danger ? ' k-danger' : ''), text: it.label, tabindex: '-1' });
      if (it.disabled) b.disabled = true;
      b.addEventListener('click', function () { close(); it.run(); });
      list.appendChild(b);
    });
    list.addEventListener('keydown', function (e) {
      var all = Array.prototype.filter.call(list.querySelectorAll('.k-menu-item'), function (b) { return !b.disabled; });
      var at = all.indexOf(document.activeElement);
      if (e.key === 'ArrowDown') { e.preventDefault(); all[(at + 1) % all.length].focus(); }
      if (e.key === 'ArrowUp') { e.preventDefault(); all[(at - 1 + all.length) % all.length].focus(); }
    });
    scrim.addEventListener('click', close);
    var root = layer();
    root.appendChild(scrim);
    root.appendChild(list);
    var r = anchor.getBoundingClientRect(), base = root.getBoundingClientRect();
    list.style.top = (r.top - base.top + 4) + 'px';
    list.style.right = Math.max(8, base.right - r.right + 4) + 'px';
    release = trap(list, close, opener);
    setTimeout(function () { var f = list.querySelector('.k-menu-item:not(:disabled)'); if (f) f.focus(); }, 20);
  }

  /* The message bar and the Undo bar share one place at the foot of the screen. */
  var current = null, currentTimer = 0;
  function dropNotice() {
    clearTimeout(currentTimer);
    if (current) { if (current.stop) current.stop(); current.el.remove(); current = null; }
  }
  function notice(text, opts) {
    opts = opts || {};
    dropNotice();
    var el = h('div', { class: 'k-notice', role: 'status' }, h('span', { text: text }));
    (opts.layer || layer()).appendChild(el);
    current = { el: el };
    currentTimer = setTimeout(dropNotice, opts.ms || 2200);
  }
  /**
   * The Undo bar: message, optional detail, Undo with a ring that empties as time runs out, and Dismiss.
   * Final after [span] ms (5 s for one item, 8 s for several).
   */
  function undoBar(message, detail, span, onUndo, onFinal) {
    dropNotice();
    var started = Date.now();
    var ring = document.createElementNS(K.svgNS, 'svg');
    ring.setAttribute('viewBox', '0 0 20 20'); ring.setAttribute('width', 20); ring.setAttribute('height', 20); ring.setAttribute('aria-hidden', 'true');
    ring.classList.add('k-ring');
    var track = document.createElementNS(K.svgNS, 'circle');
    track.setAttribute('cx', 10); track.setAttribute('cy', 10); track.setAttribute('r', 9); track.setAttribute('class', 'k-ring-track');
    var arc = document.createElementNS(K.svgNS, 'path');
    arc.setAttribute('class', 'k-ring-arc');
    ring.appendChild(track); ring.appendChild(arc);
    function draw() {
      var left = Math.max(0, span - (Date.now() - started));
      if (reduced()) left = Math.ceil(left / 1000) * 1000;
      var sweep = 360 * Math.min(1, left / span);
      if (sweep >= 359.99) { arc.setAttribute('d', 'M10 1 A9 9 0 1 1 9.999 1'); return; }
      var a = (270 + sweep) * Math.PI / 180;
      var x = 10 + 9 * Math.cos(a), y = 10 + 9 * Math.sin(a);
      arc.setAttribute('d', sweep <= 0 ? '' : 'M10 1 A9 9 0 ' + (sweep > 180 ? 1 : 0) + ' 1 ' + x.toFixed(3) + ' ' + y.toFixed(3));
    }
    var undoBtn = h('button', { type: 'button', class: 'k-undo-btn' }, ring, h('span', { text: K.s('port_undo') }));
    var dismiss = iconButton('close', K.s('port_dismiss_notice'), null, 'k-undo-close');
    var el = h('div', { class: 'k-undo', role: 'status' },
      h('div', { class: 'k-undo-text' }, h('span', { class: 'k-undo-msg', text: message }), detail ? h('span', { class: 'k-undo-detail', text: detail }) : null),
      undoBtn, dismiss);
    layer().appendChild(el);
    var raf = 0, tick = 0;
    function loop() { draw(); raf = requestAnimationFrame(loop); }
    if (reduced()) { draw(); tick = setInterval(draw, 1000); } else loop();
    var finished = false;
    function finish(final) {
      if (finished) return;
      finished = true;
      cancelAnimationFrame(raf); clearInterval(tick);
      if (final && onFinal) onFinal();
    }
    current = { el: el, stop: function () { finish(true); } };
    undoBtn.addEventListener('click', function () { finish(false); current = null; el.remove(); clearTimeout(currentTimer); onUndo(); });
    dismiss.addEventListener('click', function () { dropNotice(); });
    currentTimer = setTimeout(dropNotice, span);
    return el;
  }

  /** Scrolls only the list or page inside the phone, never the web page around it. */
  function scrollWithin(node, block) {
    var box = node.parentElement;
    while (box && box !== document.body) {
      var y = getComputedStyle(box).overflowY;
      if ((y === 'auto' || y === 'scroll') && box.scrollHeight > box.clientHeight) break;
      box = box.parentElement;
    }
    if (!box || box === document.body) return;
    var r = node.getBoundingClientRect(), b = box.getBoundingClientRect();
    box.scrollTop += block === 'center' ? (r.top + r.height / 2) - (b.top + b.height / 2) : r.top - b.top;
  }

  return {
    scrollWithin: scrollWithin, button: button, iconButton: iconButton, tool: tool, chip: chip, title: title, paragraph: paragraph, note: note,
    divider: divider, space: space, actionRow: actionRow, prefRow: prefRow, switchRow: switchRow, radios: radios,
    group: group, attach: attach, section: section, subheading: subheading, groupNote: groupNote,
    checks: checks, field: field, fault: fault, sheet: sheet, confirm: confirm, menu: menu, notice: notice,
    undoBar: undoBar, dropNotice: dropNotice, closeAll: closeAll, topOpen: topOpen, cycle: cycle
  };
})();
