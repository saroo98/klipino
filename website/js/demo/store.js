/* The simulated phone's state: the saved history, the recorder and every setting, with the rules the app's recorder
   applies (core/HistoryRepository.kt). Kept in memory and, when the browser allows it, in this tab's sessionStorage:
   what a visitor writes here is gone when the tab closes, also on a shared computer. */
window.K = window.K || {};

K.store = (function () {
  var KEY = 'klipino-demo-1';
  var MIN = 60000, HOUR = 3600000, DAY = 86400000;
  var listeners = [];
  var state, undo = null, saveTimer = 0;
  /* The entry a pinned one became when it took the last copy in its own place (HistoryRepository.latestCopy). Memory only. */
  var latestInPlace = null;

  /* Old copies to fill a history that has been used for a few weeks. Synthetic; no real person or place. */
  var OLDER = [
    'Table for 4 at 7:30, under Rivera', 'Gate B12, boarding 18:05', 'Return label printed. Drop it off by Friday.',
    'Dentist moved to Tuesday 9:15', 'Order 48213 has shipped', 'https://example.org/docs/getting-started',
    'Invoice INV-2026-0412', 'Pick up the dry cleaning', 'Room 214, second floor, end of the corridor',
    'Clear the cache, then restart the app. That fixed it last time.', 'Train 08:12 from platform 3',
    'Happy birthday! Hope you have a lovely day', '200 g flour, 2 eggs, 300 ml milk, a pinch of salt',
    'Parking level -2, space 47', 'Bin day moved to Thursday this week', 'Ship the beta on the 20th, notes to follow',
    'Library books due 3 January', 'See you at the north entrance', 'Can we push the call to 4?',
    'https://example.com/blog/clipboard-tips', 'Seat 14C', 'Door code is on the back of the welcome card',
    'Lemon, garlic, parsley, olive oil', 'The meeting link is in the calendar invite', 'Ask about the warranty',
    'Platform changed to 5', 'Water the plants on Saturday', 'Draft is ready for review',
    'Print two copies of the form', 'Charger is in the top drawer', 'Thank you so much, that was really kind',
    'Size M, dark green', 'Pay the electricity bill by the 28th', 'Bring the spare key',
    'Book club: chapters 4 to 6', 'Out of office until Monday', 'Second left after the bridge',
    'Remember to back up the photos', 'Coffee beans, oat milk', 'Flight lands 21:40 local time',
    'Return the drill to Alex', 'Renew the passport before March', 'Group photo is in the shared album'
  ];

  var TRIP = 'Day 1. Land 10:40, train to the centre, check in after 2 pm. Walk along the river in the evening.\n\n' +
    'Day 2. Tram 28 early, before the queues. Lunch near the castle, then the tile museum (closed on Mondays).\n\n' +
    'Day 3. Day trip by train, 40 minutes each way. Last train back 23:10.\n\n' +
    'Keep the booking reference for the hotel: K7Q2XP. Questions to the front desk: hello@example.org';

  function sample() {
    var now = Date.now();
    var id = 2000;
    var entries = [];
    function add(text, ago, extra) {
      var e = { id: id--, text: text, time: now - ago, title: null, folder: null, pinned: false, sensitive: false, expiry: 0 };
      for (var k in extra) e[k] = extra[k];
      entries.push(e);
    }
    add('Meeting moved to 3 pm, room 2', 2 * MIN, { folder: 'Work' });
    add('Your verification code is 482 913. It expires in 10 minutes.', 7 * MIN);
    add('https://example.org/recipes/sourdough-starter', 16 * MIN, { title: 'Sourdough starter' });
    add('Call the front desk on +44 20 7946 0958 or write to hello@example.org', 48 * MIN, { folder: 'Travel' });
    add('JJD0140 3398 2217 50', 2 * HOUR, { title: 'Parcel number', pinned: true });
    add('Milk, eggs, coffee, bread', 3 * HOUR, { folder: 'Shopping' });
    add('Thanks for getting in touch! I am away until Monday and will reply then.', 5 * HOUR, { title: 'Reply when away', pinned: true, folder: 'Work' });
    add(TRIP, 26 * HOUR, { title: 'Trip plan', folder: 'Travel' });
    add('Flat 4, 12 Harbour Street\nSouthport PR8 1AB', 30 * HOUR, { title: 'New address', pinned: true });
    add('https://maps.example.com/?q=12+Harbour+Street', 2 * DAY);
    add('Booking reference: K7Q2XP', 2 * DAY + 3 * HOUR, { folder: 'Travel' });
    add('Notes from Thursday: agree the budget, send the draft to the team, book the room for the review.', 3 * DAY, { folder: 'Work' });
    add('Tomatoes, basil, mozzarella', 3 * DAY + 5 * HOUR, { folder: 'Shopping' });
    OLDER.forEach(function (t, i) { add(t, 4 * DAY + i * 9 * HOUR); });
    return entries;
  }

  function defaults() {
    var now = Date.now();
    return {
      v: 3,
      nextId: 2001,
      entries: sample(),
      images: [
        { id: 'img3', kind: 'leaf', time: now - 34 * MIN },
        { id: 'img2', kind: 'receipt', time: now - 20 * HOUR },
        { id: 'img4', kind: 'ticket', time: now - 2 * DAY },
        { id: 'img1', kind: 'plan', time: now - 4 * DAY }
      ],
      folderOrder: ['Work', 'Shopping', 'Travel'],
      /* Chip colours by key (ui/ChipColorStore.kt): two to show what holding a chip does. */
      chipColors: { pinned: '#D6B23A', 'folder:travel': '#2E9A93' },
      /* What the recorder keeps (Snapshot in core/Model.kt) with its defaults. */
      rec: { paused: false, duplicates: 'unique', limit: 5000, maxAge: 0, storage: 0, excluded: [],
        capture: true, autoDelete: false, minutes: 5, tidy: false, tracking: false },
      recovery: { automatic: true, afterBoot: true, alerts: true },
      /* AppSettings.kt defaults, except that the demo always starts in light. */
      app: { appearance: 'light', returnAfterCopy: true, pasteAfterPick: true, backupImages: true, backupSensitive: true, autoBackup: false,
        allowScreenshots: true, hideRecents: true, tileEnabled: true, tileMode: 'quick', motion: true, welcome: 'once',
        separator: 'blank', copyParts: ['link', 'email', 'phone', 'code'], quickFilters: true,
        qrCode: true, widgetShows: 'all', hideSensitive: false, excludeSensitiveSearch: false, appLock: false, lockAfter: 0, homeImages: 'medium', widgetImages: 'medium',
        widgetText: 'medium', widgetLines: 2, widgetBackground: 'solid', quickSize: 'standard', quickPosition: 'top',
        quickImages: 'medium', quickLines: 2, quickSearch: true, imageLimit: 20, imageQuality: 'original' },
      /* The simulation itself: recorder process, notices, first-use hints. Shizuku-Next always runs. */
      sim: { proc: 'running', test: 'NOT_RUN', lastSaved: now - 2 * MIN, saved: 0, sensitiveSkipped: 0,
        skippedHint: 0, hintTap: false, hintHold: false, sensitiveHint: true, welcomeSeen: false, screenLock: true,
        tileAdded: false, lastBackup: 0, notifications: true, developer: false, debugging: true,
        battery: 'optimized', helperBattery: 'unrestricted' }
    };
  }

  /** A saved group of settings: its known values of the right kind, defaults for the rest. Unknown or retired names are dropped. */
  function known(base, saved) {
    if (!saved || typeof saved !== 'object' || Array.isArray(saved)) return base;
    Object.keys(base).forEach(function (name) {
      var v = saved[name], b = base[name];
      if (v === undefined || v === null && b !== null) return;
      if (b !== null && (typeof v !== typeof b || Array.isArray(v) !== Array.isArray(b))) return;
      base[name] = v;
    });
    return base;
  }

  function load() {
    try {
      var raw = window.sessionStorage.getItem(KEY);
      /* Earlier versions kept the demo in localStorage, across visits: it moves to this tab once and leaves no copy behind. */
      if (!raw) {
        try {
          raw = window.localStorage.getItem(KEY);
          /* Written to the tab first, so a reload before the next save still finds it. */
          if (raw) { window.sessionStorage.setItem(KEY, raw); window.localStorage.removeItem(KEY); }
        } catch (e) { /* kept where it was */ }
      }
      if (raw) {
        var saved = JSON.parse(raw);
        if (saved && (saved.v === 1 || saved.v === 2 || saved.v === 3) && Array.isArray(saved.entries)) {
          var base = defaults();
          /* Saved before Hide sensitive text was a choice, when sensitive text was always hidden: it stays hidden (AppSettings.settleHideSensitive). */
          var hidBefore = !saved.app || typeof saved.app.hideSensitive !== 'boolean';
          /* Automatic backups that were on before Include sensitive text existed keep leaving sensitive text out (AppSettings.backupSensitive). */
          var leftOutBefore = !!saved.app && typeof saved.app === 'object' && !('backupSensitive' in saved.app) && saved.app.autoBackup === true;
          ['rec', 'recovery', 'app', 'sim'].forEach(function (k) { saved[k] = known(base[k], saved[k]); });
          if (hidBefore) saved.app.hideSensitive = true;
          if (leftOutBefore) saved.app.backupSensitive = false;
          /* The demo starts in light on every visit; a theme picked in its settings lasts for that visit only. */
          saved.app.appearance = 'light';
          /* Version 1 saved "off" for both as its default and could not tell that from a choice: they take the new defaults
             (passwords saved, screenshots allowed). "On" was always a choice and stays, as does every other saved value. */
          if (saved.v === 1) { saved.rec.capture = true; saved.app.allowScreenshots = true; saved.v = 2; }
          /* Saved images of a kind this page can draw; anything else is dropped. */
          saved.images = (Array.isArray(saved.images) ? saved.images : []).filter(function (i) {
            return i && typeof i.id === 'string' && typeof i.time === 'number' && K.PICTURES.hasOwnProperty(i.kind);
          });
          /* Version 2 had three sample images. If all three are still there, the fourth joins them in its place. */
          if (saved.v === 2) {
            var at = saved.images.map(function (i) { return i.id; });
            if (at.indexOf('img3') >= 0 && at.indexOf('img2') >= 0 && at.indexOf('img1') >= 0 && at.indexOf('img4') < 0 &&
                saved.images.length < saved.app.imageLimit) {
              var plan = saved.images[at.indexOf('img1')];
              saved.images.splice(at.indexOf('img1'), 0, { id: 'img4', kind: 'ticket', time: plan.time + 2 * DAY });
            }
            saved.v = 3;
          }
          /* Saved before chips had colours: the sample's colours, as for every other setting it did not have yet. */
          if (!saved.chipColors || typeof saved.chipColors !== 'object' || Array.isArray(saved.chipColors)) saved.chipColors = base.chipColors;
          Object.keys(saved).forEach(function (k) { if (!(k in base) && k !== 'inbox') delete saved[k]; });
          /* A recorder left waiting for Shizuku-Next, or caught connecting, connects again. */
          if (saved.sim.proc !== 'running' && saved.sim.proc !== 'stopped') saved.sim.proc = 'connecting';
          return saved;
        }
      }
    } catch (e) { /* Storage can be off, or hold something unreadable; the demo then starts afresh. */ }
    return defaults();
  }

  function persist() {
    clearTimeout(saveTimer);
    saveTimer = setTimeout(function () {
      try { window.sessionStorage.setItem(KEY, JSON.stringify(state)); } catch (e) { /* in memory only */ }
    }, 250);
  }

  function emit(reason) {
    persist();
    listeners.slice().forEach(function (fn) { fn(reason || ''); });
  }

  state = load();
  if (state.sim.proc === 'connecting') setTimeout(connectSoon, 0);

  /* ---------- Recorder ---------- */

  /** The recorder state as the app names it (core/RecorderState.kt). */
  function situation() {
    var p = state.sim.proc;
    if (p === 'running') return state.rec.paused ? 'PAUSED' : 'RECORDING';
    if (p === 'connecting') return 'CONNECTING';
    return 'STOPPED_BY_YOU';
  }
  function connected() { return state.sim.proc === 'running'; }

  function connectSoon() {
    state.sim.proc = 'connecting';
    emit('recorder');
    setTimeout(function () {
      if (state.sim.proc !== 'connecting') return;
      state.sim.proc = 'running';
      /* Notes written while the recorder was away wait in the inbox and are saved now. */
      if (state.inbox && state.inbox.length) {
        var waiting = state.inbox; state.inbox = [];
        waiting.forEach(function (d) { history.save(d, false); });
      }
      emit('recorder');
    }, 1400);
  }

  var recorder = {
    pause: function (value) { if (!connected()) return; state.rec.paused = value; emit('recorder'); },
    stop: function () { state.sim.proc = 'stopped'; state.rec.paused = false; emit('recorder'); },
    start: connectSoon,
    test: function (done) {
      if (!connected()) return;
      var s = state;
      s.sim.test = 'WAITING';
      emit('recorder');
      /* A reset in the meantime ends the test with the rest of the demo. */
      setTimeout(function () { if (state !== s) return; state.sim.test = 'PASS'; emit('recorder'); if (done) done(); }, 1200);
    }
  };

  /* ---------- History rules ---------- */

  function bytesOf(e) { return K.text.bytes(e.text) + (e.title ? K.text.bytes(e.title) : 0) + 21; }
  function budget() { return (state.rec.storage || 128) * 1024 * 1024; }

  /** Pinned or in a folder: no limit deletes it, and it doesn't count towards one (Entry.isProtected). */
  function kept(e) { return e.pinned || !!e.folder; }
  /** Entries that are neither pinned nor filed go when past the limit, older than the age limit or over the storage limit (oldest first). */
  function trimmed(entries, rec) {
    rec = rec || state.rec;
    var now = Date.now();
    var cutoff = rec.maxAge ? now - rec.maxAge * DAY : -Infinity;
    var keep = [], count = 0, bytes = 0, cap = (rec.storage || 128) * 1024 * 1024;
    entries.forEach(function (e) {
      if (kept(e)) { keep.push(e); return; }
      if (e.time < cutoff) return;
      if (rec.limit && count >= rec.limit) return;
      var b = bytesOf(e);
      if (bytes + b > cap) return;
      count++; bytes += b; keep.push(e);
    });
    return keep;
  }
  /** How many unprotected entries a change of the recorder's limits would delete now. */
  function wouldDelete(change) {
    var rec = Object.assign({}, state.rec, change);
    return state.entries.length - trimmed(state.entries, rec).length;
  }
  /** How many entries the limits would delete now if [ids] lost their pin ([unpin]) or folder ([unfile]) (unprotectDeletes). */
  function wouldUnprotect(ids, unpin, unfile) {
    var next = state.entries.map(function (e) {
      if (ids.indexOf(e.id) < 0) return e;
      return Object.assign({}, e, { pinned: e.pinned && !unpin, folder: unfile ? null : e.folder });
    });
    return next.length - trimmed(next).length;
  }
  /** Size of the pinned and filed text, which the storage limit leaves alone (protectedBytes). */
  function keptBytes() { return state.entries.filter(kept).reduce(function (n, e) { return n + bytesOf(e); }, 0); }
  function trimImages() {
    var limit = state.app.imageLimit;
    var cutoff = state.rec.maxAge ? Date.now() - state.rec.maxAge * DAY : -Infinity;
    state.images = state.images.filter(function (i) { return i.time >= cutoff; }).slice(0, limit);
  }

  function find(id) { for (var i = 0; i < state.entries.length; i++) if (state.entries[i].id === id) return state.entries[i]; return null; }
  function newId() { return state.nextId++; }

  function expire() {
    var now = Date.now(), before = state.entries.length;
    state.entries = state.entries.filter(function (e) { return !(e.sensitive && e.expiry && e.expiry <= now); });
    return before !== state.entries.length;
  }

  function sensitiveMatch(entries, text, now) {
    var match = null;
    entries.forEach(function (e) {
      if (e.sensitive && e.text === text && !(e.expiry && e.expiry <= now) && (!match || (e.expiry || Infinity) < (match.expiry || Infinity))) match = e;
    });
    return match;
  }

  function repeated(entries) { return new Set(entries.map(function (e) { return e.text; })).size < entries.length; }

  /* Switching to one entry per text folds labels into the first ordinary copy. A
     leading sensitive entry keeps its folder and shortest timer unless an organised note takes priority. */
  function uniqueEntries(entries) {
    var byText = new Map();
    entries.forEach(function (e) {
      var copies = byText.get(e.text);
      if (copies) copies.push(e); else byText.set(e.text, [e]);
    });
    var chosen = new Set();
    byText.forEach(function (copies) {
      var notes = copies.filter(function (e) { return !e.sensitive; });
      var keep = copies[0].sensitive ? notes.find(kept) || copies[0] : copies[0];
      if (keep.sensitive) copies.forEach(function (e) {
        if (!keep.folder && e.folder) keep.folder = e.folder;
        if (e.expiry && (!keep.expiry || e.expiry < keep.expiry)) keep.expiry = e.expiry;
      });
      else notes.forEach(function (e) {
        keep.pinned = keep.pinned || e.pinned;
        keep.title = keep.title || e.title;
        keep.folder = keep.folder || e.folder;
      });
      chosen.add(keep);
    });
    return entries.filter(function (e) { return chosen.has(e); });
  }

  /** A copy made somewhere on the phone reaches the recorder. Returns what happened, for the notices. */
  function capture(clip) {
    var s = state;
    if (!connected()) return 'offline';
    if (s.rec.paused) return 'paused';
    if (s.rec.excluded.length && !clip.app) return 'unknown';
    if (clip.app && s.rec.excluded.indexOf(clip.app) >= 0) return 'excluded';
    if (clip.image) {
      if (!s.app.imageLimit) return 'images-off';
      if (clip.sensitive) return 'sensitive';
      /* The same picture is kept once: a new copy of it moves it to the top (client/ImageStore.kt keep). */
      var again = s.images.filter(function (i) { return i.kind === clip.image; })[0];
      if (again) { s.images = s.images.filter(function (i) { return i !== again; }); again.time = Date.now(); s.images.unshift(again); }
      else s.images.unshift({ id: 'img' + newId(), kind: clip.image, time: Date.now() });
      trimImages();
      s.sim.lastSaved = Date.now(); s.sim.saved++;
      emit('history');
      return 'saved';
    }
    var text = clip.text;
    if (clip.sensitive && !s.rec.capture) {
      s.sim.sensitiveSkipped++; s.sim.skippedHint++;
      emit('history');
      return 'sensitive';
    }
    if (!clip.sensitive && s.rec.tracking) text = K.text.stripTracking(text);
    if (!clip.sensitive && s.rec.tidy) text = K.text.tidy(text);
    if (!text.trim()) return 'empty';
    if (K.text.bytes(text) > 65536) return 'oversized';
    var now = Date.now();
    /* HistoryRepository.capture: a text saved as sensitive keeps its earlier deadline, and marks a new copy of it. */
    expire();
    var inherited = sensitiveMatch(s.entries, text, now);
    var marked = !!clip.sensitive || !!inherited;
    /* A pinned or filed note is kept as it was saved; sensitive text with the same words does not replace it. */
    if (marked && s.entries.some(function (e) { return kept(e) && e.text === text; })) return 'pinned';
    var expiry = inherited ? inherited.expiry : 0;
    if (marked && s.rec.autoDelete) { expiry = now + s.rec.minutes * MIN; if (inherited && inherited.expiry && inherited.expiry < expiry) expiry = inherited.expiry; }
    function promote(e) {
      if (e.text !== text) return;
      if (!e.sensitive) e.folder = null;
      e.sensitive = true; e.expiry = expiry; e.pinned = false; e.title = null;
    }
    if (marked) {
      s.entries.forEach(promote);
      if (undo) undo.entries.forEach(function (r) { promote(r.e); });
    }
    /* The same text as the last copy: nothing new is saved, in either duplicate mode. */
    var latest = (latestInPlace && find(latestInPlace)) || s.entries[0];
    if (latest && latest.text === text) { if (marked) emit('history'); return 'repeat'; }
    /* A new copy goes to the top in place of the same text, unless that one is pinned or filed: then it stays where it is, with
       its id, pin, title and folder and the new copy's time (applyAdd). */
    var replaced = s.rec.duplicates === 'unique' ? s.entries.filter(function (e) { return e.text === text; }) : [];
    var place = marked ? null : replaced.filter(kept)[0] || null;
    var previous = place || replaced[0];
    var entry = { id: newId(), text: text, time: now, title: null, folder: null, pinned: false, sensitive: marked, expiry: marked ? expiry : 0 };
    if (!marked && previous) { entry.title = previous.title; entry.folder = previous.folder; }
    if (place) {
      entry.id = place.id; entry.pinned = replaced.some(function (e) { return e.pinned; });
      s.entries = s.entries.map(function (e) { return e === place ? entry : e; }).filter(function (e) { return e === entry || e.text !== text; });
    } else s.entries = [entry].concat(s.entries.filter(function (e) { return replaced.indexOf(e) < 0; }));
    latestInPlace = place ? entry.id : null;
    s.entries = trimmed(s.entries);
    s.sim.lastSaved = now; s.sim.saved++;
    emit('history');
    return 'saved';
  }

  /* ---------- Changes from the app ---------- */

  function remember(removed, images, kind) {
    undo = { token: Math.random(), entries: removed, images: images || [], kind: kind };
    return undo.token;
  }

  var history = {
    /** Deletes entries; one Undo restores all of them in their places. */
    remove: function (ids) {
      var removed = [];
      state.entries.forEach(function (e, i) { if (ids.indexOf(e.id) >= 0) removed.push({ e: e, i: i }); });
      if (!removed.length) return 0;
      state.entries = state.entries.filter(function (e) { return ids.indexOf(e.id) < 0; });
      remember(removed, null, 'delete');
      emit('history');
      return removed.length;
    },
    clear: function () {
      var removed = [], images = state.images.map(function (img, i) { return { img: img, i: i }; });
      /* Pinned items and items in folders stay (HistoryRepository.clear); they are deleted only one by one. */
      state.entries.forEach(function (e, i) { if (!kept(e)) removed.push({ e: e, i: i }); });
      state.entries = state.entries.filter(kept);
      state.images = [];
      remember(removed, images, 'clear');
      emit('history');
      return { text: removed.length, images: images.length };
    },
    removeImage: function (id) {
      var images = [];
      state.images.forEach(function (img, i) { if (img.id === id) images.push({ img: img, i: i }); });
      state.images = state.images.filter(function (img) { return img.id !== id; });
      remember([], images, 'image');
      emit('history');
    },
    /** Undo of the last deletion while its bar is up; false when the limit leaves no room. */
    restore: function () {
      if (!undo) return false;
      var u = undo; undo = null;
      u.entries.sort(function (a, b) { return a.i - b.i; }).forEach(function (r) {
        if (!find(r.e.id) && !(r.e.sensitive && r.e.expiry && r.e.expiry <= Date.now())) state.entries.splice(Math.min(r.i, state.entries.length), 0, r.e);
      });
      u.images.sort(function (a, b) { return a.i - b.i; }).forEach(function (r) { state.images.splice(Math.min(r.i, state.images.length), 0, r.img); });
      state.entries = trimmed(state.entries);
      trimImages();
      emit('history');
      return true;
    },
    forgetUndo: function () { undo = null; },
    hasUndo: function () { return !!undo; },
    /**
     * An entry that loses its last protection (no pin, no folder) follows the limits again at once (setPinnedMany); the app
     * has asked first where that deletes ([wouldUnprotect]).
     */
    setPinned: function (ids, pin) {
      var changed = state.entries.filter(function (e) { return ids.indexOf(e.id) >= 0 && !e.sensitive && e.pinned !== pin; });
      changed.forEach(function (e) { e.pinned = pin; });
      if (!pin && changed.length) state.entries = trimmed(state.entries);
      emit('history');
    },
    /** Between folders an entry stays protected; out of every folder it follows the limits again, as when unpinned. */
    moveToFolder: function (ids, folder) {
      state.entries.forEach(function (e) { if (ids.indexOf(e.id) >= 0) e.folder = folder; });
      if (folder && state.folderOrder.indexOf(folder) < 0) state.folderOrder.push(folder);
      if (!folder) state.entries = trimmed(state.entries);
      emit('history');
    },
    /**
     * One new entry at the top from several, oldest first, in the folder on show; the originals stay. Null when saved;
     * otherwise, with nothing changed, the key of the app's reason: over the 64 KiB a saved text may have
     * (MainActivity.mergeSheet), the text already saved in one-entry-per-text mode, or no room without an original.
     */
    merge: function (ids, style, folder) {
      /* In the order they were chosen. */
      var chosen = ids.map(find).filter(Boolean);
      var text = K.text.join(chosen.map(function (e) { return e.text; }), style);
      if (K.text.bytes(text) > 65536) return 'note_too_long';
      /* As addNote with keep (HistoryRepository): a new entry of its own, and the originals stay, or nothing is saved. */
      if (state.rec.duplicates === 'unique' && state.entries.some(function (e) { return e.text === text; })) return 'text_already_saved';
      var next = trimmed([{ id: newId(), text: text, time: Date.now(), title: null, folder: folder || null, pinned: false, sensitive: false, expiry: 0 }].concat(state.entries));
      if (chosen.some(function (e) { return next.indexOf(e) < 0; })) return 'no_room_kept';
      state.entries = next;
      emit('history');
      return null;
    },
    /** Moves an entry to the top as if copied now, keeping its pin, title and folder. */
    bump: function (id) {
      var e = find(id); if (!e) return;
      state.entries = state.entries.filter(function (x) { return x.id !== id; });
      e.time = Date.now();
      state.entries.unshift(e);
      latestInPlace = null;
      emit('history');
    },
    /** Moves an entry to another one's place within a view; the entries between shift by one (moveEntry). */
    move: function (id, target, view) {
      var list = state.entries;
      function shown(e) { return (!view.pinned || e.pinned) && (!view.folder || e.folder === view.folder); }
      var from = -1, to = -1;
      list.forEach(function (e, i) { if (e.id === id) from = i; if (e.id === target) to = i; });
      if (from < 0 || to < 0 || from === to || !shown(list[from]) || !shown(list[to])) return;
      var places = [];
      for (var i = Math.min(from, to); i <= Math.max(from, to); i++) if (shown(list[i])) places.push(i);
      var contents = places.map(function (p) { return list[p]; });
      if (from < to) contents.push(contents.shift()); else contents.unshift(contents.pop());
      places.forEach(function (p, k) { list[p] = contents[k]; });
      emit('history');
    },
    /** One place up or down among the pinned entries (of a folder, when one is given). */
    movePinned: function (id, up, folder) {
      var list = state.entries, index = -1;
      list.forEach(function (e, i) { if (e.id === id) index = i; });
      if (index < 0 || !list[index].pinned) return false;
      var other = index;
      do other += up ? -1 : 1;
      while (other >= 0 && other < list.length && !(list[other].pinned && (!folder || list[other].folder === folder)));
      if (other < 0 || other >= list.length) return false;
      var t = list[index]; list[index] = list[other]; list[other] = t;
      emit('history');
      return true;
    },
    /**
     * Saves a note or an edit; unique mode folds an identical text into it. Null when saved; otherwise, with nothing
     * changed, the key of the app's reason (HistoryRepository): an edit the limits would remove at once (EDIT_NO_ROOM),
     * and for Save as copy, which must be a new entry of its own while the original stays (addNote with keep), the text
     * already saved in one-entry-per-text mode or no room without the original.
     */
    save: function (draft, asCopy) {
      var now = Date.now(), unique = state.rec.duplicates === 'unique';
      expire();
      var existing = draft.id != null && !asCopy ? find(draft.id) : null;
      var change = { text: draft.text, title: draft.title || null, folder: draft.folder || null, pinned: !!draft.pinned };
      /* As in addNote/edit, check for a matching secret before a duplicate contributes a folder. */
      var base = existing || change;
      var secret = !kept(base) && !change.title && sensitiveMatch(state.entries, change.text, now);
      if (secret && !change.pinned) {
        change.sensitive = true; change.expiry = secret.expiry;
        if (unique && !change.folder) change.folder = secret.folder;
      }
      if (existing) {
        /* The text is saved while the entry keeps its pin and folder; taking them away comes last, as the person was asked. */
        var edited = Object.assign({}, existing, change, { pinned: existing.pinned || change.pinned, folder: change.folder || existing.folder });
        var after = state.entries.map(function (e) { return e === existing ? edited : e; }).filter(function (e) { return e === edited || !unique || e.text !== draft.text; });
        if (trimmed(after).indexOf(edited) < 0) return 'no_room_kept';
        Object.assign(existing, change);
        if (unique) state.entries = state.entries.filter(function (e) { return e === existing || e.text !== draft.text; });
        state.entries = trimmed(state.entries);
      } else {
        var original = asCopy ? find(draft.id) : null;
        if (original && unique && state.entries.some(function (e) { return e.text === draft.text; })) return 'text_already_saved';
        var rest = unique ? state.entries.filter(function (e) { return e.text !== draft.text; }) : state.entries;
        var next = trimmed([Object.assign({ id: newId(), time: now, sensitive: false, expiry: 0 }, change)].concat(rest));
        if (original && next.indexOf(original) < 0) return 'no_room_kept';
        state.entries = next;
      }
      if (draft.folder && state.folderOrder.indexOf(draft.folder) < 0) state.folderOrder.push(draft.folder);
      emit('history');
      return null;
    },
    reorderFolders: function (order) { state.folderOrder = order; emit('history'); },
    /** A new note written while the recorder is away waits here and is saved when it reconnects. */
    keep: function (draft) { state.inbox = (state.inbox || []).concat([draft]); emit('history'); },
    /** Sample pictures have a kind instead of a content hash. A newer copy wins. */
    restoreImages: function (images) {
      var before = state.images.slice();
      images.forEach(function (img) {
        var current = state.images.find(function (e) { return e.kind === img.kind; });
        if (current) current.time = Math.max(current.time, img.time);
        else state.images.push({ id: 'img' + newId(), kind: img.kind, time: img.time });
      });
      state.images.sort(function (a, b) { return b.time - a.time; });
      trimImages();
      var added = state.images.filter(function (e) { return before.indexOf(e) < 0; }).length;
      return { added: added, removed: before.length + added - state.images.length };
    },
    /**
     * Restores entries from a backup or an import; the ones already saved are merged. As importEntries counts them: [added]
     * is what is still there after the age and count limits, [skipped] what they turned away.
     */
    restoreFile: function (items, inOrder) {
      expire();
      var fresh = [], merged = 0, expired = 0, refused = 0, existing = state.entries.slice(), now = Date.now();
      var unique = state.rec.duplicates === 'unique', byText = new Map(), repeats = new Set();
      /* Only texts repeated in the restorable part of a backup need separate copies. */
      var eligible = [];
      (inOrder ? items : items.slice().sort(function (a, b) { return b.time - a.time; })).forEach(function (it) {
        if (it.sensitive && !state.rec.capture) { refused++; return; }
        if (it.sensitive && it.expires > 0 && it.expires <= now) { expired++; return; }
        if (inOrder) {
          if (byText.has(it.text)) repeats.add(it.text);
          byText.set(it.text, eligible.length);
        }
        eligible.push({ text: it.text, time: Math.max(0, it.time || 0), title: it.sensitive ? null : it.title || null,
          folder: it.folder || null, pinned: !it.sensitive && !!it.pinned, sensitive: !!it.sensitive, expiry: it.sensitive ? deadline(it) : 0 });
      });
      if (inOrder && !unique) existing.forEach(function (e) {
        var match = eligible[byText.get(e.text)];
        if (byText.has(e.text) && (!match || (e.title || null) !== match.title ||
            (e.folder || null) !== match.folder || !!e.pinned !== match.pinned)) repeats.add(e.text);
        byText.set(e.text, -1);
      });
      byText.clear();
      /* A backup pairs each saved copy just once, even at the same millisecond.
         Plain exports match by text and time in consecutive mode. */
      var copies = new Map();
      function key(e) { return JSON.stringify(inOrder ? [e.text, e.time, e.title || null, e.folder || null, !!e.pinned] : [e.text, e.time]); }
      existing.forEach(function (e) {
        if (inOrder ? !repeats.has(e.text) : unique) byText.set(e.text, e);
        else {
          var k = key(e);
          if (!copies.has(k)) copies.set(k, []);
          copies.get(k).push(e);
        }
      });
      var secrets = existing.filter(function (e) { return e.sensitive; }).map(function (e) { return Object.assign({}, e); });
      /* HistoryRepository.importEntries: a sensitive deadline never moves later. It is capped at the longest timer and shortened by this phone's own. */
      function deadline(it) {
        var d = it.expires > 0 ? Math.min(it.expires, now + 1440 * MIN) : 0;
        if (state.rec.autoDelete) d = Math.min(d || Infinity, now + state.rec.minutes * MIN);
        return d;
      }
      eligible.forEach(function (it) {
        var single = inOrder ? !repeats.has(it.text) : unique;
        var matches = !single && copies.get(key(it));
        var same = single ? byText.get(it.text) : matches && (inOrder ? matches.shift() : matches[0]);
        if (same) {
          merged++;
          /* The same plain text here takes the protection, unless it is organised. */
          if (same.sensitive || (it.sensitive && !same.pinned && same.title == null && same.folder == null)) {
            same.sensitive = true;
            if (it.expiry && (!same.expiry || it.expiry < same.expiry)) same.expiry = it.expiry;
            if (!same.folder && it.folder) same.folder = it.folder;
          } else if (!it.sensitive && single) {
            same.pinned = same.pinned || !!it.pinned;
            same.title = same.title || it.title || null;
            same.folder = same.folder || it.folder || null;
          }
          return;
        }
        it.id = newId();
        if (single) byText.set(it.text, it);
        else if (!inOrder) copies.set(key(it), [it]);
        fresh.push(it);
        if (it.folder && state.folderOrder.indexOf(it.folder) < 0) state.folderOrder.push(it.folder);
      });
      if (secrets.length) fresh.forEach(function (e) {
        var secret = !e.sensitive && !kept(e) && !e.title && sensitiveMatch(secrets, e.text, now);
        if (secret) { e.sensitive = true; e.expiry = secret.expiry; }
      });
      /* Compare the newest item remaining in each list so a hand-ordered group stays in order. */
      function newest(list) {
        var times = [];
        for (var i = list.length - 1; i >= 0; i--) times[i] = Math.max(list[i].time, times[i + 1] || 0);
        return times;
      }
      var here = newest(existing), addedTimes = newest(fresh), i = 0, j = 0;
      state.entries = [];
      while (i < existing.length || j < fresh.length) {
        state.entries.push(j === fresh.length || (i < existing.length && here[i] >= addedTimes[j]) ? existing[i++] : fresh[j++]);
      }
      undo = null; latestInPlace = null;
      /* HistoryRepository.importEntries: rather than leave restored items out, the limit is raised to the next choice that holds
         them. Pinned and filed items don't count, nor items past "Delete after". */
      var cutoff = state.rec.maxAge ? now - state.rec.maxAge * DAY : -Infinity;
      var count = state.entries.filter(function (e) { return !kept(e) && e.time >= cutoff; }).length;
      var raised = !!state.rec.limit && count > state.rec.limit;
      if (raised) state.rec.limit = [50, 100, 250, 500, 1000, 5000, 10000].filter(function (v) { return v >= count; })[0] || 0;
      state.entries = trimmed(state.entries);
      var keptRepeats = unique && repeats.size > 0 && repeated(state.entries);
      if (keptRepeats) state.rec.duplicates = 'consecutive';
      var saved = new Set(state.entries);
      var added = fresh.filter(function (e) { return saved.has(e); }).length;
      emit('history');
      if (raised || keptRepeats) emit('settings');
      /* Entries already saved that the limits removed to make room (ImportResult.removed). */
      var removed = existing.length - (saved.size - added);
      return { added: added, merged: merged, skipped: fresh.length - added, removed: removed, expired: expired, refused: refused, limitRaised: raised, keptRepeats: keptRepeats };
    }
  };

  /** Changes a recorder setting and applies its limits now (the app has asked first where that deletes). */
  function setRec(change) {
    var wasTimed = state.rec.autoDelete;
    expire();
    Object.assign(state.rec, change);
    if (change.duplicates === 'unique' && repeated(state.entries)) state.entries = uniqueEntries(state.entries);
    if ('capture' in change || 'autoDelete' in change || 'minutes' in change) {
      /* Restore can bring an individual deadline even when this phone's timer is off.
         Only turning it off explicitly cancels deadlines. A shorter timer applies now. */
      var due = Date.now() + state.rec.minutes * MIN;
      function allowed(e) {
        if (!e.sensitive) return true;
        if (!state.rec.capture) return false;
        if (state.rec.autoDelete) e.expiry = Math.min(e.expiry || Infinity, due);
        else if (wasTimed) e.expiry = 0;
        return true;
      }
      state.entries = state.entries.filter(allowed);
      if (undo) undo.entries = undo.entries.filter(function (r) { return allowed(r.e); });
    }
    state.entries = trimmed(state.entries);
    trimImages();
    emit('settings');
  }
  function setApp(change) {
    Object.assign(state.app, change);
    if ('imageLimit' in change) trimImages();
    emit('settings');
  }
  function setSim(change) { Object.assign(state.sim, change); emit('sim'); }
  function setRecovery(change) { Object.assign(state.recovery, change); emit('settings'); }

  function reset() {
    undo = null; latestInPlace = null;
    clearTimeout(saveTimer);
    state = defaults();
    try { window.sessionStorage.removeItem(KEY); } catch (e) { /* nothing kept */ }
    emit('reset');
  }

  setInterval(function () { if (expire()) emit('history'); }, 5000);

  return {
    get state() { return state; },
    on: function (fn) { listeners.push(fn); return function () { var i = listeners.indexOf(fn); if (i >= 0) listeners.splice(i, 1); }; },
    emit: emit,
    situation: situation,
    connected: connected,
    recorder: recorder,
    capture: capture,
    history: history,
    find: find,
    wouldDelete: wouldDelete,
    wouldUnprotect: wouldUnprotect,
    keptBytes: keptBytes,
    kept: kept,
    repeated: repeated,
    setRec: setRec,
    setApp: setApp,
    setSim: setSim,
    setRecovery: setRecovery,
    reset: reset,
    DAY: DAY, MIN: MIN
  };
})();
