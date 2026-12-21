/* Text rules of the app, ported from core/TextParts.kt, core/TextCleanup.kt, core/TextJoin.kt and SearchPreview.kt. */
window.K = window.K || {};

K.text = (function () {
  var W = 'A-Za-z0-9_', D = '0-9';
  var link = new RegExp('(?<![' + W + '])(?:https?://|www\\.)[^\\s<>"\'`，。！？；：、（）【】「」《》]+', 'gi');
  var email = /(?<![A-Za-z0-9])[A-Za-z0-9][A-Za-z0-9._%+-]{0,63}@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}/g;
  var phone = new RegExp('(?<![' + W + '+.,/#=-])\\+?\\(?[' + D + '][' + D + ' ().-]{5,22}[' + D + '](?![' + W + '/]|[.,:-][' + D + '])', 'g');
  var digitCode = new RegExp('(?<![' + W + '.,/+=$€£¥₹])(?<![' + D + '][ :-])(?:[' + D + ']{3}[ -][' + D + ']{3}|[' + D + ']{4,8})(?![' + W + '%]|[.,:/-][' + D + ']| [' + D + '])', 'g');
  var mixedCode = new RegExp('(?<![' + W + '-])(?=[A-Z0-9]*[A-Z])(?=[A-Z0-9]*[' + D + '][A-Z0-9]*[' + D + '])[A-Z0-9]{5,12}(?![' + W + '-])', 'g');
  var date = /^(?:[0-9]{4}[.-][0-9]{1,2}[.-][0-9]{1,2}|[0-9]{1,2}[.-][0-9]{1,2}[.-][0-9]{4})$/;
  var address = /^[0-9]{1,3}(?:\.[0-9]{1,3}){3}$/;
  var decimal = /^[0-9]+\.[0-9]+$/;
  var years = /^(?:19|20)[0-9][0-9] ?- ?(?:19|20)[0-9][0-9]$/;

  function trimLink(raw) {
    var count = {};
    for (var i = 0; i < raw.length; i++) if ('()[]{}'.indexOf(raw[i]) >= 0) count[raw[i]] = (count[raw[i]] || 0) + 1;
    var end = raw.length;
    var pairs = { ')': '(', ']': '[', '}': '{' };
    while (end > 0) {
      var c = raw[end - 1], open = pairs[c];
      var drop = open ? (count[c] || 0) > (count[open] || 0) : '.,;:!?…”’»*_~'.indexOf(c) >= 0;
      if (!drop) break;
      if (open) count[c] = (count[c] || 0) - 1;
      end--;
    }
    return raw.substring(0, end);
  }

  function phoneNumber(raw) {
    var value = raw;
    if (value.indexOf(')') >= 0 && value.indexOf('(') < 0) value = value.substring(value.lastIndexOf(')') + 1).trim();
    if (value.indexOf('(') >= 0 && value.indexOf(')') < 0) value = value.replace('(', '');
    var digits = (value.match(/[0-9]/g) || []).length;
    var allDigits = /^[0-9]+$/.test(value);
    if (digits < 7 || digits > 15 || ((digits < 9 || digits > 12) && allDigits)) return null;
    if (date.test(value) || address.test(value) || decimal.test(value) || years.test(value)) return null;
    return value;
  }

  /** The links, email addresses, phone numbers and codes in [text] of the wanted kinds, in order, each once. */
  function parts(text, kinds) {
    if (!kinds || !kinds.length) return [];
    var scan = text.length > 20000 ? text.substring(0, 20000) : text;
    var whole = text.trim();
    var taken = [];
    function claim(kind, start, length, value) {
      if (taken.length >= 400) return;
      for (var i = 0; i < taken.length; i++) if (start < taken[i].to && taken[i].from < start + length) return;
      taken.push({ from: start, to: start + length, part: (kinds.indexOf(kind) >= 0 && value !== whole) ? { kind: kind, value: value } : null });
    }
    function each(re, fn) { re.lastIndex = 0; var m; while ((m = re.exec(scan))) { fn(m); if (m[0].length === 0) re.lastIndex++; } }
    each(link, function (m) {
      var value = trimLink(m[0]);
      var host = value.indexOf('://') >= 0 ? value.substring(value.indexOf('://') + 3) : value.substring(4);
      if (host.length >= 3) claim('link', m.index, value.length, value);
    });
    each(email, function (m) { claim('email', m.index, m[0].length, m[0]); });
    if (kinds.indexOf('phone') >= 0) each(phone, function (m) { var v = phoneNumber(m[0]); if (v) claim('phone', m.index, m[0].length, v); });
    if (kinds.indexOf('code') >= 0 && text.length <= 1000) {
      each(digitCode, function (m) {
        var digits = m[0].replace(/[^0-9]/g, '');
        var n = parseInt(digits, 10);
        if (digits.length !== 4 || n < 1900 || n > 2099) claim('code', m.index, m[0].length, digits);
      });
      each(mixedCode, function (m) { claim('code', m.index, m[0].length, m[0]); });
    }
    taken.sort(function (a, b) { return a.from - b.from; });
    var seen = {}, out = [];
    taken.forEach(function (t) { if (t.part && !seen[t.part.value]) { seen[t.part.value] = 1; out.push(t.part); } });
    return out.slice(0, 12);
  }

  /** Tidy spaces: trims the ends, drops spaces at line ends, keeps at most one blank line. */
  function tidy(text) {
    var t = text.replace(/\r\n?/g, '\n').replace(/^[\s​﻿]+|[\s​﻿]+$/g, '');
    t = t.replace(/[ \t]+\n/g, '\n').replace(/\n{3,}/g, '\n\n');
    return t;
  }

  var GLOBAL = ['fbclid', 'gclid', 'gclsrc', 'dclid', 'gbraid', 'wbraid', 'msclkid', 'mc_cid', 'mc_eid', 'igshid', 'igsh',
    'yclid', '_hsenc', '_hsmi', '__hssc', '__hstc', '__hsfp', 'hsctatracking', 'mkt_tok', 'oly_anon_id',
    'oly_enc_id', 'rb_clickid', 's_cid', 'vero_conv', 'vero_id', 'wickedid', 'ttclid', 'twclid', 'li_fat_id',
    'epik', 'srsltid', '_branch_match_id', '_branch_referrer', 'sc_cid'];
  function hostIs(host, domain) { return host === domain || host.slice(-(domain.length + 1)) === '.' + domain; }
  function tracking(name, host) {
    name = name.toLowerCase();
    if (name.indexOf('utm_') === 0) return true;
    if (GLOBAL.indexOf(name) >= 0) return true;
    var yt = hostIs(host, 'youtube.com') || hostIs(host, 'youtu.be');
    var sp = hostIs(host, 'spotify.com');
    var tw = hostIs(host, 'x.com') || hostIs(host, 'twitter.com');
    if (name === 'si') return yt || sp;
    if (name === 'feature') return yt;
    if (['s', 't', 'ref_src', 'ref_url'].indexOf(name) >= 0) return tw;
    if (name === 'share_id' || name === 'rdt') return hostIs(host, 'reddit.com');
    if (name === 'cvid') return hostIs(host, 'bing.com');
    return false;
  }
  /** Remove link tracking: drops known tracking parameters from every http(s) link, leaving the rest as it was. */
  function stripTracking(text) {
    return text.replace(/https?:\/\/[^\s<>"'`]+/gi, function (url) {
      var tail = (url.match(/[.,;:!?]+$/) || [''])[0];
      var core = url.substring(0, url.length - tail.length);
      var q = core.indexOf('?');
      if (q < 0) return url;
      var hash = core.indexOf('#', q);
      var query = core.substring(q + 1, hash < 0 ? core.length : hash);
      var after = hash < 0 ? '' : core.substring(hash);
      var host = core.replace(/^https?:\/\//i, '').split(/[/?#]/)[0].replace(/^.*@/, '').replace(/:\d+$/, '').toLowerCase();
      var kept = query.split('&').filter(function (seg) { return seg && !tracking(seg.split('=')[0], host); });
      if (kept.length === query.split('&').filter(Boolean).length) return url;
      return core.substring(0, q) + (kept.length ? '?' + kept.join('&') : '') + after + tail;
    });
  }

  var JOIN = ['blank', 'newline', 'bullet', 'dash', 'number', 'comma', 'space'];
  /** Several texts as one, oldest first as given; a single text is never changed. */
  function join(texts, style) {
    if (texts.length === 1) return texts[0];
    switch (style) {
      case 'newline': return texts.join('\n');
      case 'bullet': return texts.map(function (t) { return '• ' + t; }).join('\n');
      case 'dash': return texts.map(function (t) { return '- ' + t; }).join('\n');
      case 'number': return texts.map(function (t, i) { return (i + 1) + '. ' + t; }).join('\n');
      case 'comma': return texts.join(', ');
      case 'space': return texts.join(' ');
      default: return texts.join('\n\n');
    }
  }

  /** A preview centred on the first match, as the recorder sends it for a search. */
  function snippet(text, query, max) {
    max = max || 180;
    if (text.length <= max) return text;
    var match = query ? Math.max(0, text.toLowerCase().indexOf(query.toLowerCase())) : 0;
    var start = Math.max(0, match - Math.floor((max - 4 - Math.min(query.length, max - 4)) / 2));
    var prefix = start > 0 ? '… ' : '';
    var end = Math.min(text.length, start + max - prefix.length - 2);
    return prefix + text.substring(start, end) + (end < text.length ? ' …' : '');
  }

  /**
   * Whether a search for [query] finds [text], as the recorder's search does (core/SearchPreview.kt TextQuery): case ignored, and a
   * number of 7 to 15 digits typed without its spaces also finds it written with spaces on one line ("79460958" finds "7946 0958").
   */
  function found(text, query) {
    if (!query) return true;
    if (text.toLowerCase().indexOf(query.toLowerCase()) >= 0) return true;
    if (!/^[0-9]{7,15}$/.test(query)) return false;
    for (var at = text.indexOf(query[0]); at >= 0; at = text.indexOf(query[0], at + 1)) {
      var i = at + 1, j = 1;
      while (j < query.length && i < text.length) {
        var c = text[i];
        if (c === query[j]) j++; else if (' \u00A0\u202F\u2007'.indexOf(c) < 0) break;
        i++;
      }
      if (j === query.length) return true;
    }
    return false;
  }

  function bytes(text) { return new TextEncoder().encode(text).length; }

  /* ---------- Exports, as core/HistoryExport.kt writes them, so the app can read back a file made here ---------- */

  function two(n) { return (n < 10 ? '0' : '') + n; }
  /** The wall clock at [t] in a zone [offset] minutes east of UTC, as UTC fields of a shifted date. */
  function wall(t, offset) { return new Date(t + offset * 60000); }
  function minute(t, offset) {
    var d = wall(t, offset);
    return d.getUTCFullYear() + '-' + two(d.getUTCMonth() + 1) + '-' + two(d.getUTCDate()) + ' ' + two(d.getUTCHours()) + ':' + two(d.getUTCMinutes());
  }
  /** "yyyy-MM-dd-HHmm", the stamp in the names of exports and backups. */
  function fileStamp(t, offset) { return minute(t, offset).replace(' ', '-').replace(':', ''); }
  /** ISO_OFFSET_DATE_TIME of the time cut to whole seconds: "2026-12-14T01:23:45+03:00", or "…Z" at UTC. */
  function isoOffset(t, offset) {
    var s = Math.floor(t / 1000) * 1000, d = wall(s, offset), a = Math.abs(offset);
    return minute(s, offset).replace(' ', 'T') + ':' + two(d.getUTCSeconds()) +
      (offset === 0 ? 'Z' : (offset < 0 ? '-' : '+') + two(Math.floor(a / 60)) + ':' + two(a % 60));
  }
  /** Instant.toString: UTC, with the milliseconds only when there are some. */
  function instant(t) { return new Date(t).toISOString().replace('.000Z', 'Z'); }
  function jsonString(s) {
    return '"' + s.replace(/["\\\u0000-\u001f\u2028\u2029]/g, function (c) {
      switch (c) {
        case '"': return '\\"';
        case '\\': return '\\\\';
        case '\n': return '\\n';
        case '\r': return '\\r';
        case '\t': return '\\t';
        case '\u2028': return '\\u2028';
        case '\u2029': return '\\u2029';
        default: return '\\u00' + c.charCodeAt(0).toString(16).padStart(2, '0');
      }
    }) + '"';
  }
  /** A spreadsheet runs a cell that starts with = + - or @ as a formula: such a cell, or one already guarded, gets an apostrophe. */
  function guard(s) { return /^'*[=+\-@\t\r]/.test(s) ? "'" + s : s; }
  function csv(s) { return s == null ? '' : '"' + s.replace(/"/g, '""') + '"'; }
  function oneLine(s) { return s.replace(/[\r\n]/g, ' '); }
  /**
   * The file for [format] ('txt', 'csv' or 'json') of [entries] ({text, time, pinned, title, folder}, newest first),
   * exported at [now]. [offsetAt] gives the zone's offset east of UTC in minutes at a time; the browser's own by default.
   */
  function exportFile(format, entries, now, offsetAt) {
    offsetAt = offsetAt || function (t) { return -new Date(t).getTimezoneOffset(); };
    var out = '', mime = 'text/plain';
    var list = entries.map(function (e) { return { text: e.text, time: e.time, pinned: !!e.pinned, title: e.title || null, folder: e.folder || null, sensitive: !!e.sensitive, expires: e.expiry || 0 }; });
    if (format === 'txt') {
      out = 'Klipino export · ' + minute(now, offsetAt(now)) + ' · ' + (list.length === 1 ? '1 entry' : list.length + ' entries') + '\n\n';
      list.forEach(function (e) {
        out += minute(e.time, offsetAt(e.time)) + (e.pinned ? ' · Pinned' : '') + (e.title != null ? ' · ' + oneLine(e.title) : '') +
          (e.folder != null ? ' · Folder: ' + oneLine(e.folder) : '') + '\n' + e.text + '\n\n────────\n\n';
      });
    } else if (format === 'csv') {
      mime = 'text/csv';
      out = '\uFEFFtime,time_ms,pinned,title,folder,text\r\n';
      list.forEach(function (e) {
        out += isoOffset(e.time, offsetAt(e.time)) + ',' + e.time + ',' + e.pinned + ',' + csv(e.title != null ? guard(e.title) : null) + ',' +
          csv(e.folder != null ? guard(e.folder) : null) + ',' + csv(guard(e.text)) + '\r\n';
      });
    } else {
      mime = 'application/json';
      // "cliphistory-export" is a fixed part of the file format, kept from the app's former name.
      out = '{"format":"cliphistory-export","version":1,"exported_at":"' + instant(now) + '","count":' + list.length + ',"entries":[';
      list.forEach(function (e, i) {
        out += (i ? ',' : '') + '\n{"text":' + jsonString(e.text) + ',"time":' + e.time + ',"time_iso":"' + isoOffset(e.time, offsetAt(e.time)) + '","pinned":' + e.pinned +
          (e.title != null ? ',"title":' + jsonString(e.title) : '') + (e.folder != null ? ',"folder":' + jsonString(e.folder) : '') +
          /* Sensitive text, included on purpose, stays marked so an import keeps it sensitive (HistoryExport.kt). */
          (e.sensitive ? ',"sensitive":true' + (e.expires ? ',"expires":' + e.expires : '') : '') + '}';
      });
      out += '\n]}\n';
    }
    return { name: 'Klipino-' + fileStamp(now, offsetAt(now)) + '.' + format, body: out, mime: mime };
  }

  /**
   * [text] as nodes for a narrow column: a long word such as a link, an address or a code may break after its / ? & = . - _ + # @
   * (a <wbr>, so nothing extra is copied), instead of at whichever letter reaches the edge.
   */
  function wrapped(text) {
    var frag = document.createDocumentFragment(), at = 0, m, long = /\S{13,}/g;
    while ((m = long.exec(text))) {
      if (m.index > at) frag.appendChild(document.createTextNode(text.slice(at, m.index)));
      m[0].split(/(?<=[\/?&=.\-_+#@])(?=[^\/?&=.\-_+#@])/).forEach(function (piece, i) {
        if (i) frag.appendChild(document.createElement('wbr'));
        frag.appendChild(document.createTextNode(piece));
      });
      at = m.index + m[0].length;
    }
    if (at < text.length) frag.appendChild(document.createTextNode(text.slice(at)));
    return frag;
  }

  return { parts: parts, tidy: tidy, stripTracking: stripTracking, join: join, JOIN: JOIN, snippet: snippet, found: found, bytes: bytes,
    exportFile: exportFile, fileStamp: fileStamp, wrapped: wrapped };
})();
