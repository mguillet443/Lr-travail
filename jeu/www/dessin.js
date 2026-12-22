'use strict';
// Tous les graphismes du jeu, dessinés en vectoriel. Aucune image externe.
const ENCRE = '#1b2745';
let c = null; // contexte de dessin courant

function sur(ctx, fn) { const a = c; c = ctx; try { fn(); } finally { c = a; } }
function trait(l = 3, col = ENCRE) { c.lineWidth = l; c.strokeStyle = col; c.stroke(); }
function plein(col, l = 3) { c.fillStyle = col; c.fill(); if (l) trait(l); }
function rr(x, y, w, h, r) {
  r = Math.min(r, w / 2, h / 2);
  c.beginPath(); c.moveTo(x + r, y);
  c.arcTo(x + w, y, x + w, y + h, r); c.arcTo(x + w, y + h, x, y + h, r);
  c.arcTo(x, y + h, x, y, r); c.arcTo(x, y, x + w, y, r); c.closePath();
}
function rond(x, y, r, r2 = r, a = 0) { c.beginPath(); c.ellipse(x, y, r, r2, a, 0, 7); }
function poly(...p) { c.beginPath(); c.moveTo(p[0], p[1]); for (let i = 2; i < p.length; i += 2) c.lineTo(p[i], p[i + 1]); c.closePath(); }
function ligne(...p) { c.beginPath(); c.moveTo(p[0], p[1]); for (let i = 2; i < p.length; i += 2) c.lineTo(p[i], p[i + 1]); }
function membre(col, l, ...p) { ligne(...p); trait(l + 5); ligne(...p); trait(l, col); }
function texte(t, x, y, taille, col = '#fff', bord = 7, al = 'center') {
  c.font = taille + "px 'Lilita One',sans-serif"; c.textAlign = al; c.textBaseline = 'middle';
  if (bord) { c.lineJoin = 'round'; c.lineWidth = bord; c.strokeStyle = ENCRE; c.strokeText(t, x, y); }
  c.fillStyle = col; c.fillText(t, x, y);
}

/* ---------- Objets à voler (centrés, environ 40 unités) ---------- */
const OBJETS = {
  frites:    { nom: 'cornet de frites', n: 'cornets de frites', pts: 50, bouffe: 1, freq: 10, cris: ['MES FRITES !', 'Au voleur de frites !', 'Y avait la sauce !'] },
  glace:     { nom: 'glace', n: 'glaces', pts: 60, bouffe: 1, freq: 9, cris: ['MA GLACE !', 'Trois boules, 9 euros !', 'Elle était pistache !'] },
  gaufre:    { nom: 'gaufre', n: 'gaufres', pts: 70, bouffe: 1, freq: 6, cris: ['Ma gaufre !', 'Même la chantilly ?!'] },
  sandwich:  { nom: 'jambon-beurre', n: 'jambon-beurre', pts: 80, bouffe: 1, freq: 6, cris: ['Mon jambon-beurre !', "C'est mon midi, ça !"] },
  lunettes:  { nom: 'paire de lunettes', n: 'paires de lunettes', pts: 120, ou: 'yeux', freq: 4, cris: ['Je vois plus rien !', 'Qui a éteint ?'] },
  chapeau:   { nom: 'chapeau de paille', n: 'chapeaux de paille', pts: 140, ou: 'tete', freq: 5, cris: ['Mon chapeau !', 'Et mon coup de soleil ?!'] },
  doudou:    { nom: 'doudou', n: 'doudous', pts: 170, freq: 3, cris: ['DOUDOUUUU !', 'MAMAAAAN !'], enfant: 1 },
  slip:      { nom: 'slip', n: 'slips', pts: 180, freq: 0, cris: ['Mon slip !'] },
  sac:       { nom: 'sac à main', n: 'sacs à main', pts: 210, freq: 3, cris: ['Mon sac ! Mes clés !', 'Police !'] },
  telephone: { nom: 'téléphone', n: 'téléphones', pts: 250, freq: 5, cris: ['Allô ? ALLÔ ?!', "J'étais en direct !", 'Pas mon téléphone !'] },
  perruque:  { nom: 'perruque', n: 'perruques', pts: 300, ou: 'tete', freq: 4, cris: ['MA MOUMOUTE !', 'Ne regardez pas !', "C'est... la coiffure !"] },
  dentier:   { nom: 'dentier', n: 'dentiers', pts: 400, ou: 'bouche', freq: 2, cris: ['Mou menfier !', 'Rengs-moi fa !'] },
};
function dessineObjet(k, x, y, e = 1, a = 0, coul) {
  c.save(); c.translate(x, y); c.rotate(a); c.scale(e, e); c.lineJoin = c.lineCap = 'round';
  switch (k) {
    case 'frites':
      for (let i = -2; i <= 2; i++) { c.save(); c.translate(i * 6, -4); c.rotate(i * .12); rr(-3.5, -20 + Math.abs(i) * 3, 7, 26, 1); plein('#ffd34d', 2.5); c.restore(); }
      poly(-17, -5, 17, -5, 11, 20, -11, 20); plein('#e8402f'); rond(0, 7, 5); plein('#fff', 0); break;
    case 'glace':
      poly(-11, 0, 11, 0, 0, 26); plein('#e0a458'); rond(-7, -6, 9); plein('#a9dd8c'); rond(7, -6, 9); plein('#ffa3b8'); rond(0, -16, 9); plein('#fff3d6'); break;
    case 'gaufre':
      rr(-18, -12, 36, 26, 5); plein('#dd9440'); ligne(-6, -10, -6, 12); trait(2, '#a8621f'); ligne(6, -10, 6, 12); trait(2, '#a8621f'); ligne(-16, 1, 16, 1); trait(2, '#a8621f');
      rond(-7, -13, 8, 6); plein('#fff', 2.5); rond(6, -14, 9, 7); plein('#fff', 2.5); break;
    case 'sandwich':
      rr(-23, 0, 46, 11, 6); plein('#d9933f'); rr(-22, -4, 44, 6, 3); plein('#ff9db0', 2); rr(-23, -14, 46, 12, 7); plein('#e8ab55'); ligne(-10, -11, -6, -6); trait(2); ligne(4, -11, 8, -6); trait(2); break;
    case 'lunettes':
      rond(-10, 0, 9); plein('#2f8fd8'); rond(10, 0, 9); plein('#2f8fd8'); ligne(-2, -1, 2, -1); trait(4); ligne(-13, -3, -9, -5); trait(2, '#fff'); ligne(7, -3, 11, -5); trait(2, '#fff'); break;
    case 'chapeau':
      rond(0, 5, 27, 7); plein('#f0c766'); c.beginPath(); c.moveTo(-15, 3); c.quadraticCurveTo(-14, -18, 0, -18); c.quadraticCurveTo(14, -18, 15, 3); c.closePath(); plein('#f7d780'); ligne(-15, 0, 15, 0); trait(5, '#d8432f'); break;
    case 'doudou':
      rond(-6, -20, 5, 11, -.2); plein('#c9a3e8'); rond(7, -20, 5, 11, .25); plein('#c9a3e8'); rond(0, 10, 12, 11); plein('#c9a3e8'); rond(0, -6, 12); plein('#d8b9f1'); rond(-4, -7, 2); plein(ENCRE, 0); rond(5, -7, 2); plein(ENCRE, 0); ligne(-2, -1, 3, -1); trait(2); break;
    case 'slip':
      c.beginPath(); c.moveTo(-20, -12); c.lineTo(20, -12); c.lineTo(20, -2); c.quadraticCurveTo(7, 0, 6, 14); c.lineTo(-6, 14); c.quadraticCurveTo(-7, 0, -20, -2); c.closePath(); plein(coul || '#fff'); ligne(-20, -7, 20, -7); trait(2, '#e8402f'); rond(0, 2, 3); plein('#e8402f', 0); break;
    case 'sac':
      c.beginPath(); c.arc(0, -7, 11, Math.PI, 0); trait(8); c.beginPath(); c.arc(0, -7, 11, Math.PI, 0); trait(3, '#b2306a'); rr(-19, -8, 38, 26, 6); plein('#e0458a'); rond(0, 1, 4); plein('#ffd34d', 2); break;
    case 'telephone':
      rr(-11, -20, 22, 40, 4); plein('#2b3350'); rr(-8, -15, 16, 28, 1); plein('#7fe3f5', 0); rond(0, -3, 5); plein('#ffd34d', 0); break;
    case 'perruque':
      c.beginPath(); c.moveTo(-20, 14); c.quadraticCurveTo(-28, -16, 0, -19); c.quadraticCurveTo(28, -16, 20, 14); c.quadraticCurveTo(15, 12, 13, 0); c.quadraticCurveTo(0, -6, -12, 0); c.quadraticCurveTo(-14, 12, -20, 14); c.closePath(); plein('#ef7a22'); c.beginPath(); c.moveTo(-14, -6); c.quadraticCurveTo(-8, -14, 2, -14); trait(2.5, '#ffb066'); break;
    case 'dentier':
      rr(-16, -13, 32, 13, 6); plein('#ff8fa0'); rr(-16, 1, 32, 13, 6); plein('#ff8fa0'); for (let i = -2; i < 2; i++) { rr(i * 7 + .5, -6, 6, 6, 1); plein('#fff', 1.5); rr(i * 7 + .5, 1, 6, 6, 1); plein('#fff', 1.5); } break;
  }
  c.restore();
}

/* ---------- Chapeaux de la mouette (origine : sommet du crâne) ---------- */
const CHAPEAUX = [
  { id: 'rien', nom: 'Au naturel', prix: 0 },
  { id: 'casquette', nom: 'Casquette', prix: 100 },
  { id: 'beret', nom: 'Béret', prix: 200 },
  { id: 'marin', nom: 'Bachi', prix: 350 },
  { id: 'frites', nom: 'Cornet volé', prix: 550 },
  { id: 'punk', nom: 'Crête', prix: 800 },
  { id: 'pirate', nom: 'Corsaire', prix: 1200 },
  { id: 'hautdeforme', nom: 'Parrain', prix: 1800 },
  { id: 'couronne', nom: 'Roi du port', prix: 3000 },
];
function dessineChapeau(id) {
  c.lineJoin = 'round';
  switch (id) {
    case 'casquette': c.beginPath(); c.moveTo(-15, 5); c.quadraticCurveTo(-14, -14, 0, -13); c.quadraticCurveTo(13, -13, 14, 4); c.closePath(); plein('#e8402f'); rr(-29, 1, 20, 6, 3); plein('#b62c1e'); break;
    case 'beret': rond(-2, -3, 20, 9, -.15); plein('#2f3f78'); ligne(-3, -12, -1, -18); trait(4); break;
    case 'marin': rr(-15, -4, 30, 9, 3); plein('#fff'); rond(0, -7, 18, 6); plein('#24407c'); rond(0, -14, 5); plein('#e8402f'); break;
    case 'frites': dessineObjet('frites', 0, -12, .9, Math.PI + .15); break;
    case 'punk': for (let i = 0; i < 5; i++) { c.save(); c.translate(-14 + i * 7, 2 - (i === 2 ? 3 : i === 1 || i === 3 ? 2 : 0)); c.rotate((i - 2) * .22); poly(-5, 2, 5, 2, 0, -22); plein(i % 2 ? '#ff4fa3' : '#58e06b', 2.5); c.restore(); } break;
    case 'pirate': c.beginPath(); c.moveTo(-26, 4); c.quadraticCurveTo(-18, -8, -8, -16); c.quadraticCurveTo(0, -21, 8, -16); c.quadraticCurveTo(18, -8, 26, 4); c.quadraticCurveTo(0, -3, -26, 4); c.closePath(); plein('#30303a'); rond(0, -9, 4.5); plein('#fff', 0); ligne(-6, -3, 6, -5); trait(2.5, '#fff'); break;
    case 'hautdeforme': rr(-12, -30, 24, 32, 3); plein('#30303a'); rr(-12, -7, 24, 6, 0); plein('#e8402f', 2); rond(0, 2, 21, 5); plein('#30303a'); break;
    case 'couronne': poly(-16, 4, -19, -17, -8, -7, 0, -22, 8, -7, 19, -17, 16, 4); plein('#ffc62e'); rond(0, -2, 3); plein('#e8402f', 0); rond(-9, -1, 2.5); plein('#2f8fd8', 0); rond(9, -1, 2.5); plein('#2f8fd8', 0); break;
  }
}

/* ---------- La mouette (regarde à droite) ---------- */
function dessineMouette(o) {
  // o : {flap, cri, chapeau, pattes, touche}
  c.save(); c.lineJoin = c.lineCap = 'round';
  const f = Math.sin(o.flap || 0), aile = (sens, col) => {
    c.save(); c.translate(-6, -6); c.scale(1, sens);
    const h = 46 * f;
    c.beginPath(); c.moveTo(-14, 4); c.quadraticCurveTo(-26, -h * .7, -44, -h); c.quadraticCurveTo(-14, -h * 1.05 - 6, 16, 2); c.closePath(); plein(col, 3.5);
    c.beginPath(); c.moveTo(-34, -h * .78); c.lineTo(-44, -h); c.quadraticCurveTo(-34, -h * 1.05 - 2, -25, -h * .93); c.closePath(); plein(ENCRE, 3);
    c.restore();
  };
  aile(.8, '#8d9cb3');
  if (o.pattes !== false) { membre('#ff9a2e', 3, -6, 14, -12, 26); membre('#ff9a2e', 3, 4, 14, 0, 27); }
  poly(-28, -5, -50, -10, -48, 3, -28, 8); plein('#fff', 3.5);
  rond(0, 0, 32, 19, -.08); plein('#fff', 3.5);
  // tête
  c.save(); c.translate(29, -17);
  rond(0, 0, 16); plein('#fff', 3.5);
  rond(-9, 11, 13, 9, .5); plein('#fff', 0);
  const b = o.cri ? 9 : 0;
  c.beginPath(); c.moveTo(11, 4); c.lineTo(28, 6 + b); c.quadraticCurveTo(20, 11 + b, 9, 9); c.closePath(); plein('#ff9a2e');
  c.beginPath(); c.moveTo(12, -7); c.quadraticCurveTo(31, -9 - b, 33, 5 - b * .4); c.quadraticCurveTo(24, 3, 11, 4); c.closePath(); plein('#ffb22e');
  rond(4, -4, 7); plein('#fff', 2.5); rond(6, -3, o.touche ? 1.5 : 3); plein(ENCRE, 0);
  ligne(-4, -13, 11, -8); trait(4.5);
  if (o.chapeau && o.chapeau !== 'rien') { c.save(); c.translate(-1, -13); c.rotate(-.12); dessineChapeau(o.chapeau); c.restore(); }
  c.restore();
  // chaîne en or
  c.beginPath(); c.moveTo(11, -10); c.quadraticCurveTo(17, 10, 33, 1); trait(6.5); c.beginPath(); c.moveTo(11, -10); c.quadraticCurveTo(17, 10, 33, 1); trait(3, '#ffc62e');
  rond(20, 8, 6); plein('#ffc62e', 2.5);
  aile(1, '#b4c0d1');
  c.restore();
}

/* ---------- Passants et poursuivants (origine : les pieds) ---------- */
function jambes(col, ph, ch = ENCRE) {
  const s = Math.sin(ph) * 13;
  membre(col, 9, -6, -42, -6 - s, -5); membre(col, 9, 6, -42, 6 + s, -5);
  membre(ch, 5, -6 - s, -3, 1 - s, -3); membre(ch, 5, 6 + s, -3, 13 + s, -3);
}
function visage(p, y) {
  const colere = p.colere > 0;
  rond(0, y, 19); plein(colere ? '#ff8a6b' : p.peau);
  if (p.sonne > 0) { for (const x of [2, 12]) { ligne(x - 3, y - 6, x + 3, y); trait(2.5); ligne(x + 3, y - 6, x - 3, y); trait(2.5); } }
  else { rond(3, y - 3, 2.6); plein(ENCRE, 0); rond(12, y - 3, 2.6); plein(ENCRE, 0); if (colere) { ligne(-2, y - 11, 5, y - 7); trait(3); ligne(16, y - 11, 10, y - 7); trait(3); } }
  if (colere) { rond(8, y + 8, 5, 5.5); plein('#7a1420', 2.5); } else { c.beginPath(); c.arc(7, y + 5, 5, .2, 2.8); trait(2.5); }
}
function cheveux(p, y) {
  if (p.chauve) { ligne(-9, y - 11, -4, y - 14); trait(3, '#fff'); return; }
  c.beginPath(); c.moveTo(-19, y + (p.coif === 1 ? 20 : 3)); c.quadraticCurveTo(-26, y - 24, 2, y - 23); c.quadraticCurveTo(20, y - 22, 19, y - 8); c.quadraticCurveTo(4, y - 6, -8, y - 10); c.quadraticCurveTo(-10, y, -10, y + (p.coif === 1 ? 20 : 3)); c.closePath(); plein(p.chev);
  if (p.coif === 2) { rond(-9, y - 25, 9); plein(p.chev); }
}
// Position de l'objet porté, relative aux pieds, pour un passant qui regarde à droite.
function ancre(k, garde) {
  if (garde) return [12, -56];
  const ou = OBJETS[k].ou;
  return ou === 'tete' ? [0, -118] : ou === 'yeux' ? [8, -106] : ou === 'bouche' ? [10, -94] : [32, -84];
}
function dessinePassant(p, t) {
  c.lineJoin = c.lineCap = 'round';
  const ph = p.sonne > 0 ? 0 : p.x * .09, saute = p.saut || 0;
  c.translate(0, -saute - Math.abs(Math.sin(ph)) * 3);
  if (p.robe) { membre(p.peau, 7, -6, -30, -6 - Math.sin(ph) * 9, -4); membre(p.peau, 7, 6, -30, 6 + Math.sin(ph) * 9, -4); poly(-15, -84, 15, -84, 23, -26, -23, -26); plein(p.haut); }
  else { jambes(p.bas, ph); rr(-16, -86, 32, 48, 11); plein(p.haut); if (p.raye) for (let i = 0; i < 3; i++) { ligne(-14, -74 + i * 11, 14, -74 + i * 11); trait(4, '#24407c'); } }
  const y = -103, m = p.colere > 0;
  if (m) { const a = Math.sin(t * 22) * 10; membre(p.peau, 7, -14, -76, -30 + a, -112); }
  else membre(p.peau, 7, -13, -76, -20, -52);
  if (p.coif === 1) cheveux(p, y);
  visage(p, y);
  if (p.coif !== 1) cheveux(p, y);
  else { c.beginPath(); c.moveTo(-18, y); c.quadraticCurveTo(-20, y - 24, 2, y - 23); c.quadraticCurveTo(20, y - 22, 19, y - 7); c.quadraticCurveTo(4, y - 8, -18, y); c.closePath(); plein(p.chev); }
  const o = p.objet, an = o && ancre(o, p.garde > 0);
  if (o && (OBJETS[o].ou || !(p.garde > 0))) { if (OBJETS[o].ou && p.garde > 0) { const b = ancre(o); dessineObjet(o, b[0], b[1], o === 'dentier' ? .6 : 1); } else dessineObjet(o, an[0], an[1], o === 'dentier' ? .6 : 1); }
  else if (o) dessineObjet(o, an[0], an[1], .85);
  if (m) { const a = Math.cos(t * 22) * 10; membre(p.peau, 7, 14, -76, 32 + a, -114); }
  else if (o && p.garde > 0) membre(p.peau, 7, 13, -76, 24, -60, 4, -50);
  else if (o && !OBJETS[o].ou) membre(p.peau, 7, 13, -74, 31, -66);
  else membre(p.peau, 7, 13, -76, 20, -52);
  if (p.fiente > 0) { c.beginPath(); c.moveTo(-15, y - 12); c.quadraticCurveTo(-14, y - 30, 1, y - 28); c.quadraticCurveTo(17, y - 28, 16, y - 12); c.quadraticCurveTo(14, y + 2, 11, y - 9); c.quadraticCurveTo(4, y - 14, 0, y - 6); c.quadraticCurveTo(-6, y - 15, -15, y - 12); plein('#fff'); }
  if (p.sonne > 0) etoiles(0, y - 34, t);
}
function etoiles(x, y, t) { for (let i = 0; i < 3; i++) { const a = t * 5 + i * 2.1; etoile(x + Math.cos(a) * 24, y + Math.sin(a) * 6, 7, '#ffc62e'); } }
function etoile(x, y, r, col, l = 2.5) { c.beginPath(); for (let i = 0; i < 10; i++) { const a = -Math.PI / 2 + i * Math.PI / 5, q = i % 2 ? r * .48 : r; c.lineTo(x + Math.cos(a) * q, y + Math.sin(a) * q); } c.closePath(); c.lineJoin = 'round'; plein(col, l); }

function dessineVendeur(p, t) {
  c.lineJoin = c.lineCap = 'round'; const ph = p.sonne > 0 ? 0 : p.x * .1;
  c.translate(0, -(p.saut || 0));
  jambes('#3d4a6b', ph); rr(-20, -88, 40, 50, 15); plein('#fff'); rr(-14, -76, 28, 38, 5); plein('#e8402f');
  visage(p, -105); c.beginPath(); c.moveTo(1, -101); c.quadraticCurveTo(8, -106, 18, -100); trait(6);
  rr(-17, -130, 32, 14, 3); plein('#fff'); rond(-9, -134, 9); plein('#fff'); rond(6, -135, 10); plein('#fff');
  if (p.fiente > 0) { rond(0, -126, 19, 9); plein('#fff'); }
  // épuisette : la tête du filet est à filet(p)
  const [fx, fy] = filet(p); membre('#fff', 9, 14, -76, 24, -84);
  ligne(18, -78, fx, fy); trait(8); ligne(18, -78, fx, fy); trait(4, '#c98b45');
  c.save(); c.translate(fx, fy); c.rotate(Math.atan2(fy + 78, fx - 18) + Math.PI / 2);
  c.beginPath(); c.moveTo(-30, -14); c.quadraticCurveTo(-22, 34, 0, 36); c.quadraticCurveTo(22, 34, 30, -14); c.closePath(); c.fillStyle = 'rgba(255,255,255,.55)'; c.fill(); trait(2.5);
  for (let i = -1; i < 2; i++) { ligne(i * 15, -12, i * 7, 30); trait(1.5); } ligne(-26, 4, 26, 4); trait(1.5);
  rond(0, -14, 31, 9); trait(7); rond(0, -14, 31, 9); trait(3, '#5fd0e8'); c.restore();
  if (p.sonne > 0) etoiles(0, -150, t);
}
function filet(p) { // relatif aux pieds, regard à droite
  let a = p.etat === 'arme' ? -2.5 : p.etat === 'frappe' ? -2.5 + 2.3 * Math.min(1, p.te / .28) : -1.9;
  return [18 + Math.cos(a) * 92, -78 + Math.sin(a) * 92];
}
function dessinePolicier(p, t) {
  c.lineJoin = c.lineCap = 'round'; const ph = p.sonne > 0 ? 0 : p.x * .1;
  jambes('#22335e', ph); rr(-17, -87, 34, 49, 11); plein('#3f7fd6'); ligne(-15, -62, 15, -62); trait(6, '#fff'); ligne(-15, -46, 15, -46); trait(5);
  visage(p, -104); c.beginPath(); c.moveTo(-20, -112); c.quadraticCurveTo(-20, -132, 0, -132); c.quadraticCurveTo(20, -132, 20, -112); c.closePath(); plein('#22335e'); rr(4, -116, 26, 6, 3); plein(ENCRE); rond(4, -123, 4); plein('#ffc62e', 1.5);
  if (p.fiente > 0) { rond(-1, -129, 19, 8); plein('#fff'); }
  const a = p.vise || 0; c.save(); c.translate(14, -76); c.rotate(a); membre('#3f7fd6', 8, 0, 0, 20, 0); rr(16, -10, 30, 12, 4); plein('#58e06b'); rr(18, -20, 16, 11, 4); plein('#7fe3f5'); rr(20, 0, 8, 13, 2); plein('#ff9a2e'); c.restore();
  if (p.sonne > 0) etoiles(0, -146, t);
}
function dessineDrone(p, t) {
  c.lineJoin = c.lineCap = 'round'; ligne(-34, -10, 34, -10); trait(8); ligne(-34, -10, 34, -10); trait(3, '#dfe5ee');
  for (const s of [-1, 1]) { rond(s * 34, -17, 22 * Math.abs(Math.cos(t * 40)) + 4, 3); plein('#cfe9f2', 2); }
  rr(-20, -16, 40, 28, 10); plein('#dfe5ee'); rond(0, 0, 9); plein(Math.sin(t * 14) > 0 ? '#ff3b2f' : '#7a1420'); rond(-3, -3, 2.5); plein('#fff', 0);
  ligne(-12, 12, -18, 24); trait(4); ligne(12, 12, 18, 24); trait(4);
  texte('POLICE', 0, 20, 11, '#fff', 4);
}
function dessineFaucon(p, t) {
  c.lineJoin = c.lineCap = 'round'; const h = p.etat === 'fonce' ? 8 : Math.sin(t * 16) * 38;
  poly(-22, -4, -50, -8, -46, 8, -22, 8); plein('#7b5233'); rond(0, 0, 28, 14); plein('#a87445');
  rond(5, 5, 18, 7); plein('#f1dcb8', 0); rond(25, -8, 13); plein('#7b5233'); rr(15, -20, 20, 7, 3); plein('#e8402f', 2.5); poly(35, -10, 47, -3, 34, 1); plein('#ffc62e');
  rond(28, -8, 4); plein('#ffe14d', 2); rond(29, -8, 1.6); plein(ENCRE, 0); ligne(20, -14, 33, -11); trait(3);
  c.beginPath(); c.moveTo(-14, 2); c.quadraticCurveTo(-24, -h * .6, -46, -h); c.quadraticCurveTo(-8, -h - 8, 12, 0); c.closePath(); plein('#8e6040');
}
function dessineTong(x, y, a) { c.save(); c.translate(x, y); c.rotate(a); c.lineJoin = c.lineCap = 'round'; rr(-18, -8, 36, 16, 8); plein('#ff5fa2'); ligne(-3, -6, 8, 0, -3, 6); trait(4, '#fff'); c.restore(); }
function dessineFiente(x, y, e = 1) { c.save(); c.translate(x, y); c.scale(e, e); c.beginPath(); c.moveTo(0, -13); c.quadraticCurveTo(9, 0, 8, 5); c.arc(0, 5, 8, 0, Math.PI); c.quadraticCurveTo(-9, 0, 0, -13); c.closePath(); plein('#fff', 2.5); rond(1, 5, 2.5); plein('#9fb55a', 0); c.restore(); }
function dessinePlume(x, y, e, pleine) { c.save(); c.translate(x, y); c.scale(e, e); c.rotate(.5); c.lineJoin = c.lineCap = 'round'; c.beginPath(); c.moveTo(0, 15); c.quadraticCurveTo(-13, 0, 0, -17); c.quadraticCurveTo(13, 0, 0, 15); plein(pleine ? '#fff' : 'rgba(27,39,69,.35)', 3); if (pleine) { ligne(0, 20, 0, -8); trait(2.5); } c.restore(); }

/* ---------- Décor ---------- */
function facade(x, w, h, mur, toit, n) {
  rr(x, -h, w, h, 0); plein(mur, 2.5); poly(x - 5, -h, x + 10, -h - 34, x + w - 10, -h - 34, x + w + 5, -h); plein(toit, 2.5);
  const nx = Math.max(2, Math.round(w / 44)), pas = w / nx;
  for (let i = 0; i < nx; i++) {
    const cx = x + pas * (i + .5);
    c.beginPath(); c.moveTo(cx - 15, 0); c.lineTo(cx - 15, -30); c.arc(cx, -30, 15, Math.PI, 0); c.lineTo(cx + 15, 0); c.closePath(); plein('#5d7391', 2.5);
    for (let j = 0; j < Math.floor((h - 62) / 50); j++) { const y = -h + 14 + j * 50; rr(cx - 8, y, 16, 26, 1); plein((i * 7 + j * 5 + n) % 4 ? '#9fd6e8' : '#ffe08a', 2); rr(cx - 15, y, 6, 26, 1); plein(['#5b8fc4', '#6fb0a2', '#d98a6a'][n % 3], 2); rr(cx + 9, y, 6, 26, 1); plein(['#5b8fc4', '#6fb0a2', '#d98a6a'][n % 3], 2); }
  }
}
function dessineVille() { // tuile de 1200
  let x = 0, i = 0; const l = [150, 100, 180, 130, 90, 170, 120, 140, 120], h = [190, 230, 170, 215, 255, 180, 235, 165, 205];
  for (const w of l) { facade(x, w, h[i], ['#fbf1dc', '#f2e3c4', '#fff8ea', '#f6dcc0'][i % 4], ['#61789a', '#d07b58', '#7488a6'][i % 3], i); x += w; i++; }
}
function dessineTour(phare) { // base en 0, sommet à -560
  c.lineJoin = 'round';
  if (phare) {
    poly(-52, 0, -34, -500, 34, -500, 52, 0); plein('#fff', 4);
    for (let i = 0; i < 3; i++) { const y = -90 - i * 150, a = 52 + 18 * y / 500, b = 52 + 18 * (y - 70) / 500; poly(-a, y, -b, y - 70, b, y - 70, a, y); plein('#d8432f', 4); }
    rr(-46, -514, 92, 16, 4); plein('#d8dfe8', 4); rr(-24, -556, 48, 44, 3); plein('#ffe88a', 4); ligne(0, -556, 0, -514); trait(3); rr(-40, -566, 80, 14, 5); plein('#d8432f', 4);
    rr(-13, -44, 26, 44, 12); plein('#24407c', 4);
  } else {
    rr(-78, -510, 156, 510, 2); plein('#e9dcc0', 4);
    c.fillStyle = '#d6c49d'; for (let i = 0; i < 26; i++) c.fillRect(-68 + (i * 53) % 116, -485 + i * 18, 22, 8);
    rr(-90, -540, 180, 34, 2); plein('#dccba5', 4); for (let i = 0; i < 5; i++) { rr(-90 + i * 38.5, -566, 26, 30, 1); plein('#e9dcc0', 4); }
    for (const [x, y] of [[-34, -420], [30, -330], [-20, -220], [32, -130]]) { rr(x - 7, y, 14, 42, 7); plein('#4a5b78', 3.5); }
    c.beginPath(); c.moveTo(-24, 0); c.lineTo(-24, -44); c.arc(0, -44, 24, Math.PI, 0); c.lineTo(24, 0); c.closePath(); plein('#7a4c2c', 4);
    ligne(66, -566, 66, -640); trait(5); poly(66, -640, 112, -628, 66, -614); plein('#24407c', 3);
  }
  // le nid
  c.lineCap = 'round'; c.beginPath(); c.moveTo(-52, -590); c.quadraticCurveTo(-42, -558, 0, -558); c.quadraticCurveTo(42, -558, 52, -590); c.closePath(); plein('#b27a3f', 4);
  for (let i = 0; i < 9; i++) { ligne(-50 + i * 11, -588 + (i % 3) * 4, -32 + i * 9, -566 + (i % 2) * 5); trait(3, i % 2 ? '#7a4c2c' : '#d9a866'); }
}
function dessineStand(k) {
  c.lineJoin = 'round'; const f = k === 'frites', a = f ? '#e8402f' : '#4fc3c0';
  rr(-95, -78, 190, 78, 6); plein(f ? '#ffc62e' : '#ffd9e2', 4); rr(-88, -190, 9, 115, 0); plein('#fff', 3); rr(79, -190, 9, 115, 0); plein('#fff', 3); rr(-102, -86, 204, 14, 4); plein('#fff', 4);
  for (let i = 0; i < 6; i++) { c.beginPath(); c.moveTo(-108 + i * 36, -200); c.lineTo(-108 + i * 36, -170); c.arc(-90 + i * 36, -170, 18, Math.PI, 0, true); c.lineTo(-72 + i * 36, -200); c.closePath(); plein(i % 2 ? '#fff' : a, 3); }
  rr(-108, -212, 216, 20, 5); plein(a, 4); rr(-70, -254, 140, 40, 8); plein('#24407c', 4); texte(f ? 'FRITES' : 'GLACES', 0, -233, 28, '#fff', 0);
  dessineObjet(f ? 'frites' : 'glace', 0, -36, 1.2);
}
function dessineEtendoir() { c.lineCap = 'round'; for (const x of [-85, 85]) { ligne(x, 0, x, -190); trait(11); ligne(x, 0, x, -190); trait(5, '#c98b45'); } c.beginPath(); c.moveTo(-85, -184); c.quadraticCurveTo(0, -168, 85, -184); trait(3); }
function dessineBateau(n) {
  c.lineJoin = c.lineCap = 'round'; const col = ['#d8432f', '#2f6fb8', '#fff', '#3d9a86'][n % 4];
  ligne(0, -20, 0, -250); trait(6); ligne(0, -20, 0, -250); trait(2.5, '#e6d3ae');
  if (n % 2) { poly(6, -240, 6, -50, 82, -50); plein('#fff', 3); poly(-6, -215, -6, -50, -55, -50); plein(n % 4 === 1 ? '#ffc62e' : '#f7a08c', 3); } else { ligne(0, -245, 80, -28); trait(2); ligne(0, -245, -72, -28); trait(2); rr(-4, -56, 78, 10, 5); plein('#5b8fc4', 3); }
  c.beginPath(); c.moveTo(-82, -30); c.lineTo(94, -34); c.quadraticCurveTo(80, 4, 60, 6); c.lineTo(-62, 6); c.closePath(); plein(col, 3.5); ligne(-76, -20, 86, -23); trait(3, col === '#fff' ? '#2f6fb8' : '#fff');
}
function dessineLampadaire() { ligne(0, 0, 0, -230); trait(11); ligne(0, 0, 0, -230); trait(5, '#3f5a72'); rr(-8, -14, 16, 14, 2); plein('#3f5a72'); poly(-14, -262, 14, -262, 9, -230, -9, -230); plein('#ffe88a'); poly(-18, -262, 18, -262, 0, -278); plein('#3f5a72'); }
function dessinePalmier() { c.lineCap = c.lineJoin = 'round'; c.beginPath(); c.moveTo(0, 0); c.quadraticCurveTo(-12, -90, 6, -185); trait(20); c.beginPath(); c.moveTo(0, 0); c.quadraticCurveTo(-12, -90, 6, -185); trait(13, '#b98550'); for (let i = 0; i < 7; i++) { c.save(); c.translate(6, -188); c.rotate(-Math.PI * i / 6 + .0); c.beginPath(); c.moveTo(0, 0); c.quadraticCurveTo(48, -28, 84, 16 * (i < 3 ? 1 : -1)); c.quadraticCurveTo(44, i < 3 ? 0 : -8, 0, 8); c.closePath(); plein(i % 2 ? '#4fa85a' : '#3a8f55', 3); c.restore(); } rr(-24, -28, 48, 28, 4); plein('#fff'); }
function dessineBitte() { rr(-9, -24, 18, 24, 3); plein('#3f4a66'); rr(-14, -34, 28, 13, 6); plein('#3f4a66'); }
