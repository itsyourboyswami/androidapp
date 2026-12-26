package com.pankajkc.rgbmix;

import java.io.*;
import java.nio.charset.Charset;

/** Talks to the native engine, which runs as a separate process. One command, one answer. */
final class Engine {
    static final class Failed extends IOException { Failed(String m) { super(m); } }
    /** The engine process ended: the photo was too much for it, or we stopped it on purpose. */
    static final class Gone extends IOException { Gone() { super("gone"); } }

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private final String path;
    private Process process;
    private Writer in;
    private BufferedReader out;
    private int lives;

    /** Changes whenever the engine was stopped, and so forgot its open photo. */
    synchronized int life() { return lives; }

    private final int threads;
    Engine(String path, int threads) { this.path = path; this.threads = threads; }

    private synchronized void start() throws IOException {
        if (process != null) return;
        Process p;
        ProcessBuilder b = new ProcessBuilder(path).redirectErrorStream(true);
        if (threads > 0) b.environment().put("RGBMIX_THREADS", Integer.toString(threads));
        try { p = b.start(); } catch (IOException e) { throw new Failed("noengine"); }
        BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), UTF8));
        process = p; out = r; in = new BufferedWriter(new OutputStreamWriter(p.getOutputStream(), UTF8));
    }

    /** Stops whatever the engine is doing. Safe to call from any thread. */
    synchronized void kill() {
        if (process != null) { process.destroy(); lives++; }
        process = null; in = null; out = null;
    }

    /** Returns the answer's fields, without the leading "ok". */
    String[] ask(Object... parts) throws IOException {
        boolean fresh; Writer w; BufferedReader r;
        synchronized (this) { fresh = process == null; start(); w = in; r = out; }
        try {
            if (fresh) { String hello = r.readLine(); if (!"ready".equals(hello)) { synchronized (this) { if (out == r) { kill(); throw new Failed("noengine"); } } throw new Gone(); } }
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < parts.length; i++) { if (i > 0) b.append('\t'); b.append(parts[i]); }
            w.write(b.append('\n').toString()); w.flush();
            String line = r.readLine();
            if (line == null) throw new Gone();
            if (line.startsWith("err ")) throw new Failed(line.substring(4));
            if (!line.startsWith("ok ")) throw new Gone();
            return line.substring(3).split(" ");
        } catch (Failed e) { throw e; }
        catch (IOException e) { synchronized (this) { if (out == r) kill(); } throw new Gone(); }
    }
}
