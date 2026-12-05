package com.locnguyen.ecommerce.infrastructure.storage;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

final class ClamAvScanner implements MalwareScanner, AutoCloseable {
    private static final int CHUNK_BYTES = 64 * 1024;
    private final InetSocketAddress address;
    private final Duration timeout;
    private final ScheduledExecutorService deadlines = Executors.newSingleThreadScheduledExecutor(r -> {
        var thread = new Thread(r, "clamav-deadlines");
        thread.setDaemon(true);
        return thread;
    });

    ClamAvScanner(String host, int port, Duration timeout) {
        this.address = InetSocketAddress.createUnresolved(host, port);
        this.timeout = timeout;
    }

    @Override
    public Verdict scan(InputStream object) throws IOException {
        try (var socket = new Socket()) {
            var deadline = deadlines.schedule(() -> closeSocket(socket), timeout.toMillis(), TimeUnit.MILLISECONDS);
            try {
                socket.connect(new InetSocketAddress(address.getHostString(), address.getPort()), 5_000);
                socket.setSoTimeout((int) timeout.toMillis());
                var output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), CHUNK_BYTES));
                output.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
                var buffer = new byte[CHUNK_BYTES];
                int length;
                while ((length = object.read(buffer)) != -1) {
                    output.writeInt(length);
                    output.write(buffer, 0, length);
                }
                output.writeInt(0);
                output.flush();
                return verdict(reply(socket.getInputStream()));
            } finally {
                deadline.cancel(false);
            }
        }
    }

    static Verdict verdict(String reply) throws IOException {
        if ("stream: OK".equals(reply)) return Verdict.CLEAN;
        if ("INSTREAM size limit exceeded. ERROR".equals(reply)) return Verdict.UNSCANNABLE;
        if (reply.startsWith("stream: ") && reply.endsWith(" FOUND")) {
            return reply.startsWith("stream: Heuristics.Encrypted.")
                    || reply.startsWith("stream: Heuristics.Limits.Exceeded.")
                    ? Verdict.UNSCANNABLE : Verdict.INFECTED;
        }
        throw new IOException("ClamAV did not confirm a scan verdict");
    }

    private static String reply(InputStream response) throws IOException {
        var reply = new StringBuilder();
        for (int i = 0; i < 512; i++) {
            int b = response.read();
            if (b == 0) return reply.toString();
            if (b == -1) break;
            reply.append((char) b);
        }
        throw new IOException("Invalid ClamAV response");
    }

    private static void closeSocket(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // An incomplete scan is retried by the asset worker.
        }
    }

    @Override
    public void close() {
        deadlines.shutdownNow();
    }
}
