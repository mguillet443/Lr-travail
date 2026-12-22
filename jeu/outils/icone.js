// Dessine l'icône de l'appli à partir des graphismes du jeu. Usage : node outils/icone.js
const { chromium } = require('playwright'), fs = require('fs'), path = require('path'), R = path.join(__dirname, '..');
(async () => {
  const b = await chromium.launch(), p = await b.newPage(); await p.addScriptTag({ path: R + '/www/dessin.js' });
  const fait = async (px, plein, dest) => {
    const u = await p.evaluate(([px, plein]) => {
      const k = document.createElement('canvas'); k.width = k.height = px;
      sur(k.getContext('2d'), () => {
        c.scale(px / 108, px / 108); if (plein) { rr(4, 4, 100, 100, 24); c.fillStyle = '#4fb8dc'; c.fill(); c.clip(); }
        c.translate(plein ? 22 : 30, plein ? 64 : 62); const e = plein ? 1.05 : .76; c.scale(e, e); c.rotate(-.06);
        dessineMouette({ flap: -.6, cri: true, chapeau: 'casquette', pattes: false }); dessineObjet('frites', 46, 9, .8, .35);
      }); return k.toDataURL();
    }, [px, plein]); fs.writeFileSync(R + dest, Buffer.from(u.split(',')[1], 'base64'));
  };
  await fait(432, false, '/android/res/mipmap-xxxhdpi/ic_avant.png'); await fait(192, true, '/android/res/mipmap-xxxhdpi/ic_launcher.png'); await fait(96, true, '/android/res/mipmap-xhdpi/ic_launcher.png');
  await b.close();
})();
