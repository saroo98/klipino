/* The screenshot viewer. A screenshot on the page opens at the full size of the capture, as large as the window allows,
   in the page's light or dark look. The arrow keys, a swipe or the buttons go through the page's screenshots; Esc, the
   close button or a click beside the picture closes it. Without this script each screenshot is a link to the picture. */
(function () {
  var links = Array.prototype.slice.call(document.querySelectorAll('a.zoom'));
  var dialog = document.createElement('dialog');
  if (!links.length || typeof dialog.showModal !== 'function') return;

  var root = document.documentElement;
  var still = window.matchMedia('(prefers-reduced-motion: reduce)');
  var EASE = 'cubic-bezier(.22, .72, .18, 1)';
  var BLANK = 'data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7';
  var at = 0, token = 0, closing = false;

  function make(tag, cls, attrs) {
    var e = document.createElement(tag);
    e.className = cls;
    for (var k in attrs) e.setAttribute(k, attrs[k]);
    return e;
  }
  function button(cls, label, path) {
    var b = make('button', 'lb-btn ' + cls, { type: 'button', 'aria-label': label });
    b.innerHTML = '<svg width="24" height="24" viewBox="0 0 24 24" aria-hidden="true"><path d="' + path +
      '" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg>';
    return b;
  }

  dialog.className = 'lb';
  dialog.setAttribute('aria-describedby', 'lb-cap');
  var veil = make('div', 'lb-veil', {});
  var close = button('lb-close', 'Close', 'M6 6l12 12M18 6 6 18');
  var count = make('p', 'lb-count', { 'aria-hidden': 'true' });
  var frame = make('div', 'lb-frame', {});
  var img = make('img', 'lb-img', { alt: '', draggable: 'false' });
  var prev = button('lb-prev', 'Previous screenshot', 'M15 5l-7 7 7 7');
  var next = button('lb-next', 'Next screenshot', 'M9 5l7 7-7 7');
  var cap = make('p', 'lb-cap', { id: 'lb-cap', 'aria-hidden': 'true' });
  var live = make('p', 'vh', { 'aria-live': 'polite' });
  frame.appendChild(img);
  /* Holding the picture to look at or move it does not open the browser's image menu. The screenshots on the page keep theirs. */
  img.addEventListener('contextmenu', function (e) { e.preventDefault(); });
  [veil, close, count, frame, prev, next, cap, live].forEach(function (e) { dialog.appendChild(e); });
  document.body.appendChild(dialog);
  var chrome = [close, count, prev, next, cap];
  if (links.length < 2) { prev.hidden = true; next.hidden = true; count.hidden = true; }

  /* ---------- What to show ---------- */

  function dark() {
    return root.getAttribute('data-theme') !== 'light';
  }
  function thumb(a) { return a.querySelector(dark() ? '.shot-dark' : '.shot-light') || a.querySelector('img'); }
  function full(a) { return (dark() && a.getAttribute('data-dark')) || a.getAttribute('href'); }
  function size(a) {
    var p = (a.getAttribute('data-size') || '').split(' ');
    var t = thumb(a);
    return { w: +p[0] || t.width, h: +p[1] || t.height };
  }
  function label() { return 'Screenshot ' + (at + 1) + ' of ' + links.length; }

  /* The largest size that fits the space between the buttons, never larger than the capture itself. */
  function fit() {
    var w = +img.getAttribute('data-w'), h = +img.getAttribute('data-h');
    var box = frame.getBoundingClientRect();
    if (!w || !box.width) return;
    var s = Math.min(box.width / w, box.height / h, 1);
    var width = Math.max(1, Math.floor(w * s));
    img.style.width = width + 'px';
    img.style.height = Math.max(1, Math.floor(h * s)) + 'px';
    img.style.borderRadius = Math.round(width * 0.07) + 'px';
  }

  /* The page's copy shows at once; the full picture replaces it as soon as it has arrived. */
  function render() {
    var a = links[at], t = thumb(a), d = size(a), src = full(a), mine = ++token;
    /* A feature card fetches this picture's small copy now, so it is there when the viewer closes into it. */
    a.dispatchEvent(new CustomEvent('zoom-show', { bubbles: true }));
    var text = t.getAttribute('alt') || '';
    img.alt = text;
    cap.textContent = text;
    count.textContent = (at + 1) + ' / ' + links.length;
    dialog.setAttribute('aria-label', label());
    img.setAttribute('data-w', d.w);
    img.setAttribute('data-h', d.h);
    fit();
    /* Keep the visible crop in place while the rest of the screenshot decodes. */
    var box = (a.dataset.crop || '').split(' ').map(Number);
    var preview = t.currentSrc || t.src;
    img.style.background = '';
    if (box.length === 4 && preview) {
      var scale = img.width / d.w;
      img.style.background = 'var(--surface-2) url("' + preview + '") no-repeat ' +
        box[0] * scale + 'px ' + box[1] * scale + 'px / ' + box[2] * scale + 'px ' + box[3] * scale + 'px';
    }
    img.src = t.complete && t.naturalWidth && box.length !== 4 ? preview : BLANK;
    var big = new Image();
    big.src = src;
    big.decode().then(function () {
      if (mine !== token) return;
      img.src = src;
      img.style.background = '';
    }).catch(function () {
      if (mine === token) live.textContent = 'Full screenshot unavailable.';
    });
    [-1, 1].forEach(function (step) { if (links.length > 1) new Image().src = full(links[(at + step + links.length) % links.length]); });
  }

  /* ---------- Opening, moving, closing ---------- */

  function flip(from, to) {
    var s = from.width / to.width;
    var x = from.left + from.width / 2 - (to.left + to.width / 2), y = from.top + from.height / 2 - (to.top + to.height / 2);
    return 'translate(' + x + 'px, ' + y + 'px) scale(' + s + ')';
  }
  /* For a picture shown cropped on the page (a feature card's square, js/site.js): the movement starts from the part that was
     visible and opens out to the whole screen. A square cut from the screen names its box in data-crop ("x y w h" in the
     screen's pixels); otherwise the picture's object-position says which part shows. Null when the page shows all of it. */
  var OPEN = 'inset(-64px -64px -64px -64px round 0px)';
  function cropped(a, t, from, to) {
    if (!from.width || !to.width || (!a.dataset.crop && Math.abs(from.width / from.height / (to.width / to.height) - 1) < .02)) return null;
    var cs = getComputedStyle(t), pos = cs.objectPosition.split(' '), box = (a.getAttribute('data-crop') || '').split(' ').map(Number);
    function share(v) { return /%$/.test(v) ? parseFloat(v) / 100 : .5; }
    var boxRatio = from.width / from.height, L = 0, T = 0, W = to.width, H = to.height, d = size(a);
    if (box.length === 4 && box[2]) { var k = to.width / d.w; L = box[0] * k; T = box[1] * k; W = box[2] * k; H = box[3] * k; }
    else if (to.width / to.height < boxRatio) { H = to.width / boxRatio; T = (to.height - H) * share(pos[1] || '50%'); }
    else { W = to.height * boxRatio; L = (to.width - W) * share(pos[0] || '50%'); }
    var s = from.width / W, r = (parseFloat(cs.borderTopLeftRadius) || 0) / s;
    return {
      transform: 'translate(' + (from.left - to.left - s * L) + 'px, ' + (from.top - to.top - s * T) + 'px) scale(' + s + ')',
      clip: 'inset(' + T + 'px ' + (to.width - L - W) + 'px ' + (to.height - T - H) + 'px ' + L + 'px round ' + r + 'px)'
    };
  }
  function fade(els, show, opts) {
    els.forEach(function (e) { e.animate([{ opacity: show ? 0 : getComputedStyle(e).opacity }, { opacity: show ? 1 : 0 }], opts); });
  }

  function open(i) {
    at = i;
    closing = false;
    root.classList.add('lb-lock');
    dialog.showModal();
    render();
    close.focus({ preventScroll: true });
    if (still.matches) return;
    var a = links[at], from = thumb(a).getBoundingClientRect(), to = img.getBoundingClientRect();
    fade([veil], true, { duration: 240, easing: 'linear' });
    fade(chrome, true, { duration: 180, delay: 160, easing: 'linear', fill: 'backwards' });
    if (!from.width || !to.width) return;
    a.classList.add('lb-from');
    var c = cropped(a, thumb(a), from, to);
    if (c) img.style.transformOrigin = '0 0';
    img.animate(c ? [{ transform: c.transform, clipPath: c.clip }, { transform: 'none', clipPath: OPEN }] : [{ transform: flip(from, to) }, { transform: 'none' }],
      { duration: 390, easing: EASE }).onfinish = function () {
      a.classList.remove('lb-from');
      img.style.transformOrigin = '';
    };
  }

  function go(step) {
    if (closing || links.length < 2 || !step) return;
    img.getAnimations().forEach(function (an) { an.cancel(); });
    links[at].classList.remove('lb-from');
    img.style.transformOrigin = '';
    at = (at + step + links.length) % links.length;
    render();
    live.textContent = label() + '. ' + img.alt;
    if (!still.matches) img.animate([{ opacity: 0, transform: 'translateX(' + Math.sign(step) * 24 + 'px)' }, { opacity: 1, transform: 'none' }],
      { duration: 240, easing: EASE });
  }

  /* Back into the screenshot the viewer shows now, which comes into view first if it is off screen. */
  function shut() {
    if (closing || !dialog.open) return;
    closing = true;
    var a = links[at];
    /* A feature card shows this picture before the viewer closes into it. */
    a.dispatchEvent(new CustomEvent('zoom-reveal', { bubbles: true }));
    var t = thumb(a), to = t.getBoundingClientRect();
    /* An adjacent screenshot can be just a sliver at the edge of a scrolling row. Return focus to the whole thumbnail. */
    if (to.bottom < 0 || to.top > window.innerHeight || to.left < 0 || to.right > window.innerWidth) {
      a.scrollIntoView({ block: 'center', inline: 'start' });
      to = t.getBoundingClientRect();
    }
    if (still.matches || document.hidden) { dialog.close(); return; }
    /* Escape during the entrance should turn around from the current frame. */
    var style = getComputedStyle(img);
    var start = style.transform, clip = style.clipPath, opacity = style.opacity;
    img.getAnimations().forEach(function (an) { an.cancel(); });
    img.style.transform = '';
    var from = img.getBoundingClientRect();
    fade([veil], false, { duration: 260, easing: 'linear', fill: 'forwards' });
    fade(chrome, false, { duration: 120, easing: 'linear', fill: 'forwards' });
    var c = to.width && from.width ? cropped(a, t, to, from) : null;
    if (c) img.style.transformOrigin = '0 0';
    var move = c
      ? img.animate([{ transform: start, opacity: opacity, clipPath: clip === 'none' ? OPEN : clip }, { transform: c.transform, clipPath: c.clip }], { duration: 310, easing: EASE, fill: 'forwards' })
      : to.width && from.width
      ? img.animate([{ transform: start, opacity: opacity }, { transform: flip(to, from) }], { duration: 310, easing: EASE, fill: 'forwards' })
      : img.animate([{ opacity: 1 }, { opacity: 0 }], { duration: 200, easing: 'linear', fill: 'forwards' });
    if (to.width) a.classList.add('lb-from');
    move.onfinish = move.oncancel = finishClose;
  }

  /* Finish before a background tab freezes the animation. A slow frame alone shouldn't cut it short. */
  function finishClose() { if (closing && dialog.open) dialog.close(); }
  document.addEventListener('visibilitychange', function () { if (document.hidden) finishClose(); });
  dialog.addEventListener('close', function () {
    token++;
    touch = null;
    swiped = false;
    closing = false;
    root.classList.remove('lb-lock');
    links.forEach(function (a) { a.classList.remove('lb-from'); });
    dialog.getAnimations({ subtree: true }).forEach(function (an) { an.cancel(); });
    img.style.transform = '';
    img.style.transformOrigin = '';
    img.src = BLANK;
    img.style.background = '';
    live.textContent = '';
    links[at].focus({ preventScroll: true });
  });
  /* Esc: the closing movement first. If the browser closes the dialog by itself, the close handler tidies up. */
  dialog.addEventListener('cancel', function (e) { e.preventDefault(); shut(); });

  close.addEventListener('click', shut);
  prev.addEventListener('click', function () { go(-1); });
  next.addEventListener('click', function () { go(1); });
  dialog.addEventListener('keydown', function (e) {
    if (e.altKey || e.ctrlKey || e.metaKey) return;
    if (e.key === 'ArrowRight') { e.preventDefault(); go(1); }
    else if (e.key === 'ArrowLeft') { e.preventDefault(); go(-1); }
    else if (e.key === 'Home') { e.preventDefault(); go(-at); }
    else if (e.key === 'End') { e.preventDefault(); go(links.length - 1 - at); }
  });

  /* A swipe sideways moves to the next or previous screenshot, a swipe down closes. A pinch zooms the page as usual. */
  var touch = null, swiped = false;
  dialog.addEventListener('pointerdown', function (e) {
    if (closing || e.pointerType === 'mouse') return;
    if (!e.isPrimary || (window.visualViewport && window.visualViewport.scale > 1.01)) { touch = null; img.style.transform = ''; return; }
    touch = { id: e.pointerId, x: e.clientX, y: e.clientY };
    swiped = false;
  });
  dialog.addEventListener('pointermove', function (e) {
    if (!touch || e.pointerId !== touch.id) return;
    var dx = e.clientX - touch.x, dy = e.clientY - touch.y;
    if (Math.abs(dx) > 10 || Math.abs(dy) > 10) swiped = true;
    img.style.transform = Math.abs(dx) >= Math.abs(dy) ? 'translateX(' + dx + 'px)' : dy > 0 ? 'translateY(' + dy + 'px)' : '';
  });
  function release(e) {
    if (!touch || e.pointerId !== touch.id) return;
    var dx = e.clientX - touch.x, dy = e.clientY - touch.y;
    touch = null;
    if (e.type === 'pointerup' && dy > 90 && dy > Math.abs(dx)) { shut(); return; }
    img.style.transform = '';
    if (e.type === 'pointerup' && Math.abs(dx) > 50 && Math.abs(dx) > Math.abs(dy)) go(dx < 0 ? 1 : -1);
  }
  dialog.addEventListener('pointerup', release);
  dialog.addEventListener('pointercancel', release);
  if (window.visualViewport) window.visualViewport.addEventListener('resize', function () {
    dialog.style.touchAction = window.visualViewport.scale > 1.01 ? 'auto' : '';
  });

  dialog.addEventListener('click', function (e) {
    if (swiped) { swiped = false; return; }
    if (e.target === dialog || e.target === veil || e.target === frame) shut();
  });

  window.addEventListener('resize', function () { if (dialog.open) fit(); });
  function retheme() { if (dialog.open && !closing) render(); }
  document.addEventListener('k-site-theme', retheme);

  links.forEach(function (a, i) {
    a.setAttribute('aria-haspopup', 'dialog');
    a.addEventListener('click', function (e) {
      if (e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
      e.preventDefault();
      open(i);
    });
  });
})();
