package com.wolfmq.store.server.ha;

import com.wolfmq.store.server.ha.protocol.HAProtocol;
import com.wolfmq.store.server.ha.protocol.Handshake;
import com.wolfmq.store.server.ha.protocol.HandshakeAck;
import com.wolfmq.store.server.ha.protocol.HandshakeStatus;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * accepts connections, answers each handshake with OK, and keeps the connection open
 * without ever writing to it again.
 */
final class SilentMaster implements AutoCloseable {

    private final ServerSocket serverSocket;
    private final AtomicInteger handshakes = new AtomicInteger();
    /**
     * kept open: a closed socket would end the connection for another reason than silence
     */
    private final List<Socket> sockets = new ArrayList<>();
    private final Thread acceptThread;
    private volatile boolean running = true;

    SilentMaster() throws IOException {
        this.serverSocket = new ServerSocket(0, 50, new InetSocketAddress("127.0.0.1", 0).getAddress());
        this.acceptThread = new Thread(this::acceptLoop, "silent-master-" + serverSocket.getLocalPort());
        this.acceptThread.setDaemon(true);
        this.acceptThread.start();
    }

    int getPort() {
        return serverSocket.getLocalPort();
    }

    int getHandshakes() {
        return handshakes.get();
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket socket = serverSocket.accept();
                synchronized (sockets) {
                    sockets.add(socket);
                }
                handshake(socket);
            } catch (IOException e) {
                // closed, or a client that went away: nothing to answer
                return;
            }
        }
    }

    private void handshake(Socket socket) throws IOException {
        // a stream socket honours its read timeout
        socket.setSoTimeout(HAProtocol.HANDSHAKE_TIMEOUT_MS * 2);

        byte[] frame = new byte[HAProtocol.HANDSHAKE_SIZE];
        readFully(socket.getInputStream(), frame);
        Handshake handshake = HAProtocol.decodeHandshake(ByteBuffer.wrap(frame));
        long slaveMaxOffset = null == handshake ? 0L : handshake.slaveMaxOffset();
        HandshakeAck ack = new HandshakeAck(
            HandshakeStatus.OK, 0, slaveMaxOffset, slaveMaxOffset, 1);

        OutputStream out = socket.getOutputStream();
        out.write(HAProtocol.encodeHandshakeAck(ack).array());
        out.flush();

        handshakes.incrementAndGet();
        // and silence from here on
    }

    private static void readFully(InputStream in, byte[] buffer) throws IOException {
        int read = 0;
        while (read < buffer.length) {
            int size = in.read(buffer, read, buffer.length - read);
            if (size < 0) {
                throw new IOException("handshake ended after " + read + " bytes");
            }
            read += size;
        }
    }

    @Override
    public void close() throws IOException {
        running = false;
        serverSocket.close();
        synchronized (sockets) {
            for (Socket socket : sockets) {
                socket.close();
            }
        }
    }
}
