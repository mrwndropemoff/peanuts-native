package dev.peanuts.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.LruCache;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * The cover of a supported game the player has not added: the game's picture on Nintendo's eShop image server, for the games Home's Supported tab and
 * Settings › About › Games list. A game in the player's library keeps the cover read from its own files (Library.iconNow); this is only for the others.
 * <p>
 * The list of which picture belongs to which title ID is the raw resource peanuts_covers (one line per game: title ID, a tab, the picture's file name on the
 * server; the repository carries these names only, never a picture). A picture is fetched when a card asks for it, shrunk to {@link #SIZE} pixels, kept in
 * the app's cache (cacheDir/game_covers) and never fetched again while it is there; a game the list has no picture for shows its letter. A download that gets
 * no answer at all (offline) pauses every download for five minutes.
 */
final class GameCovers {
    private GameCovers() {}

    static final String BASE = "https://img-eshop.cdn.nintendo.net/i/";
    static final int SIZE = 320, MAX_BYTES = 6 * 1024 * 1024;
    private static final long OFFLINE_MS = 5L * 60 * 1000;
    private static final String TAG = "peanuts";
    private static final ExecutorService IO = Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<String, Object> LOCKS = new ConcurrentHashMap<>();
    private static final LruCache<String, Bitmap> MEM = new LruCache<String, Bitmap>(16 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private static Map<String, String> files;   // title ID → the picture's file name on the server
    private static volatile long offlineAt;

    /** Whether the list has a picture for this game */
    static boolean has(Context c, String titleId) { return titleId != null && files(c).containsKey(titleId.toUpperCase(Locale.ROOT)); }

    /** The picture when it is already in memory, else null (a card draws it at once when it can) */
    static Bitmap now(String titleId) { return titleId == null ? null : MEM.get(titleId.toUpperCase(Locale.ROOT)); }

    /** The picture, on the main thread; null when the game has none or it could not be fetched (offline, or the server has none) */
    static void load(Context c, String titleId, Consumer<Bitmap> done) {
        if (titleId == null) { done.accept(null); return; }
        String id = titleId.toUpperCase(Locale.ROOT);
        Bitmap m = MEM.get(id);
        if (m != null) { done.accept(m); return; }
        Context app = c.getApplicationContext();
        if (!has(app, id)) { done.accept(null); return; }
        IO.execute(() -> {
            Bitmap b = null;
            try { b = read(app, id); } catch (RuntimeException e) { Log.w(TAG, "game cover " + id, e); }
            if (b != null) MEM.put(id, b);
            Bitmap out = b;
            MAIN.post(() -> done.accept(out));
        });
    }

    private static synchronized Map<String, String> files(Context c) {
        if (files != null) return files;
        Map<String, String> m = new HashMap<>();
        int res = c.getResources().getIdentifier("peanuts_covers", "raw", c.getPackageName());
        if (res != 0) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getResources().openRawResource(res), StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) {
                    if (line.startsWith("#")) continue;
                    String[] f = line.split("\t");
                    if (f.length >= 2 && f[0].matches("[0-9A-Fa-f]{16}") && f[1].matches("[0-9a-f]{16,128}\\.(jpg|png)")) m.put(f[0].toUpperCase(Locale.ROOT), f[1]);
                }
            } catch (IOException e) { Log.w(TAG, "game covers list: " + e); }
        }
        return files = m;
    }

    private static File dir(Context c) { return new File(c.getCacheDir(), "game_covers"); }

    /** The kept picture, fetched first when it is not there */
    private static Bitmap read(Context c, String id) {
        synchronized (LOCKS.computeIfAbsent(id, k -> new Object())) {   // one download per game
            File d = dir(c), f = new File(d, id + ".jpg");
            if (f.isFile() && f.length() > 0) return BitmapFactory.decodeFile(f.getPath());
            if (System.currentTimeMillis() - offlineAt < OFFLINE_MS) return null;
            String name = files(c).get(id);
            if (name == null || (!d.isDirectory() && !d.mkdirs())) return null;
            HttpURLConnection h = null;
            int code = -1;
            try {
                h = (HttpURLConnection) java.net.URI.create(BASE + name).toURL().openConnection();
                h.setConnectTimeout(8000); h.setReadTimeout(15000);
                code = h.getResponseCode();
                if (code != 200) return null;
                byte[] bytes;
                try (InputStream in = h.getInputStream()) { bytes = bounded(in); }
                if (bytes == null) return null;
                Bitmap small = shrink(bytes);   // 1024 px and 800 kB on the server; SIZE px here
                if (small == null) return null;
                File tmp = new File(d, id + ".part");
                try (FileOutputStream out = new FileOutputStream(tmp)) { small.compress(Bitmap.CompressFormat.JPEG, 86, out); }
                if (!tmp.renameTo(f)) tmp.delete();
                return small;
            } catch (IOException e) {
                if (code < 0) offlineAt = System.currentTimeMillis();   // no answer at all: every download pauses
                return null;
            } finally {
                if (h != null) h.disconnect();
            }
        }
    }

    private static byte[] bounded(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(256 * 1024);
        byte[] buf = new byte[16 * 1024];
        for (int n; (n = in.read(buf)) > 0; ) {
            if (out.size() + n > MAX_BYTES) return null;
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    /** The picture decoded at about SIZE pixels (a power-of-two sample first, so the full size is never held), square */
    static Bitmap shrink(byte[] bytes) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        int s = 1;
        while (o.outWidth / (s * 2) >= SIZE && o.outHeight / (s * 2) >= SIZE) s *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = s;
        Bitmap full = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, d);
        if (full == null) return null;
        if (full.getWidth() <= SIZE && full.getHeight() <= SIZE) return full;
        Bitmap scaled = Bitmap.createScaledBitmap(full, SIZE, SIZE * full.getHeight() / full.getWidth(), true);
        if (scaled != full) full.recycle();
        return scaled;
    }
}
