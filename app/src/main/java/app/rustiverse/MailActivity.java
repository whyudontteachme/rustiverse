package app.rustiverse;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Message;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewCompat;

/**
 * Layar Rustiverse Mail: webmail https://mail.rustiverse.my.id di
 * WebView dengan profil AndroidX khusus {@link #MAIL_PROFILE}
 * ("rustiverse_mail"), terpisah dari profil WebView Muse mana pun
 * (nama profil Muse selalu "rustiverse_" + id "rv…x…", jadi tidak
 * pernah bertabrakan). setProfile dipasang sebelum loadUrl pertama
 * bila perangkat mendukung multi-profile; tanpa dukungan itu sesi
 * berbagi profil default seperti profil Muse lain di perangkat
 * tersebut (layar utama sudah memperingatkan hal yang sama).
 *
 * Rute selalu langsung: override proxy process-wide dibersihkan
 * lewat Proxy.applyDirect dan ditunggu callback-nya sebelum
 * webmail dimuat, supaya Mail tidak ikut proxy profil yang
 * terakhir aktif. Gagal membersihkan = Mail tidak dibuka
 * (fail-closed), bukan diam-diam lewat proxy.
 *
 * Tombol back sistem/header: navigasi web dulu (canGoBack), baru
 * keluar activity. WebView dihancurkan di onDestroy; sesi mail
 * persisten di profil WebView-nya, jadi membuka lagi tidak perlu
 * login ulang selama sesi webmail masih berlaku.
 */
public class MailActivity extends Activity {

    static final String MAIL_URL = "https://mail.rustiverse.my.id";
    static final String MAIL_PROFILE = "rustiverse_mail";

    private Theme theme;
    private String lang;
    private String themeId;
    private WebView webView;
    private ProgressBar progress;
    private TextView errorLabel;
    private boolean destroyed = false;
    private boolean mainFrameError = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        lang = Strings.lang(this);
        theme = Theme.of(this);
        themeId = theme.id;
        theme.applyWindow(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(theme.bg);
        root.addView(header());

        progress = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        root.addView(progress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(this, 3)));

        errorLabel = text(Strings.t(this, "mail_load_error"),
                14, theme.warnText, false);
        errorLabel.setLineSpacing(0, 1.3f);
        errorLabel.setPadding(Theme.dp(this, 20), Theme.dp(this, 12),
                Theme.dp(this, 20), Theme.dp(this, 12));
        errorLabel.setBackgroundColor(theme.warnBg);
        errorLabel.setVisibility(View.GONE);
        root.addView(errorLabel);

        webView = createWebView();
        root.addView(webView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        // Muat hanya setelah rute langsung benar-benar berlaku.
        Proxy.applyDirect(result -> {
            if (destroyed) return;
            if (result == Proxy.Result.APPLIED) {
                webView.loadUrl(MAIL_URL);
            } else {
                Toast.makeText(this, Strings.t(this, "mail_proxy_error"),
                        Toast.LENGTH_LONG).show();
                finish();
            }
        });
    }

    @SuppressLint("SetJavaScriptEnabled")
    private WebView createWebView() {
        WebView view = new WebView(this);
        // PENTING: profil khusus sebelum WebView dipakai/loadUrl,
        // supaya cookie & storage mail terisolasi dari profil Muse.
        if (MainActivity.multiProfileSupported()) {
            ProfileStore.getInstance().getOrCreateProfile(MAIL_PROFILE);
            WebViewCompat.setProfile(view, MAIL_PROFILE);
        }

        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        // Popup ditangani onCreateWindow di bawah (host mail tetap
        // di sini, tautan luar ke browser sistem), bukan jendela baru.
        settings.setSupportMultipleWindows(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSafeBrowsingEnabled(true);
        WebViewPool.applyCleanUserAgent(settings);
        settings.setOffscreenPreRaster(true);
        // Keamanan: halaman web tidak boleh membaca file lokal.
        settings.setAllowFileAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setMixedContentMode(
                WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);

        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(view, true);

        view.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(
                    WebView v, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (!request.isForMainFrame()) {
                    return !(url.startsWith("http://")
                            || url.startsWith("https://"));
                }
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    return false; // webmail + tautan di dalamnya tetap di sini
                }
                // Skema aplikasi (mailto:, tel:, intent:, …): serahkan
                // ke aplikasi sistem bila ada, selain itu telan.
                openExternal(Uri.parse(url));
                return true;
            }

            @Override
            public void onPageStarted(WebView v, String url, Bitmap favicon) {
                mainFrameError = false;
                errorLabel.setVisibility(View.GONE);
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                progress.setVisibility(View.GONE);
                if (mainFrameError) {
                    errorLabel.setVisibility(View.VISIBLE);
                }
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest request,
                                        WebResourceError error) {
                if (request.isForMainFrame()) {
                    mainFrameError = true;
                    errorLabel.setVisibility(View.VISIBLE);
                }
            }
        });

        view.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView v, int newProgress) {
                progress.setProgress(newProgress);
                progress.setVisibility(
                        newProgress >= 100 ? View.GONE : View.VISIBLE);
            }

            @Override
            public boolean onCreateWindow(WebView v, boolean isDialog,
                                          boolean isUserGesture,
                                          Message resultMsg) {
                // Tangkap URL popup lewat WebView sementara yang
                // tidak pernah benar-benar memuat apa pun: host
                // rustiverse.my.id dimuat di webview mail ini,
                // https lain (Telegram/Saweria/iklan) dibuka di
                // browser sistem hanya dari gestur pengguna,
                // popup tanpa gestur diblokir.
                WebView temp = new WebView(v.getContext());
                temp.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(
                            WebView tv, WebResourceRequest request) {
                        Uri uri = request.getUrl();
                        String host = uri.getHost();
                        if (host != null && (host.equals("rustiverse.my.id")
                                || host.endsWith(".rustiverse.my.id"))) {
                            webView.loadUrl(uri.toString());
                        } else if (isUserGesture
                                && "https".equals(uri.getScheme())) {
                            openExternal(uri);
                        }
                        tv.destroy();
                        return true;
                    }
                });
                WebView.WebViewTransport transport =
                        (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(temp);
                resultMsg.sendToTarget();
                return true;
            }
        });

        // Unduhan lampiran memakai sesi profil mail ini (cookie
        // "rustiverse_mail"), sama seperti unduhan profil Muse.
        view.setDownloadListener((url, userAgent, contentDisposition,
                                  mimeType, contentLength) ->
                Downloads.start(this, view, MAIL_PROFILE, url, userAgent,
                        contentDisposition, mimeType, contentLength, null));
        return view;
    }

    private void openExternal(Uri uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (ActivityNotFoundException ignored) {
            // Tidak ada aplikasi untuk skema itu: diam, mail tetap tampil.
        }
    }

    private View header() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(theme.bgDeep);
        header.setPadding(Theme.dp(this, 12), Theme.dp(this, 14),
                Theme.dp(this, 12), Theme.dp(this, 14));

        Button back = new Button(this);
        back.setText("‹");
        back.setTextSize(28);
        back.setTextColor(theme.headerText);
        back.setAllCaps(false);
        back.setBackgroundColor(Color.TRANSPARENT);
        back.setContentDescription(Strings.t(this, "mail_back_cd"));
        back.setOnClickListener(v -> goBackOrFinish());
        header.addView(back, new LinearLayout.LayoutParams(
                Theme.dp(this, 48), Theme.dp(this, 48)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(text(Strings.t(this, "mail_title"),
                22, theme.headerText, true));
        TextView sub = text(Strings.t(this, "mail_subtitle"),
                12, theme.headerAccent, true);
        sub.setTypeface(theme.labelTypeface());
        sub.setLetterSpacing(0.12f);
        titles.addView(sub);
        header.addView(titles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button reload = new Button(this);
        reload.setText("↻");
        reload.setTextSize(22);
        reload.setTextColor(theme.headerText);
        reload.setAllCaps(false);
        reload.setBackgroundColor(Color.TRANSPARENT);
        reload.setContentDescription(Strings.t(this, "mail_reload_cd"));
        reload.setOnClickListener(v -> {
            if (webView != null) webView.reload();
        });
        header.addView(reload, new LinearLayout.LayoutParams(
                Theme.dp(this, 48), Theme.dp(this, 48)));
        return header;
    }

    /** Back: navigasi web dulu, baru keluar dari Mail. */
    private void goBackOrFinish() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            finish();
        }
    }

    @Override
    public void onBackPressed() {
        goBackOrFinish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
        if (!Strings.lang(this).equals(lang)
                || !Theme.savedId(this).equals(themeId)) {
            recreate();
        }
    }

    @Override
    protected void onPause() {
        if (webView != null) webView.onPause();
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (webView != null) {
            ViewGroup parent = (ViewGroup) webView.getParent();
            if (parent != null) parent.removeView(webView);
            webView.stopLoading();
            webView.setWebChromeClient(null);
            webView.setWebViewClient(null);
            webView.destroy();
            webView = null;
        }
        CookieManager.getInstance().flush();
        super.onDestroy();
    }

    private TextView text(String value, int sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }
}
