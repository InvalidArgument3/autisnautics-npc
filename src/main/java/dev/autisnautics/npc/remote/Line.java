package dev.autisnautics.npc.remote;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * A connection between a server and a brain process. Both must know the shared secret: each proves it by signing random
 * numbers of both sides (HMAC-SHA256), the brain first, so that a stranger learns nothing from the server. The secret
 * itself is never sent. After that everything is encrypted and signed (AES-GCM) with keys made for this connection, and
 * a message that was changed, repeated or left out ends it.
 */
final class Line implements Closeable {
    static final int MAX_FRAME = 1 << 20, MAX_PLAIN = 4 << 20, MIN_SECRET = 16;
    private static final int MAX_HELLO = 512, MAGIC = 0x4E504342, TAG = 16, PACK_FROM = 200;
    private static final int OK = 0, WRONG_VERSION = 1, BUSY = 2;

    /** The other side will not have us, and trying again will not help. */
    static final class Refused extends IOException {
        Refused(String why) {
            super(why);
        }
    }

    private final Socket socket;
    private final DataInputStream in;
    private final OutputStream out;
    private final Cipher seal, open;
    private final SecretKeySpec sealKey, openKey;
    private long sealed, opened;
    private final Deflater deflater = new Deflater(Deflater.BEST_SPEED, true);
    private final Inflater inflater = new Inflater(true);
    /** What the other side calls itself. */
    final String peer;
    volatile long bytesIn, bytesOut;

    private Line(Socket socket, DataInputStream in, byte[] secret, byte[] transcript, boolean server, String peer) throws IOException {
        this.socket = socket;
        this.in = in;
        this.out = socket.getOutputStream();
        this.peer = peer;
        try {
            byte[] toBrain = sign(secret, "server to brain", transcript), toServer = sign(secret, "brain to server", transcript);
            sealKey = new SecretKeySpec(server ? toBrain : toServer, "AES");
            openKey = new SecretKeySpec(server ? toServer : toBrain, "AES");
            seal = Cipher.getInstance("AES/GCM/NoPadding");
            open = Cipher.getInstance("AES/GCM/NoPadding");
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    private static byte[] sign(byte[] secret, String purpose, byte[] what) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update(purpose.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) 0);
            return mac.doFinal(what);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] random() {
        byte[] b = new byte[32];
        new SecureRandom().nextBytes(b);
        return b;
    }

    // ------------------------------------------------------------------ getting to know each other

    private static void hello(Socket s, byte[] b) throws IOException {
        byte[] framed = ByteBuffer.allocate(4 + b.length).putInt(b.length).put(b).array();
        s.getOutputStream().write(framed);
        s.getOutputStream().flush();
    }

    private static byte[] hello(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > MAX_HELLO) throw new IOException("not a brain, or not a server");
        return in.readNBytes(n);
    }

    private static byte[] join(byte[] a, byte[] b) {
        byte[] c = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, c, a.length, b.length);
        return c;
    }

    /** The server's side. Takes at most as long as the socket's timeout for each of two messages. */
    static Line accept(Socket s, byte[] secret, String version, boolean room) throws IOException {
        s.setTcpNoDelay(true);
        DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 1 << 16));
        byte[] first = hello(in);
        String theirs, name;
        boolean same;
        try {
            Wire.In h = new Wire.In(first);
            if (h.i32() != MAGIC) throw new IOException("not a brain");
            int protocol = h.i32();
            theirs = h.text(64);
            name = h.text(64).replaceAll("[^A-Za-z0-9_.-]", "_");
            h.raw(32);
            h.end();
            same = protocol == Wire.PROTOCOL && theirs.equals(version);
        } catch (Wire.Malformed e) {
            throw new IOException("not a brain");
        }
        byte[] second = new Wire.Out().i32(MAGIC).u8(!same ? WRONG_VERSION : room ? OK : BUSY).text(version, 64).raw(random()).bytes();
        hello(s, second);
        if (!same) throw new IOException("it is version " + theirs.replaceAll("[^A-Za-z0-9_.+-]", "_") + ", this is " + version);
        if (!room) throw new IOException("there are enough already");
        byte[] transcript = join(first, second);
        if (!MessageDigest.isEqual(hello(in), sign(secret, "brain", transcript))) throw new IOException("it does not know the secret");
        hello(s, sign(secret, "server", transcript));
        return new Line(s, in, secret, transcript, true, name);
    }

    /** The brain's side. */
    static Line connect(Socket s, byte[] secret, String version, String name) throws IOException {
        s.setTcpNoDelay(true);
        DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 1 << 16));
        byte[] first = new Wire.Out().i32(MAGIC).i32(Wire.PROTOCOL).text(version, 64).text(name, 64).raw(random()).bytes();
        hello(s, first);
        byte[] second = hello(in);
        try {
            Wire.In h = new Wire.In(second);
            if (h.i32() != MAGIC) throw new IOException("that is not a server with this mod");
            int status = h.u8();
            String theirs = h.text(64);
            if (status == WRONG_VERSION) throw new Refused("the server has version " + theirs + " of the mod, this is " + version + ": use the same jar on both");
            if (status != OK) throw new IOException("the server has enough brains already");
        } catch (Wire.Malformed e) {
            throw new IOException("that is not a server with this mod");
        }
        byte[] transcript = join(first, second);
        hello(s, sign(secret, "brain", transcript));
        byte[] proof;
        try {
            proof = hello(in);
        } catch (EOFException e) {
            throw new Refused("the server hung up: the secret is not the same on both sides");
        }
        if (!MessageDigest.isEqual(proof, sign(secret, "server", transcript))) throw new Refused("the server does not know the secret");
        return new Line(s, in, secret, transcript, false, "server");
    }

    // ------------------------------------------------------------------ talking

    private static GCMParameterSpec number(long n) {
        return new GCMParameterSpec(TAG * 8, ByteBuffer.allocate(12).putLong(4, n).array());
    }

    /** One thread only. */
    void send(byte[] message, int length) throws IOException {
        byte[] plain = null;
        int n = 0;
        if (length > PACK_FROM) {
            plain = new byte[length + 1];
            deflater.reset();
            deflater.setInput(message, 0, length);
            deflater.finish();
            n = 1 + deflater.deflate(plain, 1, length);
            if (!deflater.finished()) plain = null; // grew
            else plain[0] = 1;
        }
        if (plain == null) {
            plain = new byte[length + 1];
            System.arraycopy(message, 0, plain, 1, length);
            n = length + 1;
        }
        if (n + TAG > MAX_FRAME || length > MAX_PLAIN) throw new IOException("message too large: " + length);
        byte[] frame = new byte[4 + n + TAG];
        try {
            seal.init(Cipher.ENCRYPT_MODE, sealKey, number(sealed++));
            int c = seal.doFinal(plain, 0, n, frame, 4);
            ByteBuffer.wrap(frame).putInt(c);
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
        out.write(frame);
        bytesOut += frame.length;
    }

    void send(Wire.Out m) throws IOException {
        send(m.b, m.n);
    }

    /** One thread only. Waits for a message. */
    byte[] receive() throws IOException {
        int n = in.readInt();
        if (n <= TAG || n > MAX_FRAME) throw new IOException("bad message length");
        byte[] frame = in.readNBytes(n);
        if (frame.length < n) throw new EOFException();
        bytesIn += n + 4;
        byte[] plain;
        try {
            open.init(Cipher.DECRYPT_MODE, openKey, number(opened++));
            plain = open.doFinal(frame);
        } catch (GeneralSecurityException e) {
            throw new IOException("message was tampered with");
        }
        if (plain[0] == 0) return Arrays.copyOfRange(plain, 1, plain.length);
        inflater.reset();
        inflater.setInput(plain, 1, plain.length - 1);
        byte[] all = new byte[Math.min(MAX_PLAIN, plain.length * 4)];
        int m = 0;
        try {
            while (!inflater.finished()) {
                if (m == all.length) {
                    if (m >= MAX_PLAIN) throw new IOException("message too large");
                    all = Arrays.copyOf(all, Math.min(MAX_PLAIN, m * 2));
                }
                int k = inflater.inflate(all, m, all.length - m);
                if (k == 0 && (inflater.needsInput() || inflater.needsDictionary())) throw new IOException("bad message");
                m += k;
            }
        } catch (DataFormatException e) {
            throw new IOException("bad message");
        }
        return Arrays.copyOf(all, m);
    }

    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}
