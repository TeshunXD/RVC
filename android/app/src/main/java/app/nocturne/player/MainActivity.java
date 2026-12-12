package app.nocturne.player;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;
import android.view.Display;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;

import android.database.Cursor;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity implements PlaybackService.Commands {
    private static final String TAG = "Nocturne";
    private static final int PICK_FILES = 41;
    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean askedNotifications;
    private String origin;
    private NativeAudio.Sink audioSink;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window w = getWindow();
        w.setStatusBarColor(Color.BLACK);
        w.setNavigationBarColor(Color.BLACK);
        w.getDecorView().setBackgroundColor(Color.BLACK);
        preferFastestRefreshRate(w);

        int port = NocturneApp.ensureServer(getApplication());
        if (port < 0) {
            TextView t = new TextView(this);
            t.setText(R.string.server_failed);
            t.setTextColor(Color.WHITE);
            t.setPadding(48, 48, 48, 48);
            setContentView(t);
            return;
        }
        origin = "http://127.0.0.1:" + port;

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        // debug builds only: lets Chrome's inspector (and tests) look inside the page
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true);
        }
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        // keep the page clear of the status and navigation bars (Android 15 draws edge to edge)
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(i.left, i.top, i.right, i.bottom);
            } else {
                v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setTextZoom(100);
        s.setUserAgentString(s.getUserAgentString() + " NocturneAndroid/1.0");
        if (Build.VERSION.SDK_INT >= 26) {
            // keep audio going when the app is in the background
            web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        }
        web.addJavascriptInterface(new Bridge(), "NocturneAndroid");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (u.toString().startsWith(origin)) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                } catch (ActivityNotFoundException ignored) {
                }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("audio/*");
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try {
                    startActivityForResult(i, PICK_FILES);
                } catch (ActivityNotFoundException e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                Log.d(TAG, "js: " + m.message() + " @" + m.sourceId() + ":" + m.lineNumber());
                return true;
            }
        });
        PlaybackService.commands = this;
        audioSink = json -> main.post(() -> {
            if (web != null) web.evaluateJavascript("window.nocturneAudio && window.nocturneAudio(" + json + ")", null);
        });
        NativeAudio.get(this).setSink(audioSink);
        if (state != null) web.restoreState(state);
        else web.loadUrl(origin + "/player/");
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (web != null) web.saveState(out);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != PICK_FILES || fileCallback == null) return;
        Uri[] result = null;
        if (res == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                int n = data.getClipData().getItemCount();
                result = new Uri[n];
                for (int i = 0; i < n; i++) result[i] = data.getClipData().getItemAt(i).getUri();
            } else if (data.getData() != null) {
                result = new Uri[]{data.getData()};
            }
        }
        fileCallback.onReceiveValue(result);
        fileCallback = null;
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (web == null) {
            super.onBackPressed();
            return;
        }
        web.evaluateJavascript("window.nocturneBack ? window.nocturneBack() : false", r -> {
            // nothing left to go back to: leave the app but keep the music playing
            if (!"true".equals(r)) moveTaskToBack(true);
        });
    }

    @Override
    protected void onDestroy() {
        if (PlaybackService.commands == this) PlaybackService.commands = null;
        if (audioSink != null) NativeAudio.get(this).clearSink(audioSink);
        if (isFinishing()) {
            if (NativeAudio.inUse()) NativeAudio.get(this).pause();
            stopService(new Intent(this, PlaybackService.class));
        }
        if (web != null) {
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    /** From the notification, lock screen, headset or Bluetooth buttons. */
    @Override
    public void send(String cmd, double arg) {
        main.post(() -> {
            if (web != null) web.evaluateJavascript("window.nocturneCommand && window.nocturneCommand('" + cmd + "'," + arg + ")", null);
        });
    }

    static String musicPermission() {
        return Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    boolean hasMusicPermission() {
        return checkSelfPermission(musicPermission()) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == 8 && web != null) {
            web.evaluateJavascript("window.nocturneLibraryChanged && window.nocturneLibraryChanged()", null);
        }
    }

    /** Every song in the phone's media library, as JSON for the page. */
    String deviceLibrary() {
        JSONObject out = new JSONObject();
        try {
            out.put("permission", hasMusicPermission());
            out.put("base", "/device/" + NocturneApp.TOKEN + "/");
            JSONArray list = new JSONArray();
            if (hasMusicPermission()) {
                String[] cols = {
                        MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
                        MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DURATION,
                        MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.MIME_TYPE, MediaStore.Audio.Media.DATE_ADDED,
                        MediaStore.Audio.Media.TRACK,
                };
                try (Cursor c = getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols,
                        MediaStore.Audio.Media.IS_MUSIC + " != 0", null,
                        MediaStore.Audio.Media.ALBUM + ", " + MediaStore.Audio.Media.TRACK + ", " + MediaStore.Audio.Media.TITLE)) {
                    while (c != null && c.moveToNext()) {
                        JSONObject t = new JSONObject();
                        t.put("id", c.getLong(0));
                        t.put("title", c.getString(1));
                        t.put("artist", c.getString(2));
                        t.put("album", c.getString(3));
                        t.put("albumId", c.getLong(4));
                        t.put("duration", c.getLong(5) / 1000.0);
                        t.put("file", c.getString(6));
                        t.put("mime", c.getString(7));
                        t.put("added", c.getLong(8));
                        list.put(t);
                    }
                }
            }
            out.put("tracks", list);
        } catch (Exception e) {
            Log.w(TAG, "media library query failed", e);
        }
        return out.toString();
    }

    private void maybeAskForNotifications() {
        if (askedNotifications || Build.VERSION.SDK_INT < 33) return;
        askedNotifications = true;
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
    }

    /**
     * Ask for the screen's fastest refresh rate (120 Hz on phones that have it) at the current
     * resolution. Many phones keep apps at 60 Hz unless they ask, which makes scrolling and
     * animations look stepped.
     */
    @SuppressWarnings("deprecation")
    private void preferFastestRefreshRate(Window w) {
        if (Build.VERSION.SDK_INT < 23) return;
        Display d;
        try {
            d = Build.VERSION.SDK_INT >= 30 ? getDisplay() : getWindowManager().getDefaultDisplay();
        } catch (RuntimeException e) {
            d = getWindowManager().getDefaultDisplay(); // no display attached yet on some setups
        }
        if (d == null) return;
        Display.Mode cur = d.getMode(), best = cur;
        for (Display.Mode m : d.getSupportedModes()) {
            if (m.getPhysicalWidth() == cur.getPhysicalWidth() && m.getPhysicalHeight() == cur.getPhysicalHeight()
                    && m.getRefreshRate() > best.getRefreshRate() + 0.5f) best = m;
        }
        WindowManager.LayoutParams lp = w.getAttributes();
        lp.preferredDisplayModeId = best.getModeId();
        lp.preferredRefreshRate = best.getRefreshRate();
        w.setAttributes(lp);
        Log.i(TAG, "display mode " + best.getRefreshRate() + " Hz");
    }

    /** What the page calls: window.NocturneAndroid.* */
    final class Bridge {
        @JavascriptInterface
        public void update(String json) {
            try {
                JSONObject o = new JSONObject(json);
                PlaybackService.State st = new PlaybackService.State();
                st.title = o.optString("title");
                st.artist = o.optString("artist");
                st.album = o.optString("album");
                st.albumArtist = o.optString("albumArtist");
                st.playing = o.optBoolean("playing");
                st.positionMs = (long) (o.optDouble("position", 0) * 1000);
                st.durationMs = (long) (o.optDouble("duration", 0) * 1000);
                st.speed = (float) o.optDouble("speed", 1);
                main.post(() -> {
                    if (st.playing) maybeAskForNotifications();
                    PlaybackService.push(MainActivity.this, st);
                });
            } catch (Exception e) {
                Log.w(TAG, "bad update", e);
            }
        }

        @JavascriptInterface
        public void setArtwork(String dataUrl) {
            try {
                int comma = dataUrl.indexOf(',');
                byte[] b = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);
                Bitmap bmp = BitmapFactory.decodeByteArray(b, 0, b.length);
                if (bmp == null) return;
                main.post(() -> {
                    PlaybackService.artwork = bmp;
                    PlaybackService.refresh(MainActivity.this);
                });
            } catch (Exception e) {
                Log.w(TAG, "bad artwork", e);
            }
        }

        @JavascriptInterface
        public String deviceLibrary() {
            return MainActivity.this.deviceLibrary();
        }

        @JavascriptInterface
        public void requestMusicPermission() {
            main.post(() -> {
                if (hasMusicPermission()) {
                    if (web != null) web.evaluateJavascript("window.nocturneLibraryChanged && window.nocturneLibraryChanged()", null);
                } else {
                    requestPermissions(new String[]{musicPermission()}, 8);
                }
            });
        }

        /** What the native player can do, and where saved songs are served from. */
        @JavascriptInterface
        public String audioCaps() {
            try {
                JSONObject o = new JSONObject();
                o.put("flac", NativeAudio.flacSupported());
                o.put("store", "/store/" + NocturneApp.TOKEN + "/");
                return o.toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        /** A command for the native player (see NativeAudio.command). */
        @JavascriptInterface
        public void audio(String json) {
            main.post(() -> NativeAudio.get(MainActivity.this).command(json));
        }

        /** What the native player is doing right now, so a reloaded page can pick up from it. */
        @JavascriptInterface
        public String audioState() {
            return NativeAudio.get(MainActivity.this).state();
        }

        @JavascriptInterface
        public boolean storeHas(String key) {
            return NocturneApp.validKey(key) && new java.io.File(NocturneApp.storeDir(MainActivity.this), key).isFile();
        }

        @JavascriptInterface
        public void storeRemove(String key) {
            if (NocturneApp.validKey(key)) new java.io.File(NocturneApp.storeDir(MainActivity.this), key).delete();
        }

        @JavascriptInterface
        public void exit() {
            main.post(() -> moveTaskToBack(true));
        }

        @JavascriptInterface
        public String version() {
            return "1.1";
        }
    }
}
