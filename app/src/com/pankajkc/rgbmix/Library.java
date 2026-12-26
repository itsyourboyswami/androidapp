package com.pankajkc.rgbmix;

import java.io.*;
import java.util.*;

/** The list of squeezed photos. The photos themselves are in Download/RGBMix (.rgm) or in the gallery (.jpg). */
final class Library {
    static final class Item { String id, uri, name, source; long was, now; int score, q; String kind = "rgm"; }

    private final File file;
    private final List<Item> items = new ArrayList<Item>();

    Library(File file) {
        this.file = file;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"));
            for (String line; (line = r.readLine()) != null; ) {
                String[] f = line.split("\t", -1);
                if (f.length < 8) continue;
                try {
                    Item i = new Item(); i.id = f[0]; i.uri = f[1]; i.name = f[2]; i.source = f[3];
                    i.was = Long.parseLong(f[4]); i.now = Long.parseLong(f[5]); i.score = Integer.parseInt(f[6]); i.q = Integer.parseInt(f[7]); if (f.length > 8 && f[8].equals("jpg")) i.kind = "jpg";
                    items.add(i);
                } catch (NumberFormatException skip) { }
            }
        } catch (IOException none) { } finally { Worker.close(r); }
    }

    synchronized void add(Item i) { items.add(0, i); save(); }
    synchronized Item find(String id) { for (Item i : items) if (i.id.equals(id)) return i; return null; }
    synchronized void remove(String id) { for (Iterator<Item> it = items.iterator(); it.hasNext(); ) if (it.next().id.equals(id)) it.remove(); save(); }
    /** The original is gone, so the squeezed photo is now the only one. */
    synchronized void onlyOne(List<String> ids) { for (Item i : items) if (ids.contains(i.id)) i.source = ""; save(); }
    synchronized boolean hasUri(String uri) { for (Item i : items) if (i.uri.equals(uri)) return true; return false; }
    synchronized List<Item> all() { return new ArrayList<Item>(items); }

    private static String clean(String s) { return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' '); }

    private void save() {
        File tmp = new File(file.getPath() + ".new");
        Writer w = null;
        try {
            w = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8");
            for (Item i : items) w.write(i.id + "\t" + clean(i.uri) + "\t" + clean(i.name) + "\t" + clean(i.source) + "\t" + i.was + "\t" + i.now + "\t" + i.score + "\t" + i.q + "\t" + i.kind + "\n");
            w.close(); w = null;
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file); }
        } catch (IOException e) { } finally { Worker.close(w); }
    }
}
