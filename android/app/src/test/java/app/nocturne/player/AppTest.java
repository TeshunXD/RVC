package app.nocturne.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Looper;
import android.webkit.WebView;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowWebView;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;

/** Runs the real Android code on Robolectric's simulated Android (no page rendering). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 34})
public class AppTest {

    private ActivityController<MainActivity> launch() {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        shadowOf(Looper.getMainLooper()).idle();
        return c;
    }

    private static WebView webOf(MainActivity a) {
        try {
            java.lang.reflect.Field f = MainActivity.class.getDeclaredField("web");
            f.setAccessible(true);
            return (WebView) f.get(a);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static Object bridge(MainActivity a) {
        ShadowWebView sw = shadowOf(webOf(a));
        Object b = sw.getJavascriptInterface("NocturneAndroid");
        assertNotNull("JS bridge registered as NocturneAndroid", b);
        return b;
    }

    private static Object call(Object o, String name, Object... args) throws Exception {
        for (Method m : o.getClass().getDeclaredMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == args.length) {
                m.setAccessible(true);
                return m.invoke(o, args);
            }
        }
        throw new NoSuchMethodException(name);
    }

    @Test
    public void launchesThePlayerFromTheLocalServer() throws Exception {
        MainActivity a = launch().get();
        WebView w = webOf(a);
        assertTrue(w.getSettings().getJavaScriptEnabled());
        assertTrue(w.getSettings().getDomStorageEnabled());
        assertFalse(w.getSettings().getMediaPlaybackRequiresUserGesture());
        String url = shadowOf(w).getLastLoadedUrl();
        assertTrue(url, url.matches("http://127\\.0\\.0\\.1:4762\\d/player/"));
        // the server really serves the bundled player (and its library)
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        assertEquals(200, c.getResponseCode());
        try (InputStream in = c.getInputStream()) {
            String html = new String(in.readAllBytes(), "UTF-8");
            assertTrue(html.contains("js/app.js"));
        }
        HttpURLConnection lib = (HttpURLConnection) new URL(url + "library.json").openConnection();
        assertEquals(200, lib.getResponseCode());
        assertTrue(new String(lib.getInputStream().readAllBytes(), "UTF-8").contains("\"tracks\""));
    }

    @Test
    public void phoneMusicNeedsTheSecretToken() throws Exception {
        MainActivity a = launch().get();
        String url = shadowOf(webOf(a)).getLastLoadedUrl().replace("/player/", "");
        HttpURLConnection c = (HttpURLConnection) new URL(url + "/device/wrongtoken/audio/1.mp3").openConnection();
        assertEquals(404, c.getResponseCode());
    }

    @Test
    public void playingShowsAMediaNotificationWithControls() throws Exception {
        MainActivity a = launch().get();
        Object b = bridge(a);
        call(b, "setArtwork", "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");
        call(b, "update", "{\"title\":\"Weed\",\"artist\":\"teshun\",\"album\":\"Winter Tapes\",\"playing\":true,\"position\":12.5,\"duration\":125.4,\"speed\":1}");
        shadowOf(Looper.getMainLooper()).idle();

        Application app = (Application) a.getApplicationContext();
        Intent started = shadowOf(app).getNextStartedService();
        assertNotNull("playback service started", started);
        assertEquals(PlaybackService.class.getName(), started.getComponent().getClassName());

        PlaybackService svc = Robolectric.buildService(PlaybackService.class, started).create().startCommand(0, 1).get();
        Notification n = shadowOf(svc).getLastForegroundNotification();
        assertNotNull("runs in the foreground while playing", n);
        assertEquals("Weed", n.extras.getString(Notification.EXTRA_TITLE));
        assertEquals("teshun", n.extras.getString(Notification.EXTRA_TEXT));
        assertEquals(3, n.actions.length);
        assertEquals("Pause", n.actions[1].title.toString());
        assertNotNull("media style session token", n.extras.getParcelable(Notification.EXTRA_MEDIA_SESSION));

        // pausing keeps a notification (so you can resume) but leaves the foreground
        call(b, "update", "{\"title\":\"Weed\",\"artist\":\"teshun\",\"album\":\"Winter Tapes\",\"playing\":false,\"position\":20,\"duration\":125.4}");
        shadowOf(Looper.getMainLooper()).idle();
        svc.onStartCommand(new Intent(app, PlaybackService.class).setAction("app.nocturne.player.UPDATE"), 0, 2);
        assertTrue("leaves the foreground when paused", shadowOf(svc).isForegroundStopped());
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        Notification shown = shadowOf(nm).getNotification(1);
        assertNotNull(shown);
        assertEquals("Play", shown.actions[1].title.toString());
    }

    @Test
    public void notificationButtonsDriveThePage() throws Exception {
        MainActivity a = launch().get();
        Object b = bridge(a);
        call(b, "update", "{\"title\":\"Weed\",\"artist\":\"teshun\",\"album\":\"Winter Tapes\",\"playing\":true,\"position\":1,\"duration\":125}");
        shadowOf(Looper.getMainLooper()).idle();
        Application app = (Application) a.getApplicationContext();
        PlaybackService svc = Robolectric.buildService(PlaybackService.class).create().get();
        svc.onStartCommand(new Intent(app, PlaybackService.class).setAction("app.nocturne.player.CMD").putExtra("cmd", "next"), 0, 1);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("window.nocturneCommand && window.nocturneCommand('next',0.0)", shadowOf(webOf(a)).getLastEvaluatedJavascript());
        svc.onStartCommand(new Intent(app, PlaybackService.class).setAction("app.nocturne.player.CMD").putExtra("cmd", "toggle"), 0, 2);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("window.nocturneCommand && window.nocturneCommand('pause',0.0)", shadowOf(webOf(a)).getLastEvaluatedJavascript());
    }

    @Test
    public void backButtonAsksThePageFirst() {
        MainActivity a = launch().get();
        a.onBackPressed();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("window.nocturneBack ? window.nocturneBack() : false", shadowOf(webOf(a)).getLastEvaluatedJavascript());
        assertFalse("does not close the app outright", a.isFinishing());
    }

    @Test
    public void phoneLibraryReportsPermission() throws Exception {
        MainActivity a = launch().get();
        Object b = bridge(a);
        JSONObject denied = new JSONObject((String) call(b, "deviceLibrary"));
        assertFalse(denied.getBoolean("permission"));
        assertEquals(0, denied.getJSONArray("tracks").length());
        assertTrue(denied.getString("base").startsWith("/device/"));

        shadowOf((Application) a.getApplicationContext()).grantPermissions(MainActivity.musicPermission());
        JSONObject granted = new JSONObject((String) call(b, "deviceLibrary"));
        assertTrue(granted.getBoolean("permission"));
    }

    @Test
    public void askingForMusicAccessUsesTheRightPermission() throws Exception {
        MainActivity a = launch().get();
        call(bridge(a), "requestMusicPermission");
        shadowOf(Looper.getMainLooper()).idle();
        String[] asked = shadowOf(a).getLastRequestedPermission().requestedPermissions;
        String want = android.os.Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE;
        assertEquals(want, asked[0]);
        a.onRequestPermissionsResult(8, asked, new int[]{PackageManager.PERMISSION_GRANTED});
        assertEquals("window.nocturneLibraryChanged && window.nocturneLibraryChanged()", shadowOf(webOf(a)).getLastEvaluatedJavascript());
    }

    @Test
    public void manifestDeclaresAMediaPlaybackService() throws Exception {
        Application app = androidx_free_context();
        PackageInfo pi = app.getPackageManager().getPackageInfo(app.getPackageName(), PackageManager.GET_SERVICES);
        boolean found = false;
        for (ServiceInfo s : pi.services) {
            if (s.name.equals(PlaybackService.class.getName())) {
                found = true;
                assertFalse(s.exported);
            }
        }
        assertTrue(found);
    }

    private static Application androidx_free_context() {
        return org.robolectric.RuntimeEnvironment.getApplication();
    }
}
