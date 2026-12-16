package com.moonskull.abelhaskull;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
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

    private static final String DEFAULT_REPO = "Abelha-Skull-Team/abelha-skull";

    private WebView webView;
    private boolean installAfterSettings = false; // volta das configurações de instalação
    private String pendingLatest = null, pendingUrl = null; // aviso esperando a página carregar

    /**
     * Onde procurar atualizações: lido de assets/update-repo.txt (gravado pelo
     * build.sh).
     *  - Oficial: um repositório no formato "dono/repo" (API pública do GitHub).
     *  - Build DEV: uma URL completa (a página de download ESCONDIDA, que não
     *    aparece em lugar nenhum — só quem tem o link abre). Ela serve um
     *    version.json com o mesmo formato que a API do GitHub devolve.
     * Sem o arquivo, cai no repositório oficial.
     */
    private String updateRepo() {
        try {
            InputStream in = getAssets().open("update-repo.txt");
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] tmp = new byte[256];
            int n;
            while ((n = in.read(tmp)) > 0) buf.write(tmp, 0, n);
            in.close();
            String r = new String(buf.toByteArray(), "UTF-8").trim();
            if (r.length() > 0) return r;
        } catch (Exception ignored) {
        }
        return DEFAULT_REPO;
    }

    private String releasesApi() {
        String r = updateRepo();
        if (r.startsWith("http")) {
            // build DEV: URL direta do version.json (com carimbo pra pular o cache)
            return r + (r.contains("?") ? "&" : "?") + "t=" + System.currentTimeMillis();
        }
        return "https://api.github.com/repos/" + r + "/releases/latest";
    }

    private String releasesPage() {
        String r = updateRepo();
        if (r.startsWith("http")) {
            // página de download = a pasta que contém o version.json
            if (r.endsWith("version.json")) return r.substring(0, r.length() - "version.json".length());
            return r;
        }
        return "https://github.com/" + r + "/releases/latest";
    }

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

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                // links externos (GitHub, release etc.) abrem no NAVEGADOR do aparelho
                if (url != null && (url.startsWith("http://") || url.startsWith("https://"))) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                        return true;
                    } catch (Exception e) {
                        return false; // sem navegador: deixa a própria WebView abrir
                    }
                }
                return false; // file:///android_asset continua dentro do app
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                // informa a versão ao jogo e entrega um aviso pendente (se houver)
                evalJs("window.__APP_VERSION='" + currentVersion() + "'");
                sendPendingUpdate();
            }
        });
        webView.setWebChromeClient(new WebChromeClient());

        // ponte usada pelo jogo: checar e instalar atualização
        webView.addJavascriptInterface(new Updater(), "AbelhaUpdater");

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

    /** Checagem automática ao abrir: se houver versão nova, avisa o JOGO (dentro da WebView). */
    private void checkForUpdate() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String[] info = fetchLatestInfo();
                    if (info == null) return;
                    if (!isNewer(info[0], currentVersion())) return; // já atualizado
                    notifyGameUpdate(info[0], info[1]);
                } catch (Exception e) {
                    // sem internet / GitHub fora do ar: segue o jogo em silêncio
                }
            }
        }, "update-check").start();
    }

    /** Checagem pedida pelo botão "CHECAR ATUALIZAÇÕES" do jogo (sempre responde). */
    private void checkFromGame() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                String json;
                try {
                    String[] info = fetchLatestInfo();
                    if (info == null) {
                        json = "{\"status\":\"error\"}";
                    } else if (isNewer(info[0], currentVersion())) {
                        json = "{\"status\":\"update\",\"latest\":\"" + info[0]
                                + "\",\"url\":\"" + info[1] + "\"}";
                    } else {
                        json = "{\"status\":\"ok\",\"version\":\"" + currentVersion() + "\"}";
                    }
                } catch (Exception e) {
                    json = "{\"status\":\"error\"}";
                }
                final String payload = json;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        evalJs("window.__onUpdateCheck&&window.__onUpdateCheck(" + payload + ")");
                    }
                });
            }
        }, "update-check-game").start();
    }

    /** Baixa as infos da última release: [0] versão, [1] URL do APK (null se não houver). */
    private String[] fetchLatestInfo() throws Exception {
        URL url = new URL(releasesApi());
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

        if (latest.isEmpty() || apkUrl == null) return null;
        return new String[]{latest, apkUrl};
    }

    /** Guarda o aviso e tenta entregá-lo ao jogo (repete quando a página termina de carregar). */
    private void notifyGameUpdate(String latest, String url) {
        pendingLatest = latest;
        pendingUrl = url;
        sendPendingUpdate();
    }

    private void sendPendingUpdate() {
        if (pendingLatest == null) return;
        evalJs("window.__onUpdateAvailable&&window.__onUpdateAvailable('"
                + pendingLatest + "','" + pendingUrl + "')");
    }

    private void evalJs(final String script) {
        if (webView == null) return;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (webView != null) webView.evaluateJavascript(script, null);
            }
        });
    }

    /** Ponte exposta ao JavaScript do jogo como window.AbelhaUpdater. */
    public class Updater {
        @JavascriptInterface
        public void check() {
            checkFromGame();
        }

        @JavascriptInterface
        public void install(String url) {
            if (url != null && url.length() > 0) downloadAndInstall(url);
        }
    }

    /** Baixa o APK da release para a pasta privada do app. */
    private void downloadAndInstall(final String apkUrl) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(MainActivity.this, "Baixando atualização...", Toast.LENGTH_SHORT).show();
            }
        });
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

                    // o download tem que ser um APK de verdade (zip), não uma página de erro
                    java.io.RandomAccessFile raf = new java.io.RandomAccessFile(out, "r");
                    byte[] head = new byte[2];
                    raf.readFully(head);
                    raf.close();
                    if (head[0] != 'P' || head[1] != 'K' || out.length() < 50000) {
                        out.delete();
                        throw new Exception("download invalido");
                    }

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

    /** MIME que o instalador do sistema reconhece. */
    private static final String APK_MIME = "application/vnd.android.package-archive";

    /**
     * Abre o instalador do sistema com o APK baixado.
     * Tenta o intent genérico, depois os instaladores conhecidos e, em último
     * caso, abre a página da release no navegador.
     */
    private void startInstall(File apk) {
        Uri uri = ApkFileProvider.uriFor(this, apk);

        // 1) intent genérico (como o Android recomenda pra APK)
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, APK_MIME);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return;
        } catch (Exception ignored) {
        }

        // 2) alguns aparelhos só respondem se o instalador for nomeado
        String[] installers = {
                "com.google.android.packageinstaller",
                "com.android.packageinstaller",
                "com.miui.packageinstaller",
                "com.samsung.android.packageinstaller"
        };
        for (String pkg : installers) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(uri, APK_MIME);
                i.setPackage(pkg);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(i);
                return;
            } catch (Exception ignored) {
            }
        }

        // 3) último recurso: deixa o jogador baixar pela página da release
        Toast.makeText(this,
                "Não abriu o instalador. Abrindo a página do download...",
                Toast.LENGTH_LONG).show();
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse(releasesPage())));
        } catch (Exception ignored) {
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
