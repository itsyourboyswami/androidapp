package com.pankajkc.rgbmix;

import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.*;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.view.*;
import android.webkit.*;
import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** The phone side: permissions, photo list, saving, sharing. The screens are in assets/ui, the logic in Worker. */
public final class MainActivity extends Activity implements Worker.Host {
    private static final String HOME = "https://appassets.androidplatform.net";   // never leaves the phone: every request is answered below
    private static final int ASK_READ = 1, ASK_WRITE = 2, PICK = 3, ASK_PLACE = 4, REPLACE = 5, REMOVE = 6, ADOPT = 8;
    private static final int SDK = Build.VERSION.SDK_INT;
    private static final String PLACE = "android.permission.ACCESS_MEDIA_LOCATION",
        READ = "android.permission.READ_EXTERNAL_STORAGE", WRITE = "android.permission.WRITE_EXTERNAL_STORAGE";

    private static final class Photo { Uri uri; String name; long size, row = -1; int turn; }
    private final Map<String, Photo> photos = new ConcurrentHashMap<String, Photo>();
    private WebView web;
    private Worker worker;
    private boolean ready;
    private int top = -1, pickNo;
    private Intent waiting;                 // photos or a file another app handed to us
    private Runnable afterWrite;
    private volatile String lastList = "";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(0); w.setNavigationBarColor(0xff0c0d10);
        worker = new Worker(this, getApplicationInfo().nativeLibraryDir + "/librgbmix.so", getCacheDir(), getFilesDir());
        web = new WebView(this);
        web.setBackgroundColor(0xff0c0d10); web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        web.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View v) { return true; } });
        web.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() { public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
            int t = Math.round(in.getSystemWindowInsetTop() / getResources().getDisplayMetrics().density);
            if (t != top) { top = t; if (ready) sendStart(); }
            return in;
        } });
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true); s.setTextZoom(100); s.setAllowFileAccess(false); s.setAllowContentAccess(false); s.setSupportZoom(false);
        web.addJavascriptInterface(new Bridge(), "Native");
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) { return answer(r.getUrl()); }
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) { return !url.startsWith(HOME); }
            /* no @Override: Android 8 and later */ public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) { return gone(); }
        });
        setContentView(web);
        if (state == null) waiting = getIntent();
        web.loadUrl(HOME + "/ui/index.html");
    }

    /** Screen process was stopped by the phone: start the screens again instead of closing. */
    private boolean gone() { runOnUiThread(new Runnable() { public void run() { recreate(); } }); return true; }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); waiting = i; if (ready) handleWaiting(); }
    @Override protected void onResume() { super.onResume(); if (ready) { sendStart(); loadPhotos(); } }
    @Override protected void onDestroy() { worker.close(); if (web.getParent() != null) ((ViewGroup) web.getParent()).removeView(web); web.destroy(); super.onDestroy(); }

    @Override public void onBackPressed() {
        if (!ready) { super.onBackPressed(); return; }
        web.evaluateJavascript("App.back()", new ValueCallback<String>() { public void onReceiveValue(String v) { if (!"true".equals(v)) moveTaskToBack(true); } });
    }

    // ---------------------------------------------------------------- files for the screens
    private WebResourceResponse answer(Uri u) {
        try {
            List<String> p = u.getPathSegments();
            if (HOME.equals(u.getScheme() + "://" + u.getHost()) && p.size() == 2) {
                String kind = p.get(0), name = p.get(1);
                if (kind.equals("ui")) return reply(name.endsWith(".html") ? "text/html" : name.endsWith(".css") ? "text/css" : name.endsWith(".js") ? "text/javascript" : "font/ttf", getAssets().open("ui/" + name), false);
                if (kind.equals("thumb")) return reply("image/jpeg", thumb(name), true);
                File f = kind.equals("lib") ? worker.thumbFile(name) : kind.equals("f") ? worker.previewFile(name) : null;
                if (f != null) return reply(kind.equals("lib") ? "image/jpeg" : "image/bmp", new FileInputStream(f), true);
            }
        } catch (Throwable e) { }
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not found", new HashMap<String, String>(), new ByteArrayInputStream(new byte[0]));
    }

    private static WebResourceResponse reply(String type, InputStream in, boolean keep) {
        Map<String, String> h = new HashMap<String, String>(); h.put("Cache-Control", keep && !type.endsWith("bmp") ? "max-age=3600" : "no-store");
        return new WebResourceResponse(type, type.startsWith("text") ? "utf-8" : null, 200, "OK", h, in);
    }

    private InputStream thumb(String id) throws IOException {
        Photo p = photo(id); Bitmap b = null;
        if (SDK >= 29) try {
            b = (Bitmap) ContentResolver.class.getMethod("loadThumbnail", Uri.class, android.util.Size.class, CancellationSignal.class).invoke(getContentResolver(), p.uri, new android.util.Size(400, 400), null);
        } catch (Exception e) { }
        else if (p.row >= 0) { b = MediaStore.Images.Thumbnails.getThumbnail(getContentResolver(), p.row, MediaStore.Images.Thumbnails.MINI_KIND, null); b = turned(b, p.turn, 1); }
        if (b == null) {
            BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true; decode(p.uri, o);
            o.inSampleSize = 1; while (Math.min(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= 300) o.inSampleSize *= 2;
            o.inJustDecodeBounds = false; b = oriented(p.uri, decode(p.uri, o));
        }
        if (b == null) throw new IOException("unreadable");
        ByteArrayOutputStream out = new ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, 82, out);
        return new ByteArrayInputStream(out.toByteArray());
    }

    private Bitmap decode(Uri u, BitmapFactory.Options o) throws IOException { InputStream in = getContentResolver().openInputStream(u); try { return BitmapFactory.decodeStream(in, null, o); } finally { Worker.close(in); } }

    private Bitmap oriented(Uri u, Bitmap b) throws IOException {
        int o = 1; InputStream in = getContentResolver().openInputStream(u);
        try { o = ExifInterface.class.getConstructor(InputStream.class).newInstance(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1); } catch (Exception none) { } finally { Worker.close(in); }
        boolean flip = o == 2 || o == 4 || o == 5 || o == 7;
        return turned(b, o == 3 || o == 4 ? 180 : o == 6 || o == 7 ? 90 : o == 5 || o == 8 ? 270 : 0, flip ? -1 : 1);
    }

    private static Bitmap turned(Bitmap b, int degrees, int sx) {
        if (b == null || degrees == 0 && sx == 1) return b;
        Matrix m = new Matrix(); m.postScale(sx, 1); m.postRotate(degrees); return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
    }

    // ---------------------------------------------------------------- what the screens can ask for
    public final class Bridge {
        @JavascriptInterface public void ready() { ui(new Runnable() { public void run() { ready = true; if (top < 0) top = 24; sendStart(); loadPhotos(); handleWaiting(); } }); }
        @JavascriptInterface public void allow() { ui(new Runnable() { public void run() { requestPermissions(SDK >= 29 ? new String[] { READ, WRITE, PLACE } : new String[] { READ, WRITE }, ASK_READ); } }); }
        @JavascriptInterface public void pick() { ui(new Runnable() { public void run() {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            try { startActivityForResult(i, PICK); } catch (ActivityNotFoundException e) { emit(Worker.json("error", "why", "failed")); }
        } }); }
        @JavascriptInterface public void open(String id) { worker.open(id); }
        @JavascriptInterface public void attempt(String id, int q) { worker.attempt(id, limit(q)); }
        @JavascriptInterface public void squeeze(final String ids, final int q, final String mode) { ui(new Runnable() { public void run() {
            Runnable go = new Runnable() { public void run() { awake(true); worker.squeeze(Arrays.asList(ids.split(",")), limit(q), mode); } };
            if (SDK >= 29 && !mode.equals("both") && !has(PLACE)) { afterWrite = go; requestPermissions(new String[] { PLACE }, ASK_PLACE); }     // without this Android hides where a photo was taken
            else if (SDK < 29 && !has(WRITE)) { afterWrite = go; requestPermissions(new String[] { WRITE }, ASK_WRITE); } else go.run();
        } }); }
        @JavascriptInterface public void agree() { ui(new Runnable() { public void run() { prefs().edit().putInt("terms", TERMS).putLong("agreed", System.currentTimeMillis()).apply(); sendStart(); handleWaiting(); } }); }
        @JavascriptInterface public void setting(final String name, final boolean on) { ui(new Runnable() { public void run() { if (name.equals("jpg") || name.equals("move")) prefs().edit().putBoolean(name, on).apply(); sendStart(); } }); }
        @JavascriptInterface public void manage() { ui(new Runnable() { public void run() { try { startActivity(new Intent("android.settings.REQUEST_MANAGE_MEDIA", Uri.parse("package:" + getPackageName()))); } catch (RuntimeException e) { emit(Worker.json("error", "why", "nomanage")); } } }); }
        @JavascriptInterface public void replace(final String ids) { ui(new Runnable() { public void run() { MainActivity.this.replace(Arrays.asList(ids.split(","))); } }); }
        @JavascriptInterface public void toGallery(String id) { worker.toGallery(id); }
        @JavascriptInterface public void adopt() { ui(new Runnable() { public void run() { try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), ADOPT); } catch (ActivityNotFoundException e) { emit(Worker.json("error", "why", "failed")); } } }); }
        @JavascriptInterface public void cancel() { worker.cancel(); ui(new Runnable() { public void run() { awake(false); } }); }
        @JavascriptInterface public void list() { worker.list(); }
        @JavascriptInterface public void view(String id) { worker.view(id); }
        @JavascriptInterface public void share(String ids, boolean jpg) { worker.share(Arrays.asList(ids.split(",")), jpg); }
    }

    private static int limit(int q) { return Math.max(40, Math.min(100, q)); }
    private void ui(Runnable r) { runOnUiThread(r); }
    private void awake(boolean on) { if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); }
    private boolean has(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }
    private String access() { return has(READ) ? "yes" : "ask"; }
    // ---------------------------------------------------------------- agreement and settings
    private static final int TERMS = 1;             // raise this when the terms change, and everyone is asked again
    private SharedPreferences prefs() { return getSharedPreferences("rgbmix", MODE_PRIVATE); }
    private boolean agreed() { return prefs().getInt("terms", 0) >= TERMS; }
    private boolean moves() { return agreed() && prefs().getBoolean("move", true); }

    /** Android 12 and later: one switch in Settings lets an app replace photos without a question each time. */
    private boolean managed() { if (SDK < 31) return false; try { return (Boolean) MediaStore.class.getMethod("canManageMedia", Context.class).invoke(null, this); } catch (Exception e) { return false; } }

    /** The storage permission given at first start also covers replacing photos, so the phone has nothing more to ask. */
    private boolean direct() { if (!has(WRITE)) return false; if (SDK < 29) return true; try { return (Boolean) Environment.class.getMethod("isExternalStorageLegacy").invoke(null); } catch (Exception e) { return false; } }

    private void sendStart() { worker.jpg = prefs().getBoolean("jpg", true); emit(Worker.json("start", "agreed", agreed(), "move", prefs().getBoolean("move", true), "jpg", worker.jpg, "manageable", SDK >= 31 && !direct(), "managed", direct() || managed(), "top", Math.max(0, top), "access", access().equals("ask") ? "ask" : lastList.isEmpty() ? "wait" : access())); }

    @Override public void emit(final String json) {
        ui(new Runnable() { public void run() {
            if (isDestroyed()) return;
            if (json.startsWith("{\"on\":\"finished\"") || json.startsWith("{\"on\":\"error\"")) awake(false);
            web.evaluateJavascript("App.on(" + json + ")", null);
        } });
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        if (code == ASK_READ) { if (access().equals("ask")) emit(Worker.json("error", "why", "denied")); else { lastList = ""; sendStart(); loadPhotos(); } }
        else if (code == ASK_PLACE) { Runnable go = afterWrite; afterWrite = null; if (go != null) { if (has(PLACE)) { worker.forget(); go.run(); } else emit(Worker.json("error", "why", "noplace")); } }
        else if (code == ASK_WRITE) { Runnable go = afterWrite; afterWrite = null; if (go != null) { if (has(WRITE)) go.run(); else emit(Worker.json("error", "why", "denied")); } }
    }

    // ---------------------------------------------------------------- photos on the phone
    private void loadPhotos() {
        final String access = access(); if (access.equals("ask")) return;
        new Thread() { public void run() {
            StringBuilder b = new StringBuilder("{\"on\":\"photos\",\"access\":\"" + access + "\",\"items\":[");
            Cursor c = null; Uri all = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
            try {
                c = getContentResolver().query(all, new String[] { "_id", "_display_name", "_size", "orientation" }, "_size>0", null, "date_added DESC");
                boolean first = true;
                while (c != null && c.moveToNext()) {
                    Photo p = new Photo(); p.row = c.getLong(0); p.uri = ContentUris.withAppendedId(all, p.row); p.name = c.getString(1); if (p.name == null) p.name = "photo"; p.size = c.getLong(2); p.turn = c.getInt(3);
                    String id = "m" + p.row; photos.put(id, p);
                    if (!first) b.append(','); first = false; b.append(Worker.json(null, "id", id, "name", p.name, "size", p.size));
                }
            } catch (RuntimeException e) { } finally { if (c != null) c.close(); }
            String s = b.append("]}").toString();
            if (!s.equals(lastList)) { lastList = s; emit(s); }
        } }.start();
    }

    /** Photos chosen in the system picker, or shared to us from another app. */
    private void picked(final List<Uri> uris) {
        if (uris.isEmpty()) return;
        new Thread() { public void run() {
            StringBuilder b = new StringBuilder("{\"on\":\"picked\",\"items\":[");
            for (int i = 0; i < uris.size(); i++) {
                Photo p = new Photo(); p.uri = uris.get(i); describe(p); String id; synchronized (MainActivity.this) { id = "p" + pickNo++; }
                photos.put(id, p); if (i > 0) b.append(','); b.append(Worker.json(null, "id", id, "name", p.name, "size", p.size));
            }
            emit(b.append("]}").toString());
        } }.start();
    }

    private void describe(Photo p) {
        p.name = p.uri.getLastPathSegment(); Cursor c = null;
        try { c = getContentResolver().query(p.uri, new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE }, null, null, null); if (c != null && c.moveToFirst()) { if (c.getString(0) != null) p.name = c.getString(0); p.size = c.getLong(1); } } catch (RuntimeException e) { } finally { if (c != null) c.close(); }
        if (p.name == null) p.name = "photo";
        if (p.size <= 0) { ParcelFileDescriptor d = null; try { d = getContentResolver().openFileDescriptor(p.uri, "r"); if (d != null) p.size = Math.max(0, d.getStatSize()); } catch (Exception e) { } finally { Worker.close(d); } }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        final boolean yes = result == RESULT_OK;
        if (code == PICK && yes && data != null) picked(uris(data));
        else if (code == REPLACE) replaced();          // looks at each photo, so a "no" keeps what is still there
        else if (code == REMOVE) { if (!yes) step++; removeNext(yes); }
        else if (code == ADOPT && yes && data != null) {
            final List<Uri> l = uris(data); for (Uri u : l) try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (RuntimeException e) { }
            new Thread() { public void run() { List<String[]> f = new ArrayList<String[]>(); for (Uri u : l) { Photo p = new Photo(); p.uri = u; describe(p); f.add(new String[] { u.toString(), p.name }); } worker.adopt(f); } }.start();
        }
    }

    private static List<Uri> uris(Intent i) {
        LinkedHashSet<Uri> l = new LinkedHashSet<Uri>(); ClipData c = i.getClipData();
        if (c != null) for (int n = 0; n < c.getItemCount(); n++) if (c.getItemAt(n).getUri() != null) l.add(c.getItemAt(n).getUri());
        if (i.getData() != null) l.add(i.getData());
        try {
            if (Intent.ACTION_SEND.equals(i.getAction())) { Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM); if (u != null) l.add(u); }
            if (Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())) { ArrayList<Uri> m = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM); if (m != null) for (Uri u : m) if (u != null) l.add(u); }
        } catch (RuntimeException bad) { }
        List<Uri> out = new ArrayList<Uri>(); for (Uri u : l) if ("content".equals(u.getScheme())) out.add(u);
        return out;
    }

    private void handleWaiting() {
        if (!agreed()) return;                       // kept until the person has agreed
        Intent i = waiting; waiting = null; if (i == null || i.getAction() == null || (i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return;
        if (Intent.ACTION_SEND.equals(i.getAction()) || Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())) picked(uris(i));
        else if (Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null && "content".equals(i.getData().getScheme())) { final Photo p = new Photo(); p.uri = i.getData(); new Thread() { public void run() { describe(p); worker.viewUri(p.uri.toString(), p.name); } }.start(); }
    }

    // ---------------------------------------------------------------- what the worker needs from the phone
    private Photo photo(String id) throws IOException { Photo p = photos.get(id); if (p == null) throw new IOException("missing"); return p; }
    @Override public InputStream read(String id) throws IOException {
        Photo p = photo(id);
        if (SDK >= 29 && p.row >= 0 && has(PLACE)) try { InputStream in = getContentResolver().openInputStream((Uri) MediaStore.class.getMethod("setRequireOriginal", Uri.class).invoke(null, p.uri)); if (in != null) return in; } catch (Exception hidden) { }
        return readUri(p.uri.toString());
    }
    @Override public InputStream readUri(String uri) throws IOException {
        try { InputStream in = getContentResolver().openInputStream(Uri.parse(uri)); if (in == null) throw new IOException("missing"); return in; }
        catch (RuntimeException e) { throw new IOException("missing"); }
    }
    @Override public String name(String id) { Photo p = photos.get(id); return p == null ? "photo" : p.name; }
    @Override public String source(String id) { Photo p = photos.get(id); return p == null ? "" : p.uri.toString(); }

    /** HEIC, WebP, GIF and other kinds the engine does not read itself: let Android decode them, upright and in ordinary sRGB colours. */
    @Override public int[] decode(String id, File out) throws IOException {
        Uri u = photo(id).uri; BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true; decode(u, o);
        if (o.outWidth > 0 && (long) o.outWidth * o.outHeight > 26000000L) throw new Engine.Failed("toobig");
        Bitmap b;
        if (SDK >= 28) b = modern(u); else { o.inJustDecodeBounds = false; b = oriented(u, decode(u, o)); }
        if (b == null) throw new Engine.Failed("unreadable");
        int w = b.getWidth(), h = b.getHeight(), rows = 64; int[] px = new int[w * rows]; byte[] raw = new byte[w * rows * 4];
        OutputStream f = new FileOutputStream(out);
        try {
            for (int y = 0; y < h; y += rows) {
                int n = Math.min(rows, h - y); b.getPixels(px, 0, w, 0, y, w, n);
                for (int i = 0, k = 0; i < w * n; i++) { int p = px[i]; raw[k++] = (byte) (p >> 16); raw[k++] = (byte) (p >> 8); raw[k++] = (byte) p; raw[k++] = (byte) (p >>> 24); }
                f.write(raw, 0, w * n * 4);
            }
            f.close(); f = null;
        } finally { Worker.close(f); b.recycle(); }
        return new int[] { w, h };
    }

    private Bitmap modern(Uri u) throws IOException {        // android.graphics.ImageDecoder, reached by name because this builds against an older SDK
        try {
            final Class<?> dec = Class.forName("android.graphics.ImageDecoder"), src = Class.forName("android.graphics.ImageDecoder$Source"), lis = Class.forName("android.graphics.ImageDecoder$OnHeaderDecodedListener");
            final Class<?> space = Class.forName("android.graphics.ColorSpace"), named = Class.forName("android.graphics.ColorSpace$Named");
            final Object srgb = space.getMethod("get", named).invoke(null, named.getField("SRGB").get(null));
            Object setup = Proxy.newProxyInstance(getClassLoader(), new Class<?>[] { lis }, new InvocationHandler() { public Object invoke(Object me, Method m, Object[] a) throws Throwable {
                if (m.getName().equals("onHeaderDecoded")) { dec.getMethod("setAllocator", int.class).invoke(a[0], 1); dec.getMethod("setTargetColorSpace", space).invoke(a[0], srgb); return null; }
                return m.getName().equals("hashCode") ? (Object) 1 : m.getName().equals("equals") ? (Object) (me == a[0]) : "setup";
            } });
            Object s = dec.getMethod("createSource", ContentResolver.class, Uri.class).invoke(null, getContentResolver(), u);
            return (Bitmap) dec.getMethod("decodeBitmap", src, lis).invoke(null, s, setup);
        } catch (InvocationTargetException e) { if (e.getCause() instanceof OutOfMemoryError) throw (OutOfMemoryError) e.getCause(); throw new Engine.Failed("unreadable"); }
        catch (ReflectiveOperationException e) { throw new Engine.Failed("unreadable"); }
    }

    /** Where a photo of the gallery lives, so that its replacement can go to the same album with the same dates. */
    private static final class Place { String album = "", path = "", volume = ""; long changed, taken; }

    private Place place(String photoId) {
        Place p = new Place(); Photo f = photoId == null ? null : photos.get(photoId); if (f == null || f.row < 0) return p;
        Cursor c = null;
        try {
            c = getContentResolver().query(f.uri, SDK >= 29 ? new String[] { "_data", "date_modified", "datetaken", "relative_path", "volume_name" } : new String[] { "_data", "date_modified", "datetaken" }, null, null, null);
            if (c != null && c.moveToFirst()) { if (c.getString(0) != null) p.path = c.getString(0); p.changed = c.getLong(1); p.taken = c.getLong(2); if (SDK >= 29) { if (c.getString(3) != null) p.album = c.getString(3); if (c.getString(4) != null) p.volume = c.getString(4); } }
        } catch (RuntimeException e) { } finally { if (c != null) c.close(); }
        return p;
    }

    /** Gives a new file the date of the original, so galleries keep it in its old position. */
    private void keepDate(String path, Place from) {
        if (path == null || path.isEmpty()) return;
        try { if (from.changed > 0) new File(path).setLastModified(from.changed * 1000); } catch (RuntimeException e) { }
        android.media.MediaScannerConnection.scanFile(this, new String[] { path }, null, null);
    }

    @Override public boolean canReplace(String photoId) { Photo p = photos.get(photoId); return p != null && p.row >= 0; }

    @Override public String save(String name, File file, String photoId, boolean gallery) throws IOException {
        final Place from = place(photoId);
        if (SDK < 29) {
            File dir = ShareProvider.savedDir(); if (gallery) { File old = from.path.isEmpty() ? null : new File(from.path).getParentFile(); dir = old != null && old.canWrite() ? old : new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "RGBMix"); }
            dir.mkdirs(); String ext = name.substring(name.lastIndexOf('.')); File f = new File(dir, name);
            for (int i = 1; f.exists(); i++) f = new File(dir, Worker.rename(name, " (" + i + ")" + ext));
            try { Worker.copy(new FileInputStream(file), new FileOutputStream(f)); } catch (IOException e) { f.delete(); throw e; }
            if (gallery) keepDate(f.getPath(), from); else if (from.changed > 0) f.setLastModified(from.changed * 1000);
            return Uri.fromFile(f).toString();
        }
        ContentResolver r = getContentResolver(); ContentValues v = new ContentValues();
        v.put("_display_name", name); v.put("mime_type", gallery ? "image/jpeg" : "application/octet-stream"); v.put("is_pending", 1);
        boolean album = from.album.startsWith("DCIM/") || from.album.startsWith("Pictures/");
        v.put("relative_path", !gallery ? "Download/RGBMix/" : album ? from.album : "Pictures/RGBMix/");
        if (gallery && from.taken > 0) v.put("datetaken", from.taken);
        String volume = gallery && album && !from.volume.isEmpty() ? from.volume : "external"; Uri u = null;
        try { u = r.insert(Uri.parse("content://media/" + volume + (gallery ? "/images/media" : "/downloads")), v); } catch (RuntimeException e) { if (!gallery) throw new IOException("save"); }
        if (u == null && gallery) { v.put("relative_path", "Pictures/RGBMix/"); try { u = r.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v); } catch (RuntimeException e) { } }
        if (u == null) throw new IOException("save");
        try { Worker.copy(new FileInputStream(file), r.openOutputStream(u)); v.clear(); v.put("is_pending", 0); r.update(u, v, null, null); }
        catch (IOException e) { r.delete(u, null, null); throw e; } catch (RuntimeException e) { r.delete(u, null, null); throw new IOException("save"); }
        Cursor c = null; String path = null; try { c = r.query(u, new String[] { "_data" }, null, null, null); if (c != null && c.moveToFirst()) path = c.getString(0); } catch (RuntimeException e) { } finally { if (c != null) c.close(); }
        if (photoId != null) keepDate(path, from);
        return u.toString();
    }

    // ---------------------------------------------------------------- one photo instead of two
    private List<Library.Item> leaving = new ArrayList<Library.Item>();        // squeezed photos whose originals are about to go
    private int step;
    private List<String> later = new ArrayList<String>();

    /** The new photo is saved, read back and checked before this runs. The original is then deleted for good, as the user agreed at first start. */
    private void replace(List<String> libIds) {
        if (!moves()) { emit(Worker.json("replaced", "n", 0)); return; }
        leaving = worker.replaceable(libIds); step = 0;
        final List<String> rest = new ArrayList<String>();                   // the phone takes at most 2000 photos per question
        while (leaving.size() > 1900) rest.add(leaving.remove(leaving.size() - 1).id);
        later = rest;
        if (leaving.isEmpty()) { emit(Worker.json("replaced", "n", 0)); return; }
        if (SDK >= 30) {
            final List<Library.Item> all = leaving;
            new Thread() { public void run() {
                final ArrayList<Uri> left = new ArrayList<Uri>();
                for (Library.Item i : all) { Uri u = Uri.parse(i.source); try { getContentResolver().delete(u, null, null); } catch (RuntimeException notAllowed) { } if (exists(i.source)) left.add(u); }
                ui(new Runnable() { public void run() { if (left.isEmpty() || !askPhone("createDeleteRequest", left, REPLACE)) replaced(); } });
            } }.start();
        }
        else removeNext(false);
    }

    private boolean askPhone(String what, ArrayList<Uri> l, int code) {
        try {
            Object p = MediaStore.class.getMethod(what, ContentResolver.class, Collection.class).invoke(null, getContentResolver(), l);
            startIntentSenderForResult(((android.app.PendingIntent) p).getIntentSender(), code, null, 0, 0, 0); return true;
        } catch (Exception e) { return false; }
    }

    /** Before Android 11 photos go one by one, and Android 10 asks for each. */
    private void removeNext(boolean asked) {
        for (; step < leaving.size(); step++, asked = false) {
            Uri u = Uri.parse(leaving.get(step).source);
            try { getContentResolver().delete(u, null, null); }
            catch (SecurityException e) {
                if (asked) continue;
                try { Object a = e.getClass().getMethod("getUserAction").invoke(e); a = a.getClass().getMethod("getActionIntent").invoke(a); startIntentSenderForResult(((android.app.PendingIntent) a).getIntentSender(), REMOVE, null, 0, 0, 0); return; }
                catch (Exception no) { emit(Worker.json("notreplaced")); return; }
            }
        }
        replaced();
    }

    /** The originals have left: the new photos take over their names. */
    private void replaced() {
        final List<Library.Item> l = leaving; leaving = new ArrayList<Library.Item>();
        new Thread() { public void run() {
            List<String> ids = new ArrayList<String>();
            for (Library.Item i : l) {
                if (exists(i.source)) continue;
                ids.add(i.id);
                if (i.kind.equals("jpg") && SDK >= 29) try { ContentValues v = new ContentValues(); v.put("_display_name", i.name); getContentResolver().update(Uri.parse(i.uri), v, null, null); } catch (RuntimeException keepName) { }
            }
            worker.library.onlyOne(ids);
            emit(ids.isEmpty() ? Worker.json("notreplaced") : Worker.json("replaced", "n", ids.size())); lastList = ""; loadPhotos();
            if (!later.isEmpty()) ui(new Runnable() { public void run() { replace(later); } });
        } }.start();
    }

    private boolean exists(String uri) { Cursor c = null; try { c = getContentResolver().query(Uri.parse(uri), new String[] { "_id" }, null, null, null); return c != null && c.moveToFirst(); } catch (RuntimeException e) { return true; } finally { if (c != null) c.close(); } }

    @Override public void thumbnail(File bmp, File jpg) throws IOException {
        Bitmap b = BitmapFactory.decodeFile(bmp.getPath()); if (b == null) throw new IOException("thumbnail");
        OutputStream o = new FileOutputStream(jpg); try { b.compress(Bitmap.CompressFormat.JPEG, 82, o); } finally { Worker.close(o); b.recycle(); }
    }

    @Override public void share(List<File> files, List<String> saved, boolean jpg) {
        final ArrayList<Uri> l = new ArrayList<Uri>();
        for (File f : files) l.add(ShareProvider.uri(f, true));
        for (String s : saved) { Uri u = Uri.parse(s); l.add("file".equals(u.getScheme()) ? ShareProvider.uri(new File(u.getPath()), false) : u); }
        final Intent i = new Intent(l.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE).setType(jpg ? "image/jpeg" : "application/octet-stream").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (l.size() == 1) i.putExtra(Intent.EXTRA_STREAM, l.get(0)); else i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, l);
        ClipData c = ClipData.newRawUri("", l.get(0)); for (int n = 1; n < l.size(); n++) c.addItem(new ClipData.Item(l.get(n))); i.setClipData(c);
        ui(new Runnable() { public void run() { try { startActivity(Intent.createChooser(i, null)); } catch (RuntimeException e) { emit(Worker.json("error", "why", "failed")); } } });
    }
}
