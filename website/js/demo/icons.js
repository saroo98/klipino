/* The app's vector icons (res/drawable/ic_*.xml): 24-unit paths, 1.8 stroke with round ends unless noted. */
window.K = window.K || {};

K.ICONS = {
  add: 'M12,5 L12,19 M5,12 L19,12',
  back: 'M19,12 L5,12 M11,6 L5,12 L11,18',
  check: 'M5,12.5 L10,17 L19,7',
  chevron: ['M9,5L16,12L9,19', 2],
  clipboard: 'M8,4 L5,4 Q3,4 3,6 L3,20 Q3,22 5,22 L19,22 Q21,22 21,20 L21,6 Q21,4 19,4 L16,4 M8,2 L16,2 L16,6 L8,6 Z M8,12 L16,12 M8,17 L14,17',
  close: 'M6,6 L18,18 M18,6 L6,18',
  code: 'M9.5,4 L7.5,20 M16.5,4 L14.5,20 M4.5,9 L20,9 M4,15 L19.5,15',
  copy: 'M8,8 L20,8 L20,21 L8,21 Z M16,4 L4,4 L4,17',
  delete: 'M4,6 L20,6 M9,6 L9,3 L15,3 L15,6 M6,6 L7,21 L17,21 L18,6 M10,10 L10,17 M14,10 L14,17',
  down: 'M6,10 L12,16 L18,10',
  edit: 'M4,20 L8.5,19 L19,8.5 L15.5,5 L5,15.5 Z M13.5,7 L17,10.5',
  email: 'M3.5,6 L20.5,6 L20.5,18 L3.5,18 Z M3.5,7 L12,13 L20.5,7',
  export: 'M12,15 L12,4 M8,8 L12,4 L16,8 M5,13 L5,19.5 L19,19.5 L19,13',
  eye: 'M2,12 Q12,0 22,12 Q12,24 2,12 M12,9 A3,3 0,1 0,12 15 A3,3 0,1 0,12 9',
  folder: 'M3,6 L9.5,6 L11.5,8.5 L21,8.5 L21,19 L3,19 Z',
  /* ic_klipino_system.xml, filled: the Quick Settings tile, the tile request and the notification icon. */
  klipino: ['M2 5.75A3.75 3.75 0 0 1 5.75 2H10.25A3.75 3.75 0 0 1 13.567 4H9.75A5.75 5.75 0 0 0 4 9.75V13.567A3.75 3.75 0 0 1 2 10.25ZM6 9.75A3.75 3.75 0 0 1 9.75 6H14.25A3.75 3.75 0 0 1 17.567 8H13.75A5.75 5.75 0 0 0 8 13.75V17.567A3.75 3.75 0 0 1 6 14.25ZM10 13.75A3.75 3.75 0 0 1 13.75 10H18.25A3.75 3.75 0 0 1 22 13.75V18.25A3.75 3.75 0 0 1 18.25 22H13.75A3.75 3.75 0 0 1 10 18.25Z', 0],
  keyboardDown: ['M5,8.5L12,15.5L19,8.5L17.6,7.1L12,12.7L6.4,7.1Z', 0],
  link: 'M10,8 L7,8 A4,4 0 0,0 7,16 L10,16 M14,8 L17,8 A4,4 0 0,1 17,16 L14,16 M8.5,12 L15.5,12',
  lock: 'M7,11 L17,11 A1.5,1.5 0 0,1 18.5,12.5 L18.5,19 A1.5,1.5 0 0,1 17,20.5 L7,20.5 A1.5,1.5 0 0,1 5.5,19 L5.5,12.5 A1.5,1.5 0 0,1 7,11 Z M8.5,11 L8.5,7.5 A3.5,3.5 0 0,1 15.5,7.5 L15.5,11',
  merge: 'M6,4 L6,7 Q6,11.5 12,11.5 Q18,11.5 18,7 L18,4 M12,11.5 L12,20 M8.5,16.5 L12,20 L15.5,16.5',
  more: ['M12,5 L12,5.1 M12,12 L12,12.1 M12,19 L12,19.1', 3],
  pause: 'M8,5 L8,19 M16,5 L16,19',
  phone: 'M8,3 L16,3 A1.5,1.5 0 0,1 17.5,4.5 L17.5,19.5 A1.5,1.5 0 0,1 16,21 L8,21 A1.5,1.5 0 0,1 6.5,19.5 L6.5,4.5 A1.5,1.5 0 0,1 8,3 Z M11,18 L13,18',
  pin: 'M9,4 L15,4 M10,4 L10,10 L7,14 L17,14 L14,10 L14,4 M12,14 L12,20',
  qr: 'M4,4 L10,4 L10,10 L4,10 Z M14,4 L20,4 L20,10 L14,10 Z M4,14 L10,14 L10,20 L4,20 Z M14,14 L14,17 M17,14 L20,14 M20,17 L20,20 M14,20 L17,20 M17,17 L17,17.1',
  reorder: 'M8,19 L8,5 M4.5,8.5 L8,5 L11.5,8.5 M16,5 L16,19 M12.5,15.5 L16,19 L19.5,15.5',
  search: 'M10.5,3.5 A7,7 0,1 0,10.5 17.5 A7,7 0,1 0,10.5 3.5 M16,16 L21,21',
  share: 'M8.5,12 A2.5,2.5 0 1,1 3.5,12 A2.5,2.5 0 1,1 8.5,12 Z M20.5,6 A2.5,2.5 0 1,1 15.5,6 A2.5,2.5 0 1,1 20.5,6 Z M20.5,18 A2.5,2.5 0 1,1 15.5,18 A2.5,2.5 0 1,1 20.5,18 Z M8.2,10.8 L15.8,7.2 M8.2,13.2 L15.8,16.8',
  top: 'M12,20 L12,8 M6,13 L12,7 L18,13 M5,4 L19,4',
  up: 'M6,14 L12,8 L18,14',
  warning: 'M12,3 L22,21 L2,21 Z M12,9 L12,14 M12,17 L12,17.1',
  widgetPin: ['M16,9V4h1c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H7C6.45,2 6,2.45 6,3s0.45,1 1,1h1v5c0,1.66 -1.34,3 -3,3v2h5.97v7l1,1l1,-1v-7H19v-2C17.34,12 16,10.66 16,9z', 0],
  note: 'M5.5,3 L13.5,3 L18.5,8 L18.5,21 L5.5,21 Z M13.5,3 L13.5,8 L18.5,8 M12,11.5 L12,17.5 M9,14.5 L15,14.5'
};

/* The symbol of the launcher icon (res/drawable/ic_launcher_foreground.xml, branding/symbol.svg): three cards stepped
 * down to the right, the newest in front, on a 16-unit grid. */
K.LOGO = [
  'M1.5 4A2.5 2.5 0 0 1 4 1.5H7A2.5 2.5 0 0 1 9.291 3H6.5A3.5 3.5 0 0 0 3 6.5V9.291A2.5 2.5 0 0 1 1.5 7Z',
  'M4 6.5A2.5 2.5 0 0 1 6.5 4H9.5A2.5 2.5 0 0 1 11.791 5.5H9A3.5 3.5 0 0 0 5.5 9V11.791A2.5 2.5 0 0 1 4 9.5Z',
  'M6.5 9A2.5 2.5 0 0 1 9 6.5H12A2.5 2.5 0 0 1 14.5 9V12A2.5 2.5 0 0 1 12 14.5H9A2.5 2.5 0 0 1 6.5 12Z'
];

K.svgNS = 'http://www.w3.org/2000/svg';

/** An icon as an SVG element, [size] px square, drawn in currentColor. */
K.icon = function (name, size) {
  var spec = K.ICONS[name];
  var d = Array.isArray(spec) ? spec[0] : spec;
  var stroke = Array.isArray(spec) ? spec[1] : 1.8;
  var svg = document.createElementNS(K.svgNS, 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('width', size || 24);
  svg.setAttribute('height', size || 24);
  svg.setAttribute('aria-hidden', 'true');
  svg.setAttribute('focusable', 'false');
  svg.classList.add('k-ic');
  var path = document.createElementNS(K.svgNS, 'path');
  path.setAttribute('d', d);
  if (stroke) {
    path.setAttribute('fill', 'none');
    path.setAttribute('stroke', 'currentColor');
    path.setAttribute('stroke-width', stroke);
    path.setAttribute('stroke-linecap', 'round');
    path.setAttribute('stroke-linejoin', 'round');
  } else {
    path.setAttribute('fill', 'currentColor');
  }
  svg.appendChild(path);
  return svg;
};

/** The launcher icon: the white symbol on the green tile, as the adaptive icon draws it. */
K.appIcon = function (size, round) {
  var svg = document.createElementNS(K.svgNS, 'svg');
  /* The adaptive icon is 108 units with a visible 72-unit centre; only that centre is drawn. */
  svg.setAttribute('viewBox', '18 18 72 72');
  svg.setAttribute('width', size);
  svg.setAttribute('height', size);
  svg.setAttribute('aria-hidden', 'true');
  svg.classList.add('k-appicon');
  var bg = document.createElementNS(K.svgNS, round === false ? 'rect' : 'circle');
  if (round === false) { bg.setAttribute('x', 18); bg.setAttribute('y', 18); bg.setAttribute('width', 72); bg.setAttribute('height', 72); bg.setAttribute('rx', 16); }
  else { bg.setAttribute('cx', 54); bg.setAttribute('cy', 54); bg.setAttribute('r', 36); }
  bg.setAttribute('fill', '#365F4B');
  svg.appendChild(bg);
  var g = document.createElementNS(K.svgNS, 'g');
  g.setAttribute('transform', 'translate(22 22) scale(4)');
  g.setAttribute('fill', '#FFFFFF');
  K.LOGO.forEach(function (d) {
    var p = document.createElementNS(K.svgNS, 'path');
    p.setAttribute('d', d);
    g.appendChild(p);
  });
  svg.appendChild(g);
  return svg;
};
