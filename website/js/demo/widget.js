/* The home screen widget (ui/HistoryWidget.kt): the newest images, then pinned and recent texts; a tap copies. */
window.K = window.K || {};

K.widget = (function () {
  var h = K.h;
  function S() { return K.store.state; }

  /** [size] is 'large' (4 x 3 cells) or 'small' (2 x 2 cells). */
  function render(size) {
    var s = S(), a = s.app;
    var root = h('div', { class: 'w-card w-' + size + ' w-bg-' + a.widgetBackground, role: 'region', 'aria-label': K.s('widget_name') + ' widget (' + (size === 'large' ? '4 × 3' : '2 × 2') + ')' });
    var open = h('button', { type: 'button', class: 'w-head', 'aria-label': K.s('widget_open') },
      h('span', { class: 'w-name', text: K.s('widget_name') }), h('span', { class: 'w-chev' }, K.icon('chevron', 24)));
    open.addEventListener('click', function () { K.phone.openApp(); });
    root.appendChild(open);
    if (a.appLock) {
      root.appendChild(h('button', { type: 'button', class: 'w-empty', onclick: function () { K.phone.openApp(); } }, K.s('widget_locked')));
      return root;
    }
    var state = K.store.situation(), w = K.words(state);
    if (w.needsPerson) {
      root.appendChild(h('button', { type: 'button', class: 'w-state', onclick: function () { K.phone.openApp(); } },
        h('span', { class: 'k-dot' }), h('span', { text: w.name })));
    }
    var body = h('div', { class: 'w-body' });
    root.appendChild(body);
    var side = { small: 36, medium: 48, large: 64 }[a.widgetImages];
    var row = null;
    if (a.widgetImages !== 'off' && a.widgetShows !== 'pinned' && s.images.length && a.imageLimit > 0) {
      var slots = size === 'small' ? 2 : (a.widgetImages === 'large' ? 3 : 4);
      row = h('div', { class: 'w-images' });
      s.images.slice(0, slots).forEach(function (img, i) {
        var b = h('button', { type: 'button', class: 'w-image', style: { width: Math.max(48, side + 8) + 'px', height: Math.max(48, side + 8) + 'px' }, 'aria-label': K.s('widget_image', i + 1) },
          h('img', { src: K.picture(img.kind), alt: '', style: { width: side + 'px', height: side + 'px' }, draggable: 'false' }));
        b.addEventListener('click', function () { K.phone.widgetCopy({ image: img.kind }); });
        row.appendChild(b);
      });
      body.appendChild(row);
    }
    /* Up to 30 texts (MAX_ROWS): pinned ones first, or only them, or the history in its saved order for Recent. */
    var entries = s.entries.filter(function (e) { return !e.sensitive; });
    var list;
    if (a.widgetShows === 'pinned') list = entries.filter(function (e) { return e.pinned; });
    else if (a.widgetShows === 'recent') list = entries;
    else list = entries.filter(function (e) { return e.pinned; }).concat(entries.filter(function (e) { return !e.pinned; }));
    list = list.slice(0, 30);
    if (!list.length) {
      var pinnedOnly = a.widgetShows === 'pinned';
      body.appendChild(h('div', { class: 'w-empty' }, h('strong', { text: K.s(pinnedOnly ? 'picker_no_pinned' : 'widget_empty') }), h('span', { text: K.s(pinnedOnly ? 'widget_no_pinned_body' : 'empty_body') })));
      return root;
    }
    var text = { small: 12, medium: 14, large: 16 }[a.widgetText];
    var rows = h('ul', { class: 'w-rows', style: { '--w-text': text + 'px' } });
    list.forEach(function (e) {
      var lines = e.title ? a.widgetLines - 1 : a.widgetLines;
      var b = h('button', { type: 'button', class: 'w-row' },
        h('span', { class: 'w-row-body' },
          e.title ? h('span', { class: 'w-row-title', text: e.title }) : null,
          lines > 0 ? h('span', { class: 'w-row-text', style: { '-webkit-line-clamp': String(Math.max(1, lines)) } }, K.text.wrapped(e.text.replace(/\n+/g, ' '))) : null),
        e.pinned ? h('span', { class: 'w-pin', 'aria-label': K.s('pinned') }, K.icon('widgetPin', 16)) : null);
      b.addEventListener('click', function () { K.phone.widgetCopy({ text: e.text }); });
      rows.appendChild(h('li', {}, b));
    });
    body.appendChild(rows);
    /* The list's 20 dp fading edges (requiresFadingEdge in widget_history.xml), at an end only while there is more beyond it. */
    function edges() {
      body.classList.toggle('w-more-above', body.scrollTop > 0);
      body.classList.toggle('w-more-below', body.scrollTop + body.clientHeight < body.scrollHeight - 1);
    }
    /* As the app picks the widget's layout for its size (WidgetSpace.heights): the pictures give way when they would leave
       less than two whole texts in view, at every size. */
    function fit() {
      if (!row || !rows.firstChild) return;
      row.hidden = false;
      row.hidden = body.clientHeight - row.offsetHeight < rows.firstChild.offsetHeight * 2;
    }
    body.addEventListener('scroll', edges, { passive: true });
    setTimeout(function () { fit(); edges(); }, 0);
    return root;
  }

  return { render: render };
})();
