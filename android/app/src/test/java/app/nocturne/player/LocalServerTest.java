package app.nocturne.player;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Random;

public class LocalServerTest {
    private static File root;
    private static LocalServer server;
    private static int port;
    private static byte[] audio;

    @BeforeClass
    public static void up() throws Exception {
        root = Files.createTempDirectory("www").toFile();
        File www = new File(root, "www");
        new File(www, "player").mkdirs();
        new File(www, "Music/Winter Tapes").mkdirs();
        Files.write(new File(www, "player/index.html").toPath(), "<!DOCTYPE html>hi".getBytes(StandardCharsets.UTF_8));
        audio = new byte[300_000];
        new Random(7).nextBytes(audio);
        Files.write(new File(www, "Music/Winter Tapes/Deja Vu (feat. X).mp3").toPath(), audio);
        Files.write(new File(root, "secret.txt").toPath(), "nope".getBytes(StandardCharsets.UTF_8));
        server = new LocalServer(path -> {
            File f = new File(root, path);
            if (!f.isFile()) throw new FileNotFoundException(path);
            return new LocalServer.Opened(new FileInputStream(f), f.length());
        });
        port = server.start();
    }

    @AfterClass
    public static void down() {
        server.stop();
    }

    private static HttpURLConnection get(String path, String range) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + port + path).openConnection();
        c.setInstanceFollowRedirects(false);
        if (range != null) c.setRequestProperty("Range", range);
        return c;
    }

    private static byte[] body(HttpURLConnection c) throws Exception {
        InputStream in = c.getResponseCode() >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        if (in == null) return new byte[0];
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }

    @Test
    public void usesThePreferredPort() {
        assertTrue(port >= LocalServer.PREFERRED_PORT && port < LocalServer.PREFERRED_PORT + 10);
    }

    @Test
    public void servesIndexForFolder() throws Exception {
        HttpURLConnection c = get("/player/", null);
        assertEquals(200, c.getResponseCode());
        assertEquals("text/html; charset=utf-8", c.getContentType());
        assertEquals("<!DOCTYPE html>hi", new String(body(c), StandardCharsets.UTF_8));
    }

    @Test
    public void redirectsFolderWithoutSlash() throws Exception {
        HttpURLConnection c = get("/player", null);
        assertEquals(301, c.getResponseCode());
        assertEquals("/player/", c.getHeaderField("Location"));
    }

    @Test
    public void servesWholeAudioWithEncodedName() throws Exception {
        HttpURLConnection c = get("/Music/Winter%20Tapes/Deja%20Vu%20(feat.%20X).mp3", null);
        assertEquals(200, c.getResponseCode());
        assertEquals("audio/mpeg", c.getContentType());
        assertEquals("bytes", c.getHeaderField("Accept-Ranges"));
        assertArrayEquals(audio, body(c));
    }

    @Test
    public void servesByteRanges() throws Exception {
        HttpURLConnection c = get("/Music/Winter%20Tapes/Deja%20Vu%20(feat.%20X).mp3", "bytes=100000-100099");
        assertEquals(206, c.getResponseCode());
        assertEquals("bytes 100000-100099/300000", c.getHeaderField("Content-Range"));
        byte[] want = new byte[100];
        System.arraycopy(audio, 100000, want, 0, 100);
        assertArrayEquals(want, body(c));
    }

    @Test
    public void servesOpenEndedAndSuffixRanges() throws Exception {
        HttpURLConnection c = get("/Music/Winter%20Tapes/Deja%20Vu%20(feat.%20X).mp3", "bytes=299990-");
        assertEquals(206, c.getResponseCode());
        assertEquals(10, body(c).length);
        HttpURLConnection s = get("/Music/Winter%20Tapes/Deja%20Vu%20(feat.%20X).mp3", "bytes=-5");
        assertEquals(206, s.getResponseCode());
        assertEquals("bytes 299995-299999/300000", s.getHeaderField("Content-Range"));
    }

    @Test
    public void rejectsUnsatisfiableRange() throws Exception {
        HttpURLConnection c = get("/Music/Winter%20Tapes/Deja%20Vu%20(feat.%20X).mp3", "bytes=400000-");
        assertEquals(416, c.getResponseCode());
    }

    @Test
    public void missingIs404() throws Exception {
        assertEquals(404, get("/player/nothing.js", null).getResponseCode());
    }

    @Test
    public void cannotEscapeTheWebFolder() throws Exception {
        assertEquals(403, get("/../secret.txt", null).getResponseCode());
        assertEquals(403, get("/player/%2e%2e/%2e%2e/secret.txt", null).getResponseCode());
        assertNull(LocalServer.resolve("/a/../../secret.txt"));
        assertNull(LocalServer.resolve("/a\\..\\b"));
    }

    @Test
    public void resolvesPaths() {
        assertEquals("www/index.html", LocalServer.resolve("/"));
        assertEquals("www/player/index.html", LocalServer.resolve("/player/?x=1#y"));
        assertEquals("www/Music/a b.mp3", LocalServer.resolve("/Music/a%20b.mp3"));
        assertEquals("www/Music/a+b.mp3", LocalServer.resolve("/Music/a+b.mp3"));
    }
}
