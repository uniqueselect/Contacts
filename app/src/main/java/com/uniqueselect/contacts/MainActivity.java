package com.uniqueselect.contacts;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {
    private static final String TAG = "UniqueSelectContacts";
    private static final String PREFS = "contacts_settings";
    private static final String PREF_THEME = "theme_color";
    private static final String DEFAULT_THEME = "#7B8CFF";

    private static final int REQUEST_CONTACTS_PERMS = 6101;
    private static final int REQUEST_EXPORT_VCF = 6102;
    private static final int REQUEST_IMPORT_VCF = 6103;

    private FrameLayout rootContainer;
    private WebView webView;
    private boolean pageReady;
    private String pendingVcfExport = "";
    private final ContactsBridge bridge = new ContactsBridge();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        int bgColor = Color.rgb(12, 15, 20);
        setBars(bgColor);
        getWindow().setBackgroundDrawable(new ColorDrawable(bgColor));

        rootContainer = new FrameLayout(this);
        rootContainer.setBackgroundColor(bgColor);

        webView = new WebView(this);
        webView.setBackgroundColor(bgColor);
        rootContainer.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(rootContainer);

        applySystemBarInsets();

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setDatabaseEnabled(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);

        webView.addJavascriptInterface(bridge, "AndroidContacts");
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                pageReady = true;
                String savedTheme = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_THEME, DEFAULT_THEME);
                String js = "if(window.nativeReady) nativeReady(" + JSONObject.quote(savedTheme) + ");";
                webView.evaluateJavascript(js, null);
            }
        });

        webView.loadUrl("file:///android_asset/webroot/index.html");
        if (!hasReadContacts()) {
            requestContactsPermissions();
        }
    }

    private void applySystemBarInsets() {
        if (Build.VERSION.SDK_INT >= 20) {
            rootContainer.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override
                public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    int left = 0, top = 0, right = 0, bottom = 0;
                    if (Build.VERSION.SDK_INT >= 30) {
                        android.graphics.Insets bars = insets.getInsets(
                                WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                        left = bars.left;
                        top = bars.top;
                        right = bars.right;
                        bottom = bars.bottom;
                    } else {
                        left = insets.getSystemWindowInsetLeft();
                        top = insets.getSystemWindowInsetTop();
                        right = insets.getSystemWindowInsetRight();
                        bottom = insets.getSystemWindowInsetBottom();
                    }
                    v.setPadding(left, top, right, bottom);
                    return insets;
                }
            });
            rootContainer.requestApplyInsets();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pageReady) {
            webView.evaluateJavascript("if(window.refreshContacts) refreshContacts();", null);
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.removeJavascriptInterface("AndroidContacts");
            webView.destroy();
        }
        super.onDestroy();
    }

    private void setBars(int bgColor) {
        if (Build.VERSION.SDK_INT >= 21) {
            try {
                Window window = getWindow();
                window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
                window.setStatusBarColor(bgColor);
                window.setNavigationBarColor(bgColor);
            } catch (Exception ignored) {}
        }
    }

    private boolean hasReadContacts() {
        return Build.VERSION.SDK_INT < 23
                || checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasWriteContacts() {
        return Build.VERSION.SDK_INT < 23
                || checkSelfPermission(Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestContactsPermissions() {
        if (Build.VERSION.SDK_INT >= 23) {
            requestPermissions(new String[]{
                    Manifest.permission.READ_CONTACTS,
                    Manifest.permission.WRITE_CONTACTS
            }, REQUEST_CONTACTS_PERMS);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (pageReady) {
            webView.evaluateJavascript("if(window.refreshContacts) refreshContacts();", null);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();

        if (requestCode == REQUEST_EXPORT_VCF) {
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out != null) {
                    out.write(pendingVcfExport.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
                pendingVcfExport = "";
                notifyJs("if(window.onNativeVcfExported) onNativeVcfExported(true, 'Contacts exported to .vcf');");
            } catch (Exception error) {
                Log.e(TAG, "VCF export failed", error);
                notifyJs("if(window.onNativeVcfExported) onNativeVcfExported(false, " + JSONObject.quote("Export failed: " + error.getMessage()) + ");");
            }
        } else if (requestCode == REQUEST_IMPORT_VCF) {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                StringBuilder sb = new StringBuilder();
                if (in != null) {
                    BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                    String line;
                    while ((line = reader.readLine()) != null) {
                        sb.append(line).append('\n');
                    }
                }
                int count = ContactsStore.importVcf(this, sb.toString());
                notifyJs("if(window.onNativeVcfImported) onNativeVcfImported(" + count + ");");
            } catch (Exception error) {
                Log.e(TAG, "VCF import failed", error);
                notifyJs("if(window.onNativeVcfImported) onNativeVcfImported(-1, " + JSONObject.quote(String.valueOf(error.getMessage())) + ");");
            }
        }
    }

    private void notifyJs(final String script) {
        if (!pageReady || webView == null) return;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                webView.evaluateJavascript(script, null);
            }
        });
    }

    private final class ContactsBridge {
        @JavascriptInterface
        public String getSnapshot() {
            return ContactsStore.loadSnapshot(MainActivity.this, hasReadContacts(), hasWriteContacts()).toString();
        }

        @JavascriptInterface
        public void requestPermissions() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    requestContactsPermissions();
                }
            });
        }

        @JavascriptInterface
        public String saveContact(
                long contactId,
                String firstName,
                String lastName,
                String phone,
                int phoneType,
                String email,
                String company,
                String note,
                boolean starred) {
            JSONObject res = new JSONObject();
            try {
                if (!hasWriteContacts()) {
                    requestPermissions();
                    res.put("ok", false);
                    res.put("error", "Contacts write permission required.");
                    return res.toString();
                }
                long savedId = ContactsStore.saveContact(
                        MainActivity.this, contactId, firstName, lastName, phone, phoneType, email, company, note, starred);
                res.put("ok", true);
                res.put("id", savedId);
            } catch (Exception error) {
                try {
                    res.put("ok", false);
                    res.put("error", error.getMessage() == null ? "Could not save contact" : error.getMessage());
                } catch (Exception ignored) {}
            }
            return res.toString();
        }

        @JavascriptInterface
        public boolean setStarred(long contactId, boolean starred) {
            if (!hasWriteContacts()) {
                requestPermissions();
                return false;
            }
            return ContactsStore.setStarred(MainActivity.this, contactId, starred);
        }

        @JavascriptInterface
        public boolean deleteContact(long contactId) {
            if (!hasWriteContacts()) {
                requestPermissions();
                return false;
            }
            return ContactsStore.deleteContact(MainActivity.this, contactId);
        }

        @JavascriptInterface
        public String scanDuplicates() {
            if (!hasReadContacts()) {
                return "{\"groups\":[],\"count\":0}";
            }
            return ContactsStore.findDuplicates(MainActivity.this).toString();
        }

        @JavascriptInterface
        public void exportAllVcf() {
            if (!hasReadContacts()) {
                requestPermissions();
                return;
            }
            pendingVcfExport = ContactsStore.exportVcfAll(MainActivity.this);
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        intent.setType("text/x-vcard");
                        intent.putExtra(Intent.EXTRA_TITLE, "contacts-backup.vcf");
                        startActivityForResult(intent, REQUEST_EXPORT_VCF);
                    } catch (Exception error) {
                        shareText("contacts-backup.vcf", pendingVcfExport);
                    }
                }
            });
        }

        @JavascriptInterface
        public void shareContactVcf(long contactId, String displayName) {
            if (!hasReadContacts()) return;
            final String vcf = ContactsStore.exportSingleVcf(MainActivity.this, contactId);
            final String title = (displayName == null || displayName.isEmpty()) ? "Contact" : displayName;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    shareText(title, vcf);
                }
            });
        }

        @JavascriptInterface
        public void importVcf() {
            if (!hasWriteContacts()) {
                requestPermissions();
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        intent.setType("*/*");
                        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/x-vcard", "text/vcard", "application/octet-stream"});
                        startActivityForResult(intent, REQUEST_IMPORT_VCF);
                    } catch (Exception error) {
                        Toast.makeText(MainActivity.this, "No file picker available.", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void dialNumber(final String number) {
            if (number == null || number.trim().isEmpty()) return;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number.trim()))));
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this, "No dialer available.", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void sendSms(final String number) {
            if (number == null || number.trim().isEmpty()) return;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number.trim()))));
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this, "No SMS app available.", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void sendEmail(final String email) {
            if (email == null || email.trim().isEmpty()) return;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(email.trim()))));
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this, "No email app available.", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        @JavascriptInterface
        public void copyText(String text) {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("Contacts", text == null ? "" : text));
            }
        }

        @JavascriptInterface
        public String getThemeColor() {
            return getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_THEME, DEFAULT_THEME);
        }

        @JavascriptInterface
        public void saveThemeColor(String color) {
            if (color == null || !color.matches("#[0-9a-fA-F]{6}")) return;
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_THEME, color.toUpperCase()).apply();
        }

        @JavascriptInterface
        public String getDeviceInfo() {
            JSONObject info = new JSONObject();
            try {
                info.put("manufacturer", Build.MANUFACTURER);
                info.put("model", Build.MODEL);
                info.put("release", Build.VERSION.RELEASE);
                info.put("sdk", Build.VERSION.SDK_INT);
                info.put("hasRead", hasReadContacts());
                info.put("hasWrite", hasWriteContacts());
                info.put("minSdk", 19);
                info.put("targetSdk", 37);
            } catch (Exception ignored) {}
            return info.toString();
        }

        @JavascriptInterface
        public void openRepository() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/uniqueselect/Contacts/")));
                    } catch (Exception ignored) {
                        Toast.makeText(MainActivity.this, "No browser available.", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }
    }

    private void shareText(String title, String content) {
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT, title);
            send.putExtra(Intent.EXTRA_TEXT, content);
            startActivity(Intent.createChooser(send, "Share " + title));
        } catch (Exception e) {
            Toast.makeText(this, "Could not open share sheet.", Toast.LENGTH_SHORT).show();
        }
    }
}
