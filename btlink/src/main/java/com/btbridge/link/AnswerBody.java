package com.btbridge.link;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * The body of an answer on its way from the bridge to an app, through a plain pipe: pieces of [length][bytes], then 0 when all of it
 * came, or -1 and a text when it broke in the middle. A pipe alone only ends, and an app would take half an answer for a whole one.
 * (Android's "reliable pipe" isn't used: once the bridge closes its own copy of the reading end, it no longer tells how it ended.)
 */
public final class AnswerBody extends InputStream {
    private final DataInputStream in;
    private int left;
    private boolean over;

    AnswerBody(InputStream pipe) { in = new DataInputStream(new BufferedInputStream(pipe, 32 * 1024)); }

    /** For the bridge: one piece. */
    public static void write(OutputStream out, byte[] piece) throws IOException {
        if (piece.length == 0) return;
        number(out, piece.length);
        out.write(piece);
    }

    /** For the bridge: the end. Null when all of it was sent. */
    public static void end(OutputStream out, String why) throws IOException {
        if (why == null) { number(out, 0); return; }
        byte[] text = why.getBytes("UTF-8");
        number(out, -1);
        number(out, text.length);
        out.write(text);
    }

    private static void number(OutputStream out, int n) throws IOException {
        out.write(new byte[] { (byte) (n >> 24), (byte) (n >> 16), (byte) (n >> 8), (byte) n });
    }

    /** False at the end. */
    private boolean more() throws IOException {
        if (over) return false;
        if (left > 0) return true;
        try {
            left = in.readInt();
            if (left == 0) over = true;
            if (left >= 0) return left > 0;
            left = 0;
            byte[] text = new byte[Math.max(0, Math.min(in.readInt(), 4096))];
            in.readFully(text);
            throw new IOException(new String(text, "UTF-8"));
        } catch (EOFException e) {
            throw new IOException("החיבור לגשר נסגר");
        }
    }

    @Override
    public int read() throws IOException {
        byte[] one = new byte[1];
        return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        if (len == 0) return 0;
        if (!more()) return -1;
        int n = in.read(b, off, Math.min(len, left));
        if (n < 0) throw new IOException("החיבור לגשר נסגר");
        left -= n;
        return n;
    }

    @Override
    public void close() throws IOException { in.close(); }
}
