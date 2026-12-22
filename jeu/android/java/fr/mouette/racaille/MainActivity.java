package fr.mouette.racaille;

import android.app.Activity;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;

/** Affiche le jeu (assets/www) en plein écran. Aucune connexion internet. */
public class MainActivity extends Activity {
    private WebView vue;

    @Override
    protected void onCreate(Bundle etat) {
        super.onCreate(etat);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        vue = new WebView(this);
        vue.setBackgroundColor(0xFF4FB8DC);
        vue.setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebSettings r = vue.getSettings();
        r.setJavaScriptEnabled(true);
        r.setDomStorageEnabled(true);
        r.setMediaPlaybackRequiresUserGesture(false);
        r.setTextZoom(100);
        vue.addJavascriptInterface(new Pont(), "Android");
        setContentView(vue);
        pleinEcran();
        vue.loadUrl("file:///android_asset/www/index.html");
    }

    @SuppressWarnings("deprecation")
    private void pleinEcran() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override
    public void onWindowFocusChanged(boolean actif) {
        super.onWindowFocusChanged(actif);
        if (actif) pleinEcran();
    }

    @Override
    protected void onPause() {
        vue.evaluateJavascript("window.enPause && enPause()", null);
        vue.onPause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        vue.onResume();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        vue.evaluateJavascript("window.retour ? retour() : false", gere -> { if (!"true".equals(gere)) finish(); });
    }

    @Override
    protected void onDestroy() {
        vue.destroy();
        super.onDestroy();
    }

    private class Pont {
        @JavascriptInterface
        public void partager(String texte) {
            Intent envoi = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, texte);
            runOnUiThread(() -> startActivity(Intent.createChooser(envoi, "Partager mon casier")));
        }
    }
}
