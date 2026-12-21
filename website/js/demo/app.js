/* The Klipino app inside the simulated phone: its pages, its layers and what a copy does. */
window.K = window.K || {};

K.app = (function () {
  var h = K.h;
  var root, pagesEl, stack = [];
  var flashTimer = 0;

  function S() { return K.store.state; }

  function init(el) {
    root = el;
    pagesEl = h('div', { class: 'k-pages' });
    root.appendChild(pagesEl);
    stack = [];
    push('home', K.home.page());
    K.store.on(function (reason) { refresh(reason); });
  }

  /** The element sheets, dialogs and notices of the app are drawn into. */
  function layer() { return root; }

  function reducedMotion() {
    return !S().app.motion || (window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches);
  }

  /** A page: { el, update(reason), focus(), leave() }. */
  function push(name, page) {
    var prev = stack[stack.length - 1];
    if (prev) prev.el.hidden = true;
    page.name = name;
    stack.push(page);
    pagesEl.appendChild(page.el);
    if (page.update) page.update('open');
    if (prev && !reducedMotion()) { page.el.classList.add('k-page-in'); setTimeout(function () { page.el.classList.remove('k-page-in'); }, 260); }
    /* The first page is drawn when the website loads; focus moves only when the visitor opened a page. */
    if (prev) setTimeout(function () { if (page.focus) page.focus(); }, 20);
    return page;
  }
  function open(name, page) {
    K.ui.dropNotice();
    return push(name, page);
  }
  /** Back: closes the open sheet, then the page; on the main page it leaves the app. */
  function back() {
    if (K.ui.topOpen()) { K.ui.closeAll(); return true; }
    if (stack.length > 1) { closePage(); return true; }
    if (K.home.handleBack()) return true;
    return false;
  }
  function closePage() {
    if (stack.length < 2) return;
    var page = stack.pop();
    if (page.leave && page.leave() === false) { stack.push(page); return; }
    page.el.remove();
    var top = stack[stack.length - 1];
    top.el.hidden = false;
    if (top.update) top.update('back');
    setTimeout(function () { if (top.restoreFocus) top.restoreFocus(page.name); else if (top.focus) top.focus(); }, 20);
  }
  /**
   * Back to the main page, closing every page above it as Back would. A page with unsaved work asks first: then nothing
   * more happens until the person answers, and [then] runs only once every page is closed. [force] (Reset demo) asks nothing.
   */
  function home(then, force) {
    K.ui.closeAll();
    while (stack.length > 1) {
      var p = stack[stack.length - 1];
      if (!force && p.leave && p.leave(function () { home(then); }) === false) return false;
      stack.pop(); p.el.remove();
    }
    stack[0].el.hidden = false;
    stack[0].update('back');
    if (then) then();
    return true;
  }
  function current() { return stack[stack.length - 1]; }
  function find(name) { for (var i = 0; i < stack.length; i++) if (stack[i].name === name) return stack[i]; return null; }
  function refresh(reason) {
    stack.forEach(function (p) { if (p.update && (!p.el.hidden || p === stack[stack.length - 1])) p.update(reason); });
    applyTheme();
  }
  function applyTheme() { if (K.phone) K.phone.applyTheme(); }
  function focusHome() {
    var p = current();
    if (p && p.focus) p.focus();
  }

  /* ---------- Copying ---------- */

  /**
   * Puts [text] on the simulated clipboard and, as a real copy, on the browser's clipboard (never read back). "Copied" is
   * the phone's; when the browser refuses its part, or has no clipboard to write to, the line under the phone says so,
   * unless something else was copied in the meantime.
   */
  function clip(text, sensitive) {
    K.phone.setClip({ text: text, sensitive: !!sensitive, from: 'Klipino' });
    var copy = K.phone.copies();
    function refused() { if (K.phone.copies() === copy) K.phone.explain('Copied in the demo only: this browser didn’t let the page copy to your clipboard.'); }
    try {
      if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(text).catch(refused);
      else refused();
    } catch (e) { refused(); }
  }
  /** What tapping a saved text does: copy, then go back to the previous app or say "Copied". */
  function copyEntry(id) {
    var e = K.store.find(id);
    if (!e) { K.ui.notice(K.s('entry_gone')); return; }
    clip(e.text, e.sensitive);
    if (!S().sim.hintTap) K.store.setSim({ hintTap: true });
    done(id);
  }
  function done(id) {
    if (S().app.returnAfterCopy) { K.phone.leaveApp(true); return; }
    K.ui.notice(K.s('copied'));
    if (id != null) flash(id);
  }
  /** A part of a text (a link, address, number or code) on its own. */
  function copyPart(value) {
    clip(value, false);
    if (S().app.returnAfterCopy) K.phone.leaveApp(true);
    else K.ui.notice(K.s('copied'));
  }
  function flash(id) {
    var row = root.querySelector('.k-row[data-id="' + id + '"]');
    if (!row) return;
    row.classList.add('k-flash');
    clearTimeout(flashTimer);
    flashTimer = setTimeout(function () { row.classList.remove('k-flash'); }, 400);
  }
  function copyImage(img) {
    K.phone.setClip({ image: img.kind, from: 'Klipino' });
    if (S().app.returnAfterCopy) K.phone.leaveApp(true);
    else K.ui.notice(K.s('image_copied'));
  }

  /** The app comes to the front: a welcome when the setting asks for one. */
  function opened() {
    var w = S().app.welcome;
    if (w === 'each' || (w === 'once' && !S().sim.welcomeSeen)) setTimeout(function () { if (!K.ui.topOpen()) K.sheets.welcome(); }, 250);
  }

  return {
    init: init, layer: layer, reducedMotion: reducedMotion, open: open, back: back, closePage: closePage, home: home,
    current: current, find: find, focusHome: focusHome, copyEntry: copyEntry, copyPart: copyPart, copyImage: copyImage,
    clip: clip, done: done, flash: flash, opened: opened, refresh: refresh
  };
})();
