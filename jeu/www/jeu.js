'use strict';
// Mouette Racaille : règles, boucle de jeu et écrans.
const $ = id => document.getElementById(id), toile = $('jeu'), ctx = toile.getContext('2d', { alpha: false });
const L = 3600;              // longueur du quai ; il boucle sur lui-même
const COMBO = 4;            // secondes pour prolonger un combo
const DUREE = 90, SOL = 175; // hauteur de quai visible sous les pieds
const SEUILS = [5, 15, 28, 42, 58];
const NIDS = [{ x: 420, phare: false }, { x: 2220, phare: true }], NID_Y = -600;
const alea = (a, b) => a + Math.random() * (b - a), pioche = t => t[Math.random() * t.length | 0];
const borne = (v, a, b) => Math.max(a, Math.min(b, v));
const ecart = (a, b) => { let d = (a - b) % L; if (d > L / 2) d -= L; if (d < -L / 2) d += L; return d; }; // a - b, par le plus court
const nb = n => Math.round(n).toLocaleString('fr-FR');
const calme = matchMedia('(prefers-reduced-motion: reduce)').matches;

/* ---------- Sauvegarde ---------- */
const profil = { rec: 0, frites: 0, acquis: ['rien'], chap: 'rien', parties: 0, sons: true, mus: true };
try { Object.assign(profil, JSON.parse(localStorage.getItem('mouette') || '{}')); } catch (e) {}
const sauve = () => { try { localStorage.setItem('mouette', JSON.stringify(profil)); } catch (e) {} };

/* ---------- Écran ---------- */
let W, H, ech, haut, sprites = {};
function taille() {
  const w = innerWidth, h = innerHeight, d = Math.min(devicePixelRatio || 1, 2);
  toile.width = w * d; toile.height = h * d;
  const s = Math.min(w / 540, h / 960); W = w / s; H = h / s; ech = s * d; haut = $('encoche').offsetHeight / s; sprites = {};
}
addEventListener('resize', taille);
// Dessine une fois un décor fixe dans une image, puis la réutilise.
function decor(cle, x, y, g, h, l, b, fn) { // marges autour de l'origine
  let s = sprites[cle];
  if (!s) { s = document.createElement('canvas'); s.width = Math.ceil((g + l) * ech); s.height = Math.ceil((h + b) * ech); const k = s.getContext('2d'); k.scale(ech, ech); k.translate(g, h); sur(k, fn); sprites[cle] = s; }
  if (x + l < 0 || x - g > W) return;
  c.drawImage(s, Math.round((x - g) * ech) / ech, Math.round((y - h) * ech) / ech, s.width / ech, s.height / ech); // calé au pixel : pas de couture visible
}

/* ---------- État ---------- */
let etat = 'menu', J = null, m, cam = 0, temps = 0, gel = 0, secousse = 0;
let gens = [], chasseurs = [], tirs = [], fientes = [], chutes = [], etals = [], parts = [], bulles = [], textes = [], nuages = [];

function nouvelObjet(enfant) {
  const l = Object.keys(OBJETS).filter(k => OBJETS[k].freq && !(OBJETS[k].enfant && !enfant) && !(enfant && ['perruque', 'dentier', 'sac'].includes(k)));
  let t = 0; for (const k of l) t += OBJETS[k].freq; t *= Math.random();
  for (const k of l) if ((t -= OBJETS[k].freq) < 0) return k; return 'frites';
}
function habille(p) {
  const enfant = Math.random() < .2;
  Object.assign(p, {
    e: enfant ? .74 : alea(.95, 1.06), enfant, objet: nouvelObjet(enfant), peau: pioche(['#ffd3b0', '#f2b98c', '#c98a5c', '#8d5a3b', '#ffc9a3']),
    chev: pioche(['#3b2a20', '#7a4a26', '#e2b04a', '#b8472a', '#dfe3e8', '#2b2b38']), haut: pioche(['#4fc3c0', '#ff7f66', '#ffc62e', '#8fcf6a', '#fff', '#b28ae0', '#ff9ec0']),
    bas: pioche(['#3d5a96', '#c9a56a', '#4a4a5c', '#d86a4a']), coif: Math.random() * 3 | 0, robe: Math.random() < .3, dir: Math.random() < .5 ? 1 : -1,
    v: alea(28, 62), chauve: false, colere: 0, sonne: 0, fiente: 0, garde: 0, mefie: 0, saut: 0, vs: 0, vide: 0, tong: false,
  });
  p.raye = !p.robe && Math.random() < .3; if (p.raye) p.haut = '#fff';
}
function peuple() {
  gens = []; for (let i = 0; i < 24; i++) { const p = { x: i * L / 24 + alea(-40, 40) }; habille(p); gens.push(p); }
  etals = [];
  for (const [x, k] of [[1020, 'frites'], [3020, 'glace']]) for (const d of [-55, 55]) etals.push({ x: x + d, y: -108, k, plein: true, t: 0 });
  for (const d of [-42, 0, 42]) etals.push({ x: 1640 + d, y: -160, k: 'slip', plein: true, t: 0, coul: pioche(['#fff', '#ffd9e2', '#bfe6ff']) });
  chasseurs = []; tirs = []; fientes = []; chutes = []; parts = []; bulles = []; textes = [];
}
function nouvelleMouette() { m = { x: 760, y: -430, vx: 150, vy: 0, face: 1, flap: 0, cri: 0, inv: 0, sac: [], a: 0 }; cam = m.x; }
for (let i = 0; i < 7; i++) nuages.push({ x: i * 210 + alea(0, 80), y: alea(.1, .5), e: alea(.6, 1.2) });

const DEFIS = [
  { t: 'Vole 2 perruques', f: () => J.vols.perruque || 0, n: 2 }, { t: 'Avale 12 casse-croûtes', f: () => J.bouffe, n: 12 },
  { t: 'Touche 6 cibles à la fiente', f: () => J.touches, n: 6 }, { t: 'Atteins le combo ×5', f: () => J.maxMult, n: 5 },
  { t: 'Rapporte 3 objets en un seul voyage', f: () => J.maxPrise, n: 3 }, { t: 'Vole 3 téléphones', f: () => J.vols.telephone || 0, n: 3 },
  { t: 'Vole 3 slips sur le fil', f: () => J.vols.slip || 0, n: 3 }, { t: 'Atteins 4 étoiles de recherche', f: () => J.niv, n: 4 },
  { t: 'Rapporte 8 objets au nid', f: () => J.livres, n: 8 },
];
function demarre() {
  J = { score: 0, reste: DUREE, pv: 3, mun: 3, combo: 0, tc: 0, mult: 1, chaleur: 0, niv: 0, vols: {}, bouffe: 0, touches: 0, livres: 0, maxMult: 1, maxPrise: 0, total: 0, defi: pioche(DEFIS), defiOk: false, tuto: profil.parties ? -1 : 0, tt: 0, bandeau: null, ren: 0, sec: 0, tTong: 0 };
  peuple(); nouvelleMouette(); doigts.clear(); manche = null; etat = 'jeu'; gel = 0; montre(null); $('bPause').hidden = false;
  if (J.tuto < 0) bandeau('Défi : ' + J.defi.t, 3);
  Son.init(); Son.actif = true; Son.vite = 0; Son.pas = 0; Son.joue('cri'); m.cri = .5;
}
const bandeau = (t, d = 2, col = '#fff') => { J.bandeau = { t, d, d0: d, col }; };
const vibre = n => { try { navigator.vibrate && navigator.vibrate(n); } catch (e) {} };

/* ---------- Commandes ---------- */
const doigts = new Map(), touches = {}; let manche = null;
toile.addEventListener('pointerdown', e => {
  e.preventDefault(); if (etat !== 'jeu') return; Son.init();
  if (manche && doigts.has(manche.id)) { lacheFiente(); return; }
  try { toile.setPointerCapture(e.pointerId); } catch (x) {}
  manche = { id: e.pointerId, ox: e.clientX, oy: e.clientY, x: e.clientX, y: e.clientY, t: performance.now(), bouge: 0 }; doigts.set(e.pointerId, 1);
});
toile.addEventListener('pointermove', e => {
  if (!manche || e.pointerId !== manche.id) return;
  manche.x = e.clientX; manche.y = e.clientY;
  let dx = manche.x - manche.ox, dy = manche.y - manche.oy; const d = Math.hypot(dx, dy), R = 62;
  manche.bouge = Math.max(manche.bouge, d);
  if (d > R) { manche.ox = manche.x - dx / d * R; manche.oy = manche.y - dy / d * R; } // la base suit le pouce
});
function leve(e) {
  doigts.delete(e.pointerId); if (!manche || e.pointerId !== manche.id) return;
  if (e.type === 'pointerup' && manche.bouge < 14 && performance.now() - manche.t < 260) lacheFiente();
  manche = null;
}
toile.addEventListener('pointerup', leve); toile.addEventListener('pointercancel', leve);
addEventListener('contextmenu', e => e.preventDefault());
addEventListener('keydown', e => {
  if (e.key === 'Escape' || e.key === 'p') { if (etat === 'jeu') pause(); else if (etat === 'pause') reprend(); }
  if (etat !== 'jeu') return; if (e.key.startsWith('Arrow') || e.key === ' ') e.preventDefault();
  if (e.key === ' ' && !e.repeat) lacheFiente(); touches[e.key] = true;
});
addEventListener('keyup', e => { delete touches[e.key]; });
function commande() {
  let x = (touches.ArrowRight ? 1 : 0) - (touches.ArrowLeft ? 1 : 0), y = (touches.ArrowDown ? 1 : 0) - (touches.ArrowUp ? 1 : 0);
  if (x || y) { const d = Math.hypot(x, y); return [x / d, y / d]; }
  if (!manche) return null;
  x = manche.x - manche.ox; y = manche.y - manche.oy; const d = Math.hypot(x, y); if (d < 7) return manche.bouge > 14 ? [0, 0] : null;
  const f = Math.min(1, d / 46); return [x / d * f, y / d * f];
}

/* ---------- Effets ---------- */
function eclats(x, y, n, col, v = 220) { for (let i = 0; i < n; i++) { const a = alea(0, 6.3), s = alea(.3, 1) * v; parts.push({ x, y, vx: Math.cos(a) * s, vy: Math.sin(a) * s - 80, t: alea(.3, .7), r: alea(3, 7), col: Array.isArray(col) ? pioche(col) : col }); } }
function flotte(t, x, y, col = '#fff', s = 28) { textes.push({ t, x, y, d: 1, col, s }); }
function dit(p, t, d = 1.7) { bulles = bulles.filter(b => b.p !== p); bulles.push({ p, t, d }); if (bulles.length > 3) bulles.shift(); }

/* ---------- Règles ---------- */
function chauffe(n) {
  J.chaleur += n;
  while (J.niv < 5 && J.chaleur >= SEUILS[J.niv]) {
    J.niv++; Son.vite = J.niv; Son.joue(J.niv === 3 ? 'sifflet' : 'alerte');
    bandeau(['', 'Les touristes sortent les tongs !', "Le vendeur a pris l'épuisette !", 'Police municipale !', 'Drone de surveillance !', 'Ils ont lâché le faucon !'][J.niv], 2.2, '#ffc62e');
  }
}
function enchaine(n = 1) { J.combo += n; J.tc = COMBO; J.mult = Math.min(8, 1 + (J.combo / 4 | 0)); if (J.mult > J.maxMult) J.maxMult = J.mult; }
function gagne(pts, x, y, col) { const g = Math.round(pts * J.mult); J.score += g; flotte('+' + nb(g), x, y, col, 26 + J.mult * 2); }
function prend(k, x, y, coul) {
  enchaine(); J.vols[k] = (J.vols[k] || 0) + 1; J.total++; m.cri = .3; gel = .05; vibre(15); Son.joue('vol', J.combo);
  const o = OBJETS[k];
  if (o.bouffe) { J.bouffe++; J.mun = Math.min(6, J.mun + 1); gagne(o.pts, x, y - 30, '#fff'); eclats(x, y, 9, ['#ffd34d', '#ff9a2e', '#fff']); chauffe(1); }
  else { m.sac.push({ k, coul }); flotte(o.nom[0].toUpperCase() + o.nom.slice(1) + ' !', x, y - 30, '#7fe3f5', 26); eclats(x, y, 9, ['#7fe3f5', '#fff']); chauffe(1.4); }
}
function vole(p) {
  const k = p.objet; if (!OBJETS[k].bouffe && m.sac.length >= 4) { if (temps > (m.plein || 0)) { m.plein = temps + 1.5; flotte('Pattes pleines : au nid !', m.x, m.y - 50, '#ffc62e', 24); Son.joue('non'); } return; }
  const [ax, ay] = ancre(k, false); prend(k, p.x + ax * p.dir * p.e, ay * p.e);
  if (k === 'perruque') p.chauve = true;
  p.objet = null; p.colere = 4.5; p.vide = 9; p.tong = J.niv >= 1 && temps > J.tTong && Math.random() < .3 + J.niv * .08; p.delai = 1.2; if (p.tong) J.tTong = temps + 5; // un seul lanceur à la fois
  dit(p, pioche(OBJETS[k].cris));
}
function lacheFiente() {
  if (J.mun <= 0) { Son.joue('non'); flotte('Ventre vide !', m.x, m.y - 40, '#ffc62e', 24); return; }
  J.mun--; fientes.push({ x: m.x - m.face * 10, y: m.y + 18, vx: m.vx * .55, vy: Math.max(80, m.vy) }); Son.joue('pout'); if (J.tuto === 2) J.tuto = 3, J.tt = 0;
}
function souille(p, gens_) {
  J.touches++; enchaine(); gagne(gens_ ? 40 : 90, p.x, p.y ? p.y - 30 : -150, '#dff5c0'); p.sonne = gens_ ? 3 : 4.5; p.fiente = 7; p.etat = null; p.te = 0; p.garde = 0; eclats(p.x, p.y || -120, 12, '#fff'); Son.joue('plouf'); vibre(25); chauffe(.6);
  if (gens_) dit(p, pioche(['Beurk !', 'Dans les cheveux !', 'Ça porte bonheur...', "J'avais un entretien !"]));
}
function blesse(cause) {
  if (m.inv > 0 || etat !== 'jeu' || J.reste <= 0) return;
  J.pv--; m.inv = 2.8; J.combo = 0; J.mult = 1; J.tc = 0; secousse = .35; gel = .09; vibre([60, 40, 60]); Son.joue('aie'); eclats(m.x, m.y, 16, ['#fff', '#b4c0d1'], 300); J.cause = cause;
  for (const o of m.sac) chutes.push({ k: o.k, coul: o.coul, x: m.x, y: m.y, vx: alea(-160, 160), vy: -220, t: 7, pose: false, tab: .5 }); m.sac = [];
  if (J.pv <= 0) finit(true); else flotte(cause, m.x, m.y - 50, '#ff8a6b', 28);
}
function livre(nid) {
  const n = m.sac.length, bonus = 1 + (n - 1) * .25; let s = 0; for (const o of m.sac) s += OBJETS[o.k].pts; enchaine(n); J.livres += n; J.maxPrise = Math.max(J.maxPrise, n); J.reste += n;
  gagne(s * bonus, m.x, NID_Y - 30, '#ffc62e'); flotte('+' + n + ' s', m.x + 70, NID_Y + 20, '#a9f0a0', 24); m.sac = []; Son.joue('nid'); vibre([20, 30, 20]); eclats(m.x, NID_Y, 22, ['#ffc62e', '#fff', '#7fe3f5'], 320); m.cri = .5; if (J.tuto === 3) J.tuto = -1;
  if (n >= 3 && J.pv < 3) { J.pv++; flotte('+1 plume', m.x - 70, NID_Y + 20, '#fff', 26); }
}

/* ---------- Mise à jour ---------- */
function majMouette(dt) {
  let v = etat === 'jeu' ? commande() : null; const lent = 1 - m.sac.length * .05;
  let tx, ty, k = 9;
  if (v) { tx = v[0] * 440 * lent; ty = v[1] * (v[1] > 0 ? 640 : 460) * lent; if (Math.abs(v[0]) > .15) m.face = Math.sign(v[0]); }
  else { tx = m.face * (etat === 'jeu' ? 130 : 110); ty = m.y > -300 ? -170 : Math.sin(temps * 2) * 16; k = 3.5; }
  m.vx += (tx - m.vx) * Math.min(1, k * dt); m.vy += (ty - m.vy) * Math.min(1, k * dt);
  m.x += m.vx * dt; m.y += m.vy * dt;
  const plafond = -(H - SOL - haut - 165); if (m.y > -28) { m.y = -28; m.vy = Math.min(0, m.vy); } if (m.y < plafond) { m.y = plafond; m.vy = Math.max(0, m.vy); }
  m.flap += dt * (m.vy > 220 ? 3 : m.vy < -60 ? 21 : 11); m.a += (borne(m.vy / 640, -.6, .95) - m.a) * Math.min(1, 10 * dt);
  m.cri -= dt; m.inv -= dt;
  cam += (m.x + m.face * 75 - cam) * Math.min(1, 3.6 * dt);
}
function majGens(dt) {
  const vit = Math.hypot(m.vx, m.vy);
  for (const p of gens) {
    const d = ecart(m.x, p.x), ad = Math.abs(d); p.fiente -= dt;
    if (p.saut > 0 || p.vs > 0) { p.saut += p.vs * dt; p.vs -= 900 * dt; if (p.saut <= 0) { p.saut = 0; p.vs = 0; } }
    if (p.sonne > 0) { p.sonne -= dt; if (p.objet && etat === 'jeu') essaie(p, d); continue; }
    if (p.colere > 0) {
      p.colere -= dt; p.dir = d > 0 ? 1 : -1; if (ad > 30) p.x += p.dir * 120 * dt; if (!p.saut && Math.random() < dt * 2.5) p.vs = 260;
      if (p.tong && (p.delai -= dt) < 0) { p.tong = false; if (ad < 420) lance('tong', p.x + p.dir * 20, -110, 1); }
      continue;
    }
    p.x += p.dir * p.v * dt * (p.garde > 0 ? .3 : 1); if (Math.random() < dt * .04) p.dir *= -1;
    if (!p.objet) { if ((p.vide -= dt) < 0 && ad > W / 2 + 90) habille(p); continue; }
    if (etat !== 'jeu') continue;
    if (p.garde > 0) p.garde -= dt;
    else if (ad < 170 && m.y > -290 && vit < 260) { p.mefie += dt; if (p.mefie > 1.1) { p.garde = 1.8; p.mefie = 0; dit(p, pioche(['Pas touche !', 'Je te vois...', 'Ouste !']), 1.2); } } else p.mefie = Math.max(0, p.mefie - dt);
    essaie(p, d);
  }
}
function essaie(p, d) { if (p.garde > 0 || m.inv > 2.2) return; const [ax, ay] = ancre(p.objet, false); if (Math.hypot(d - ax * p.dir * p.e, m.y + 8 - ay * p.e) < 50) vole(p); }
function lance(type, x, y, prec) {
  const dx = ecart(m.x, x), dy = m.y - y, v = type === 'tong' ? 400 : 560, g = type === 'tong' ? 380 : 220, t = borne(Math.hypot(dx, dy) / v, .25, 1.2);
  tirs.push({ type, x, y, vx: (dx + m.vx * t * .45 * prec) / t + alea(-30, 30), vy: (dy + m.vy * t * .3 * prec) / t - g * t / 2 + alea(-30, 30), g, a: 0, t: 2.2 });
  Son.joue(type === 'eau' ? 'eau' : 'swing');
}
function majChasse(dt) {
  J.ren -= dt; const n = k => chasseurs.filter(q => q.k === k).length, bord = () => m.x + (Math.random() < .5 ? -1 : 1) * (W / 2 + 140);
  if (J.ren < 0) {
    J.ren = 1; let k = null;
    if (n('vendeur') < (J.niv >= 5 ? 2 : J.niv >= 2 ? 1 : 0)) k = 'vendeur'; else if (n('police') < (J.niv >= 5 ? 2 : J.niv >= 3 ? 1 : 0)) k = 'police';
    else if (J.niv >= 4 && !n('drone') && temps > (J.tDrone || 0)) k = 'drone'; else if (J.niv >= 5 && !n('faucon')) k = 'faucon';
    if (k) chasseurs.push({ k, x: bord(), y: k === 'drone' || k === 'faucon' ? -500 : 0, vx: 0, vy: 0, dir: 1, etat: null, te: 0, att: 1.2, sonne: 0, fiente: 0, saut: 0, colere: 1, peau: '#ffc9a3' });
  }
  for (const q of chasseurs) {
    const d = ecart(m.x, q.x), ad = Math.abs(d); q.att -= dt; q.fiente -= dt; q.te += dt;
    if (q.sonne > 0) { q.sonne -= dt; q.saut = Math.max(0, q.saut - 500 * dt); continue; }
    if (q.k === 'vendeur') {
      if (!q.etat) { q.dir = d > 0 ? 1 : -1; q.saut = Math.max(0, q.saut - 420 * dt); if (ad > 70) q.x += q.dir * 135 * dt; if (ad < 140 && m.y > -300 && q.att < 0) { q.etat = 'arme'; q.te = 0; } }
      else if (q.etat === 'arme') { if (q.te > .6) { q.etat = 'frappe'; q.te = 0; Son.joue('swing'); } }
      else { q.saut = Math.sin(Math.min(1, q.te / .36) * Math.PI) * 75; q.x += q.dir * 210 * dt; const [fx, fy] = filet(q); if (Math.hypot(d - fx * q.dir, m.y - fy + q.saut) < 42) blesse("Dans l'épuisette !"); if (q.te > .36) { q.etat = null; q.att = 2.6; } }
    } else if (q.k === 'police') {
      if (!q.etat) { q.dir = d > 0 ? 1 : -1; if (ad > 190) q.x += q.dir * 150 * dt; q.vise = 0; if (ad < 330 && q.att < 0) { q.etat = 'arme'; q.te = 0; Son.joue('sifflet'); } }
      else { if (q.te < .6) { q.dir = d > 0 ? 1 : -1; q.vise = Math.atan2(m.y + 76, ad); q.cx = d; q.cy = m.y; } else if (q.te - .6 > (q.tire || 0) * .09) { q.tire = (q.tire || 0) + 1; const a = Math.atan2(q.cy + 76, q.cx) - .08; tirs.push({ type: 'eau', x: q.x + q.dir * 14 + Math.cos(a) * 46, y: -76 + Math.sin(a) * 46, vx: Math.cos(a) * 610, vy: Math.sin(a) * 610, g: 170, a: 0, t: 1.5 }); Son.joue('eau'); } if (q.tire >= 5) { q.etat = null; q.tire = 0; q.att = 3.6; } }
    } else if (q.k === 'drone') {
      const v = q.att > 0 ? -160 : 205, r = Math.hypot(d, m.y - q.y) || 1; q.vx += (d / r * v - q.vx) * 2 * dt; q.vy += ((m.y - q.y) / r * v - q.vy) * 2 * dt; q.x += q.vx * dt; q.y = Math.min(-90, q.y + q.vy * dt); if (r < 46 && m.inv <= 0) { blesse('Drone dans les plumes !'); q.att = 3.5; }
    } else {
      const r = Math.hypot(d, m.y - q.y) || 1;
      if (!q.etat) { q.dir = d > 0 ? 1 : -1; const bx = d - q.dir * 215, by = m.y - 120 - q.y; q.x += borne(bx * 2, -420, 420) * dt; q.y = Math.min(-120, q.y + borne(by * 2, -300, 300) * dt); q.a = 0; if (q.att < 0 && Math.abs(bx) < 110) { q.etat = 'arme'; q.te = 0; } }
      else if (q.etat === 'arme') { q.dir = d > 0 ? 1 : -1; if (q.te > .65) { q.etat = 'fonce'; q.te = 0; q.vx = d / r * 780; q.vy = (m.y - q.y) / r * 780; Son.joue('swing'); } }
      else { q.x += q.vx * dt; q.y = Math.min(-60, q.y + q.vy * dt); q.a = Math.atan2(q.vy, Math.abs(q.vx)); if (r < 44) blesse('Le faucon t\'a eu !'); if (q.te > .75) { q.etat = null; q.att = 2.6; } }
    }
  }
  chasseurs = chasseurs.filter(q => !q.mort);
}
function majProjectiles(dt) {
  for (const t of tirs) { t.x += t.vx * dt; t.y += t.vy * dt; t.vy += t.g * dt; t.a += 12 * dt; t.t -= dt; if (Math.hypot(ecart(m.x, t.x), m.y - t.y) < (t.type === 'eau' ? 30 : 36) && m.inv <= 0) { blesse(t.type === 'eau' ? 'Douche froide !' : 'Tong en pleine poire !'); t.t = 0; } if (t.y > 0) t.t = 0; }
  tirs = tirs.filter(t => t.t > 0);
  for (const f of fientes) {
    f.x += f.vx * dt; f.y += f.vy * dt; f.vy += 1100 * dt; f.vx *= 1 - .8 * dt;
    for (const q of chasseurs) { if (f.fin) break; const v = q.k === 'drone' || q.k === 'faucon'; if (Math.abs(ecart(f.x, q.x)) < 40 && (v ? Math.abs(f.y - q.y) < 32 : f.y > -140 - q.saut)) {
      f.fin = true; if (q.k === 'drone') { q.mort = true; J.tDrone = temps + 9; souille(q, false); gagne(250, q.x, q.y - 60, '#ffc62e'); eclats(q.x, q.y, 24, ['#dfe5ee', '#ff3b2f', '#ffc62e'], 340); bandeau('Drone abattu !', 1.4); } else if (q.k === 'faucon') { souille(q, false); q.sonne = 2; q.att = 4; } else souille(q, false); } }
    if (!f.fin) for (const p of gens) if (p.sonne <= 0 && Math.abs(ecart(f.x, p.x)) < 32 * p.e && f.y > -128 * p.e) { f.fin = true; souille(p, true); break; }
    if (!f.fin && f.y > 0) { f.fin = true; eclats(f.x, -4, 6, '#fff', 120); parts.push({ x: f.x, y: 4, vx: 0, vy: 0, t: 6, r: 11, col: '#fff', plat: true }); Son.joue('plouf'); }
  }
  fientes = fientes.filter(f => !f.fin);
  for (const o of chutes) {
    if (!o.pose) { o.x += o.vx * dt; o.y += o.vy * dt; o.vy += 900 * dt; if (o.y > -16) { o.y = -16; o.pose = true; } } o.t -= dt; o.tab -= dt;
    if (o.tab < 0 && m.sac.length < 4 && Math.hypot(ecart(m.x, o.x), m.y - o.y) < 52) { o.t = 0; m.sac.push({ k: o.k, coul: o.coul }); Son.joue('vol', 2); flotte('Rattrapé !', o.x, o.y - 40, '#7fe3f5', 24); }
  }
  chutes = chutes.filter(o => o.t > 0);
}
function maj(dt) {
  temps += dt; if (secousse > 0) secousse -= dt; if (gel > 0) { gel -= dt; return; }
  majMouette(dt); majGens(dt);
  for (const p of parts) { p.t -= dt; if (!p.plat) { p.x += p.vx * dt; p.y += p.vy * dt; p.vy += 500 * dt; } } parts = parts.filter(p => p.t > 0);
  for (const t of textes) { t.d -= dt; t.y -= 55 * dt; } textes = textes.filter(t => t.d > 0);
  for (const b of bulles) b.d -= dt; bulles = bulles.filter(b => b.d > 0);
  if (etat !== 'jeu') return;
  if (J.tuto < 0 || J.tuto > 1) J.reste -= dt; J.tt += dt; // le chrono attend le premier vol
  if (J.tuto === 0 && manche && manche.bouge > 30 && J.tt > .8 || J.tuto === 0 && touches.ArrowDown) J.tuto = 1, J.tt = 0;
  if (J.tuto === 1 && J.total) J.tuto = 2, J.tt = 0;
  if (J.tuto === 2 && J.tt > 9) J.tuto = 3, J.tt = 0; if (J.tuto === 3 && J.tt > 14) J.tuto = -1;
  if (J.bandeau && (J.bandeau.d -= dt) < 0) J.bandeau = null;
  if (J.tc > 0 && (J.tc -= dt) <= 0) { J.combo = 0; J.mult = 1; }
  for (const e of etals) { if (!e.plein) { if ((e.t -= dt) < 0) e.plein = true; } else if (Math.hypot(ecart(m.x, e.x), m.y + 6 - e.y) < 46 && m.inv < 2.2 && (OBJETS[e.k].bouffe || m.sac.length < 4)) { e.plein = false; e.t = 14; prend(e.k, e.x, e.y, e.coul); } }
  majChasse(dt); if (etat !== 'jeu') return; majProjectiles(dt); if (etat !== 'jeu') return;
  if (m.sac.length) for (const n of NIDS) if (Math.abs(ecart(m.x, n.x)) < 75 && Math.abs(m.y - NID_Y) < 75) { livre(n); break; }
  if (!J.defiOk && J.defi.f() >= J.defi.n) { J.defiOk = true; bandeau('Défi réussi : +100 frites', 2.4, '#a9f0a0'); Son.joue('nid'); }
  const s = Math.ceil(J.reste); if (s <= 10 && s !== J.sec) Son.joue('tic'); J.sec = s;
  if (J.reste <= 0) finit(false);
}

/* ---------- Rendu ---------- */
const CIELS = [[0, '#4fb8dc', '#c9eef0'], [.55, '#5aa9d6', '#ffe9bd'], [.85, '#6a6fb5', '#ffab7a'], [1, '#3e4686', '#ff8568']];
const hex = h => [1, 3, 5].map(i => parseInt(h.substr(i, 2), 16)), mel = (a, b, t) => { a = hex(a); b = hex(b); return 'rgb(' + a.map((v, i) => Math.round(v + (b[i] - v) * t)) + ')'; };
function ciel() {
  const p = J && etat !== 'menu' ? borne(1 - J.reste / DUREE, 0, 1) : .12; let i = 0; while (i < CIELS.length - 2 && p > CIELS[i + 1][0]) i++;
  const a = CIELS[i], b = CIELS[i + 1], t = borne((p - a[0]) / (b[0] - a[0]), 0, 1), y0 = H - SOL;
  const g = c.createLinearGradient(0, 0, 0, y0 - 100); g.addColorStop(0, mel(a[1], b[1], t)); g.addColorStop(1, mel(a[2], b[2], t)); c.fillStyle = g; c.fillRect(0, 0, W, H);
  c.globalAlpha = .9; rond(W * .74, y0 - 640 + p * 420, 46); plein(mel('#fff3b8', '#ff6a4d', p), 0); c.globalAlpha = 1;
  for (const n of nuages) { const l = 1470, x = ((n.x - cam * .12 * n.e + temps * 5) % l + l) % l - 160, y = haut + 130 + n.y * (y0 - 520); if (x > W + 100) continue; c.globalAlpha = .82; c.fillStyle = '#fff'; for (const [dx, dy, r] of [[-34, 4, 20], [-8, -8, 28], [24, 0, 24], [46, 8, 14]]) { c.beginPath(); c.arc(x + dx * n.e, y + dy * n.e, r * n.e, 0, 7); c.fill(); } c.globalAlpha = 1; }
  return p;
}
function rendu() {
  c = ctx; c.setTransform(ech, 0, 0, ech, 0, 0); const p = ciel(), y0 = H - SOL;
  if (secousse > 0 && !calme) c.translate(alea(-9, 9) * secousse * 3, alea(-9, 9) * secousse * 3);
  const X = x => W / 2 + ecart(x, cam);
  // ville au loin
  { const l = 1200, o = ((-cam * .35) % l + l) % l; for (let x = o - l; x < W; x += l) for (let i = 0; i < 2; i++) { const g = i * 600; decor('ville' + i, x + g, y0 - 118, 0, 300, 602, 2, () => { c.save(); c.beginPath(); c.rect(0, -300, 602, 302); c.clip(); c.translate(-g, 0); dessineVille(); if (i) { c.translate(1200, 0); dessineVille(); } c.restore(); }); } }
  c.fillStyle = mel('#2f9fb8', '#5a5a9a', p); c.fillRect(-20, y0 - 118, W + 40, 120); c.fillStyle = 'rgba(255,255,255,.4)';
  for (let i = 0; i < 16; i++) { const l = W + 120, x = ((i * 97 - cam * (.4 + i * .02)) % l + l) % l - 60; c.fillRect(x + Math.sin(temps * 2 + i) * 7, y0 - 108 + i * 5, 26 + i * 2, 3); }
  for (let i = 0; i < 7; i++) { const l = 7 * 330, x = ((i * 330 - cam * .62) % l + l) % l - 200; decor('bat' + i % 4, x, y0 - 42 + Math.sin(temps * 1.5 + i) * 4, 100, 262, 110, 12, () => dessineBateau(i % 4)); }
  // quai
  c.fillStyle = mel('#e7d6b2', '#b89aa0', p); c.fillRect(-20, y0 - 22, W + 40, SOL + 50); c.fillStyle = ENCRE; c.fillRect(-20, y0 - 25, W + 40, 4);
  c.strokeStyle = 'rgba(27,39,69,.16)'; c.lineWidth = 3; for (let r = 0; r < 5; r++) { const y = y0 + 14 + r * 36; ligne(-20, y, W + 20, y); c.stroke(); const l = 90, o = ((-cam + r * 45) % l + l) % l; for (let x = o - l; x < W; x += l) { ligne(x, y, x, y + 36); c.stroke(); } }
  c.translate(0, y0);
  for (let i = 0; i < 9; i++) { const x = X(i * 400 + 190); decor('lamp', x, -12, 24, 284, 24, 4, dessineLampadaire); decor('bitte', x + 90, -14, 18, 40, 18, 4, dessineBitte); }
  for (const x of [700, 1350, 1930, 2620, 3380]) decor('palm', X(x), -8, 96, 290, 104, 4, dessinePalmier);
  for (const n of NIDS) { decor('tour' + n.phare, X(n.x), -6, 100, 650, 120, 6, () => dessineTour(n.phare)); if (etat === 'jeu' && m.sac.length) { const x = X(n.x), y = NID_Y - 62 + Math.sin(temps * 7) * 8; poly(x - 20, y - 18, x + 20, y - 18, x, y + 12); plein('#ffc62e', 4); } }
  decor('sf', X(1020), 0, 116, 262, 116, 6, () => dessineStand('frites')); decor('sg', X(3020), 0, 116, 262, 116, 6, () => dessineStand('glace')); decor('fil', X(1640), 0, 96, 200, 96, 6, dessineEtendoir);
  for (const e of etals) if (e.plein) { const x = X(e.x); if (x > -40 && x < W + 40) dessineObjet(e.k, x, e.y, 1, Math.sin(temps * 2 + e.x) * .06, e.coul); }
  for (const q of parts) if (q.plat) { rond(X(q.x), q.y, q.r * 1.6, q.r * .5); plein('#fff', 2.5); }
  // personnages
  const pose = (q, fn, e = 1) => { const x = X(q.x); if (x < -150 || x > W + 150) return; c.fillStyle = 'rgba(27,39,69,.18)'; if (!q.y) { rond(x, 3, 26 * e, 6); c.fill(); } c.save(); c.translate(x, q.y || 0); c.scale(q.dir * e, e); fn(q, temps); c.restore(); };
  for (const q of gens) pose(q, dessinePassant, q.e);
  for (const q of gens) if (q.tong && q.colere > 0 && !(q.sonne > 0)) { const x = X(q.x), y = -140 * q.e - q.saut; dessineTong(x + 24 * q.dir, y, temps * 9); texte('!', x - 14 * q.dir, y - 22, 44, '#ff4a35', 9); } // prévient avant le lancer
  for (const q of chasseurs) {
    if (q.k === 'police' && q.etat && q.te < .6) { c.setLineDash([10, 12]); ligne(X(q.x), -80, X(m.x), m.y); trait(4, 'rgba(255,70,50,.8)'); c.setLineDash([]); }
    pose(q, { vendeur: dessineVendeur, police: dessinePolicier, drone: (a, t) => { c.scale(a.dir, 1); dessineDrone(a, t); }, faucon: (a, t) => { c.rotate(a.a || 0); dessineFaucon(a, t); if (a.sonne > 0) etoiles(0, -34, t); } }[q.k]);
    if (q.etat === 'arme') texte('!', X(q.x), (q.y || -130) - 50, 54, '#ff4a35', 9);
  }
  for (const o of chutes) if (o.t > 2 || Math.sin(temps * 20) > 0) dessineObjet(o.k, X(o.x), o.y, 1, o.pose ? 0 : temps * 6, o.coul);
  for (const f of fientes) dessineFiente(X(f.x), f.y);
  for (const t of tirs) if (t.type === 'tong') dessineTong(X(t.x), t.y, t.a); else { rond(X(t.x), t.y, 11, 7, Math.atan2(t.vy, t.vx)); plein('#7fe3f5', 2.5); }
  // mouette
  c.fillStyle = 'rgba(27,39,69,.2)'; rond(X(m.x), 4, borne(34 + m.y * .03, 12, 34), 6); c.fill();
  if (!(m.inv > 0 && Math.sin(temps * 28) > .3)) {
    c.save(); c.translate(X(m.x), m.y); c.scale(m.face, 1); c.rotate(m.a);
    m.sac.forEach((o, i) => dessineObjet(o.k, -8 + (i % 2) * 9, 36 + i * 17, .8, Math.sin(temps * 6 + i) * .2 - m.a * .6, o.coul));
    dessineMouette({ flap: m.flap, cri: m.cri > 0, chapeau: profil.chap, touche: m.inv > 1.8 }); c.restore();
  }
  for (const q of parts) if (!q.plat) { c.globalAlpha = Math.min(1, q.t * 3); rond(X(q.x), q.y, q.r); plein(q.col, 1.5); } c.globalAlpha = 1;
  for (const b of bulles) bulle(b, X);
  for (const t of textes) { c.globalAlpha = Math.min(1, t.d * 2.5); c.font = t.s + "px 'Lilita One',sans-serif"; const l = c.measureText(t.t).width / 2 + 10; texte(t.t, borne(X(t.x), l, W - l), t.y, t.s, t.col); } c.globalAlpha = 1;
  c.translate(0, -y0);
  if (etat === 'jeu' || etat === 'pause') { fleches(X, y0); hud(); }
}
function bulle(b, X) {
  const x0 = X(b.p.x); if (x0 < -40 || x0 > W + 40) return; c.font = "21px 'Lilita One',sans-serif"; const l = c.measureText(b.t).width + 26, x = borne(x0, l / 2 + 8, W - l / 2 - 8), y = -178 * b.p.e - b.p.saut, k = Math.min(1, b.d * 6);
  c.save(); c.globalAlpha = k; rr(x - l / 2, y - 20, l, 38, 12); plein('#fff', 3); poly(x0 - 8, y + 17, x0 + 8, y + 17, x0 + 2, y + 31); plein('#fff', 0); ligne(x0 - 8, y + 18, x0 + 2, y + 31, x0 + 8, y + 18); trait(3); texte(b.t, x, y, 21, '#c42d1e', 0); c.restore();
}
function fleches(X, y0) {
  const f = (d, y, col, s) => { const g = d < 0, x = g ? 22 : W - 22, k = g ? -1 : 1; c.save(); c.translate(x, y); c.scale(k * s, s); poly(-12, -17, 14, 0, -12, 17); plein(col, 4); c.restore(); };
  if (m.sac.length) { let n = NIDS.map(n => ecart(n.x, cam)).sort((a, b) => Math.abs(a) - Math.abs(b))[0]; if (Math.abs(n) > W / 2) f(n, y0 + NID_Y + 20, '#ffc62e', 1.15 + Math.sin(temps * 7) * .12); }
  for (const q of chasseurs) { const d = ecart(q.x, cam); if (Math.abs(d) > W / 2 + 20 && Math.abs(d) < 900) f(d, y0 + Math.min(-90, q.y || -90), '#ff4a35', .8); }
}
function hud() {
  const y = haut + 36; texte(nb(J.score), 18, y, 40, '#fff', 8, 'left');
  const s = Math.max(0, Math.ceil(J.reste)), al = s <= 10; texte(s, W / 2, y + 2, al ? 50 + Math.sin(temps * 12) * 5 : 44, al ? '#ff6a4d' : '#fff', 9);
  for (let i = 0; i < 3; i++) dessinePlume(30 + i * 30, y + 46, .85, i < J.pv);
  for (let i = 0; i < J.mun; i++) dessineFiente(27 + i * 22, y + 88, .85);
  for (let i = 0; i < 5; i++) etoile(W - 28 - (4 - i) * 29, y + 72, 13, i < J.niv ? (J.niv >= 4 && Math.sin(temps * 10) > 0 ? '#ff6a4d' : '#ffc62e') : 'rgba(27,39,69,.35)', 3);
  if (J.mult > 1 || J.combo > 0) { texte('×' + J.mult, W / 2, y + 52, 26 + J.mult * 2, ['#fff', '#fff', '#ffe08a', '#ffc62e', '#ff9a2e'][Math.min(4, J.mult - 1)], 7); rr(W / 2 - 42, y + 74, 84, 10, 5); plein(ENCRE, 0); if (J.tc > 0) { rr(W / 2 - 40, y + 76, 80 * J.tc / COMBO, 6, 3); plein('#ffc62e', 0); } }
  let b = J.bandeau, t = b && b.t, col = b ? b.col : '#fff';
  if (J.tuto >= 0 && !b) t = ['Glisse le doigt pour voler', 'Plonge sur les frites et les glaces !', 'Tape l\'écran : fiente !', 'Suis la flèche : les objets vont au nid'][J.tuto];
  if (t) { let k = 27; c.font = k + "px 'Lilita One',sans-serif"; const l = c.measureText(t).width; if (l > W - 30) k *= (W - 30) / l; texte(t, W / 2, y + 128, k, col, 8); }
  if (manche && manche.bouge > 8) { const q = innerWidth / W; c.globalAlpha = .35; rond(manche.ox / q, manche.oy / q, 62 / q); trait(4, '#fff'); rond(manche.x / q, manche.y / q, 24); plein('#fff', 0); c.globalAlpha = 1; }
}

/* ---------- Écrans ---------- */
const ECRANS = ['menu', 'pause', 'aide', 'chapeaux', 'fin'];
function montre(id) { for (const e of ECRANS) $(e).hidden = e !== id; }
function menu() { etat = 'menu'; Son.actif = false; $('bPause').hidden = true; $('mRec').textContent = nb(profil.rec); $('mFri').textContent = nb(profil.frites); montre('menu'); if (J) { peuple(); nouvelleMouette(); J = null; } }
function pause() { if (etat !== 'jeu') return; etat = 'pause'; manche = null; doigts.clear(); for (const k in touches) delete touches[k]; Son.dors(); $('pDefi').textContent = 'Défi : ' + J.defi.t + (J.defiOk ? ' (réussi)' : ' (' + Math.min(J.defi.n, J.defi.f()) + '/' + J.defi.n + ')'); $('bPause').hidden = true; montre('pause'); }
function reprend() { etat = 'jeu'; Son.init(); $('bPause').hidden = false; montre(null); }

function gazette(pris) {
  const v = k => J.vols[k] || 0, l = [], plus = Object.keys(J.vols).sort((a, b) => J.vols[b] - J.vols[a])[0], qte = (n, k) => n + ' ' + (n > 1 ? OBJETS[k].n : OBJETS[k].nom);
  if (!J.total) return pioche(['Une mouette honnête aperçue au port', 'Port : rien à signaler, une mouette visite']);
  if (v('dentier')) l.push('Dentier arraché : « Fé un fcandale ! »');
  if (v('perruque') >= 2) l.push(v('perruque') + ' crânes mis à nu en plein après-midi');
  if (v('perruque') === 1) l.push('Il croyait sa perruque indétectable');
  if (v('slip') >= 2) l.push('Vague de disparitions de slips sur le port');
  if (v('doudou')) l.push('Doudou enlevé : toute la ville pleure');
  if (v('telephone') >= 2) l.push(v('telephone') + ' téléphones volés, la mouette ne rappelle pas');
  if (J.touches >= 5) l.push('Averse suspecte : ' + J.touches + ' victimes à laver');
  if (J.bouffe >= 12) l.push("Pénurie : une mouette avale " + J.bouffe + ' casse-croûtes');
  if (J.niv >= 5) l.push('Le faucon de la mairie demande sa mutation');
  if (!l.length) l.push('Le port sous le choc : ' + qte(v(plus), plus) + ' envolé' + (v(plus) > 1 ? 's' : ''), pris ? 'Fin de cavale pour la mouette du port' : 'La mouette court (vole) toujours');
  let t = pioche(l); if (/(glaces?|gaufres?|perruques?|lunettes) envolé/.test(t)) t = t.replace(/envolé(s?)$/, 'envolée$1'); return t;
}
function finit(pris) {
  if (etat !== 'jeu') return; etat = 'fin'; Son.actif = false; Son.joue('fin'); $('bPause').hidden = true; manche = null;
  if (m.sac.length && !pris) { let s = 0; for (const o of m.sac) s += OBJETS[o.k].pts; J.score += Math.round(s / 2); m.sac = []; } // sac non livré : moitié prix
  J.score = Math.round(J.score); const f = Math.floor(J.score / 80) + (J.defiOk ? 100 : 0), rec = J.score > profil.rec; profil.frites += f; profil.parties++; if (rec) profil.rec = J.score; sauve();
  const lignes = Object.keys(J.vols).sort((a, b) => J.vols[b] * OBJETS[b].pts - J.vols[a] * OBJETS[a].pts).slice(0, 4).map(k => J.vols[k] + ' ' + (J.vols[k] > 1 ? OBJETS[k].n : OBJETS[k].nom));
  $('fDate').textContent = new Date().toLocaleDateString('fr-FR', { day: 'numeric', month: 'long' }); $('fTitre').textContent = J.titre = gazette(pris);
  $('fTexte').textContent = (pris ? 'La suspecte a été interpellée. ' + (J.cause ? 'Dernier mot du procès-verbal\u00a0: «\u00a0' + J.cause + '\u00a0» ' : '') : 'La suspecte est toujours en fuite. ') + (lignes.length ? 'Au butin\u00a0: ' + lignes.join(', ') + '.' : 'Aucun vol à déplorer.') + (J.touches ? ' Fientes au but\u00a0: ' + J.touches + '.' : '');
  $('fScore').textContent = nb(J.score) + ' points'; $('fExtra').textContent = (rec ? 'Nouveau record ! ' : 'Record : ' + nb(profil.rec) + '. ') + '+' + nb(f) + ' frites' + (J.defiOk ? ', défi réussi' : '');
  photo(pris); setTimeout(() => { if (etat === 'fin') montre('fin'); }, 650);
}
function photo(pris) {
  const k = $('photo').getContext('2d'); sur(k, () => {
    c.setTransform(2, 0, 0, 2, 0, 0); c.fillStyle = '#d5d9d2'; c.fillRect(0, 0, 180, 200); c.font = "11px 'Lilita One'"; for (let i = 0; i < 7; i++) { ligne(0, 20 + i * 24, 180, 20 + i * 24); trait(1.5, '#a5aca8'); texte(60 - i * 10 + ' cm', 5, 13 + i * 24, 10, '#7b8583', 0, 'left'); }
    c.save(); c.translate(82, 98); c.scale(1.45, 1.45); dessineMouette({ flap: -.7, cri: !pris, chapeau: profil.chap, touche: pris }); c.restore();
    rr(28, 146, 124, 42, 4); plein('#fff'); texte(pris ? 'ARRÊTÉE' : 'RECHERCHÉE', 90, 160, 18, ENCRE, 0); texte('Matricule ' + String(1000 + J.score % 9000), 90, 178, 12, '#c42d1e', 0);
  });
}
function boutique() {
  $('cFri').textContent = nb(profil.frites); const g = $('grille'); g.textContent = '';
  for (const h of CHAPEAUX) {
    const a = profil.acquis.includes(h.id), mis = profil.chap === h.id, b = document.createElement('button'), k = document.createElement('canvas'), s = document.createElement('span'); k.width = k.height = 200;
    b.className = mis ? 'mis' : !a && profil.frites < h.prix ? 'cher' : ''; s.textContent = h.nom; const e = document.createElement('small'); e.textContent = mis ? 'Porté' : a ? 'Mettre' : nb(h.prix) + ' frites'; b.append(k, s, e); g.append(b);
    sur(k.getContext('2d'), () => { c.scale(2, 2); c.translate(18, 88); c.scale(1.45, 1.45); dessineMouette({ flap: -.5, chapeau: h.id, pattes: false }); });
    b.onclick = () => { if (!a) { if (profil.frites < h.prix) { Son.joue('non'); return; } profil.frites -= h.prix; profil.acquis.push(h.id); Son.joue('nid'); } else Son.joue('clic'); profil.chap = h.id; sauve(); boutique(); };
  }
}
function reglages() { Son.sons = profil.sons; Son.mus = profil.mus; for (const [id, k, n] of [['bMus', 'mus', 'Musique'], ['bSon', 'sons', 'Sons']]) { $(id).textContent = n + ' : ' + (profil[k] ? 'oui' : 'non'); $(id).setAttribute('aria-pressed', profil[k]); } }
const clic = (id, fn) => { $(id).onclick = () => { Son.init(); Son.joue('clic'); fn(); }; };
clic('bJouer', demarre); clic('bRejouer', demarre); clic('bPause', pause); clic('bReprendre', reprend); clic('bQuitter', menu); clic('bMenu', menu);
clic('bAide', () => montre('aide')); clic('bChap', () => { boutique(); montre('chapeaux'); });
clic('bMus', () => { profil.mus = !profil.mus; sauve(); reglages(); }); clic('bSon', () => { profil.sons = !profil.sons; sauve(); reglages(); });
clic('bPartager', () => { const t = '« ' + J.titre + ' » ' + nb(J.score) + ' points à Mouette Racaille. Tu fais mieux ?'; if (window.Android) Android.partager(t); else if (navigator.share) navigator.share({ text: t }).catch(() => {}); else if (navigator.clipboard) navigator.clipboard.writeText(t).then(() => { $('bPartager').textContent = 'Copié !'; }).catch(() => {}); });
document.querySelectorAll('.retour').forEach(b => { b.onclick = () => { Son.joue('clic'); menu(); }; });
// Appelé par le bouton retour d'Android ; renvoie false quand l'appli doit se fermer.
window.retour = () => { if (etat === 'jeu') pause(); else if (etat === 'pause') reprend(); else if (etat === 'fin' || $('menu').hidden) menu(); else return false; return true; };
window.enPause = () => { pause(); Son.dors(); };
document.addEventListener('visibilitychange', () => { if (document.hidden) enPause(); });

/* ---------- Boucle ---------- */
let avant = 0;
function image(t) {
  const dt = Math.min(.034, (t - avant) / 1000 || 0); avant = t;
  if (etat !== 'pause') maj(dt); rendu(); Son.battre(); requestAnimationFrame(image);
}
taille(); reglages(); peuple(); nouvelleMouette(); menu(); document.fonts.ready.then(() => requestAnimationFrame(image));
document.fonts.load("20px 'Lilita One'").then(() => { sprites = {}; });
