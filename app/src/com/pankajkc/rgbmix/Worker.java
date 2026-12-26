package com.pankajkc.rgbmix;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Everything the app does with photos. No Android classes here, so it can be tested on a computer. */
final class Worker {
    /** What the phone has to provide. */
    interface Host {
        InputStream read(String photoId) throws IOException;
        InputStream readUri(String uri) throws IOException;
        String name(String photoId);
        String source(String photoId);
        /** Decodes formats the engine cannot read (HEIC, WebP) to plain RGBA. Returns {width, height}. */
        int[] decode(String photoId, File out) throws IOException;
        /** Puts a finished file into Download/RGBMix, or into the gallery beside the original photo, and returns its address. photoId may be null. */
        String save(String name, File file, String photoId, boolean gallery) throws IOException;
        /** True when the phone lets this app remove the original. */
        boolean canReplace(String photoId);
        void thumbnail(File bmp, File jpg) throws IOException;
        void emit(String json);
        void share(List<File> files, List<String> uris, boolean jpg);
    }

    private static final int SIDE = 2600;         // largest preview side sent to the screen
    private final Host host;
    private final Engine engine;
    private final Engine[] helpers;               // for squeezing several small photos at the same time
    private final File cache, thumbs;
    final Library library;
    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final AtomicInteger turn = new AtomicInteger();   // every new job makes older ones stop
    private volatile boolean busy;
    private String refined = "";
    /** Photos are saved as gallery JPGs (true) or as .rgm (false). */
    volatile boolean jpg = true;
    private volatile int wanted;                  // latest quality asked for
    private String openId, openWhy = "-"; private int openLife; private long openBytes;            // what the engine has open (worker thread only)
    private final Map<String, long[]> tried = new ConcurrentHashMap<String, long[]>();   // "id/q" -> {bytes, score}
    private int fileNo;
    private volatile String foreignUri, foreignName;
    static final String FOREIGN = "foreign";

    Worker(Host host, String enginePath, File cacheDir, File filesDir) {
        this.host = host; engine = new Engine(enginePath, 0); int cores = Runtime.getRuntime().availableProcessors(), n = cores >= 6 ? 3 : cores >= 2 ? 2 : 1;
        helpers = new Engine[n]; for (int i = 0; i < n; i++) helpers[i] = new Engine(enginePath, (cores + n - 1) / n);
        cache = new File(cacheDir, "work"); thumbs = new File(filesDir, "thumbs");
        wipe(cache); cache.mkdirs(); thumbs.mkdirs();
        library = new Library(new File(filesDir, "library.txt"));
    }

    File previewFile(String name) { return name.matches("[a-z0-9_]+\\.bmp") ? new File(cache, name) : null; }
    File thumbFile(String id) { return id.matches("[a-z0-9]+") ? new File(thumbs, id + ".jpg") : null; }
    void close() { turn.incrementAndGet(); stopEngines(); pool.shutdownNow(); }

    private interface Job { void run(int me) throws IOException; }

    /** Runs a job after stopping the one before it. */
    private void start(final Job job) {
        final int me = turn.incrementAndGet();
        if (busy) stopEngines();
        pool.execute(new Runnable() { public void run() {
            if (me != turn.get()) return;
            busy = true;
            try { job.run(me); }
            catch (Throwable e) { if (me == turn.get()) emit("error", "why", reason(e)); }
            finally { busy = false; }
        } });
    }

    private void stopEngines() { engine.kill(); for (Engine e : helpers) e.kill(); }

    private boolean stale(int me) { return me != turn.get(); }

    static String reason(Throwable e) {
        String m = String.valueOf(e.getMessage());
        if (e instanceof Engine.Gone || e instanceof OutOfMemoryError || "toobig".equals(m)) return "toobig";
        if ("noengine".equals(m)) return "noengine";
        if ("missing".equals(m) || e instanceof FileNotFoundException && !m.contains("ENOSPC")) return "missing";
        if (e instanceof Engine.Failed && ("unreadable".equals(m) || m.contains("cannot read picture") || m.contains("damaged") || m.contains("cut short") || m.contains("rgm"))) return "unreadable";
        if (m.contains("ENOSPC") || m.contains("No space")) return "full";
        return "failed";
    }

    // ---------------------------------------------------------------- one photo on the quality screen
    void open(final String id) {
        start(new Job() { public void run(int me) throws IOException {
            load(id); engine.ask("find");
            String shown = fresh("o");
            String[] a = engine.ask("show", SIDE, new File(cache, shown));
            if (stale(me)) return;
            emit("opened", "id", id, "bytes", openBytes, "w", Integer.parseInt(a[0]), "h", Integer.parseInt(a[1]), "img", shown);
            a = engine.ask("curve");
            if (stale(me)) return;
            emit("curve", "id", id, "pts", a[0]);
        } });
    }

    /** Squeezes the open photo for real, to show the exact size, score and picture. */
    void attempt(final String id, final int q) {
        final int me = turn.get();
        wanted = q;
        pool.execute(new Runnable() { public void run() {
            if (stale(me) || wanted != q) return;
            busy = true;
            try {
                if (!isOpen(id)) load(id);
                String shown = fresh("s");
                String[] a = engine.ask("try", q, SIDE, new File(cache, shown), result(id, q));
                long[] r = { Long.parseLong(a[0]), Math.round(Double.parseDouble(a[1])) };
                tried.put(id + "/" + q, r);
                if (!stale(me)) emit("exact", "id", id, "q", q, "bytes", r[0], "score", r[1], "img", shown);
                if (jpg && !stale(me) && wanted == q) {                       // make the real gallery photo now: the meter shows its true size, and saving it later is instant
                    a = engine.ask("jpgas", q, jpgFile(id, q)); r = new long[] { Long.parseLong(a[0]), Math.round(Double.parseDouble(a[1])) };
                    tried.put(id + "/" + q + "/jpg", r); if (!stale(me)) emit("jpg", "id", id, "q", q, "bytes", r[0]);
                }
                if (!id.equals(refined) && !stale(me) && wanted == q) {      // now measure the high settings too, while the person looks at the photo
                    a = engine.ask("curve", "rest"); refined = id;
                    if (!stale(me)) emit("curve", "id", id, "pts", a[0]);
                }
            } catch (Throwable e) { if (!stale(me)) emit("error", "why", reason(e)); }
            finally { busy = false; }
        } });
    }

    private File result(String id, int q) { return new File(cache, "r_" + id + "_" + q + ".rgm"); }

    private void load(String id) throws IOException {
        openId = null; refined = "";
        File f = new File(cache, "source");
        InputStream in = host.read(id);
        if (in == null) throw new IOException("missing");
        copy(in, new FileOutputStream(f));
        openBytes = f.length();
        try { engine.ask("open", f); }
        catch (Engine.Failed e) {
            if ("toobig".equals(e.getMessage()) || "noengine".equals(e.getMessage())) throw e;
            File raw = new File(cache, "raw");
            try { int[] s = host.decode(id, raw); engine.ask("raw", raw, s[0], s[1], openBytes); } finally { raw.delete(); }
        }
        openWhy = engine.ask("info", f)[0];                    // date, place and camera details go into the squeezed file
        openId = id; openLife = engine.life();
    }

    /** Photos read before the phone allowed us to see where they were taken have to be read again. */
    void forget() { tried.clear(); pool.execute(new Runnable() { public void run() { openId = null; } }); }

    private boolean isOpen(String id) { return id.equals(openId) && openLife == engine.life(); }

    // ---------------------------------------------------------------- squeezing
    /** mode: "both" keeps the original and saves an .rgm; "rgm" and "jpg" are meant to take the place of the original. */
    void squeeze(final List<String> ids, final int q, final String mode) {
        start(new Job() { public void run(final int me) throws IOException {
            final int n = ids.size(); final AtomicInteger next = new AtomicInteger(), done = new AtomicInteger();
            final List<Integer> large = Collections.synchronizedList(new ArrayList<Integer>());
            final IOException[] stop = new IOException[1];
            if (n > 2 && helpers.length > 1) {        // small photos cannot fill all cores alone, so do a few side by side
                Thread[] t = new Thread[helpers.length];
                for (int h = 0; h < t.length; h++) {
                    final int lane = h;
                    t[h] = new Thread() { public void run() {
                        for (int i; (i = next.getAndIncrement()) < n && !stale(me) && stop[0] == null; ) {
                            try { if (one(me, i, n, ids.get(i), q, lane, mode)) done.incrementAndGet(); }
                            catch (Later e) { large.add(i); }
                            catch (IOException e) { stop[0] = e; }
                        }
                    } };
                    t[h].start();
                }
                for (Thread x : t) while (x.isAlive()) try { x.join(); } catch (InterruptedException e) { stopEngines(); }
                for (Engine e : helpers) e.kill();      // gives their memory back
                Collections.sort(large);
            } else for (int i = 0; i < n; i++) large.add(i);
            for (int i : large) { if (stale(me) || stop[0] != null) break; if (one(me, i, n, ids.get(i), q, -1, mode)) done.incrementAndGet(); }
            if (stale(me)) return;
            if (stop[0] != null) throw stop[0];
            emit("finished", "done", done.get());
        } });
    }

    /** This photo is too large to share the phone with others. */
    private static final class Later extends IOException { }

    /** Squeezes and saves one photo. lane -1 is the main engine. Returns true when a file was saved. */
    private boolean one(int me, int i, int n, String id, int q, int lane, String mode) throws IOException {
        final File out = result(id, q); final long[] known = tried.get(id + "/" + q); final boolean ready = known != null && out.exists();
        if (lane >= 0 && ready && !"jpg".equals(mode)) throw new Later();
        emit("working", "i", i, "n", n, "id", id);
        try {
            final Engine e = lane < 0 ? engine : helpers[lane]; final File small = new File(cache, "small" + lane + ".bmp"); long was; String why; final boolean replace = !"both".equals(mode), jpg = "jpg".equals(mode);
            if (lane < 0) { if (!isOpen(id)) load(id); was = openBytes; why = openWhy; }
            else {
                File f = new File(cache, "source" + lane); InputStream in = host.read(id); if (in == null) throw new IOException("missing");
                copy(in, new FileOutputStream(f)); was = f.length(); String[] a;
                try { a = e.ask("open", f); } catch (Engine.Failed x) { throw new Later(); }      // HEIC and others: the main engine asks Android for help
                if (Long.parseLong(a[0]) * Long.parseLong(a[1]) > (jpg ? 16000000L : 3200000L)) throw new Later();      // a gallery JPG needs far less memory than an .rgm
                why = e.ask("info", f)[0];
            }
            // a still picture must never take the place of a live photo, an animation, a see-through picture or a raw file
            if ("already".equals(why) || replace && !"-".equals(why)) { emit("saved", "i", i, "id", id, "was", was, "now", was, "score", 100, "kept", true, "why", why); return false; }
            long[] r = known;
            if (jpg) e.ask("show", 480, small);                    // the .rgm itself is not wanted, so it is not made: several times faster
            else if (!ready) {
                String[] a = e.ask("try", q, 480, small, out);
                r = new long[] { Long.parseLong(a[0]), Math.round(Double.parseDouble(a[1])) };
            } else e.ask("show", 480, small);
            File file = out;
            if (jpg) { file = jpgFile(id, q); long[] j = tried.get(id + "/" + q + "/jpg"); if (j != null && file.exists()) r = j; else { String[] a = e.ask("jpgas", q, file); r = new long[] { Long.parseLong(a[0]), Math.round(Double.parseDouble(a[1])) }; } }
            if (stale(me)) return false;
            if (r[0] >= (jpg ? was * 0.93 : was)) { if (jpg) file.delete(); emit("saved", "i", i, "id", id, "was", was, "now", was, "score", 100, "kept", true); return false; }
            Library.Item it = new Library.Item();
            synchronized (this) { it.id = Long.toString(System.currentTimeMillis(), 36) + "x" + (fileNo++); }
            it.kind = jpg ? "jpg" : "rgm"; it.name = rename(host.name(id), jpg ? ".jpg" : ".rgm"); it.source = host.source(id);
            it.was = was; it.now = r[0]; it.score = (int) r[1]; it.q = q;
            if (replace) e.ask("verify", file);                 // opens completely, before the original may go
            host.thumbnail(small, thumbFile(it.id));
            synchronized (this) { if (stale(me)) return false; it.uri = host.save(it.name, file, id, jpg); library.add(it); }
            final boolean can = replace && host.canReplace(id) && same(it.uri, file);   // the saved copy is read back and compared
            if (jpg) file.delete();
            out.delete(); tried.remove(id + "/" + q); tried.remove(id + "/" + q + "/jpg");
            emit("saved", "i", i, "id", id, "lib", it.id, "was", it.was, "now", it.now, "score", it.score, "kept", false, "can", can, "kind", it.kind);
            return true;
        } catch (Later e) { throw e; }
        catch (Throwable e) {
            if (stale(me)) return false;
            if (lane >= 0 && e instanceof Engine.Gone) throw new Later();      // out of memory while sharing: try again alone
            String why = reason(e);
            if ("full".equals(why)) throw new IOException("No space");
            if ("noengine".equals(why)) throw new Engine.Failed("noengine");
            emit("saved", "i", i, "id", id, "failed", why); return false;
        }
    }

    private File jpgFile(String id, int q) { return new File(cache, "j_" + id + "_" + q + ".jpg"); }

    private boolean same(String uri, File file) {
        InputStream a = null, b = null;
        try {
            a = new BufferedInputStream(host.readUri(uri), 65536); b = new BufferedInputStream(new FileInputStream(file), 65536);
            for (int x, y; ; ) { x = a.read(); y = b.read(); if (x != y) return false; if (x < 0) return true; }
        } catch (IOException e) { return false; } finally { close(a); close(b); }
    }

    /** Squeezed photos that may now take the place of their originals. */
    List<Library.Item> replaceable(List<String> libIds) {
        List<Library.Item> l = new ArrayList<Library.Item>();
        for (String id : libIds) { Library.Item i = library.find(id); if (i != null && i.source.length() > 0) l.add(i); }
        return l;
    }

    void cancel() { turn.incrementAndGet(); if (busy) stopEngines(); }

    // ---------------------------------------------------------------- squeezed photos
    void list() {
        StringBuilder b = new StringBuilder("{\"on\":\"library\",\"items\":[");
        boolean first = true;
        for (Library.Item i : library.all()) { if (!first) b.append(','); first = false; b.append(json(null, "id", i.id, "name", i.name, "was", i.was, "now", i.now, "score", i.score, "q", i.q, "kind", i.kind)); }
        host.emit(b.append("]}").toString());
    }

    void view(final String id) {
        start(new Job() { public void run(int me) throws IOException {
            Library.Item it = library.find(id);
            if (it == null) throw new IOException("missing");
            File f = new File(cache, "source"); openId = null;
            try { copy(host.readUri(it.uri), new FileOutputStream(f)); }
            catch (Exception gone) { library.remove(id); File t = thumbFile(id); if (t != null) t.delete(); if (!stale(me)) { emit("missing", "id", id); list(); } return; }
            showRgm(me, f, id);
        } });
    }

    /** An .rgm file opened from another app, such as a file manager or a chat. */
    void viewUri(final String uri, final String name) {
        foreignUri = uri; foreignName = name;
        start(new Job() { public void run(int me) throws IOException {
            File f = new File(cache, "source"); openId = null;
            copy(host.readUri(uri), new FileOutputStream(f));
            emit("foreign", "name", name, "bytes", f.length());
            showRgm(me, f, FOREIGN);
        } });
    }

    private void showRgm(int me, File f, String id) throws IOException {
        engine.ask("open", f);
        String shown = fresh("v");
        String[] a = engine.ask("show", SIDE, new File(cache, shown));
        if (!stale(me)) emit("viewed", "id", id, "w", Integer.parseInt(a[0]), "h", Integer.parseInt(a[1]), "img", shown);
    }

    /** JPG copies come from the original photo when it is still there, because that looks better. */
    void share(final List<String> ids, final boolean jpg) {
        start(new Job() { public void run(int me) throws IOException {
            List<File> files = new ArrayList<File>(); List<String> uris = new ArrayList<String>();
            File dir = new File(cache, "share"); wipe(dir); dir.mkdirs();
            for (int i = 0; i < ids.size(); i++) {
                Library.Item it = library.find(ids.get(i));
                if (FOREIGN.equals(ids.get(i)) && foreignUri != null) { it = new Library.Item(); it.uri = foreignUri; it.name = foreignName; it.source = ""; }
                if (it == null) continue;
                if (stale(me)) return;
                if (!jpg) { uris.add(it.uri); continue; }
                emit("preparing", "i", i, "n", ids.size());
                final boolean ready = "jpg".equals(it.kind);
                File f = new File(cache, "source"), out = new File(dir, rename(it.name, ".jpg"));
                for (int k = 2; out.exists(); k++) out = new File(dir, rename(it.name, "_" + k + ".jpg"));
                openId = null; boolean original = false;
                if (ready) { copy(host.readUri(it.uri), new FileOutputStream(f)); engine.ask("plain", f, out); files.add(out); continue; }
                if (it.source.length() > 0) try { copy(host.readUri(it.source), new FileOutputStream(f)); engine.ask("open", f); original = true; } catch (Exception gone) { if (stale(me)) return; }
                if (!original) { copy(host.readUri(it.uri), new FileOutputStream(f)); engine.ask("open", f); }
                engine.ask("info", f); engine.ask("jpg", original ? it.q : 80, out);
                files.add(out);
            }
            if (stale(me)) return;
            if (files.isEmpty() && uris.isEmpty()) throw new IOException("missing");
            emit("shared"); host.share(files, uris, jpg);
        } });
    }

    /** Turns an .rgm back into a photo in the gallery, with its date, place and camera details. */
    void toGallery(final String id) {
        start(new Job() { public void run(int me) throws IOException {
            Library.Item it = library.find(id); String uri = it != null ? it.uri : FOREIGN.equals(id) ? foreignUri : null, name = it != null ? it.name : foreignName;
            if (uri == null) throw new IOException("missing");
            File f = new File(cache, "source"), out = new File(cache, "gallery.jpg"); openId = null;
            copy(host.readUri(uri), new FileOutputStream(f)); engine.ask("open", f); engine.ask("info", f); engine.ask("jpg", 85, out, "all");
            if (stale(me)) return;
            host.save(rename(name, ".jpg"), out, null, true); out.delete(); emit("ingallery");
        } });
    }

    /** Puts .rgm files the phone still has back on the list, for example after installing the app again. */
    void adopt(final List<String[]> files) {
        start(new Job() { public void run(int me) throws IOException {
            int n = 0; File f = new File(cache, "source"), small = new File(cache, "small.bmp"); openId = null;
            for (String[] u : files) {
                if (stale(me)) return;
                if (library.hasUri(u[0])) continue;
                try {
                    copy(host.readUri(u[0]), new FileOutputStream(f)); engine.ask("open", f); String[] a = engine.ask("info", f); engine.ask("show", 480, small);
                    Library.Item it = new Library.Item(); synchronized (Worker.this) { it.id = Long.toString(System.currentTimeMillis(), 36) + "x" + (fileNo++); }
                    it.uri = u[0]; it.name = u[1]; it.source = ""; it.was = Long.parseLong(a[1]); it.now = f.length(); it.q = 40; it.kind = u[1].toLowerCase(Locale.US).endsWith(".jpg") ? "jpg" : "rgm";
                    host.thumbnail(small, thumbFile(it.id)); library.add(it); n++;
                } catch (Engine.Failed bad) { } catch (FileNotFoundException bad) { }
            }
            emit("adopted", "n", n, "of", files.size()); list();
        } });
    }

    // ---------------------------------------------------------------- small helpers
    private String fresh(String kind) {              // new name each time, or the screen would show an old picture
        File[] old = cache.listFiles();
        if (old != null) { Arrays.sort(old, new Comparator<File>() { public int compare(File a, File b) { return Long.compare(b.lastModified(), a.lastModified()); } });
            int same = 0; for (File f : old) if (f.getName().startsWith(kind) && f.getName().endsWith(".bmp") && ++same > 2) f.delete();
            int rgm = 0; for (File f : old) if (f.getName().startsWith("r_") && ++rgm > 40) f.delete(); }
        synchronized (this) { return kind + (fileNo++) + ".bmp"; }
    }

    static String rename(String name, String ext) {
        String n = name == null || name.trim().isEmpty() ? "photo" : name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        int d = n.lastIndexOf('.'); return (d > 0 ? n.substring(0, d) : n) + ext;
    }

    private void emit(String on, Object... kv) { host.emit(json(on, kv)); }

    static String json(String on, Object... kv) {
        StringBuilder b = new StringBuilder("{"); if (on != null) b.append("\"on\":").append(quote(on));
        for (int i = 0; i < kv.length; i += 2) { if (b.length() > 1) b.append(','); b.append(quote((String) kv[i])).append(':'); Object v = kv[i + 1]; b.append(v instanceof Number || v instanceof Boolean ? v.toString() : quote(String.valueOf(v))); }
        return b.append('}').toString();
    }

    static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); if (c == '"' || c == '\\') b.append('\\').append(c); else if (c < 32 || c == 0x2028 || c == 0x2029 || c == '<') b.append(String.format(Locale.US, "\\u%04x", (int) c)); else b.append(c); }
        return b.append('"').toString();
    }

    static void copy(InputStream in, OutputStream out) throws IOException {
        try { if (in == null) throw new IOException("missing"); byte[] b = new byte[65536]; for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n); out.close(); out = null; } finally { close(in); close(out); }
    }

    static void close(Closeable c) { if (c != null) try { c.close(); } catch (IOException e) { } }

    private static void wipe(File f) { File[] l = f.listFiles(); if (l != null) for (File x : l) wipe(x); f.delete(); }
}
