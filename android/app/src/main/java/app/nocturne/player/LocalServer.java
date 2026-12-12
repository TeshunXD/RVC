package app.nocturne.player;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A tiny HTTP/1.1 server on 127.0.0.1 that serves the bundled web player and music.
 * It supports Range requests, so audio can seek, and it keeps everything on one origin, which
 * Web Audio (EQ, Sound Check, visualizer) needs. It also takes uploads (PUT) into the app's own
 * song store, if given a Sink. Plain Java, so it can be tested off-device.
 */
public final class LocalServer {

    /** Where files come from: the APK's assets on a phone, a folder in tests. */
    public interface Source {
        /** Opens a file. Throws FileNotFoundException if there isn't one. */
        Opened open(String path) throws IOException;
    }

    /** Where uploads go (PUT): the app's own song store. Throws FileNotFoundException to refuse a path. */
    public interface Sink {
        void put(String path, InputStream body, long length) throws IOException;
    }

    public static final class Opened {
        final InputStream in;
        final long length;

        public Opened(InputStream in, long length) {
            this.in = in;
            this.length = length;
        }
    }

    /** Fixed so the page keeps the same origin, and so the same saved playlists and likes, every launch. */
    public static final int PREFERRED_PORT = 47621;

    private final Source source;
    private final Sink sink;
    private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "nocturne-http");
        t.setDaemon(true);
        return t;
    });
    private ServerSocket socket;

    public LocalServer(Source source) {
        this(source, null);
    }

    public LocalServer(Source source, Sink sink) {
        this.source = source;
        this.sink = sink;
    }

    /** Starts listening and returns the port. Tries the preferred port first. */
    public synchronized int start() throws IOException {
        if (socket != null) return socket.getLocalPort();
        InetAddress lo = InetAddress.getByName("127.0.0.1");
        IOException last = null;
        for (int i = 0; i < 10; i++) {
            try {
                ServerSocket s = new ServerSocket();
                s.setReuseAddress(true);
                s.bind(new java.net.InetSocketAddress(lo, PREFERRED_PORT + i), 50);
                socket = s;
                break;
            } catch (IOException e) {
                last = e;
            }
        }
        if (socket == null) throw last;
        final ServerSocket s = socket;
        Thread accept = new Thread(() -> {
            while (!s.isClosed()) {
                try {
                    Socket c = s.accept();
                    pool.execute(() -> handle(c));
                } catch (IOException e) {
                    if (s.isClosed()) return;
                }
            }
        }, "nocturne-accept");
        accept.setDaemon(true);
        accept.start();
        return socket.getLocalPort();
    }

    public synchronized void stop() {
        try {
            if (socket != null) socket.close();
        } catch (IOException ignored) {
        }
        socket = null;
    }

    private void handle(Socket c) {
        try (Socket client = c) {
            client.setSoTimeout(15000);
            InputStream in = client.getInputStream();
            String head = readHead(in);
            if (head == null) return;
            String[] lines = head.split("\r\n");
            String[] req = lines[0].split(" ");
            OutputStream out = new BufferedOutputStream(client.getOutputStream(), 64 * 1024);
            if (req.length < 2) {
                status(out, 400, "Bad Request");
                return;
            }
            String method = req[0];
            boolean put = method.equals("PUT") && sink != null;
            if (!method.equals("GET") && !method.equals("HEAD") && !put) {
                status(out, 405, "Method Not Allowed");
                return;
            }
            String range = null;
            long length = -1;
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon <= 0) continue;
                String name = lines[i].substring(0, colon).trim();
                String value = lines[i].substring(colon + 1).trim();
                if (name.equalsIgnoreCase("range")) range = value;
                else if (name.equalsIgnoreCase("content-length")) {
                    try {
                        length = Long.parseLong(value);
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            String path = resolve(req[1]);
            if (path == null) {
                status(out, 403, "Forbidden");
                return;
            }
            if (put) {
                if (length < 0) {
                    status(out, 411, "Length Required");
                    return;
                }
                client.setSoTimeout(60000);
                try {
                    sink.put(path, in, length);
                } catch (FileNotFoundException e) {
                    status(out, 403, "Forbidden");
                    return;
                }
                status(out, 201, "Created");
                return;
            }
            serve(out, path, range, method.equals("HEAD"));
        } catch (SocketTimeoutException ignored) {
        } catch (IOException ignored) {
            // the player hung up mid-transfer (seek, skip): normal
        }
    }

    /** Maps a URL path to an asset path under www/, refusing anything that climbs out. */
    static String resolve(String target) {
        int q = target.indexOf('?');
        if (q >= 0) target = target.substring(0, q);
        int h = target.indexOf('#');
        if (h >= 0) target = target.substring(0, h);
        String decoded;
        try {
            decoded = URLDecoder.decode(target.replace("+", "%2B"), "UTF-8");
        } catch (IllegalArgumentException | java.io.UnsupportedEncodingException e) {
            return null;
        }
        if (!decoded.startsWith("/")) return null;
        StringBuilder sb = new StringBuilder("www");
        for (String part : decoded.split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..") || part.contains("\\") || part.indexOf('\0') >= 0) return null;
            sb.append('/').append(part);
        }
        if (decoded.endsWith("/") || sb.length() == 3) sb.append("/index.html");
        return sb.toString();
    }

    private void serve(OutputStream out, String path, String range, boolean headOnly) throws IOException {
        Opened f;
        try {
            f = source.open(path);
        } catch (FileNotFoundException e) {
            if (!path.endsWith("/index.html")) {
                try {
                    // a folder without the trailing slash
                    f = source.open(path + "/index.html");
                    redirect(out, path.substring(3) + "/");
                    f.in.close();
                    return;
                } catch (FileNotFoundException ignored) {
                }
            }
            status(out, 404, "Not Found");
            return;
        }
        try (InputStream in = f.in) {
            long len = f.length;
            long start = 0, end = len - 1;
            boolean partial = false;
            if (range != null && range.startsWith("bytes=") && !range.contains(",")) {
                String spec = range.substring(6).trim();
                int dash = spec.indexOf('-');
                try {
                    if (dash == 0) { // suffix: last N bytes
                        long n = Long.parseLong(spec.substring(1));
                        start = Math.max(0, len - n);
                    } else if (dash > 0) {
                        start = Long.parseLong(spec.substring(0, dash));
                        String e = spec.substring(dash + 1);
                        if (!e.isEmpty()) end = Math.min(Long.parseLong(e), len - 1);
                    }
                    partial = true;
                } catch (NumberFormatException ignored) {
                    partial = false;
                    start = 0;
                    end = len - 1;
                }
                if (partial && (start >= len || start > end)) {
                    String h = "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */" + len
                            + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
                    out.write(h.getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    return;
                }
            }
            long count = end - start + 1;
            StringBuilder h = new StringBuilder();
            h.append(partial ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n");
            h.append("Content-Type: ").append(mime(path)).append("\r\n");
            h.append("Content-Length: ").append(count).append("\r\n");
            h.append("Accept-Ranges: bytes\r\n");
            if (partial) h.append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(len).append("\r\n");
            h.append(isAudio(path) ? "Cache-Control: max-age=31536000\r\n" : "Cache-Control: no-cache\r\n");
            h.append("Connection: close\r\n\r\n");
            out.write(h.toString().getBytes(StandardCharsets.US_ASCII));
            if (!headOnly) {
                skipFully(in, start);
                byte[] buf = new byte[64 * 1024];
                long left = count;
                while (left > 0) {
                    int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n < 0) break;
                    out.write(buf, 0, n);
                    left -= n;
                }
            }
            out.flush();
        }
    }

    private static void skipFully(InputStream in, long n) throws IOException {
        while (n > 0) {
            long s = in.skip(n);
            if (s <= 0) {
                if (in.read() < 0) throw new IOException("short file");
                s = 1;
            }
            n -= s;
        }
    }

    private static void status(OutputStream out, int code, String msg) throws IOException {
        byte[] body = msg.getBytes(StandardCharsets.UTF_8);
        String h = "HTTP/1.1 " + code + " " + msg + "\r\nContent-Type: text/plain\r\nContent-Length: " + body.length
                + "\r\nConnection: close\r\n\r\n";
        out.write(h.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static void redirect(OutputStream out, String to) throws IOException {
        String h = "HTTP/1.1 301 Moved Permanently\r\nLocation: " + to + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
        out.write(h.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    /** Reads up to the blank line that ends the request headers. */
    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int state = 0;
        while (b.size() < 16384) {
            int c = in.read();
            if (c < 0) return b.size() > 0 ? b.toString("ISO-8859-1") : null;
            b.write(c);
            if (c == '\r' && (state == 0 || state == 2)) state++;
            else if (c == '\n' && (state == 1 || state == 3)) state++;
            else state = 0;
            if (state == 4) break;
        }
        String s = b.toString("ISO-8859-1");
        return s.trim().isEmpty() ? null : s;
    }

    static boolean isAudio(String p) {
        String l = p.toLowerCase(Locale.ROOT);
        return l.endsWith(".mp3") || l.endsWith(".flac") || l.endsWith(".m4a") || l.endsWith(".ogg")
                || l.endsWith(".opus") || l.endsWith(".wav") || l.endsWith(".aac");
    }

    static String mime(String p) {
        String l = p.toLowerCase(Locale.ROOT);
        if (l.endsWith(".html")) return "text/html; charset=utf-8";
        if (l.endsWith(".js")) return "text/javascript; charset=utf-8";
        if (l.endsWith(".css")) return "text/css; charset=utf-8";
        if (l.endsWith(".json")) return "application/json; charset=utf-8";
        if (l.endsWith(".webmanifest")) return "application/manifest+json";
        if (l.endsWith(".png")) return "image/png";
        if (l.endsWith(".svg")) return "image/svg+xml";
        if (l.endsWith(".mp3")) return "audio/mpeg";
        if (l.endsWith(".flac")) return "audio/flac";
        if (l.endsWith(".m4a") || l.endsWith(".mp4") || l.endsWith(".aac")) return "audio/mp4";
        if (l.endsWith(".ogg") || l.endsWith(".oga")) return "audio/ogg";
        if (l.endsWith(".opus")) return "audio/ogg";
        if (l.endsWith(".wav")) return "audio/wav";
        if (l.endsWith(".webm")) return "audio/webm";
        if (l.endsWith(".jpg") || l.endsWith(".jpeg")) return "image/jpeg";
        return "application/octet-stream";
    }
}
