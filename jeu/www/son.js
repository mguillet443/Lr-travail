'use strict';
// Sons et musique synthétisés.
const Son = {
  ac: null, sons: true, mus: true, prochain: 0, pas: 0, vite: 0, actif: false,
  init() {
    if (!this.ac) {
      const A = window.AudioContext || window.webkitAudioContext; if (!A) return;
      const a = this.ac = new A();
      this.g = a.createGain(); this.g.gain.value = .55;
      const k = a.createDynamicsCompressor(); this.g.connect(k); k.connect(a.destination);
      this.gm = a.createGain(); this.gm.gain.value = .3; this.gm.connect(this.g);
      const n = a.sampleRate, b = this.bruit = a.createBuffer(1, n, n), d = b.getChannelData(0); for (let i = 0; i < n; i++) d[i] = Math.random() * 2 - 1;
    }
    if (this.ac.state === 'suspended') this.ac.resume();
  },
  dors() { if (this.ac) this.ac.suspend(); },
  note(f0, f1, d, type = 'square', v = .2, t0 = 0, dest) {
    const a = this.ac; if (!a) return; const t = Math.max(a.currentTime, t0 || a.currentTime), o = a.createOscillator(), g = a.createGain();
    o.type = type; o.frequency.setValueAtTime(f0, t); o.frequency.exponentialRampToValueAtTime(Math.max(20, f1), t + d);
    g.gain.setValueAtTime(.0001, t); g.gain.linearRampToValueAtTime(v, t + .008); g.gain.exponentialRampToValueAtTime(.001, t + d);
    o.connect(g); g.connect(dest || this.g); o.start(t); o.stop(t + d + .02);
  },
  souffle(d, f, v = .3, q = 1, t0 = 0, dest) {
    const a = this.ac; if (!a) return; const t = Math.max(a.currentTime, t0), s = a.createBufferSource(), b = a.createBiquadFilter(), g = a.createGain();
    s.buffer = this.bruit; s.loop = true; b.type = 'bandpass'; b.frequency.value = f; b.Q.value = q; g.gain.setValueAtTime(v, t); g.gain.exponentialRampToValueAtTime(.001, t + d);
    s.connect(b); b.connect(g); g.connect(dest || this.g); s.start(t, Math.random() * .5); s.stop(t + d);
  },
  joue(k, n = 0) {
    if (!this.sons || !this.ac) return; const t = this.ac.currentTime;
    switch (k) {
      case 'cri': for (let i = 0; i < 3; i++) { const p = 1 - i * .07, u = t + i * .17; this.note(900 * p, 1500 * p, .06, 'sawtooth', .11, u); this.note(1500 * p, 820 * p, .13, 'sawtooth', .11, u + .05); } break;
      case 'vol': { const f = 440 * Math.pow(2, Math.min(n, 14) / 12); this.note(f, f * 1.5, .09, 'square', .15); this.note(f * 2, f * 2, .14, 'triangle', .2, t + .06); this.souffle(.1, 1800, .2); break; }
      case 'nid': [0, 4, 7, 12, 16].forEach((s, i) => this.note(523 * Math.pow(2, s / 12), 523 * Math.pow(2, s / 12), .2, 'triangle', .28, t + i * .06)); break;
      case 'pout': this.note(260, 90, .12, 'sawtooth', .16); break;
      case 'plouf': this.souffle(.18, 700, .6, .7); this.note(200, 60, .12, 'sine', .35); break;
      case 'aie': this.note(700, 120, .35, 'sawtooth', .2); this.souffle(.25, 400, .5); break;
      case 'sifflet': for (let i = 0; i < 7; i++) this.note(2300 + (i % 2) * 250, 2300, .06, 'square', .06, t + i * .05); break;
      case 'eau': this.souffle(.12, 2600, .22, 2); break;
      case 'swing': this.souffle(.2, 900, .4, 1.5); break;
      case 'alerte': this.note(660, 660, .13, 'square', .12); this.note(880, 880, .2, 'square', .12, t + .14); break;
      case 'tic': this.note(1200, 1200, .05, 'square', .1); break;
      case 'non': this.note(200, 150, .14, 'square', .12); break;
      case 'fin': [12, 7, 4, 0].forEach((s, i) => this.note(330 * Math.pow(2, s / 12), 325 * Math.pow(2, s / 12), .3, 'triangle', .3, t + i * .16)); break;
      case 'clic': this.note(500, 700, .05, 'triangle', .2); break;
    }
  },
  // Petite java au piano à bretelles : 8 mesures à trois temps.
  basse: [45, 40, 45, 40, 41, 36, 40, 45], acc: [[57, 60, 64], [56, 59, 64], [57, 60, 64], [56, 59, 62], [57, 60, 65], [55, 60, 64], [56, 59, 62], [57, 60, 64]],
  chant: [76, 0, 75, 76, 81, 0, 80, 0, 76, 71, 0, 0, 72, 0, 71, 72, 76, 0, 74, 0, 71, 68, 0, 0, 77, 0, 76, 77, 81, 0, 79, 0, 76, 72, 0, 74, 76, 74, 71, 68, 71, 74, 72, 0, 0, 69, 0, 0],
  battre() {
    if (!this.ac || !this.mus || !this.actif || this.ac.state !== 'running') return;
    const a = this.ac, f = m => 440 * Math.pow(2, (m - 69) / 12), d = .165 - this.vite * .009;
    if (this.prochain < a.currentTime) this.prochain = a.currentTime + .05;
    while (this.prochain < a.currentTime + .18) {
      const p = this.pas % 48, m = p / 6 | 0, q = p % 6, t = this.prochain, tour = (this.pas / 48 | 0) % 2;
      if (q === 0) this.note(f(this.basse[m]), f(this.basse[m]), .3, 'triangle', .75, t, this.gm);
      if (q === 2 || q === 4) { for (const n of this.acc[m]) this.note(f(n), f(n), .1, 'square', .09, t, this.gm); this.souffle(.05, 6000, .18, 1, t, this.gm); }
      const n = this.chant[p]; if (n) { const u = n - (tour ? 0 : 12); this.note(f(u), f(u), .24, 'sawtooth', .13, t, this.gm); this.note(f(u) * 1.007, f(u) * 1.007, .24, 'square', .09, t, this.gm); }
      this.pas++; this.prochain += d;
    }
  },
};
