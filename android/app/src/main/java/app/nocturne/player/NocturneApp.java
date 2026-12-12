package app.nocturne.player;

import android.app.Application;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Size;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.util.Log;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;

/** Starts the local server once per process, so it outlives activity restarts. */
public class NocturneApp extends Application {
    private static final String TAG = "Nocturne";
    private static int port = -1;
    private static LocalServer server;
    /** Secret part of the URLs for the phone's own music, so other apps can't read it through the server. */
    public static final String TOKEN = Long.toHexString(new java.security.SecureRandom().nextLong() & Long.MAX_VALUE);

    @Override
    public void onCreate() {
        super.onCreate();
        ensureServer(this);
    }

    /** audio/<id>.<ext> streams a song from the phone; art/<id>.jpg is its embedded cover. */
    private static LocalServer.Opened openDevice(ContentResolver cr, String rest) throws IOException {
        String[] parts = rest.split("/");
        if (parts.length != 2) throw new FileNotFoundException(rest);
        long id;
        try {
            id = Long.parseLong(parts[1].replaceAll("\\..*$", ""));
        } catch (NumberFormatException e) {
            throw new FileNotFoundException(rest);
        }
        android.net.Uri uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
        try {
            if (parts[0].equals("audio")) {
                ParcelFileDescriptor pfd = cr.openFileDescriptor(uri, "r");
                if (pfd == null) throw new FileNotFoundException(rest);
                long len = pfd.getStatSize();
                return new LocalServer.Opened(new ParcelFileDescriptor.AutoCloseInputStream(pfd), len);
            }
            if (parts[0].equals("art")) {
                Bitmap bmp = null;
                if (Build.VERSION.SDK_INT >= 29) {
                    bmp = cr.loadThumbnail(uri, new Size(512, 512), null);
                } else {
                    android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
                    try {
                        ParcelFileDescriptor pfd = cr.openFileDescriptor(uri, "r");
                        if (pfd != null) {
                            r.setDataSource(pfd.getFileDescriptor());
                            byte[] pic = r.getEmbeddedPicture();
                            pfd.close();
                            if (pic != null) bmp = android.graphics.BitmapFactory.decodeByteArray(pic, 0, pic.length);
                        }
                    } finally {
                        r.release();
                    }
                }
                if (bmp == null) throw new FileNotFoundException(rest);
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, b);
                byte[] all = b.toByteArray();
                return new LocalServer.Opened(new ByteArrayInputStream(all), all.length);
            }
        } catch (SecurityException | IllegalArgumentException e) {
            throw new FileNotFoundException(rest);
        } catch (IOException e) {
            throw new FileNotFoundException(rest + ": " + e.getMessage());
        }
        throw new FileNotFoundException(rest);
    }

    public static synchronized int ensureServer(Application app) {
        if (server != null) return port;
        final AssetManager am = app.getAssets();
        final ContentResolver cr = app.getContentResolver();
        final String devicePrefix = "www/device/" + TOKEN + "/";
        server = new LocalServer(path -> {
            if (path.startsWith("www/device/")) {
                if (!path.startsWith(devicePrefix)) throw new FileNotFoundException(path);
                return openDevice(cr, path.substring(devicePrefix.length()));
            }
            try {
                // audio is stored uncompressed, so it has a real length and seeks cheaply
                AssetFileDescriptor fd = am.openFd(path);
                long len = fd.getLength();
                fd.close();
                return new LocalServer.Opened(am.open(path, AssetManager.ACCESS_RANDOM), len);
            } catch (FileNotFoundException e) {
                // compressed (text) assets have no file descriptor: read them whole; they're small
                InputStream in = am.open(path, AssetManager.ACCESS_STREAMING);
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
                in.close();
                byte[] all = b.toByteArray();
                return new LocalServer.Opened(new ByteArrayInputStream(all), all.length);
            }
        });
        try {
            port = server.start();
            Log.i(TAG, "local server on 127.0.0.1:" + port);
        } catch (IOException e) {
            Log.e(TAG, "could not start local server", e);
            server = null;
        }
        return port;
    }
}
