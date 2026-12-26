package com.wolfmq.common.monitor.trace.export;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import lombok.Getter;

/**
 * Lock-based append-only file writer, used by {@link FileSpanExporter}.
 */
public final class FileAppender implements AutoCloseable {
    private static final int DEFAULT_BUFFER_SIZE = 8192;

    @Getter
    private final Path path;
    private final boolean autoFlush;
    private final ReentrantLock lock = new ReentrantLock();
    private final FileChannel channel;
    private final BufferedWriter writer;

    @Getter
    private volatile boolean closed = false;

    public FileAppender(Path path) throws IOException {
        this(path, StandardCharsets.UTF_8, DEFAULT_BUFFER_SIZE, true);
    }

    public FileAppender(Path path, boolean autoFlush) throws IOException {
        this(path, StandardCharsets.UTF_8, DEFAULT_BUFFER_SIZE, autoFlush);
    }

    public FileAppender(Path path, Charset charset, int bufferSize, boolean autoFlush) throws IOException {
        Objects.requireNonNull(path, "path must not be null");
        Objects.requireNonNull(charset, "charset must not be null");
        if (bufferSize <= 0) {
            throw new IllegalArgumentException("bufferSize must be positive: " + bufferSize);
        }

        this.path = path;
        this.autoFlush = autoFlush;

        Path parent = path.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        this.channel = FileChannel.open(
            path,
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
            StandardOpenOption.APPEND
        );
        this.writer = new BufferedWriter(
            new OutputStreamWriter(Channels.newOutputStream(this.channel), charset),
            bufferSize
        );
    }

    public void append(String content) throws IOException {
        Objects.requireNonNull(content, "content must not be null");
        lock.lock();
        try {
            ensureOpen();
            writer.write(content);
            if (autoFlush) {
                writer.flush();
            }
        } finally {
            lock.unlock();
        }
    }

    public void appendLine(String line) throws IOException {
        Objects.requireNonNull(line, "line must not be null");
        lock.lock();
        try {
            ensureOpen();
            writer.write(line);
            writer.newLine();
            if (autoFlush) {
                writer.flush();
            }
        } finally {
            lock.unlock();
        }
    }

    public void flush() throws IOException {
        lock.lock();
        try {
            ensureOpen();
            writer.flush();
        } finally {
            lock.unlock();
        }
    }

    public void sync(boolean metaData) throws IOException {
        lock.lock();
        try {
            ensureOpen();
            writer.flush();
            channel.force(metaData);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void close() throws IOException {
        lock.lock();
        try {
            if (closed) {
                return;
            }
            closed = true;
            try (FileChannel ch = this.channel; BufferedWriter w = this.writer) {
                w.flush();
            }
        } finally {
            lock.unlock();
        }
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("FileAppender is already closed: " + path);
        }
    }
}
