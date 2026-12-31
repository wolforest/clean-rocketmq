package com.wolfmq.store.server.ha.server.service;

import cn.coderule.common.util.io.IOUtil;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;

/**
 * the accept loop of the HA master's listen socket: it runs on its own thread over the
 * bound channel and selector handed in by the server, turning every incoming socket into
 * a connection through the handler. The socket's lifecycle, bind included, is the
 * server's, not this loop's.
 */
@Slf4j
public class AcceptService {

    /** how long one select() waits at most, so the loop notices a stop without being woken up */
    private static final int SELECT_TIMEOUT_MS = 500;
    /** how long shutdown waits at most for the loop thread to leave */
    private static final int JOIN_TIMEOUT_MS = 3_000;

    private final int port;
    private final AcceptHandler handler;
    private final AtomicBoolean running = new AtomicBoolean(false);

    // handed in by the server at start, read only by the loop after that
    private ServerSocketChannel serverChannel;
    private Selector selector;
    private Thread acceptThread;

    public AcceptService(int port, AcceptHandler handler) {
        this.port = port;
        this.handler = handler;
    }

    /**
     * starts the loop over a channel that is already bound and registered on the selector
     */
    public void start(ServerSocketChannel serverChannel, Selector selector) {
        if (!running.compareAndSet(false, true)) {
            return;
        }

        this.serverChannel = serverChannel;
        this.selector = selector;

        acceptThread = new Thread(this::acceptLoop, "HA-Accept-" + port);
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public void shutdown() {
        running.set(false);
        joinAcceptThread();
    }

    /**
     * the handshake itself is done by the connection's own thread, the accept loop stays responsive
     */
    private void acceptLoop() {
        while (running.get()) {
            try {
                selector.select(SELECT_TIMEOUT_MS);
                if (!running.get()) {
                    break;
                }
                processSelectedKeys();
            } catch (Exception e) {
                logErrorUnlessStopped("HA accept loop error", e);
            }
        }
    }

    private void processSelectedKeys() {
        Set<SelectionKey> selectedKeys = selector.selectedKeys();
        for (SelectionKey key : selectedKeys) {
            if (!key.isAcceptable()) {
                continue;
            }

            // one connection failing must not keep the others of this batch from being accepted
            try {
                accept();
            } catch (Exception e) {
                logErrorUnlessStopped("accept HA connection failed", e);
            }
        }
        selectedKeys.clear();
    }

    private void accept() throws Exception {
        SocketChannel socketChannel = serverChannel.accept();
        if (null == socketChannel) {
            return;
        }

        try {
            // a connection accepted from a non-blocking listener is blocking by default,
            // the handshake and the transfer both use it with a selector
            socketChannel.configureBlocking(false);
            handler.handle(socketChannel);
        } catch (Exception e) {
            IOUtil.closeQuietly(socketChannel);
            throw e;
        }
    }

    private void joinAcceptThread() {
        Thread thread = acceptThread;
        if (null == thread) {
            return;
        }
        try {
            thread.join(JOIN_TIMEOUT_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * an error while stopping is expected noise, not worth a log
     */
    private void logErrorUnlessStopped(String message, Exception e) {
        if (!running.get()) {
            return;
        }

        log.error(message, e);
    }
}
