package app.nocturne.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

/**
 * Keeps the app alive while music plays and gives it a media notification, lock-screen controls
 * and headset/Bluetooth buttons. The music plays in NativeAudio (or, in the browser build of
 * the page, in the WebView); this service mirrors its state and routes button presses.
 */
public class PlaybackService extends Service {
    private static final String TAG = "Nocturne";
    private static final String CHANNEL = "playback";
    private static final int NOTIF_ID = 1;
    private static final String ACTION_UPDATE = "app.nocturne.player.UPDATE";
    private static final String ACTION_CMD = "app.nocturne.player.CMD";

    public interface Commands {
        void send(String cmd, double arg);
    }

    public static final class State {
        String title = "", artist = "", album = "", albumArtist = "";
        boolean playing;
        long positionMs, durationMs;
        float speed = 1;
    }

    static volatile Commands commands;
    static volatile Bitmap artwork;
    private static State latest = new State();

    private MediaSession session;
    private PowerManager.WakeLock wake;
    private boolean foreground;

    /** Called on the main thread when new cover art arrives: redraw with what we already have. */
    static void refresh(Context ctx) {
        if (latest.title != null && !latest.title.isEmpty()) push(ctx, latest);
    }

    /** Called on the main thread with the page's latest state. */
    static void push(Context ctx, State st) {
        latest = st;
        Intent i = new Intent(ctx, PlaybackService.class).setAction(ACTION_UPDATE);
        try {
            if (st.playing && Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
            else ctx.startService(i);
        } catch (RuntimeException e) {
            // background start not allowed right now; the next update from the foreground will do it
            Log.w(TAG, "service start refused: " + e);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Playback", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Shows what's playing, with controls");
            ch.setShowBadge(false);
            getSystemService(NotificationManager.class).createNotificationChannel(ch);
        }
        session = new MediaSession(this, "Nocturne");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { cmd("play", 0); }
            @Override public void onPause() { cmd("pause", 0); }
            @Override public void onSkipToNext() { cmd("next", 0); }
            @Override public void onSkipToPrevious() { cmd("prev", 0); }
            @Override public void onStop() { cmd("pause", 0); }
            @Override public void onSeekTo(long pos) { cmd("seek", pos / 1000.0); }
        });
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        session.setSessionActivity(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE));
        if (Build.VERSION.SDK_INT < 26) {
            // older Android only sends headset and Bluetooth buttons to sessions that ask
            session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        }
        session.setActive(true);
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Nocturne:playback");
        wake.setReferenceCounted(false);
    }

    private void cmd(String c, double arg) {
        Commands cb = commands;
        NativeAudio na = NativeAudio.inUse() ? NativeAudio.peek() : null;
        if (na != null) {
            // the music plays natively: handle what we can here, so the buttons work even
            // while the page is asleep or gone; the queue (next/previous) belongs to the page
            switch (c) {
                case "play": na.play(); return;
                case "pause": na.pause(); return;
                case "toggle": na.toggle(); return;
                case "seek": na.seek(arg); return;
                case "next":
                    if (cb == null && na.skipToUpcoming()) return;
                    break;
                case "prev":
                    if (cb == null) { na.seek(0); return; }
                    break;
                default:
            }
        }
        if ("toggle".equals(c)) c = latest.playing ? "pause" : "play";
        if (cb != null) cb.send(c, arg);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_CMD.equals(action)) {
            String c = intent.getStringExtra("cmd");
            if (c != null) cmd(c, 0);
        }
        render();
        return START_NOT_STICKY;
    }

    private void render() {
        State st = latest;
        if (st.title == null || st.title.isEmpty()) {
            stopForegroundCompat(true);
            stopSelf();
            return;
        }
        Bitmap art = artwork;
        MediaMetadata.Builder md = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, st.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, st.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, st.album)
                .putString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST, st.albumArtist.isEmpty() ? st.artist : st.albumArtist)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, st.title)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, st.artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, st.durationMs);
        if (art != null) {
            md.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
            md.putBitmap(MediaMetadata.METADATA_KEY_ART, art);
            md.putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, art);
        }
        session.setMetadata(md.build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_STOP)
                .setState(st.playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        st.positionMs, st.playing ? st.speed : 0f)
                .build());

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_note)
                .setContentTitle(st.title)
                .setContentText(st.artist)
                .setSubText(st.album)
                .setLargeIcon(art)
                .setOngoing(st.playing)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(session.getController().getSessionActivity())
                .setDeleteIntent(action("pause", 10))
                .addAction(new Notification.Action.Builder(R.drawable.ic_prev, "Previous", action("prev", 1)).build())
                .addAction(new Notification.Action.Builder(st.playing ? R.drawable.ic_pause : R.drawable.ic_play,
                        st.playing ? "Pause" : "Play", action("toggle", 2)).build())
                .addAction(new Notification.Action.Builder(R.drawable.ic_next, "Next", action("next", 3)).build())
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2));
        if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_LOW);
        Notification n = b.build();

        if (st.playing) {
            try {
                if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                else startForeground(NOTIF_ID, n);
                foreground = true;
            } catch (RuntimeException e) {
                Log.w(TAG, "startForeground refused: " + e);
                notifyCompat(n);
            }
            if (!wake.isHeld()) wake.acquire(6 * 60 * 60 * 1000L);
        } else {
            // paused: keep the notification so you can resume, but let it be swiped away
            stopForegroundCompat(false);
            notifyCompat(n);
            if (wake.isHeld()) wake.release();
        }
    }

    private PendingIntent action(String cmd, int code) {
        Intent i = new Intent(this, PlaybackService.class).setAction(ACTION_CMD).putExtra("cmd", cmd);
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void notifyCompat(Notification n) {
        try {
            getSystemService(NotificationManager.class).notify(NOTIF_ID, n);
        } catch (SecurityException ignored) {
            // notifications not allowed
        }
    }

    @SuppressWarnings("deprecation")
    private void stopForegroundCompat(boolean remove) {
        if (!foreground && !remove) return;
        stopForeground(remove ? STOP_FOREGROUND_REMOVE : STOP_FOREGROUND_DETACH);
        foreground = false;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // swiped away from recents: stop like a normal music app does when it's closed
        cmd("pause", 0);
        stopForegroundCompat(true);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (wake != null && wake.isHeld()) wake.release();
        if (session != null) session.release();
        getSystemService(NotificationManager.class).cancel(NOTIF_ID);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
