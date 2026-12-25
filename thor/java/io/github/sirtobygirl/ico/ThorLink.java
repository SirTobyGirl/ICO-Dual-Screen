package io.github.sirtobygirl.ico;

import android.util.Base64;
import android.util.Log;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * One WebSocket to our server (thor/server/PROTOCOL.md), over TLS; without it only to this device, for tests. Reading and
 * writing block: each belongs on a thread of its own. Carried over from Chronicle2-Dual-Screen (the same author).
 */
final class ThorLink implements AutoCloseable {
    static final String TAG = "IcoThor";
    private static final int LARGEST = 1 << 17, SILENT_MS = 60000;
    private static final SecureRandom random = new SecureRandom();

    private final Socket socket;
    private final DataInputStream in;
    private final OutputStream out;

    /** Connects and says hello. */
    ThorLink(String server, String path, byte[] hello) throws IOException {
        URI uri = URI.create(server + path);
        boolean secure = "wss".equals(uri.getScheme());
        if (!secure && !("ws".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost()))) throw new IOException("the address must be wss://");
        socket = connect(uri, secure);
        try {
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 1 << 16));
            out = socket.getOutputStream();
            shake(uri);
            send(hello, 0, hello.length);
        } catch (IOException | RuntimeException e) {
            socket.close();
            throw e;
        }
    }

    private static Socket connect(URI uri, boolean secure) throws IOException {
        Socket plain = new Socket();
        try {
            plain.connect(new InetSocketAddress(uri.getHost(), uri.getPort() > 0 ? uri.getPort() : secure ? 443 : 80), 10000);
            plain.setTcpNoDelay(true);
            plain.setSoTimeout(SILENT_MS);
            if (!secure) return plain;
            SSLSocket socket = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                    .createSocket(plain, uri.getHost(), plain.getPort(), true);
            SSLParameters parameters = socket.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS"); // the certificate must be this host's
            socket.setSSLParameters(parameters);
            socket.startHandshake();
            return socket;
        } catch (IOException | RuntimeException e) {
            plain.close();
            throw e;
        }
    }

    private void shake(URI uri) throws IOException {
        byte[] nonce = new byte[16];
        random.nextBytes(nonce);
        String key = Base64.encodeToString(nonce, Base64.NO_WRAP);
        out.write(("GET " + uri.getRawPath() + " HTTP/1.1\r\nHost: " + uri.getHost() + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\nSec-WebSocket-Version: 13\r\nUser-Agent: ico-dual-screen\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
        StringBuilder head = new StringBuilder();
        while (head.length() < 4 || head.lastIndexOf("\r\n\r\n") != head.length() - 4) {
            if (head.length() > 8192) throw new IOException("a long answer");
            head.append((char) in.readUnsignedByte());
        }
        String accept;
        try {
            accept = Base64.encodeToString(MessageDigest.getInstance("SHA-1").digest(
                    (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)), Base64.NO_WRAP);
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        if (!head.toString().startsWith("HTTP/1.1 101") || !head.toString().contains(accept)) {
            throw new IOException("answered " + head.substring(0, Math.max(0, head.indexOf("\r\n"))));
        }
    }

    /** The next message; the answers to our pings are left out. */
    byte[] read() throws IOException {
        while (true) {
            int first = in.readUnsignedByte();
            long size = in.readUnsignedByte();
            if (size == 126) size = in.readUnsignedShort();
            else if (size == 127) size = in.readLong();
            if ((first & 0xF0) != 0x80 || size < 0 || size > LARGEST) throw new IOException("a strange message");
            byte[] data = new byte[(int) size];
            in.readFully(data);
            if ((first & 15) == 2) return data;
            if ((first & 15) == 8) throw new IOException("closed by the server");
        }
    }

    void send(byte[] data, int from, int size) throws IOException { write(2, data, from, size); }

    /** The server lets go of the silent; its answer also shows this side that it is still there. */
    void ping() throws IOException { write(9, new byte[0], 0, 0); }

    private synchronized void write(int opcode, byte[] data, int from, int size) throws IOException {
        int head = size < 126 ? 2 : size < 65536 ? 4 : 10;
        byte[] frame = new byte[head + 4 + size];
        frame[0] = (byte) (0x80 | opcode);
        frame[1] = (byte) (0x80 | (head == 2 ? size : head == 4 ? 126 : 127));
        for (int i = 2; i < head; i++) frame[i] = (byte) ((long) size >>> (head - 1 - i) * 8);
        // The mask is there against old proxies reading web pages' traffic; inside TLS none can, so it is all zeros and costs nothing.
        System.arraycopy(data, from, frame, head + 4, size);
        out.write(frame);
        out.flush();
    }

    @Override public void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }

    /** From any thread, the main one too: closing TLS says goodbye first, and nobody must wait for that. */
    void closeSoon() { new Thread(this::close, "thor-link-close").start(); }

    static void log(String words) { Log.i(TAG, words); }
}
