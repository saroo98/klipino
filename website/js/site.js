/* The page around the demo: addresses from config.js, the light/dark switch, and the links that open a part of the demo. */
(function () {
  var KEY = 'klipino-site-theme';
  var root = document.documentElement;
  var still = window.matchMedia('(prefers-reduced-motion: reduce)');

  /* Dark or Light; dark unless Light was chosen. The choice is kept in this browser only. The browser's bar and its own
     controls follow the page. */
  var button = document.getElementById('theme');
  var label = button && button.querySelector('.theme-label');
  var names = { light: 'Light', dark: 'Dark' };
  var bar = document.querySelector('meta[name="theme-color"]');
  var scheme = document.querySelector('meta[name="color-scheme"]');
  var barColour = { light: '#F7F8F4', dark: '#151B17' };
  function current() { return root.getAttribute('data-theme') === 'light' ? 'light' : 'dark'; }
  function apply(mode, keep) {
    root.setAttribute('data-theme', mode);
    if (bar) bar.setAttribute('content', barColour[mode]);
    if (scheme) scheme.setAttribute('content', mode);
    if (keep) { try { localStorage.setItem(KEY, mode); } catch (e) { /* not kept */ } }
    var other = mode === 'dark' ? 'light' : 'dark';
    if (label) label.textContent = names[mode];
    if (button) button.setAttribute('aria-label', 'Theme: ' + names[mode] + '. Switch to ' + other);
    document.dispatchEvent(new Event('k-site-theme'));
  }
  if (button) {
    apply(current(), false);
    button.addEventListener('click', function () {
      function swap() { apply(current() === 'dark' ? 'light' : 'dark', true); }
      if (still.matches || !document.startViewTransition) { swap(); return; }
      var box = button.getBoundingClientRect();
      var x = box.left + box.width / 2, y = box.top + box.height / 2;
      var radius = Math.hypot(Math.max(x, innerWidth - x), Math.max(y, innerHeight - y));
      root.style.setProperty('--theme-origin', x + 'px ' + y + 'px');
      root.style.setProperty('--theme-radius', Math.ceil(radius) + 'px');
      document.startViewTransition(swap);
    });
  }

  var logo = document.getElementById('heroLogo');
  if (!logo) return;

  /* Play the hero mark once, even when the demo hides and restores its title bar. */
  var mark = document.querySelector('.hero .k-brand .k-appicon');
  if (mark && !K.app.reducedMotion()) {
    mark.classList.add('logo-stack');
    function finishMark() { mark.classList.remove('logo-stack'); }
    mark.addEventListener('animationend', finishMark, { once: true });
    mark.addEventListener('animationcancel', finishMark, { once: true });
  }

  var shine = document.getElementById('hero-shine');
  var sheets = logo.querySelectorAll('rect');
  var headerSheets = document.querySelectorAll('.brand path');
  var pointer, frame, start, fromX, fromY, fromLift;
  var x = 0, y = 0, lift = 0;
  /* During the entrance, remember only the latest pointer. Start tracking once the stack is in place. */
  var intro = sheets[0].getAnimations().find(function (a) { return a.animationName === 'unfold'; });
  function ready() {
    intro = null;
    if (pointer) frame = requestAnimationFrame(track);
  }
  if (intro) intro.finished.then(ready, ready);

  /* Lean towards the pointer, with a little more travel near the logo and full tilt at each edge. */
  function direction(value, center, size) {
    var distance = value - center;
    var edge = distance < 0 ? center : size - center;
    return 2 * distance / (edge + Math.abs(distance));
  }
  function aim(e) {
    if (!!pointer !== !!e) {
      start = null;
      fromX = x;
      fromY = y;
      fromLift = lift;
    }
    pointer = e;
    if (!intro && !frame) frame = requestAnimationFrame(track);
  }
  function follow(e) {
    if (!still.matches && e.pointerType !== 'touch') aim(e);
  }
  function leave() { if (pointer) aim(null); }
  function track(now) {
    frame = 0;
    var targetX = 0, targetY = 0;
    if (pointer) {
      var box = logo.getBoundingClientRect();
      if (box.bottom <= 64 || box.top >= innerHeight) { if (lift) rest(); return; }
      targetX = direction(pointer.clientX, box.left + box.width / 2, innerWidth);
      targetY = direction(pointer.clientY, box.top + box.height / 2, innerHeight);
      if (start == null) logo.classList.remove('touch');
    }
    /* Start gently from the last painted pose, even if the pointer returns mid-exit. */
    if (start == null) start = now;
    var t = Math.min(1, (now - start) / (pointer ? 300 : 150));
    var blend = pointer ? t * t * (3 - 2 * t) : t * (2 - t);
    lift = fromLift + ((pointer ? 1 : 0) - fromLift) * blend;
    if (!pointer && !lift) { rest(); return; }
    x = fromX + (targetX - fromX) * blend;
    y = fromY + (targetY - fromY) * blend;
    shine.setAttribute('gradientTransform', 'translate(' + (11.5 + x * 6.5) + ' ' + (6.6 + y * 6.5) + ')');
    logo.style.setProperty('--glint', (14 * lift) + '%');
    logo.style.setProperty('--x', (x * .575) + 'px');
    logo.style.setProperty('--y', (y * .575) + 'px');
    logo.style.setProperty('--spread', (.4 * lift - .3 * Math.max(Math.abs(x), Math.abs(y))) + 'px');
    logo.style.setProperty('--tilt', 'perspective(52px) rotateX(' + (-y * 3.5) + 'deg) rotateY(' + (x * 3.5) + 'deg)');
    if (t < 1) frame = requestAnimationFrame(track);
  }
  function rest() {
    cancelAnimationFrame(frame);
    frame = 0;
    pointer = null;
    x = y = lift = 0;
    logo.style.removeProperty('--glint');
    logo.style.removeProperty('--x');
    logo.style.removeProperty('--y');
    logo.style.removeProperty('--spread');
    logo.style.removeProperty('--tilt');
    shine.removeAttribute('gradientTransform');
  }
  document.addEventListener('pointermove', follow, true);
  root.addEventListener('pointerleave', leave);
  window.addEventListener('blur', leave);
  logo.addEventListener('pointercancel', rest);
  logo.addEventListener('pointerdown', function (e) {
    if (e.pointerType === 'touch' && !still.matches) {
      rest();
      logo.classList.add('touch');
      logo.style.setProperty('--spread', '.5px');
      shine.querySelector('animateTransform').beginElement();
    }
  });
  logo.addEventListener('pointerup', function (e) { if (e.pointerType === 'touch') rest(); });

  /* Only the depth of the copy reaches the artwork. Never send its contents. */
  var moves = [];
  function settle() { moves.forEach(function (move) { move.cancel(); }); moves = []; }
  still.addEventListener('change', function () { settle(); rest(); });
  document.addEventListener('k-copy', function (event) {
    if (still.matches || K.app.reducedMotion() || !logo.animate) return;
    settle();
    var depth = event.detail;
    function move(sheet, frames) {
      moves.push(sheet.animate(frames, { duration: 480, easing: 'cubic-bezier(.2, .72, .24, 1)' }));
    }
    if (logo.getBoundingClientRect().bottom < 64) {
      headerSheets.forEach(function (sheet, index) {
        move(sheet, [
          { transform: 'none' },
          { transform: 'translate(-10%, -10%)', opacity: .55, offset: .2 + index * .17 },
          { transform: 'none' }
        ]);
      });
      return;
    }
    /* The two older sheets slide back as the new one lands. */
    for (var i = 0; i < 2; i++) {
      if (depth < 0 || depth >= 2 - i) move(sheets[i], [
        { transform: 'translate(1px, 1px)' }, { transform: 'none' }
      ]);
    }
    var from = -depth;
    move(sheets[2], depth < 0 ? [
      { transform: 'translate(1px, 1px) scale(.92)', opacity: 0 },
      { transform: 'none', opacity: 1 }
    ] : [
      { transform: 'translate(' + from + 'px,' + from + 'px)' },
      { transform: 'translate(.5px, -.7px)', offset: .48 },
      { transform: 'none' }
    ]);
  });

  /* Links get their address from the one list in config.js. */
  Array.prototype.forEach.call(document.querySelectorAll('a[data-url]'), function (a) {
    var url = K.URLS[a.getAttribute('data-url')];
    if (url) a.href = url;
  });

  /* On a narrow screen the next item peeks into view. Tab can focus that sliver without scrolling the row. */
  Array.prototype.forEach.call(document.querySelectorAll('.shots, .feats'), function (row) {
    row.addEventListener('focusin', function (e) {
      if (row.scrollWidth <= row.clientWidth || !e.target.matches(':focus-visible')) return;
      var item = e.target.closest('.feat, .zoom');
      if (!item) return;
      var box = row.getBoundingClientRect(), part = item.getBoundingClientRect();
      if (part.left < box.left || part.right > box.right) item.scrollIntoView({ block: 'nearest', inline: 'start' });
    });
  });

  /* Feature cards: two buttons switch the square between the app in use and its setting. The picture not shown is inert, so
     Tab and screen readers skip it; the viewer (js/zoom.js) still goes through both, and asks for the right one to be shown
     before it closes into it. */
  function showFeature(card, which) {
    card.setAttribute('data-show', which);
    Array.prototype.forEach.call(card.querySelectorAll('[data-layer]'), function (a) {
      var on = a.getAttribute('data-layer') === which;
      a.inert = !on;
      if (on) a.removeAttribute('aria-hidden'); else a.setAttribute('aria-hidden', 'true');
    });
    Array.prototype.forEach.call(card.querySelectorAll('[data-show]'), function (b) {
      if (b !== card) b.setAttribute('aria-pressed', String(b.getAttribute('data-show') === which));
    });
  }
  /* The Setting picture is not shown at first, so it is fetched only when it is wanted: when the pointer or the focus
     reaches the switch, or when the viewer shows it. Without this script the page keeps its plain src. */
  function fetchSet(card) {
    Array.prototype.forEach.call(card.querySelectorAll('img[data-src]'), function (img) {
      if (img.hasAttribute('data-srcset')) img.setAttribute('srcset', img.getAttribute('data-srcset'));
      img.setAttribute('src', img.getAttribute('data-src'));
      img.removeAttribute('data-src');
      img.removeAttribute('data-srcset');
    });
  }
  Array.prototype.forEach.call(document.querySelectorAll('.feat'), function (card) {
    Array.prototype.forEach.call(card.querySelectorAll('[data-layer="set"] img'), function (img) {
      if (img.hasAttribute('srcset')) img.setAttribute('data-srcset', img.getAttribute('srcset'));
      img.setAttribute('data-src', img.getAttribute('src'));
      img.removeAttribute('srcset');
      img.removeAttribute('src');
    });
    showFeature(card, 'use');
    var turn = 0, sw = card.querySelector('.feat-switch');
    if (sw) {
      sw.addEventListener('pointerenter', function () { fetchSet(card); });
      sw.addEventListener('focusin', function () { fetchSet(card); });
    }
    /* The pressed button changes at once; the picture changes once it can be drawn, so the square is never empty. */
    Array.prototype.forEach.call(card.querySelectorAll('button[data-show]'), function (b) {
      b.addEventListener('click', function () {
        var which = b.getAttribute('data-show'), mine = ++turn;
        fetchSet(card);
        Array.prototype.forEach.call(card.querySelectorAll('button[data-show]'), function (o) { o.setAttribute('aria-pressed', String(o === b)); });
        var shown = Array.prototype.filter.call(card.querySelectorAll('[data-layer="' + which + '"] img'), function (img) { return img.offsetWidth; });
        Promise.race([
          Promise.all(shown.map(function (img) { return img.decode().catch(function () {}); })),
          new Promise(function (done) { setTimeout(done, 2500); })
        ]).then(function () { if (mine === turn) showFeature(card, which); });
      });
    });
  });
  document.addEventListener('zoom-show', function (e) {
    var layer = e.target.closest && e.target.closest('[data-layer="set"]'), card = layer && layer.closest('.feat');
    if (card) fetchSet(card);
  });
  document.addEventListener('zoom-reveal', function (e) {
    var layer = e.target.closest && e.target.closest('[data-layer]'), card = layer && layer.closest('.feat');
    if (card) { fetchSet(card); showFeature(card, layer.getAttribute('data-layer')); }
  });

  var phone = document.getElementById('phone');
  var demoToggle = document.querySelector('.demo-toggle');
  var narrow = window.matchMedia('(max-width: 699px)');
  function sizeDemo(expanded) {
    phone.inert = narrow.matches && !expanded;
    demoToggle.setAttribute('aria-expanded', String(expanded));
    demoToggle.textContent = expanded ? 'Shrink demo' : 'Open interactive demo';
  }
  function openDemo() { if (narrow.matches) sizeDemo(true); }
  sizeDemo(location.hash === '#demo');
  narrow.addEventListener('change', function () { sizeDemo(false); });
  demoToggle.addEventListener('click', function () {
    sizeDemo(phone.inert);
    if (!phone.inert) demoToggle.parentElement.scrollIntoView({ block: 'start' });
  });
  document.querySelectorAll('a[href="#demo"]').forEach(function (link) {
    link.addEventListener('click', openDemo);
  });

  /* "Try it" links: bring the phone into view and open the part of the app the text is about. Hidden if the demo did not start. */
  Array.prototype.forEach.call(document.querySelectorAll('[data-demo]'), function (b) {
    if (!K.demoOpen) { b.hidden = true; return; }
    b.addEventListener('click', function (e) {
      e.preventDefault();
      var what = b.getAttribute('data-demo');
      openDemo();
      var box = phone.getBoundingClientRect();
      var off = box.top + box.height / 2 - window.innerHeight / 2;
      /* Open the part once the scroll has ended: moving the focus into the phone mid-scroll would stop it short. */
      var done = false;
      function open() { if (done) return; done = true; window.removeEventListener('scrollend', open); K.demoOpen(what); }
      if (still.matches || Math.abs(off) < 8) { if (still.matches) phone.scrollIntoView({ block: 'center' }); open(); return; }
      window.addEventListener('scrollend', open);
      setTimeout(open, 1200);
      phone.scrollIntoView({ behavior: 'smooth', block: 'center' });
    });
  });
})();
