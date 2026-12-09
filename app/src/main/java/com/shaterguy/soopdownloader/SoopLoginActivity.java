package com.shaterguy.soopdownloader;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.view.WindowInsets;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.util.Locale;

/** User-initiated, first-party login. The web page owns all credential entry. */
public final class SoopLoginActivity extends Activity {
    static final String RETRY_URL = "retryVodUrl";
    private static final String RETURN_URL = "https://vod.sooplive.com/";
    private WebView browser;

    @SuppressLint("SetJavaScriptEnabled")
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        Button close = new Button(this);
        close.setText("앱으로 돌아가기");
        close.setOnClickListener(v -> finish());
        root.addView(close);
        browser = new WebView(this);
        root.addView(browser, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        WebSettings settings = browser.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        CookieManager.getInstance().setAcceptThirdPartyCookies(browser, false);
        browser.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String host = uri.getHost();
                if (!"https".equals(uri.getScheme()) || uri.getUserInfo() != null
                        || (uri.getPort() != -1 && uri.getPort() != 443) || host == null) return true;
                host = host.toLowerCase(Locale.ROOT);
                if (!host.equals("sooplive.com") && !host.endsWith(".sooplive.com")) {
                    if (request.isForMainFrame()) Toast.makeText(SoopLoginActivity.this,
                            "SOOP 아이디 로그인을 이용해 주세요.", Toast.LENGTH_SHORT).show();
                    return true;
                }
                if (request.isForMainFrame() && RETURN_URL.equals(uri.toString())) {
                    CookieManager.getInstance().flush();
                    setResult(RESULT_OK, new android.content.Intent()
                            .putExtra(RETRY_URL, getIntent().getStringExtra(RETRY_URL)));
                    finish();
                    return true;
                }
                return false;
            }
        });
        browser.loadUrl("https://login.sooplive.com/afreeca/login.php?szFrom=full&request_uri=" + Uri.encode(RETURN_URL));
    }

    @Override protected void onDestroy() {
        if (browser != null) {
            browser.stopLoading();
            ((LinearLayout) browser.getParent()).removeView(browser);
            browser.destroy();
        }
        super.onDestroy();
    }
}
