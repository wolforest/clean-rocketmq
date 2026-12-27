package com.wolfmq.store.infra.memory;

import com.sun.jna.NativeLong;
import com.sun.jna.Pointer;
import cn.coderule.common.arch.component.Lifecycle;
import cn.coderule.common.util.io.binary.ByteUtil;
import java.nio.ByteBuffer;
import java.util.Deque;
import java.util.concurrent.ConcurrentLinkedDeque;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

/**
 * Thread-safe Direct Memory Pool.
 *
 * <p>not wired into any write path yet: nothing fills the buffers it lends, so a running
 * committer would copy them over real data. {@code ComponentRegister} refuses
 * {@code enableTransientPool} until the transient-commit feature lands whole.
 */
@Slf4j
public class TransientPool implements Lifecycle {
    private final int poolSize;
    private final int fileSize;
    private final Deque<ByteBuffer> availableBuffers;
    /**
     * @renamed from isRealCommit to enabled
     */
    @Getter @Setter
    private volatile boolean enabled = true;

    public TransientPool(final int poolSize, final int fileSize) {
        this.poolSize = poolSize;
        this.fileSize = fileSize;
        this.availableBuffers = new ConcurrentLinkedDeque<>();
    }

    /**
     * It's a heavy init method.
     */
    @Override
    public void start() throws Exception {
        for (int i = 0; i < poolSize; i++) {
            ByteBuffer byteBuffer = ByteBuffer.allocateDirect(fileSize);

            long address = ByteUtil.directBufferAddress(byteBuffer);
            Pointer pointer = new Pointer(address);
            CLibrary.INSTANCE.mlock(pointer, new NativeLong(fileSize));

            availableBuffers.offer(byteBuffer);
        }
    }

    @Override
    public void shutdown() throws Exception {
        for (ByteBuffer byteBuffer : availableBuffers) {
            long address = ByteUtil.directBufferAddress(byteBuffer);
            Pointer pointer = new Pointer(address);
            CLibrary.INSTANCE.munlock(pointer, new NativeLong(fileSize));

            availableBuffers.remove(byteBuffer);
        }

        enabled = false;
    }

    public void returnBuffer(ByteBuffer byteBuffer) {
        if (byteBuffer == null) {
            return;
        }

        byteBuffer.position(0);
        byteBuffer.limit(fileSize);
        this.availableBuffers.offerFirst(byteBuffer);
    }

    public ByteBuffer borrowBuffer() {
        ByteBuffer buffer = availableBuffers.pollFirst();
        if (availableBuffers.size() < poolSize * 0.4) {
            log.warn("TransientStorePool only remain {} sheets.", availableBuffers.size());
        }
        return buffer;
    }

    public int availableBufferNums() {
        return availableBuffers.size();
    }
}
