package com.moonskull.abelhaskull;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Abelha Skull — wrapper WebView do jogo HTML5.
 * Carrega file:///android_asset/index.html (jogo embutido, funciona offline).
 * Também verifica se há atualização nova no GitHub e avisa o jogador.
 */
public class MainActivity extends Activity {

    private static final String RELEASES_API =
            "https://api.github.com/repos/Abelha-Skull-Team/abelha-skull/releases/latest";

    private WebView webView;
    private boolean installAfterSettings = false; // volta das configurações de instalação

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Tela cheia (esconde barra de status)
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        webView = new WebView(this);
        setContentView(webView);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);          // localStorage (recorde e configurações)
        s.setAllowFileAccess(true);            // acessa file:///android_asset/
        s.setMediaPlaybackRequiresUserGesture(false); // áudio do jogo
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(false);
        s.setSupportZoom(false);

        webView.setWebViewClient(new WebViewClient());
        webView.setWebChromeClient(new WebChromeClient());

        // Fullscreen imersivo (esconde barra de navegação também)
        hideSystemUi();
        webView.setOnSystemUiVisibilityChangeListener(new View.OnSystemUiVisibilityChangeListener() {
            @Override
            public void onSystemUiVisibilityChange(int visibility) {
                hideSystemUi();
            }
        });

        webView.loadUrl("file:///android_asset/index.html");

        // Procura atualização no GitHub e avisa se houver uma nova versão
        checkForUpdate();
    }

    // ------------------------------------------------------------ update

    /** Consulta a última release no GitHub; se for mais nova, mostra o aviso. */
    private void checkForUpdate() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    URL url = new URL(RELEASES_API);
                    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(8000);
                    conn.setRequestProperty("User-Agent", "AbelhaSkull-Updater");
                    conn.setRequestProperty("Accept", "application/vnd.github+json");

                    InputStream in = conn.getInputStream();
                    ByteArrayOutputStream buf = new ByteArrayOutputStream();
                    byte[] tmp = new byte[8192];
                    int n;
                    while ((n = in.read(tmp)) > 0) buf.write(tmp, 0, n);
                    in.close();
                    conn.disconnect();

                    JSONObject json = new JSONObject(new String(buf.toByteArray(), "UTF-8"));
                    String latest = json.optString("tag_name", "").trim();
                    if (latest.startsWith("v")) latest = latest.substring(1);

                    String apkUrl = null;
                    JSONArray assets = json.optJSONArray("assets");
                    if (assets != null) {
                        for (int i = 0; i < assets.length(); i++) {
                            JSONObject a = assets.getJSONObject(i);
                            if (a.optString("name", "").endsWith(".apk")) {
                                apkUrl = a.optString("browser_download_url", null);
                                break;
                            }
                        }
                    }

                    if (latest.isEmpty() || apkUrl == null) return;
                    if (!isNewer(latest, currentVersion())) return; // já está atualizado

                    final String fLatest = latest;
                    final String fUrl = apkUrl;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            showUpdateDialog(fLatest, fUrl);
                        }
                    });
                } catch (Exception e) {
                    // sem internet / GitHub fora do ar: segue o jogo em silêncio
                }
            }
        }, "update-check").start();
    }

    private void showUpdateDialog(final String latest, final String apkUrl) {
        if (isFinishing()) return;
        new AlertDialog.Builder(this)
                .setTitle("Nova atualização disponível!")
                .setMessage("Uma nova versão do Abelha Skull saiu!\n\n"
                        + "Versão instalada: " + currentVersion() + "\n"
                        + "Nova versão: " + latest + "\n\n"
                        + "Deseja atualizar agora?")
                .setCancelable(false)
                .setPositiveButton("ATUALIZAR", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        downloadAndInstall(apkUrl);
                    }
                })
                .setNegativeButton("DEIXAR PARA MAIS TARDE", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        // não grava nada: o aviso aparece de novo na próxima entrada
                    }
                })
                .show();
    }

    /** Baixa o APK da release para a pasta privada do app. */
    private void downloadAndInstall(final String apkUrl) {
        Toast.makeText(this, "Baixando atualização...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final File out = new File(getFilesDir(), "update.apk");
                try {
                    URL url = new URL(apkUrl);
                    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(30000);
                    conn.setRequestProperty("User-Agent", "AbelhaSkull-Updater");

                    InputStream in = conn.getInputStream();
                    FileOutputStream fos = new FileOutputStream(out);
                    byte[] tmp = new byte[8192];
                    int n;
                    while ((n = in.read(tmp)) > 0) fos.write(tmp, 0, n);
                    fos.close();
                    in.close();
                    conn.disconnect();

                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            launchInstaller(out);
                        }
                    });
                } catch (Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(MainActivity.this,
                                    "Falha ao baixar. Tente novamente.",
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }, "update-download").start();
    }

    /** Abre o instalador do sistema com o APK baixado. */
    private void launchInstaller(File apk) {
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            // precisa liberar "fontes desconhecidas" para este app primeiro
            installAfterSettings = true;
            Toast.makeText(this,
                    "Permita a instalação e volte ao app", Toast.LENGTH_LONG).show();
            try {
                Intent perm = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()));
                startActivity(perm);
            } catch (Exception e) {
                installAfterSettings = false;
            }
            return;
        }
        startInstall(apk);
    }

    private void startInstall(File apk) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(ApkFileProvider.uriFor(apk),
                    "application/vnd.android.package.apk");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "Não foi possível abrir o instalador.",
                    Toast.LENGTH_LONG).show();
        }
    }

    /** Versão atual instalada (versionName). */
    private String currentVersion() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.versionName != null ? pi.versionName : "0";
        } catch (Exception e) {
            return "0";
        }
    }

    /** Compara versões "1.2.3" — true se a > b. */
    private static boolean isNewer(String a, String b) {
        try {
            String[] pa = a.split("\\.");
            String[] pb = b.split("\\.");
            for (int i = 0; i < Math.max(pa.length, pb.length); i++) {
                int x = i < pa.length ? Integer.parseInt(pa[i].trim()) : 0;
                int y = i < pb.length ? Integer.parseInt(pb[i].trim()) : 0;
                if (x != y) return x > y;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    // ------------------------------------------------------------ UI

    private void hideSystemUi() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            webView.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (webView != null) webView.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();

        // voltou das configurações de "fontes desconhecidas" liberadas?
        if (installAfterSettings) {
            installAfterSettings = false;
            if (Build.VERSION.SDK_INT >= 26 && getPackageManager().canRequestPackageInstalls()) {
                File apk = new File(getFilesDir(), "update.apk");
                if (apk.exists()) startInstall(apk);
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
