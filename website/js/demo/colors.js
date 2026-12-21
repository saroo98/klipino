/* The colours of the chips under the search field (core/ChipColor.kt, ui/ChipColorStore.kt). A colour is kept as one
   "#RRGGBB" seed; a chip is never painted in the seed itself but in tones of its hue at fixed brightness for each theme
   and state, so every label reads well whatever was picked. Kept with the rest of the demo, by key: "all", "pinned", or
   "folder:" and the folder's name in lower case. */
window.K = window.K || {};

K.chipColor = (function () {
  var PALETTE = [['red', '#C8443C'], ['orange', '#D9772B'], ['gold', '#D6B23A'], ['green', '#4E9A5B'], ['teal', '#2E9A93'],
    ['blue', '#3D7BD9'], ['purple', '#8A5CC7'], ['pink', '#D35C93'], ['grey', '#808080']];
  var MAX_CHROMA = 0.15;
  /* WCAG luminance, share of the seed's chroma and its cap: unchosen fill, unchosen label, chosen fill, chosen label (null is white). */
  var LIGHT = [[0.80, 0.30, 0.045], [0.055, 0.75, 0.11], [0.115, 1.0, 0.14], null];
  var DARK = [[0.045, 0.45, 0.05], [0.70, 0.35, 0.06], [0.52, 0.75, 0.105], [0.016, 0.30, 0.04]];
  var RAD = Math.PI / 180;

  function valid(value) {
    var v = typeof value === 'string' ? value.trim() : '';
    return /^#[0-9A-Fa-f]{6}$/.test(v) ? v.toUpperCase() : null;
  }
  function name(seed) {
    var s = valid(seed);
    for (var i = 0; s && i < PALETTE.length; i++) if (PALETTE[i][1] === s) return PALETTE[i][0];
    return null;
  }

  function linear(c) { var v = c / 255; return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); }
  /* Kotlin's roundToInt rounds halves up, as Math.round does. */
  function encode(value) {
    var v = Math.min(1, Math.max(0, value));
    return Math.min(255, Math.max(0, Math.round((v <= 0.0031308 ? 12.92 * v : 1.055 * Math.pow(v, 1 / 2.4) - 0.055) * 255)));
  }
  function hex(rgb) {
    return '#' + rgb.map(function (c) { var x = encode(c).toString(16).toUpperCase(); return x.length < 2 ? '0' + x : x; }).join('');
  }
  /** OKLCH lightness, chroma and hue (degrees) of a "#RRGGBB" colour. */
  function lch(seed) {
    var v = parseInt(seed.slice(1), 16);
    var r = linear(v >> 16 & 255), g = linear(v >> 8 & 255), b = linear(v & 255);
    var l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b);
    var m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b);
    var s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b);
    var L = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s;
    var A = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s;
    var B = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s;
    var C = Math.hypot(A, B);
    return [L, C, C < 1e-6 ? 0 : (Math.atan2(B, A) / RAD + 360) % 360];
  }
  /** Linear sRGB of an OKLCH colour; may lie outside 0..1. */
  function lab(L, C, h) {
    var a = C * Math.cos(h * RAD), b = C * Math.sin(h * RAD);
    var l = Math.pow(L + 0.3963377774 * a + 0.2158037573 * b, 3);
    var m = Math.pow(L - 0.1055613458 * a - 0.0638541728 * b, 3);
    var s = Math.pow(L - 0.0894841775 * a - 1.2914855480 * b, 3);
    return [4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
      -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
      -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s];
  }
  function inGamut(rgb) { return rgb.every(function (c) { return c >= -1e-7 && c <= 1 + 1e-7; }); }
  /** [C], or the most of it that a screen can show at [L] and [h]. */
  function fit(L, C, h) {
    if (inGamut(lab(L, C, h))) return C;
    var low = 0, high = C;
    for (var i = 0; i < 24; i++) { var mid = (low + high) / 2; if (inGamut(lab(L, mid, h))) low = mid; else high = mid; }
    return low;
  }
  function luminanceOf(rgb) { return 0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2]; }
  /** The colour of hue [h] and up to chroma [C] whose relative luminance is [target]. */
  function tone(h, C, target) {
    var low = 0, high = 1;
    for (var i = 0; i < 32; i++) {
      var mid = (low + high) / 2;
      if (luminanceOf(lab(mid, fit(mid, C, h), h)) < target) low = mid; else high = mid;
    }
    var L = (low + high) / 2;
    return hex(lab(L, fit(L, C, h), h));
  }

  var cache = {};
  /** The four tones of a seed in one theme: fill and label while not chosen, chosen fill and chosen label. */
  function tones(seed, dark) {
    var s = valid(seed) || '#808080', key = s + (dark ? 'd' : 'l');
    if (cache[key]) return cache[key];
    var c = lch(s);
    var made = (dark ? DARK : LIGHT).map(function (r) { return r ? tone(c[2], Math.min(c[1] * r[1], r[2]), r[0]) : '#FFFFFF'; });
    return (cache[key] = { fill: made[0], label: made[1], chosenFill: made[2], chosenLabel: made[3] });
  }
  /** A custom seed: [hue] in degrees, [intensity] 0 (grey) to 1, at the lightness where that hue can be most vivid. */
  function custom(hue, intensity) {
    var h = ((hue % 360) + 360) % 360, best = 0.45, most = -1;
    for (var i = 0; i <= 9; i++) { var L = 0.45 + i * 0.05, room = fit(L, 0.4, h); if (room > most) { most = room; best = L; } }
    return hex(lab(best, fit(best, Math.min(1, Math.max(0, intensity)) * MAX_CHROMA, h), h));
  }
  function hueAndIntensity(seed) { var c = lch(valid(seed) || '#808080'); return [c[2], Math.min(1, Math.max(0, c[1] / MAX_CHROMA))]; }
  function luminance(hexColour) { var v = parseInt(hexColour.slice(1), 16); return 0.2126 * linear(v >> 16 & 255) + 0.7152 * linear(v >> 8 & 255) + 0.0722 * linear(v & 255); }
  function contrast(a, b) { var x = luminance(a), y = luminance(b); return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05); }

  /* ---------- Kept colours ---------- */

  function S() { return K.store.state; }
  function folderKey(folder) { return 'folder:' + folder.toLowerCase(); }
  function get(key) { var all = S().chipColors; return all ? valid(all[key]) : null; }
  /** Gives the chip of [key] the colour [seed]; null puts its default look back. */
  function set(key, seed) {
    var v = valid(seed), all = S().chipColors || (S().chipColors = {});
    if (v) all[key] = v; else delete all[key];
    K.store.emit('colors');
  }
  /**
   * Keeps the colour chosen while naming [typed] as a new folder: a new folder starts from what was chosen, Default
   * included; typed as the name of a folder that is there, only a colour that was really chosen changes it.
   */
  function named(typed, known, picked) {
    var existing = known.filter(function (f) { return f.toLowerCase() === typed.toLowerCase(); })[0];
    if (!existing || picked) set(folderKey(existing || typed), picked);
  }
  /** What a person reads for [seed]: Default, a palette name or Custom. */
  function label(seed) {
    var v = valid(seed);
    if (!v) return K.s('color_default');
    var n = name(v);
    return K.s(n ? 'color_' + n : 'color_custom');
  }

  /* ---------- Painting: both themes at once, so the page's light and dark switch needs no redraw ---------- */

  /** CSS variables of [seed] in both themes, for an element with the class k-tone; none for the default look. */
  function vars(seed) {
    var v = valid(seed);
    if (!v) return '';
    var l = tones(v, false), d = tones(v, true);
    return '--lf:' + l.fill + ';--ll:' + l.label + ';--lsf:' + l.chosenFill + ';--lsl:' + l.chosenLabel +
      ';--df:' + d.fill + ';--dl:' + d.label + ';--dsf:' + d.chosenFill + ';--dsl:' + d.chosenLabel;
  }
  /** Gives [el] the tones of [seed], or takes them away. */
  function paint(el, seed) {
    var v = vars(seed);
    el.classList.toggle('k-tone', !!v);
    ['--lf', '--ll', '--lsf', '--lsl', '--df', '--dl', '--dsf', '--dsl'].forEach(function (p) { el.style.removeProperty(p); });
    if (v) v.split(';').forEach(function (d) { var i = d.indexOf(':'); el.style.setProperty(d.slice(0, i), d.slice(i + 1)); });
    return el;
  }

  return {
    PALETTE: PALETTE, valid: valid, name: name, tones: tones, custom: custom, hueAndIntensity: hueAndIntensity,
    contrast: contrast, luminance: luminance, folderKey: folderKey, get: get, set: set, named: named, label: label,
    vars: vars, paint: paint
  };
})();

/* The sheet that chooses a chip's colour (ui/ChipColorSheet.kt): Default, nine colours, or one made with a hue and an
   intensity. A choice shows at once, on the chips behind the sheet as well, and stays however the sheet is closed. */
K.colorSheet = (function () {
  var C = K.chipColor, current = null;

  /** The tones of the custom sweep and of the slider tracks, as one gradient per theme. */
  function gradient(seeds, conic) {
    function line(dark) {
      var stops = seeds.map(function (s) { return C.tones(s, dark).chosenFill; }).join(', ');
      return conic ? 'conic-gradient(from 90deg, ' + stops + ')' : 'linear-gradient(90deg, ' + stops + ')';
    }
    return { light: line(false), dark: line(true) };
  }
  function setGradient(el, g) { el.style.setProperty('--lg', g.light); el.style.setProperty('--dg', g.dark); }
  function ring(at) { var out = []; for (var i = 0; i < 13; i++) out.push(at(i * 30)); return out; }

  /**
   * [label] is the chip's name, in the title and on the preview of a custom colour; [title] replaces the title.
   * [changed] gets every choice at once; null is Default.
   */
  function open(label, seed, title, changed) {
    if (current) return current;
    var h = K.h, ui = K.ui;
    var chosen = C.valid(seed);
    var custom = chosen && !C.name(chosen) ? chosen : null;
    var heading = title || K.s('chip_color_title', label);
    var cells = [];
    current = ui.sheet(heading, function (box, close, foot) {
      var grid = h('div', { class: 'k-swatches', role: 'radiogroup', 'aria-label': heading });
      var caption = h('p', { class: 'k-swatch-caption', 'aria-hidden': 'true' });
      var panel = h('div', { class: 'k-custom', hidden: true });
      var customCell, inner, hue, intensity, plain, strong;

      function refresh() {
        cells.forEach(function (c) {
          var on = c.isChosen();
          c.el.setAttribute('aria-checked', on ? 'true' : 'false');
          c.el.tabIndex = on ? 0 : -1;
        });
        caption.textContent = C.label(chosen);
      }
      function choose(value) { chosen = value; refresh(); changed(value); }
      function swatch(name, isChosen, pick, cls) {
        var b = h('button', { type: 'button', role: 'radio', class: 'k-swatch' + (cls ? ' ' + cls : ''), 'aria-label': name },
          h('span', { class: 'k-swatch-dot' }), h('span', { class: 'k-swatch-check' }, K.icon('check', 20)));
        b.addEventListener('click', pick);
        cells.push({ el: b, isChosen: isChosen });
        grid.appendChild(b);
        return b;
      }
      swatch(K.s('color_default'), function () { return chosen == null; }, function () { choose(null); panel.hidden = true; }, 'k-swatch-default');
      C.PALETTE.forEach(function (p) {
        var b = swatch(C.label(p[1]), function () { return chosen === p[1]; }, function () { choose(p[1]); panel.hidden = true; });
        C.paint(b, p[1]);
      });
      customCell = swatch(K.s('color_custom'), function () { return chosen != null && chosen === custom; }, showCustom, 'k-swatch-custom');
      inner = h('span', { class: 'k-swatch-inner' });
      customCell.insertBefore(inner, customCell.lastChild);
      setGradient(customCell, gradient(ring(function (d) { return C.custom(d, 0.8); }), true));

      /* Rows of equal length: 6 and 5 on a phone held upright, 4, 4 and 3 on a narrow one. */
      var screen = K.app.layer().clientWidth || 360;
      var room = (screen > 600 ? Math.min(600, screen - 32) : screen) - 40;
      var per = Math.max(4, Math.floor(room / 52)), rows = Math.ceil(cells.length / per), columns = Math.ceil(cells.length / rows);
      grid.style.gridTemplateColumns = 'repeat(' + columns + ', minmax(0, 1fr))';
      /* Arrow keys move between the swatches as they are laid out; Enter or Space chooses. */
      grid.addEventListener('keydown', function (e) {
        var all = cells.map(function (c) { return c.el; }), at = all.indexOf(document.activeElement);
        if (at < 0) return;
        var to = { ArrowLeft: at - 1, ArrowRight: at + 1, ArrowUp: at - columns, ArrowDown: at + columns, Home: 0, End: all.length - 1 }[e.key];
        if (to == null) return;
        e.preventDefault();
        to = Math.max(0, Math.min(all.length - 1, to));
        all.forEach(function (b, k) { b.tabIndex = k === to ? 0 : -1; });
        all[to].focus();
      });
      box.appendChild(grid);
      box.appendChild(caption);

      /* The custom colour: how its chip looks unchosen and chosen, over a hue and an intensity slider. */
      plain = h('span', { class: 'k-preview-chip', text: label });
      strong = h('span', { class: 'k-preview-chip k-on', text: label });
      panel.appendChild(h('div', { class: 'k-previews', 'aria-hidden': 'true' }, plain, strong));
      function slider(name, max) {
        panel.appendChild(h('p', { class: 'k-range-label', text: K.s(name), 'aria-hidden': 'true' }));
        var input = h('input', { type: 'range', class: 'k-range', min: 0, max: max, step: 1, 'aria-label': K.s(name) });
        var track = h('span', { class: 'k-range-track k-tone', 'aria-hidden': 'true' });
        panel.appendChild(h('div', { class: 'k-range-wrap' }, track, input));
        input.track = track;
        return input;
      }
      hue = slider('color_hue', 359);
      intensity = slider('color_intensity', 100);
      function paintCustom() {
        if (!custom) return;
        C.paint(panel, custom);
        C.paint(customCell, custom);
        customCell.classList.add('k-has-inner');
        var hv = Number(hue.value), c = Number(intensity.value) / 100;
        setGradient(hue.track, gradient(ring(function (d) { return C.custom(d, c); })));
        setGradient(intensity.track, gradient([C.custom(hv, 0), C.custom(hv, 1)]));
        intensity.setAttribute('aria-valuetext', intensity.value + '%');
      }
      function follow() {
        custom = C.custom(Number(hue.value), Number(intensity.value) / 100);
        paintCustom(); choose(custom);
      }
      hue.addEventListener('input', follow);
      intensity.addEventListener('input', follow);
      function sliders() {
        var hi = C.hueAndIntensity(custom);
        hue.value = Math.min(359, Math.max(0, Math.floor(hi[0])));
        intensity.value = Math.min(100, Math.max(0, Math.floor(hi[1] * 100)));
      }
      function showCustom() {
        /* Starts from the hue of the colour the chip has, or a calm blue. */
        if (!custom) custom = C.custom(chosen ? C.hueAndIntensity(chosen)[0] : 230, 0.7);
        sliders();
        panel.hidden = false; paintCustom(); choose(custom);
      }
      box.appendChild(panel);
      if (chosen != null && chosen === custom) { sliders(); panel.hidden = false; paintCustom(); }
      refresh();
      foot.appendChild(ui.button(K.s('done'), { block: true, onClick: function () { close(); } }));
    }, { cls: 'k-color-sheet', onClose: function () { current = null; } });
    return current;
  }

  /**
   * A row that names the colour a new folder gets and opens this sheet, for where a folder is named. [nameOf] gives
   * what the folder is called so far. Returns the row and what was chosen; null is Default.
   */
  function row(nameOf) {
    var h = K.h, picked = null;
    var value = h('span', { class: 'k-folder-value' });
    var dot = h('span', { class: 'k-color-dot', 'aria-hidden': 'true' });
    var b = h('button', { type: 'button', class: 'k-folder-row k-color-row' },
      h('span', { text: K.s('folder_color') }), value, dot, h('span', { class: 'k-chev' }, K.icon('chevron', 22)));
    function shown() {
      value.textContent = C.label(picked);
      C.paint(dot, picked);
      b.setAttribute('aria-label', K.s('folder_color') + '. ' + value.textContent);
    }
    b.addEventListener('click', function () {
      var folder = nameOf();
      open(folder || K.s('note_folder'), picked, folder ? null : K.s('folder_color'), function (seed) { picked = seed; shown(); });
    });
    shown();
    return { el: b, picked: function () { return picked; } };
  }

  return { open: open, row: row };
})();
