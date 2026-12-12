package app.nocturne.player;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.audiofx.EnvironmentalReverb;
import android.media.audiofx.Equalizer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor;
import androidx.media3.datasource.cache.SimpleCache;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;

/**
 * Plays the music with Android's own media player (Media3 ExoPlayer) instead of inside the
 * WebView. The page decides what to play; this does the playing, and handles what happens at the
 * end of a song by itself (gapless or a crossfade into the next song the page told it about), so
 * music keeps going with the screen off even while the page sleeps.
 *
 * Two players share one audio session: one plays, the other is only used to fade in the next
 * song during a crossfade. Everything here runs on the main thread.
 */
@OptIn(markerClass = UnstableApi.class)
final class NativeAudio {
    private static final String TAG = "Nocturne";
    private static final double SOUND_CHECK_TARGET = -12; // LUFS, same as the web player
    private static final int[] EQ_BANDS = {32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};

    /** Where events for the page go (the WebView), or null when there's no page. */
    interface Sink {
        void event(String json);
    }

    static final class Track {
        String id = "", url = "", title = "", artist = "", album = "", art = "";
        double lufs = Double.NaN;
        double duration;

        static Track from(JSONObject o) {
            if (o == null) return null;
            Track t = new Track();
            t.id = o.optString("id");
            t.url = o.optString("url");
            t.title = o.optString("title");
            t.artist = o.optString("artist");
            t.album = o.optString("album");
            t.art = o.optString("art");
            t.lufs = o.isNull("lufs") ? Double.NaN : o.optDouble("lufs", Double.NaN);
            t.duration = o.optDouble("duration", 0);
            return t;
        }

        boolean same(Track o) {
            return o != null && id.equals(o.id) && url.equals(o.url);
        }
    }

    private static NativeAudio instance;

    static synchronized NativeAudio get(Context c) {
        if (instance == null) instance = new NativeAudio(c.getApplicationContext());
        return instance;
    }

    /** True once the page has used native playback in this process. */
    static boolean inUse() {
        return instance != null && instance.used;
    }

    static NativeAudio peek() {
        return instance;
    }

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AudioManager am;
    private ExoPlayer[] players;
    private int cur = 0;
    private final Track[] decks = new Track[2];
    private final double[] fade = {1, 0};
    private final Map<String, Track> queued = new HashMap<>(); // media id → track, for gapless items
    private int seq = 0;
    private Track upcoming;
    private boolean used;
    private volatile Sink sink;
    private volatile JSONObject stateSnap;
    private volatile long stateAt;

    // settings from the page
    private double volume = 0.64, speed = 1, pitch = 0, reverb = 0, crossfade = 0;
    private boolean soundCheck = true;
    private double[] eqGains; // null = EQ off
    private double duck = 1;

    // crossfade in progress
    private boolean crossfading;
    private long xfStart;
    private double xfSeconds;
    private int xfFrom = -1;

    private int session = C.AUDIO_SESSION_ID_UNSET;
    private Equalizer eq;
    private EnvironmentalReverb rev;
    private boolean reverbBroken, offloadBroken;
    private SimpleCache cache;
    private DataSource.Factory remoteFactory, localFactory;
    private AudioFocusRequest focusRequest;
    private boolean hasFocus, pausedByFocus, noisyRegistered;

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            // headphones unplugged / Bluetooth gone: pause instead of blasting the speaker
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())) pause();
        }
    };

    private final AudioManager.OnAudioFocusChangeListener focus = change -> {
        switch (change) {
            case AudioManager.AUDIOFOCUS_LOSS:
                hasFocus = false;
                pausedByFocus = false;
                pause();
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT: // a call, a voice assistant
                if (isPlaying()) {
                    pausedByFocus = true;
                    pauseKeepFocus();
                }
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK: // a navigation prompt
                duck = 0.25;
                applyVolumes();
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                hasFocus = true;
                duck = 1;
                applyVolumes();
                if (pausedByFocus) {
                    pausedByFocus = false;
                    play();
                }
                break;
            default:
        }
    };

    private NativeAudio(Context c) {
        ctx = c;
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
    }

    void setSink(Sink s) {
        sink = s;
    }

    void clearSink(Sink s) {
        if (sink == s) sink = null;
    }

    /**
     * The latest state as JSON, readable from any thread (the page asks for it when it loads).
     * The player itself may only be touched on the main thread, so this moves the last reported
     * position on by the time since.
     */
    String state() {
        JSONObject s = stateSnap;
        if (s == null) return "{}";
        try {
            JSONObject o = new JSONObject(s.toString());
            if (o.optBoolean("playing") && !o.optBoolean("buffering")) {
                double pos = o.optDouble("pos") + (SystemClock.elapsedRealtime() - stateAt) / 1000.0 * o.optDouble("speed", 1);
                o.put("pos", Math.min(pos, o.optDouble("dur", pos)));
            }
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    static boolean flacSupported() {
        return Build.VERSION.SDK_INT >= 27;
    }

    // ------------------------------------------------------------------ setup

    private void ensurePlayers() {
        if (players != null) return;
        used = true;
        session = am.generateAudioSessionId();
        try {
            File dir = new File(ctx.getCacheDir(), "audio-cache");
            cache = new SimpleCache(dir, new LeastRecentlyUsedCacheEvictor(400L * 1024 * 1024), new StandaloneDatabaseProvider(ctx));
        } catch (RuntimeException e) {
            Log.w(TAG, "no stream cache", e);
        }
        DataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent("NocturneAndroid/1.0")
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(20000);
        localFactory = new DefaultDataSource.Factory(ctx, http);
        // songs streamed from the internet are kept on the phone (up to 400 MB, oldest go first),
        // so playing them again uses no data and no radio
        remoteFactory = cache == null ? localFactory : new CacheDataSource.Factory()
                .setCache(cache)
                .setUpstreamDataSourceFactory(localFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR);
        players = new ExoPlayer[]{make(0), make(1)};
        applyParams();
        applyEffects();
    }

    private ExoPlayer make(int i) {
        ExoPlayer p = new ExoPlayer.Builder(ctx)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(), false) // focus is handled here, for both players at once
                .setHandleAudioBecomingNoisy(false)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build();
        p.setAudioSessionId(session);
        p.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (i != cur) return;
                if (state == Player.STATE_ENDED) onEnded();
                else changed();
            }

            @Override
            public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                if (i == cur) changed();
            }

            @Override
            public void onIsPlayingChanged(boolean playing) {
                if (i == cur) {
                    changed();
                    scheduleWatch();
                }
            }

            @Override
            public void onPositionDiscontinuity(Player.PositionInfo o, Player.PositionInfo n, int reason) {
                if (i == cur) changed();
            }

            @Override
            public void onMediaItemTransition(MediaItem item, int reason) {
                if (i != cur || item == null) return;
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) return;
                Track t = queued.remove(item.mediaId);
                if (t == null) return;
                // the next song started gaplessly: drop the finished one from the player's list
                ExoPlayer p = players[i];
                int idx = p.getCurrentMediaItemIndex();
                if (idx > 0) p.removeMediaItems(0, idx);
                decks[i] = t;
                upcoming = null;
                applyVolumes();
                advanced(t);
            }

            @Override
            public void onPlayerError(PlaybackException e) {
                if (i != cur) {
                    players[i].stop();
                    return;
                }
                Log.w(TAG, "playback error: " + e.getErrorCodeName(), e);
                if (!offloadBroken && offloadWanted()) {
                    // some phones refuse low-power playback for a file: play it the normal way
                    offloadBroken = true;
                    applyOffload();
                    ExoPlayer p = players[i];
                    long pos = p.getCurrentPosition();
                    p.prepare();
                    p.seekTo(pos);
                    p.setPlayWhenReady(true);
                    return;
                }
                emit("error", new JSONObject());
                changed();
            }
        });
        return p;
    }

    private MediaSource source(Track t) {
        Uri u = Uri.parse(t.url);
        boolean remote = "https".equalsIgnoreCase(u.getScheme());
        String mediaId = t.id + "#" + (++seq);
        MediaItem item = new MediaItem.Builder().setUri(u).setMediaId(mediaId).build();
        return new ProgressiveMediaSource.Factory(remote ? remoteFactory : localFactory).createMediaSource(item);
    }

    private ExoPlayer p() {
        return players[cur];
    }

    // ------------------------------------------------------------------ commands from the page

    /** One command from the page, as JSON: {op: ..., ...}. */
    void command(String json) {
        JSONObject o;
        try {
            o = new JSONObject(json);
        } catch (Exception e) {
            Log.w(TAG, "bad audio command " + json);
            return;
        }
        ensurePlayers();
        switch (o.optString("op")) {
            case "load":
                load(Track.from(o.optJSONObject("track")), o.optBoolean("autoplay", true), o.optDouble("startAt", 0));
                break;
            case "upcoming":
                setUpcoming(Track.from(o.optJSONObject("track")));
                break;
            case "crossfade":
                crossfadeTo(Track.from(o.optJSONObject("track")), o.optDouble("seconds", crossfade), false);
                break;
            case "play":
                play();
                break;
            case "pause":
                pause();
                break;
            case "seek":
                seek(o.optDouble("t", 0));
                break;
            case "config":
                config(o);
                break;
            case "sync":
                changed();
                break;
            default:
                Log.w(TAG, "unknown audio op " + o.optString("op"));
        }
    }

    void load(Track t, boolean autoplay, double startAt) {
        if (t == null) return;
        ensurePlayers();
        cancelCrossfade();
        ExoPlayer other = players[1 - cur];
        other.stop();
        other.clearMediaItems();
        queued.clear();
        upcoming = null;
        decks[cur] = t;
        fade[cur] = 1;
        ExoPlayer p = p();
        p.setMediaSource(source(t), (long) (startAt * 1000));
        p.prepare();
        applyVolumes();
        if (autoplay) requestFocus();
        p.setPlayWhenReady(autoplay);
        updateNoisy();
        changed();
        pushNotification();
    }

    /** What plays after this song (or null): queued now so it starts with no gap or fades in. */
    void setUpcoming(Track t) {
        if (t == null ? upcoming == null : t.same(upcoming)) return;
        upcoming = t;
        requeue();
    }

    private void requeue() {
        if (players == null) return;
        ExoPlayer p = p();
        int idx = p.getCurrentMediaItemIndex();
        int count = p.getMediaItemCount();
        if (count > idx + 1) p.removeMediaItems(idx + 1, count);
        queued.clear();
        // with a crossfade the next song plays on the other player instead, so don't queue it here
        if (upcoming != null && crossfade <= 0 && decks[cur] != null) {
            MediaSource s = source(upcoming);
            queued.put(s.getMediaItem().mediaId, upcoming);
            p.addMediaSource(s);
        }
        scheduleWatch();
    }

    void play() {
        if (players == null || decks[cur] == null) return;
        requestFocus();
        ExoPlayer p = p();
        if (p.getPlaybackState() == Player.STATE_IDLE) p.prepare();
        if (p.getPlaybackState() == Player.STATE_ENDED) p.seekTo(0);
        p.setPlayWhenReady(true);
        updateNoisy();
        changed();
        pushNotification();
    }

    void pause() {
        pauseKeepFocus();
        abandonFocus();
    }

    private void pauseKeepFocus() {
        if (players == null) return;
        cancelCrossfade();
        p().setPlayWhenReady(false);
        updateNoisy();
        changed();
        pushNotification();
    }

    void toggle() {
        if (isPlaying()) pause();
        else play();
    }

    boolean isPlaying() {
        return players != null && p().getPlayWhenReady() && p().getPlaybackState() != Player.STATE_ENDED;
    }

    void seek(double t) {
        if (players == null) return;
        cancelCrossfade();
        long d = p().getDuration();
        long ms = (long) (Math.max(0, t) * 1000);
        if (d != C.TIME_UNSET && ms > d - 50) ms = Math.max(0, d - 50);
        p().seekTo(ms);
        changed();
        pushNotification();
    }

    /** Skip to the song we were told comes next, without the page (it may be asleep or gone). */
    boolean skipToUpcoming() {
        if (players == null || upcoming == null) return false;
        Track t = upcoming;
        load(t, true, 0);
        advanced(t);
        return true;
    }

    private void config(JSONObject o) {
        volume = o.optDouble("volume", volume);
        speed = o.optDouble("speed", speed);
        pitch = o.optDouble("pitch", pitch);
        reverb = o.optDouble("reverb", reverb);
        soundCheck = o.optBoolean("soundCheck", soundCheck);
        double xf = o.optDouble("crossfade", crossfade);
        JSONArray g = o.optJSONArray("eq");
        if (g == null) eqGains = null;
        else {
            eqGains = new double[EQ_BANDS.length];
            for (int i = 0; i < eqGains.length; i++) eqGains[i] = g.optDouble(i, 0);
        }
        boolean xfChanged = xf != crossfade;
        crossfade = xf;
        applyParams();
        applyEffects();
        applyVolumes();
        if (xfChanged) requeue();
        changed();
    }

    // ------------------------------------------------------------------ song ends, crossfades

    private void onEnded() {
        if (crossfading) return;
        Track t = upcoming;
        if (t != null) {
            // nothing was queued (crossfade on, but the song was too short to fade): just start it
            load(t, true, 0);
            advanced(t);
            return;
        }
        changed();
        emit("ended", new JSONObject());
        pushNotification();
    }

    private final Runnable watch = this::watchTick;

    /** While playing with crossfade on, check a few times a second whether it's time to fade. */
    private void scheduleWatch() {
        main.removeCallbacks(watch);
        if (players != null && crossfade > 0 && upcoming != null && !crossfading && p().isPlaying()) {
            main.postDelayed(watch, 250);
        }
    }

    private void watchTick() {
        if (players == null || crossfading || upcoming == null || crossfade <= 0) return;
        ExoPlayer p = p();
        long d = p.getDuration();
        if (d != C.TIME_UNSET && d > crossfade * 2000) {
            double left = (d - p.getCurrentPosition()) / 1000.0 / speed;
            if (left <= crossfade) {
                crossfadeTo(upcoming, crossfade, true);
                return;
            }
        }
        scheduleWatch();
    }

    private void crossfadeTo(Track t, double seconds, boolean auto) {
        if (t == null) return;
        if (seconds <= 0 || players == null) {
            load(t, true, 0);
            if (auto) advanced(t);
            return;
        }
        cancelCrossfade();
        int from = cur, to = 1 - cur;
        ExoPlayer in = players[to];
        decks[to] = t;
        in.setMediaSource(source(t));
        in.prepare();
        fade[to] = 0;
        fade[from] = 1;
        cur = to;
        upcoming = null;
        queued.clear();
        applyVolumes();
        in.setPlayWhenReady(true);
        crossfading = true;
        xfFrom = from;
        xfSeconds = seconds;
        xfStart = SystemClock.elapsedRealtime();
        main.post(ramp);
        if (auto) advanced(t);
        changed();
        pushNotification();
    }

    private final Runnable ramp = new Runnable() {
        @Override
        public void run() {
            if (!crossfading) return;
            double k = Math.min(1, (SystemClock.elapsedRealtime() - xfStart) / (xfSeconds * 1000));
            fade[cur] = k;
            fade[xfFrom] = 1 - k;
            applyVolumes();
            if (k >= 1) finishCrossfade();
            else main.postDelayed(this, 50);
        }
    };

    private void finishCrossfade() {
        crossfading = false;
        main.removeCallbacks(ramp);
        if (xfFrom >= 0) {
            players[xfFrom].stop();
            players[xfFrom].clearMediaItems();
            fade[xfFrom] = 0;
            decks[xfFrom] = null;
        }
        xfFrom = -1;
        fade[cur] = 1;
        applyVolumes();
        requeue();
    }

    private void cancelCrossfade() {
        if (crossfading) finishCrossfade();
    }

    private void advanced(Track t) {
        try {
            JSONObject o = new JSONObject();
            o.put("id", t.id);
            emit("advanced", o);
        } catch (Exception ignored) {
        }
        changed();
        pushNotification();
        if (sink == null) fetchArt(t);
    }

    // ------------------------------------------------------------------ sound

    private double levelOf(Track t) {
        if (!soundCheck || t == null || Double.isNaN(t.lufs)) return 1;
        double db = Math.max(-12, Math.min(3, SOUND_CHECK_TARGET - t.lufs));
        return Math.pow(10, db / 20);
    }

    private void applyVolumes() {
        if (players == null) return;
        double pre = 1;
        if (eqGains != null && eq != null) {
            double top = 0;
            for (double g : eqGains) top = Math.max(top, g);
            pre = Math.pow(10, -top * 0.6 / 20); // headroom so boosting doesn't clip
        }
        for (int i = 0; i < 2; i++) {
            double v = volume * pre * duck * fade[i] * levelOf(decks[i]);
            players[i].setVolume((float) Math.max(0, Math.min(1, v)));
        }
    }

    private void applyParams() {
        if (players == null) return;
        PlaybackParameters pp = new PlaybackParameters((float) speed, (float) Math.pow(2, pitch / 12));
        for (ExoPlayer p : players) p.setPlaybackParameters(pp);
        applyOffload();
    }

    /** Low-power playback (the phone's audio chip decodes; the CPU sleeps) when nothing needs the CPU. */
    private boolean offloadWanted() {
        return !offloadBroken && crossfade <= 0 && speed == 1 && pitch == 0 && reverb <= 0 && eqGains == null;
    }

    private void applyOffload() {
        if (players == null) return;
        TrackSelectionParameters.AudioOffloadPreferences prefs = new TrackSelectionParameters.AudioOffloadPreferences.Builder()
                .setAudioOffloadMode(offloadWanted()
                        ? TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
                        : TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED)
                .setIsGaplessSupportRequired(true)
                .build();
        for (ExoPlayer p : players) {
            p.setTrackSelectionParameters(p.getTrackSelectionParameters().buildUpon().setAudioOffloadPreferences(prefs).build());
        }
    }

    private void applyEffects() {
        // EQ: the phone's equalizer has its own bands (usually 5); read the 10-band curve at each
        if (eqGains != null) {
            try {
                if (eq == null) eq = new Equalizer(0, session);
                short bands = eq.getNumberOfBands();
                short[] range = eq.getBandLevelRange();
                for (short b = 0; b < bands; b++) {
                    double hz = eq.getCenterFreq(b) / 1000.0;
                    int mb = (int) Math.round(curveAt(hz) * 100);
                    eq.setBandLevel(b, (short) Math.max(range[0], Math.min(range[1], mb)));
                }
                eq.setEnabled(true);
            } catch (RuntimeException e) {
                Log.w(TAG, "equalizer unavailable", e);
                releaseEq();
            }
        } else releaseEq();

        if (reverb > 0 && !reverbBroken) {
            try {
                if (rev == null) rev = new EnvironmentalReverb(0, session);
                rev.setDecayTime(3200);
                rev.setDensity((short) 1000);
                rev.setDiffusion((short) 1000);
                rev.setRoomLevel((short) 0);
                rev.setReflectionsLevel((short) -1200);
                double mb = 2000 * Math.log10(Math.max(1e-4, reverb)) + 400;
                rev.setReverbLevel((short) Math.max(-9000, Math.min(2000, mb)));
                rev.setEnabled(true);
            } catch (RuntimeException e) {
                Log.w(TAG, "reverb unavailable", e);
                reverbBroken = true;
                releaseReverb();
            }
        } else releaseReverb();
        applyOffload();
    }

    /** The 10-band EQ curve's gain (dB) at a frequency, interpolated on a log scale. */
    private double curveAt(double hz) {
        if (hz <= EQ_BANDS[0]) return eqGains[0];
        for (int i = 1; i < EQ_BANDS.length; i++) {
            if (hz <= EQ_BANDS[i]) {
                double a = Math.log(EQ_BANDS[i - 1]), b = Math.log(EQ_BANDS[i]);
                double k = (Math.log(hz) - a) / (b - a);
                return eqGains[i - 1] + (eqGains[i] - eqGains[i - 1]) * k;
            }
        }
        return eqGains[EQ_BANDS.length - 1];
    }

    private void releaseEq() {
        if (eq != null) {
            try {
                eq.release();
            } catch (RuntimeException ignored) {
            }
            eq = null;
        }
    }

    private void releaseReverb() {
        if (rev != null) {
            try {
                rev.release();
            } catch (RuntimeException ignored) {
            }
            rev = null;
        }
    }

    // ------------------------------------------------------------------ focus, noisy

    private void requestFocus() {
        if (hasFocus) return;
        int r;
        if (Build.VERSION.SDK_INT >= 26) {
            if (focusRequest == null) {
                focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build())
                        .setOnAudioFocusChangeListener(focus, main)
                        .setWillPauseWhenDucked(false)
                        .build();
            }
            r = am.requestAudioFocus(focusRequest);
        } else {
            r = am.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
        // if refused (a phone call is on) play anyway: Android keeps us quiet until the call
        // ends, and the play button shouldn't silently do nothing
        hasFocus = r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private void abandonFocus() {
        if (!hasFocus) return;
        hasFocus = false;
        if (Build.VERSION.SDK_INT >= 26) {
            if (focusRequest != null) am.abandonAudioFocusRequest(focusRequest);
        } else {
            am.abandonAudioFocus(focus);
        }
    }

    private void updateNoisy() {
        boolean want = isPlaying();
        if (want == noisyRegistered) return;
        try {
            if (want) {
                IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
                if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(noisy, f, Context.RECEIVER_NOT_EXPORTED);
                else ctx.registerReceiver(noisy, f);
            } else {
                ctx.unregisterReceiver(noisy);
            }
            noisyRegistered = want;
        } catch (RuntimeException e) {
            Log.w(TAG, "noisy receiver", e);
        }
    }

    // ------------------------------------------------------------------ telling others

    private final Runnable resync = this::changed;

    /** Send the page and the notification the current state. */
    private void changed() {
        if (players == null) return;
        ExoPlayer p = p();
        Track t = decks[cur];
        JSONObject o = new JSONObject();
        try {
            o.put("id", t != null ? t.id : "");
            o.put("playing", isPlaying());
            o.put("buffering", p.getPlaybackState() == Player.STATE_BUFFERING);
            o.put("pos", p.getCurrentPosition() / 1000.0);
            long d = p.getDuration();
            o.put("dur", d == C.TIME_UNSET ? (t != null ? t.duration : 0) : d / 1000.0);
            o.put("buf", p.getBufferedPosition() / 1000.0);
            o.put("speed", speed);
            o.put("upcoming", upcoming != null ? upcoming.id : "");
        } catch (Exception ignored) {
        }
        stateSnap = o;
        stateAt = SystemClock.elapsedRealtime();
        emit("state", o);
        // the page guesses the position between updates; correct it now and then
        main.removeCallbacks(resync);
        if (isPlaying()) main.postDelayed(resync, 5000);
    }

    private void emit(String type, JSONObject o) {
        Sink s = sink;
        if (s == null) return;
        try {
            JSONObject e = new JSONObject(o.toString());
            e.put("type", type);
            s.event(e.toString());
        } catch (Exception ignored) {
        }
    }

    /** Update the media notification and lock screen. */
    private void pushNotification() {
        if (players == null) return;
        Track t = decks[cur];
        if (t == null) return;
        ExoPlayer p = p();
        PlaybackService.State st = new PlaybackService.State();
        st.title = t.title;
        st.artist = t.artist;
        st.album = t.album;
        st.albumArtist = t.artist;
        st.playing = isPlaying();
        st.positionMs = p.getCurrentPosition();
        long d = p.getDuration();
        st.durationMs = d == C.TIME_UNSET ? (long) (t.duration * 1000) : d;
        st.speed = (float) speed;
        PlaybackService.push(ctx, st);
    }

    /** Cover art for the notification when the page isn't there to send it. */
    private void fetchArt(Track t) {
        final String url = t.art;
        if (url == null || !(url.startsWith("http://127.0.0.1") || url.startsWith("https://"))) return;
        final String id = t.id;
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(10000);
                Bitmap bmp;
                try (InputStream in = c.getInputStream()) {
                    bmp = BitmapFactory.decodeStream(in);
                }
                if (bmp == null) return;
                int side = Math.min(bmp.getWidth(), bmp.getHeight());
                Bitmap sq = Bitmap.createBitmap(bmp, (bmp.getWidth() - side) / 2, (bmp.getHeight() - side) / 2, side, side);
                Bitmap small = Bitmap.createScaledBitmap(sq, 512, 512, true);
                main.post(() -> {
                    if (decks[cur] == null || !id.equals(decks[cur].id)) return;
                    PlaybackService.artwork = small;
                    PlaybackService.refresh(ctx);
                });
            } catch (Exception e) {
                Log.w(TAG, "art fetch failed: " + e);
            }
        }, "nocturne-art").start();
    }
}
