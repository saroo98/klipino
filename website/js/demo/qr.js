/* QR code encoder: a line-for-line port of the app's own encoder (core/QrCode.kt).
   UTF-8 bytes in byte mode, correction level M when the text fits at it and L otherwise,
   always the smallest of the 40 versions that holds the text. */
window.K = window.K || {};

K.qr = (function () {
  var M = 0, L = 1;
  var EC_PER_BLOCK = [
    [10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26,
      26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28],
    [7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28,
      28, 28, 30, 30, 26, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30]
  ];
  var BLOCKS = [
    [1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16,
      17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49],
    [1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8,
      8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 24, 25]
  ];

  function utf8(text) { return Array.from(new TextEncoder().encode(text)); }

  function alignmentCentres(version) {
    if (version === 1) return [];
    var count = Math.floor(version / 7) + 2;
    var last = 4 * version + 10;
    var step = version === 32 ? 26 : Math.floor((last - 6 + 2 * count - 3) / (2 * count - 2)) * 2;
    var out = [];
    for (var i = 0; i < count; i++) out.push(i === 0 ? 6 : last - (count - 1 - i) * step);
    return out;
  }

  function freeModules(version) {
    var size = 17 + 4 * version;
    var centres = version === 1 ? 0 : Math.floor(version / 7) + 2;
    var free = size * size;
    free -= 3 * 64;
    free -= 2 * (size - 16);
    free -= 31;
    if (centres > 0) free -= 25 * (centres * centres - 3) - 10 * (centres - 2);
    if (version >= 7) free -= 36;
    return free;
  }

  function dataCodewordCount(version, level) {
    return Math.floor(freeModules(version) / 8) - EC_PER_BLOCK[level][version - 1] * BLOCKS[level][version - 1];
  }

  function textCapacity(version, level) {
    return dataCodewordCount(version, level) - (version < 10 ? 2 : 3);
  }

  function dataCodewords(bytes, version, level) {
    var out = new Array(dataCodewordCount(version, level)).fill(0);
    var bit = 0;
    function put(value, count) {
      for (var i = count - 1; i >= 0; i--) {
        var one = (value >> i) & 1;
        out[bit >> 3] |= one << (7 - (bit & 7));
        bit++;
      }
    }
    put(4, 4);
    put(bytes.length, version < 10 ? 8 : 16);
    bytes.forEach(function (b) { put(b & 0xFF, 8); });
    put(0, 4);
    var pad = 0xEC;
    for (var i = bit >> 3; i < out.length; i++) { out[i] = pad; pad ^= 0xFD; }
    return out;
  }

  function multiply(a, b) {
    var x = a, y = b, product = 0;
    while (y !== 0) {
      if (y & 1) product ^= x;
      x <<= 1;
      if (x > 255) x ^= 0x11D;
      y >>= 1;
    }
    return product;
  }

  function generator(count) {
    var g = new Array(count).fill(0);
    g[count - 1] = 1;
    var root = 1;
    for (var r = 0; r < count; r++) {
      for (var i = 0; i < count; i++) g[i] = multiply(g[i], root) ^ (i + 1 < count ? g[i + 1] : 0);
      root = multiply(root, 2);
    }
    return g;
  }

  function errorCorrection(data, from, to, g) {
    var rest = new Array(g.length).fill(0);
    for (var k = from; k < to; k++) {
      var factor = (data[k] & 0xFF) ^ rest[0];
      for (var i = 0; i < rest.length; i++) rest[i] = (i + 1 < rest.length ? rest[i + 1] : 0) ^ multiply(g[i], factor);
    }
    return rest;
  }

  function codewords(bytes, version, level) {
    var data = dataCodewords(bytes, version, level);
    var blocks = BLOCKS[level][version - 1];
    var ecCount = EC_PER_BLOCK[level][version - 1];
    var shortLength = Math.floor(data.length / blocks);
    var shortBlocks = blocks - data.length % blocks;
    var g = generator(ecCount);
    var out = new Array(data.length + blocks * ecCount).fill(0);
    var start = 0;
    for (var block = 0; block < blocks; block++) {
      var length = block < shortBlocks ? shortLength : shortLength + 1;
      for (var i = 0; i < length; i++) {
        var absent = i === shortLength ? shortBlocks : 0;
        out[i * blocks + block - absent] = data[start + i];
      }
      var ec = errorCorrection(data, start, start + length, g);
      for (var j = 0; j < ecCount; j++) out[data.length + j * blocks + block] = ec[j];
      start += length;
    }
    return out;
  }

  function drawPatterns(dark, fixed, version) {
    var size = 17 + 4 * version;
    function set(x, y, on) { dark[y * size + x] = on; fixed[y * size + x] = true; }
    [[3, 3], [size - 4, 3], [3, size - 4]].forEach(function (c) {
      for (var dy = -4; dy <= 4; dy++) for (var dx = -4; dx <= 4; dx++) {
        var x = c[0] + dx, y = c[1] + dy;
        var ring = Math.max(Math.abs(dx), Math.abs(dy));
        if (x >= 0 && x < size && y >= 0 && y < size) set(x, y, ring !== 2 && ring !== 4);
      }
    });
    var centres = alignmentCentres(version);
    centres.forEach(function (cx) {
      centres.forEach(function (cy) {
        if (fixed[cy * size + cx]) return;
        for (var dy = -2; dy <= 2; dy++) for (var dx = -2; dx <= 2; dx++) set(cx + dx, cy + dy, Math.max(Math.abs(dx), Math.abs(dy)) !== 1);
      });
    });
    for (var i = 8; i < size - 8; i++) { set(i, 6, i % 2 === 0); set(6, i, i % 2 === 0); }
    for (i = 0; i <= 8; i++) { fixed[8 * size + i] = true; fixed[i * size + 8] = true; }
    for (i = 1; i <= 8; i++) { fixed[8 * size + size - i] = true; fixed[(size - i) * size + 8] = true; }
    if (version >= 7) for (i = 0; i < 18; i++) {
      fixed[Math.floor(i / 3) * size + size - 11 + i % 3] = true;
      fixed[(size - 11 + i % 3) * size + Math.floor(i / 3)] = true;
    }
  }

  function drawData(dark, fixed, size, words) {
    var bit = 0, up = true, right = size - 1;
    while (right > 0) {
      if (right === 6) right--;
      for (var step = 0; step < size; step++) {
        var y = up ? size - 1 - step : step;
        for (var x = right; x >= right - 1; x--) {
          if (fixed[y * size + x]) continue;
          var byte = bit < words.length * 8 ? words[bit >> 3] : 0;
          dark[y * size + x] = ((byte >> (7 - (bit & 7))) & 1) !== 0;
          bit++;
        }
      }
      up = !up;
      right -= 2;
    }
  }

  function masked(dark, fixed, size, mask) {
    var out = dark.slice();
    for (var y = 0; y < size; y++) for (var x = 0; x < size; x++) {
      var flip;
      switch (mask) {
        case 0: flip = (x + y) % 2 === 0; break;
        case 1: flip = y % 2 === 0; break;
        case 2: flip = x % 3 === 0; break;
        case 3: flip = (x + y) % 3 === 0; break;
        case 4: flip = (Math.floor(x / 3) + Math.floor(y / 2)) % 2 === 0; break;
        case 5: flip = x * y % 2 + x * y % 3 === 0; break;
        case 6: flip = (x * y % 2 + x * y % 3) % 2 === 0; break;
        default: flip = ((x + y) % 2 + x * y % 3) % 2 === 0;
      }
      if (flip && !fixed[y * size + x]) out[y * size + x] = !out[y * size + x];
    }
    return out;
  }

  function withCheckBits(value, count, polynomial) {
    var rest = value;
    for (var i = 0; i < count; i++) rest = (rest << 1) ^ ((rest >> (count - 1)) * polynomial);
    return (value << count) | rest;
  }

  function drawInfo(m, version, level, mask) {
    var size = 17 + 4 * version;
    var format = withCheckBits((level << 3) | mask, 10, 0x537) ^ 0x5412;
    for (var i = 0; i < 15; i++) {
      var on = ((format >> i) & 1) !== 0;
      if (i < 8) {
        m[(i < 6 ? i : i + 1) * size + 8] = on;
        m[8 * size + size - 1 - i] = on;
      } else {
        m[8 * size + (i < 9 ? 15 - i : 14 - i)] = on;
        m[(size - 15 + i) * size + 8] = on;
      }
    }
    m[(size - 8) * size + 8] = true;
    if (version < 7) return;
    var bits = withCheckBits(version, 12, 0x1F25);
    for (i = 0; i < 18; i++) {
      var v = ((bits >> i) & 1) !== 0;
      m[Math.floor(i / 3) * size + size - 11 + i % 3] = v;
      m[(size - 11 + i % 3) * size + Math.floor(i / 3)] = v;
    }
  }

  function linePenalty(m, size, start, step) {
    var total = 0, run = 0, previous = false, window = 0;
    for (var k = 0; k < size + 4; k++) {
      var on = k < size && m[start + k * step];
      if (k < size) {
        run = (k > 0 && on === previous) ? run + 1 : 1;
        if (run === 5) total += 3; else if (run > 5) total++;
        previous = on;
      }
      window = ((window << 1) | (on ? 1 : 0)) & 0x7FFF;
      if (((window >> 4) & 0x7F) === 0x5D && ((window >> 11) === 0 || (window & 0xF) === 0)) total += 40;
    }
    return total;
  }

  function penalty(m, size) {
    var total = 0, darkCount = 0;
    for (var i = 0; i < size; i++) total += linePenalty(m, size, i * size, 1) + linePenalty(m, size, i, size);
    for (var y = 0; y < size; y++) for (var x = 0; x < size; x++) {
      var at = y * size + x, on = m[at];
      if (on) darkCount++;
      if (x + 1 < size && y + 1 < size && on === m[at + 1] && on === m[at + size] && on === m[at + size + 1]) total += 3;
    }
    return total + Math.floor(Math.floor(Math.abs(2 * darkCount - size * size) * 10 / (size * size)) * 10);
  }

  function build(bytes, version, level) {
    var size = 17 + 4 * version;
    var dark = new Array(size * size).fill(false);
    var fixed = new Array(size * size).fill(false);
    drawPatterns(dark, fixed, version);
    drawData(dark, fixed, size, codewords(bytes, version, level));
    var best = dark, bestMask = 0, lowest = Infinity;
    for (var mask = 0; mask <= 7; mask++) {
      var trial = masked(dark, fixed, size, mask);
      var score = penalty(trial, size);
      if (score < lowest) { best = trial; bestMask = mask; lowest = score; }
    }
    drawInfo(best, version, level, bestMask);
    return { size: size, dark: best };
  }

  /** The code for [text], or null when it is empty or does not fit. */
  function encode(text) {
    var bytes = utf8(text);
    if (!bytes.length) return null;
    var levels = [M, L];
    for (var l = 0; l < levels.length; l++) for (var version = 1; version <= 40; version++)
      if (bytes.length <= textCapacity(version, levels[l])) return build(bytes, version, levels[l]);
    return null;
  }

  /** The code as an SVG element: black on white with a 4-module quiet zone, as the app draws it. */
  function svg(text, label) {
    var code = encode(text);
    if (!code) return null;
    var n = code.size, q = 4, d = '';
    for (var y = 0; y < n; y++) for (var x = 0; x < n; x++) if (code.dark[y * n + x]) d += 'M' + (x + q) + ' ' + (y + q) + 'h1v1h-1z';
    var el = document.createElementNS(K.svgNS, 'svg');
    el.setAttribute('viewBox', '0 0 ' + (n + 2 * q) + ' ' + (n + 2 * q));
    el.setAttribute('shape-rendering', 'crispEdges');
    el.setAttribute('role', 'img');
    el.setAttribute('aria-label', label || 'QR code');
    var bg = document.createElementNS(K.svgNS, 'rect');
    bg.setAttribute('width', n + 2 * q); bg.setAttribute('height', n + 2 * q); bg.setAttribute('fill', '#FFFFFF');
    var p = document.createElementNS(K.svgNS, 'path');
    p.setAttribute('d', d); p.setAttribute('fill', '#000000');
    el.appendChild(bg); el.appendChild(p);
    return el;
  }

  return { encode: encode, svg: svg, bytes: function (t) { return utf8(t).length; } };
})();
