package de.sidmarween.songliste;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int REQ_PICK = 1, REQ_SAVE = 2;
    private WebView web;
    private ValueCallback<Uri[]> pickCallback;
    private String pendingSave;
    private boolean pageReady = false;
    private String pendingShare;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newFixedThreadPool(3);

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("file".equals(u.getScheme())) return false;
                if (openInNewPipe(u)) return true;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); }
                catch (ActivityNotFoundException e) { toast("Keine App zum Öffnen gefunden"); }
                return true;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                pageReady = true;
                deliverShare();
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (pickCallback != null) pickCallback.onReceiveValue(null);
                pickCallback = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                try { startActivityForResult(Intent.createChooser(i, "Datei wählen"), REQ_PICK); }
                catch (ActivityNotFoundException e) { pickCallback = null; return false; }
                return true;
            }
        });
        if (state != null) web.restoreState(state);
        else web.loadUrl("file:///android_asset/index.html");
        takeShare(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        takeShare(intent);
    }

    /** Geteilten Text (Link von YouTube, Spotify, SoundCloud …) übernehmen. */
    private void takeShare(Intent in) {
        if (in == null || !Intent.ACTION_SEND.equals(in.getAction())) return;
        String t = in.getStringExtra(Intent.EXTRA_TEXT);
        String sub = in.getStringExtra(Intent.EXTRA_SUBJECT);
        if (t == null && sub == null) return;
        try {
            JSONObject o = new JSONObject();
            o.put("text", t == null ? "" : t);
            o.put("subject", sub == null ? "" : sub);
            pendingShare = o.toString();
        } catch (Exception ignored) { }
        in.setAction(null);
        deliverShare();
    }

    private void deliverShare() {
        if (!pageReady || pendingShare == null) return;
        String code = "window.onShared&&window.onShared(" + pendingShare + ")";
        pendingShare = null;
        ui.postDelayed(() -> web.evaluateJavascript(code, null), 300);
    }

    private static String meta(String html, String prop) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "<meta[^>]+(?:property|name)=\"" + prop + "\"[^>]+content=\"([^\"]*)\"").matcher(html);
        return m.find() ? android.text.Html.fromHtml(m.group(1), 0).toString() : "";
    }

    @Override
    protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); web.saveState(out); }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.onBack?window.onBack():false", v -> {
            if (!"true".equals(v)) finish();
        });
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PICK && pickCallback != null) {
            Uri u = (res == RESULT_OK && data != null) ? data.getData() : null;
            pickCallback.onReceiveValue(u == null ? null : new Uri[]{u});
            pickCallback = null;
        } else if (req == REQ_SAVE) {
            if (res == RESULT_OK && data != null && data.getData() != null && pendingSave != null) {
                try (OutputStream os = getContentResolver().openOutputStream(data.getData())) {
                    os.write(pendingSave.getBytes(StandardCharsets.UTF_8));
                    toast("Gespeichert");
                } catch (Exception e) { toast("Speichern fehlgeschlagen"); }
            }
            pendingSave = null;
        }
    }

    private static final String[] PIPES = {"org.schabi.newpipe", "org.polymorphicshade.newpipe", "org.polymorphicshade.tubular"};

    /** YouTube-Links zuerst in NewPipe (oder einem Ableger) öffnen. */
    private boolean openInNewPipe(Uri u) {
        String h = u.getHost() == null ? "" : u.getHost();
        if (!(h.endsWith("youtube.com") || h.endsWith("youtu.be"))) return false;
        for (String pkg : PIPES) {
            Intent i = new Intent(Intent.ACTION_VIEW, u).setPackage(pkg);
            if (i.resolveActivity(getPackageManager()) != null) {
                try { startActivity(i); return true; } catch (Exception ignored) { }
            }
        }
        return false;
    }

    private void toast(String t) { ui.post(() -> Toast.makeText(this, t, Toast.LENGTH_SHORT).show()); }

    private void js(String fn, String id, JSONObject o) {
        String code = "window." + fn + "&&window." + fn + "(" + JSONObject.quote(id) + "," + o.toString() + ")";
        ui.post(() -> web.evaluateJavascript(code, null));
    }

    private static byte[] get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", "Songliste/1.0 (Android)");
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            return b.toByteArray();
        } finally { c.disconnect(); }
    }

    private class Bridge {
        @JavascriptInterface
        public void findCover(String id, String artist, String title) {
            pool.execute(() -> {
                JSONObject out = new JSONObject();
                try {
                    String q = URLEncoder.encode(artist + " " + title, "UTF-8");
                    JSONArray r = new JSONObject(new String(get(
                            "https://itunes.apple.com/search?entity=song&limit=6&country=DE&term=" + q),
                            StandardCharsets.UTF_8)).getJSONArray("results");
                    JSONObject hit = null;
                    for (int i = 0; i < r.length(); i++) {
                        JSONObject x = r.getJSONObject(i);
                        String n = (x.optString("collectionName") + " " + x.optString("artistName")).toLowerCase();
                        if (n.contains("karaoke") || n.contains("tribute")) continue;
                        hit = x;
                        break;
                    }
                    if (hit == null && r.length() > 0) hit = r.getJSONObject(0);
                    String art;
                    if (hit != null) {
                        art = hit.optString("artworkUrl100").replace("100x100bb", "300x300bb");
                        out.put("genre", hit.optString("primaryGenreName"));
                        String d = hit.optString("releaseDate");
                        out.put("year", d.length() >= 4 ? d.substring(0, 4) : "");
                    } else {
                        // Ersatz: Album-Cover von Deezer
                        JSONArray dz = new JSONObject(new String(get("https://api.deezer.com/search?limit=5&q=" + q),
                                StandardCharsets.UTF_8)).optJSONArray("data");
                        art = null;
                        if (dz != null) for (int i = 0; i < dz.length() && art == null; i++) {
                            JSONObject al = dz.getJSONObject(i).optJSONObject("album");
                            if (al != null && al.optString("cover_medium").startsWith("https://")) art = al.optString("cover_medium");
                        }
                        if (art == null) { out.put("error", "nicht gefunden"); js("onCover", id, out); return; }
                    }
                    byte[] img = get(art);
                    Bitmap bm = BitmapFactory.decodeByteArray(img, 0, img.length);
                    Bitmap sc = Bitmap.createScaledBitmap(bm, 160, 160, true);
                    ByteArrayOutputStream jpg = new ByteArrayOutputStream();
                    sc.compress(Bitmap.CompressFormat.JPEG, 78, jpg);
                    out.put("cover", "data:image/jpeg;base64," + Base64.encodeToString(jpg.toByteArray(), Base64.NO_WRAP));
                } catch (Exception e) {
                    try { out.put("error", "offline"); } catch (Exception ignored) { }
                }
                js("onCover", id, out);
            });
        }

        @JavascriptInterface
        public void ytInfo(String id, String url) {
            pool.execute(() -> {
                JSONObject out = new JSONObject();
                try {
                    JSONObject r = new JSONObject(new String(get(
                            "https://www.youtube.com/oembed?format=json&url=" + URLEncoder.encode(url, "UTF-8")),
                            StandardCharsets.UTF_8));
                    out.put("title", r.optString("title"));
                    out.put("author", r.optString("author_name"));
                } catch (Exception e) {
                    try { out.put("error", "nicht verfügbar"); } catch (Exception ignored) { }
                }
                js("onYt", id, out);
            });
        }

        @JavascriptInterface
        public void resolveShare(String id, String url) {
            pool.execute(() -> {
                JSONObject out = new JSONObject();
                try {
                    Uri u = Uri.parse(url);
                    String h = u.getHost() == null ? "" : u.getHost();
                    out.put("link", url);
                    if (h.contains("youtube.com") || h.contains("youtu.be")) {
                        String v = h.contains("youtu.be") ? u.getLastPathSegment() : u.getQueryParameter("v");
                        String w = "https://www.youtube.com/watch?v=" + v;
                        JSONObject r = new JSONObject(new String(get("https://www.youtube.com/oembed?format=json&url="
                                + URLEncoder.encode(w, "UTF-8")), StandardCharsets.UTF_8));
                        out.put("kind", "youtube"); out.put("yt", w);
                        out.put("title", r.optString("title")); out.put("author", r.optString("author_name"));
                    } else if (h.contains("spotify")) {
                        String html = new String(get(url), StandardCharsets.UTF_8);
                        out.put("kind", "spotify");
                        java.util.regex.Matcher m = java.util.regex.Pattern
                                .compile("<title>(.+?) - (?:song|Song)(?: and lyrics)? by (.+?) \\| Spotify</title>").matcher(html);
                        if (m.find()) {
                            out.put("title", android.text.Html.fromHtml(m.group(1), 0).toString());
                            out.put("artist", android.text.Html.fromHtml(m.group(2), 0).toString());
                        } else {
                            out.put("title", meta(html, "og:title"));
                            String d = meta(html, "og:description");
                            String[] p = d.split(" · ");
                            if (p.length > 0) out.put("artist", p[0]);
                        }
                        String y = meta(html, "music:release_date");
                        if (y.length() >= 4) out.put("year", y.substring(0, 4));
                    } else if (h.contains("soundcloud")) {
                        JSONObject r = new JSONObject(new String(get("https://soundcloud.com/oembed?format=json&url="
                                + URLEncoder.encode(url, "UTF-8")), StandardCharsets.UTF_8));
                        out.put("kind", "soundcloud");
                        out.put("title", r.optString("title")); out.put("author", r.optString("author_name"));
                    }
                } catch (Exception e) {
                    try { out.put("error", "offline"); } catch (Exception ignored) { }
                }
                js("onResolved", id, out);
            });
        }

        @JavascriptInterface
        public void ytFind(String id, String query) {
            pool.execute(() -> {
                JSONObject out = new JSONObject();
                try {
                    String h = new String(get("https://www.youtube.com/results?search_query="
                            + URLEncoder.encode(query, "UTF-8")), StandardCharsets.UTF_8);
                    java.util.regex.Matcher m = java.util.regex.Pattern
                            .compile("\"videoId\":\"([A-Za-z0-9_-]{11})\"").matcher(h);
                    if (m.find()) out.put("vid", m.group(1));
                } catch (Exception ignored) { }
                js("onYtFind", id, out);
            });
        }

        @JavascriptInterface
        public void saveFile(String name, String mime, String content) {
            pendingSave = content;
            ui.post(() -> {
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType(mime);
                i.putExtra(Intent.EXTRA_TITLE, name);
                try { startActivityForResult(i, REQ_SAVE); }
                catch (ActivityNotFoundException e) { toast("Speichern nicht möglich"); }
            });
        }

        @JavascriptInterface
        public void shareText(String text) {
            ui.post(() -> {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_TEXT, text);
                startActivity(Intent.createChooser(i, "Songliste teilen"));
            });
        }

        @JavascriptInterface
        public String version() {
            try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
            catch (Exception e) { return ""; }
        }
    }
}
