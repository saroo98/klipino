/* Touch, mouse and keyboard gestures of the list (ui/GestureList.kt, ChipReorder.kt): tap, hold, swipe left past half
   to delete, hold and drag to move, hold a folder chip to put the folders in order, and hold any chip for its colour. */
window.K = window.K || {};

K.gestures = (function () {
  var HOLD = 500, SLOP = 8, EDGE = 72;

  function reduced() { return K.app.reducedMotion(); }
  /**
   * The click that ends a hold, a swipe or a drag is not a tap. It is dropped wherever it lands: what the hold opened, or
   * the list drawn again, may be under the finger by then.
   */
  var swallow = null;
  function swallowNextClick() {
    if (!swallow) {
      swallow = { stop: function (e) { e.stopPropagation(); e.preventDefault(); stopSwallowing(); } };
      document.addEventListener('click', swallow.stop, true);
    }
    clearTimeout(swallow.timer);
    swallow.timer = setTimeout(stopSwallowing, 400);
  }
  function stopSwallowing() {
    if (!swallow) return;
    clearTimeout(swallow.timer);
    document.removeEventListener('click', swallow.stop, true);
    swallow = null;
  }

  /* A fresh tap must never be consumed by the previous gesture. */
  document.addEventListener('pointerdown', stopSwallowing, true);

  /** Tap, and hold for 500 ms; Space also holds. Used for thumbnails. */
  function press(el, onTap, onHold) {
    var timer = 0, held = false, start = null;
    el.addEventListener('pointerdown', function (e) {
      if (e.button !== 0 || el.disabled) return;
      held = false; start = { x: e.clientX, y: e.clientY };
      timer = setTimeout(function () { held = true; swallowNextClick(); onHold(); }, HOLD);
    });
    el.addEventListener('pointermove', function (e) {
      if (start && Math.hypot(e.clientX - start.x, e.clientY - start.y) > SLOP) { clearTimeout(timer); start = null; }
    });
    ['pointerup', 'pointercancel', 'pointerleave'].forEach(function (t) { el.addEventListener(t, function () { clearTimeout(timer); start = null; }); });
    el.addEventListener('pointerup', function () { if (held) { held = false; swallowNextClick(); } });
    el.addEventListener('click', function () { if (!held) onTap(); held = false; });
    el.addEventListener('contextmenu', function (e) { e.preventDefault(); });
    el.addEventListener('keydown', function (e) { if (e.key === ' ') { e.preventDefault(); onHold(); } });
  }

  /** The rows of the main list. [api] says what each gesture does and whether it is allowed now. */
  function list(ul, api) {
    var g = null;

    ul.addEventListener('contextmenu', function (e) { if (e.target.closest('.k-row')) e.preventDefault(); });
    ul.addEventListener('touchmove', function (e) { if (g && (g.mode === 'drag' || g.mode === 'swipe' || g.held)) e.preventDefault(); }, { passive: false });

    ul.addEventListener('pointerdown', function (e) {
      if (e.button !== 0 || g) return;
      var li = e.target.closest('.k-row');
      if (!li) return;
      g = { li: li, id: Number(li.dataset.id), x: e.clientX, y: e.clientY, pid: e.pointerId, mode: null, held: false, scroll0: api.scroller().scrollTop };
      g.timer = setTimeout(function () {
        if (!g || g.mode) return;
        g.held = true;
        g.movable = api.canMove(g.id);
        /* Selection redraws the rows. Keep this pointer on their stable parent. */
        try { ul.setPointerCapture(g.pid); } catch (err) { /* already released */ }
        /* Touch events still go to the original element after the list redraws. */
        li.addEventListener('touchmove', lockDrag, { passive: false });
        api.hold(g.id);
      }, HOLD);
    });

    ul.addEventListener('pointermove', function (e) {
      if (!g || e.pointerId !== g.pid) return;
      var dx = e.clientX - g.x, dy = e.clientY - g.y;
      if (!g.mode) {
        var dist = Math.hypot(dx, dy);
        if (g.held && dist > SLOP) {
          if (g.movable && api.canMove(g.id)) beginDrag(e);
          return;
        }
        if (!g.held && Math.abs(dx) > SLOP && dx < 0 && Math.abs(dx) > 2 * Math.abs(dy) && api.canDelete()) {
          g.mode = 'swipe';
          clearTimeout(g.timer);
          try { g.li.setPointerCapture(e.pointerId); } catch (err) { /* already released */ }
          g.li.classList.add('k-swiping');
        } else if (dist > SLOP && !g.held) {
          // A drag that does not delete should never turn into a tap on release.
          clearTimeout(g.timer);
          g.mode = 'scroll';
          try { ul.setPointerCapture(g.pid); } catch (err) { /* already released */ }
          return;
        }
      }
      if (g.mode === 'swipe') swipeTo(Math.min(0, dx));
      if (g.mode === 'drag') dragTo(e.clientY);
    });

    function lockDrag(e) { if (g && g.held && e.cancelable) e.preventDefault(); }
    function end(e, cancelled) {
      if (!g || (e && e.pointerId !== g.pid)) return;
      clearTimeout(g.timer);
      var mode = g.mode, cur = g;
      if (mode === 'swipe') {
        swallowNextClick();
        var past = !cancelled && cur.dx <= -cur.li.offsetWidth / 2;
        if (past) slideOut(cur.li, function () { api.remove(cur.id); });
        else snapBack(cur.li);
      } else if (mode === 'drag') {
        swallowNextClick();
        drop(cancelled);
      } else if ((cur.held || mode === 'scroll') && !cancelled) swallowNextClick();
      g = null;
    }
    function cancel() {
      if (!g) return;
      clearTimeout(g.timer);
      g = null;
    }
    ul.addEventListener('pointerup', function (e) { end(e, false); });
    ul.addEventListener('pointercancel', function (e) { end(e, true); });
    ul.addEventListener('pointerleave', function (e) {
      if (g && !g.held && !g.mode && g.pid === e.pointerId) cancel();
    });

    /* Swipe: a red strip grows under the row; past half it is full red with the bin and "Delete". */
    function swipeTo(dx) {
      g.dx = dx;
      var main = g.li.querySelector('.k-row-main');
      main.style.transform = 'translateX(' + dx + 'px)';
      g.li.classList.toggle('k-past', dx <= -g.li.offsetWidth / 2);
    }
    function snapBack(li) {
      var main = li.querySelector('.k-row-main');
      main.style.transition = reduced() ? 'none' : 'transform 150ms var(--ease-std)';
      main.style.transform = '';
      setTimeout(function () { main.style.transition = ''; li.classList.remove('k-swiping', 'k-past'); }, 160);
    }
    function slideOut(li, done) {
      var main = li.querySelector('.k-row-main');
      if (reduced()) { done(); return; }
      main.style.transition = 'transform 150ms var(--ease-in)';
      main.style.transform = 'translateX(-100%)';
      setTimeout(function () {
        li.style.height = li.offsetHeight + 'px';
        li.offsetHeight;
        li.style.transition = 'height 150ms var(--ease-std)';
        li.style.height = '0px';
        setTimeout(done, 150);
      }, 150);
    }

    /* Drag: the row lifts onto a card, trades places when it covers 60% of a neighbour, the list scrolls near its edges. */
    function beginDrag(e) {
      api.beginMove();
      g.li = ul.querySelector('.k-row[data-id="' + g.id + '"]');
      if (!g.li) { cancel(); return; }
      g.mode = 'drag';
      var items = Array.prototype.slice.call(ul.children);
      g.items = items.map(function (li) { return { li: li, top: li.offsetTop, h: li.offsetHeight }; });
      g.index = items.indexOf(g.li);
      g.target = g.index;
      g.li.classList.add('k-lifted');
      ul.classList.add('k-dragging');
      g.lastY = e.clientY;
      g.raf = requestAnimationFrame(autoScroll);
    }
    function dragTo(clientY) {
      g.lastY = clientY;
      var sc = api.scroller();
      var dy = clientY - g.y + (sc.scrollTop - g.scroll0);
      var me = g.items[g.index];
      g.li.style.transform = 'translateY(' + dy + 'px)';
      var top = me.top + dy, bottom = top + me.h, t = g.index;
      for (var k = g.index + 1; k < g.items.length; k++) if (bottom > g.items[k].top + 0.6 * g.items[k].h) t = k;
      for (k = g.index - 1; k >= 0; k--) if (top < g.items[k].top + 0.4 * g.items[k].h) t = k;
      g.target = t;
      g.items.forEach(function (it, k) {
        if (k === g.index) return;
        var shift = 0;
        if (t > g.index && k > g.index && k <= t) shift = -me.h;
        if (t < g.index && k < g.index && k >= t) shift = me.h;
        it.li.style.transform = shift ? 'translateY(' + shift + 'px)' : '';
      });
    }
    function autoScroll() {
      if (!g || g.mode !== 'drag') return;
      var sc = api.scroller(), r = sc.getBoundingClientRect();
      var speed = 0;
      if (g.lastY < r.top + EDGE) speed = -Math.ceil((r.top + EDGE - g.lastY) / 8);
      else if (g.lastY > r.bottom - EDGE) speed = Math.ceil((g.lastY - (r.bottom - EDGE)) / 8);
      if (speed) { sc.scrollTop += speed; dragTo(g.lastY); }
      g.raf = requestAnimationFrame(autoScroll);
    }
    function drop(cancelled) {
      cancelAnimationFrame(g.raf);
      var from = g.index, to = g.target, items = g.items, id = g.id;
      ul.classList.remove('k-dragging');
      items.forEach(function (it) { it.li.style.transform = ''; it.li.classList.remove('k-lifted'); });
      if (!cancelled && to !== from) api.move(id, Number(items[to].li.dataset.id));
    }

    /* Keyboard: Enter copies, Space selects, Delete removes (with Undo), Alt+arrows move, arrows go between rows, V views. */
    ul.addEventListener('keydown', function (e) {
      var btn = e.target.closest('.k-row-copy');
      if (!btn) return;
      var li = btn.closest('.k-row'), id = Number(li.dataset.id);
      if (e.key === ' ') { e.preventDefault(); api.hold(id); return; }
      if (e.key === 'Delete' || e.key === 'Backspace') {
        e.preventDefault();
        if (api.canDelete()) slideOut(li, function () { api.remove(id); });
        else if (!K.store.connected()) K.ui.notice(K.s('connect_mutation'));
        return;
      }
      if ((e.key === 'ArrowUp' || e.key === 'ArrowDown') && e.altKey) { e.preventDefault(); api.moveBy(id, e.key === 'ArrowUp' ? -1 : 1); return; }
      if (e.key === 'ArrowUp' || e.key === 'ArrowDown') {
        e.preventDefault();
        var next = e.key === 'ArrowUp' ? li.previousElementSibling : li.nextElementSibling;
        if (next) next.querySelector('.k-row-copy').focus();
        return;
      }
      if (e.key === 'v' || e.key === 'V') { e.preventDefault(); api.view(id); }
    });
    ul.addEventListener('click', function (e) {
      var btn = e.target.closest('.k-row-copy');
      if (btn) api.tap(Number(btn.closest('.k-row').dataset.id));
    });
  }

  /**
   * The keyboard's and the mouse's way to hold a chip: the menu key, Shift+F10 or a right click. A touch that is already
   * holding the chip ([pressed]) is left to the hold itself, as a phone's browser also sends its long press as a menu.
   */
  function menuHold(chip, onHold, pressed) {
    chip.addEventListener('contextmenu', function (e) { e.preventDefault(); if (!pressed()) onHold(); });
    chip.addEventListener('keydown', function (e) {
      if (e.key === 'ContextMenu' || (e.shiftKey && e.key === 'F10')) { e.preventDefault(); onHold(); }
    });
  }

  /** A chip that is held for 500 ms without moving opens its colour ([onHold]); the tap stays its own click. */
  function hold(chip, onHold) {
    var s = null;
    chip.addEventListener('pointerdown', function (e) {
      if (e.button !== 0) return;
      s = { x: e.clientX, y: e.clientY, pid: e.pointerId, fired: false };
      var mine = s;
      s.timer = setTimeout(function () { if (s !== mine) return; s.fired = true; swallowNextClick(); onHold(); }, HOLD);
    });
    chip.addEventListener('pointermove', function (e) {
      if (s && !s.fired && e.pointerId === s.pid && Math.hypot(e.clientX - s.x, e.clientY - s.y) > SLOP) { clearTimeout(s.timer); s = null; }
    });
    function end(e) {
      if (!s || e.pointerId !== s.pid) return;
      clearTimeout(s.timer);
      if (s.fired) swallowNextClick();
      s = null;
    }
    chip.addEventListener('pointerup', end);
    chip.addEventListener('pointercancel', end);
    chip.addEventListener('pointerleave', function (e) { if (s && !s.fired && e.pointerId === s.pid) { clearTimeout(s.timer); s = null; } });
    menuHold(chip, onHold, function () { return !!s; });
  }

  /**
   * Folder chips: hold one and drag it sideways to a new place; Alt+Left/Right does the same from the keyboard.
   * Held and let go without a move, a chip does [onHold] with its place, as the other chips do when held.
   */
  function chips(folderChips, order, save, onHold) {
    folderChips.forEach(function (chip, index) {
      var s = null;
      menuHold(chip, function () { onHold(index); }, function () { return !!s; });
      chip.addEventListener('pointerdown', function (e) {
        if (e.button !== 0 || s) return;
        s = { x: e.clientX, y: e.clientY, pid: e.pointerId, held: false, mode: null };
        s.timer = setTimeout(function () {
          if (!s) return;
          s.held = true;
          chip.classList.add('k-held');
          try { chip.setPointerCapture(s.pid); } catch (err) { /* released */ }
        }, HOLD);
      });
      chip.addEventListener('touchmove', function (e) { if (s && s.held && e.cancelable) e.preventDefault(); }, { passive: false });
      chip.addEventListener('pointerleave', function (e) { if (s && !s.held && s.pid === e.pointerId) end(e); });
      chip.addEventListener('pointermove', function (e) {
        if (!s || e.pointerId !== s.pid) return;
        var dx = e.clientX - s.x;
        if (!s.mode) {
          if (s.held && Math.abs(dx) > SLOP) {
            s.mode = 'drag';
            s.rects = folderChips.map(function (c) { return { left: c.offsetLeft, w: c.offsetWidth }; });
            chip.classList.add('k-lifted');
          } else if (!s.held && Math.hypot(dx, e.clientY - s.y) > SLOP) { clearTimeout(s.timer); s = null; return; }
          else return;
        }
        /* As in ChipReorder.place, stay between the end chips and exchange at each neighbour's midpoint. */
        var me = s.rects[index], last = s.rects[s.rects.length - 1], t = index;
        dx = Math.max(s.rects[0].left - me.left, Math.min(dx, last.left + last.w - me.left - me.w));
        chip.style.transform = 'translateX(' + dx + 'px)';
        while (t + 1 < s.rects.length && me.left + dx + me.w > s.rects[t + 1].left + s.rects[t + 1].w / 2) t++;
        if (t === index) while (t > 0 && me.left + dx < s.rects[t - 1].left + s.rects[t - 1].w / 2) t--;
        s.target = t;
        folderChips.forEach(function (c, k) {
          if (k === index) return;
          var shift = (t > index && k > index && k <= t) ? -(me.w + 8) : (t < index && k < index && k >= t) ? me.w + 8 : 0;
          c.style.transform = shift ? 'translateX(' + shift + 'px)' : '';
        });
      });
      function end(e) {
        if (!s || e.pointerId !== s.pid) return;
        clearTimeout(s.timer);
        chip.classList.remove('k-held', 'k-lifted');
        if (s.mode === 'drag') {
          swallowNextClick();
          folderChips.forEach(function (c) { c.style.transform = ''; });
          if (e.type === 'pointerup' && s.target != null && s.target !== index) {
            var next = order.slice(); var moved = next.splice(index, 1)[0]; next.splice(s.target, 0, moved);
            save(next);
          }
          s = null;
        } else if (s.held) {
          swallowNextClick();
          s = null;
          /* Let go, not taken over by a scroll: the chip's colour opens. */
          if (e.type === 'pointerup') onHold(index);
        } else s = null;
      }
      chip.addEventListener('pointerup', end);
      chip.addEventListener('pointercancel', end);
      chip.addEventListener('keydown', function (e) {
        if (!e.altKey || (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight')) return;
        e.preventDefault(); e.stopPropagation();
        var to = index + (e.key === 'ArrowLeft' ? -1 : 1);
        if (to < 0 || to >= order.length) return;
        var next = order.slice(); var moved = next.splice(index, 1)[0]; next.splice(to, 0, moved);
        save(next);
        K.phone.announce(K.s('folder_moved_place', moved, to + 1, order.length));
        setTimeout(function () {
          var again = document.querySelector('.k-chip[data-folder="' + CSS.escape(moved) + '"]');
          if (again) again.focus();
        }, 0);
      });
    });
  }

  /** Arrow keys between the chips of a radio group, choosing as they go. */
  function roving(group) {
    group.addEventListener('keydown', function (e) {
      if (e.altKey || (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight')) return;
      var all = Array.prototype.slice.call(group.querySelectorAll('[role="radio"]'));
      var at = all.indexOf(document.activeElement);
      if (at < 0) return;
      e.preventDefault();
      var next = all[(at + (e.key === 'ArrowLeft' ? -1 : 1) + all.length) % all.length];
      next.click();
    });
  }

  return { press: press, list: list, hold: hold, chips: chips, roving: roving };
})();
