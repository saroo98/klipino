/* Starts the demo, and opens a part of it for the "Try it" links in the page. */
window.K = window.K || {};

(function () {
  var host = document.getElementById('phone');
  var controls = document.getElementById('phone-controls');
  if (!host) return;
  host.textContent = '';
  K.phone.mount(host, controls);

  /* Parts of the app open from its main page, closed down to it as Back would: a note being written is not dropped unasked. */
  var IN_APP = {
    settings: function () { K.settings.open(); },
    privacy: function () { K.settings.open('privacy'); },
    tracking: function () { K.settings.open('tracking'); },
    swipe: function () { K.app.focusHome(); K.phone.explain('Swipe a saved text to the left, past the middle, then tap Undo before the ring runs out.'); },
    help: function () { K.pages.help(); },
    backup: function () { K.pages.backup(); }
  };
  K.demoOpen = function (what) {
    K.ui.closeAll();
    K.phone.explain('');
    switch (what) {
      case 'quick': K.phone.show('other'); setTimeout(function () { K.phone.openQuick(); }, 120); break;
      case 'widget': K.phone.show('home'); K.phone.explain('The widget at two sizes. Tap a text on it to copy it; its look is under Settings, Home screen widget.'); break;
      case 'other': K.phone.show('other'); break;
      default: K.phone.openApp(); K.app.home(IN_APP[what]);
    }
  };

  /* What only a tap opens (a saved text, Settings, the other pages, the QR code) loads once the phone is on screen, in
     this order, so it does not share the first download with what the phone needs to appear. These files use one
     another, so until all of them are in, their names stand for a stand-in: a tap that comes sooner waits and then runs,
     once, in the order it came. */
  var LATE = { qr: ['qr'], entry: ['entry', 'editor'], settings: ['settings'], pages: ['pages'] };
  var stand = {}, real = {}, waiting = [], due = Object.keys(LATE).length;
  function standIn(name) {
    return new Proxy({}, { get: function (o, method) {
      if (typeof method !== 'string') return undefined;
      return function () { var args = arguments; waiting.push(function () { if (K[name]) K[name][method].apply(K[name], args); }); };
    } });
  }
  Object.keys(LATE).forEach(function (file) {
    LATE[file].forEach(function (name) { K[name] = stand[name] = standIn(name); });
    var s = document.createElement('script');
    s.src = 'js/demo/' + file + '.js';
    s.async = false;
    s.onload = s.onerror = function () {
      LATE[file].forEach(function (name) { if (K[name] !== stand[name]) real[name] = K[name]; K[name] = stand[name]; });
      if (--due) return;
      Object.keys(stand).forEach(function (name) { K[name] = real[name]; });
      waiting.splice(0).forEach(function (run) { setTimeout(run, 0); });
    };
    document.head.appendChild(s);
  });
})();
