package com.wolfmq.store.server.ha.support;

import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueFuture;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueResult;
import com.wolfmq.common.foundation.mmap.InsertResult;
import com.wolfmq.common.testing.MessageMock;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * ways to put data into a storage node.
 */
public final class Writer {

    private Writer() {
    }

    /**
     * append a block of raw bytes to the shard's commitLog.
     * Like a real message, a block that doesn't fit into the rest of the file goes to the
     * next file, and the rest of the old one is marked as the end of the file.
     *
     * @return the encoded offset the block was written to
     */
    public static long writeRaw(StorageNode node, int shardId, byte[] block) {
        for (int attempt = 0; attempt < 2; attempt++) {
            long maxOffset = node.getCommitLogStore().getMaxOffset(shardId);
            long position = node.getCodec().decode(maxOffset);

            InsertResult result = node.getCommitLogStore().insert(maxOffset, block, 0, block.length);
            if (result.isSuccess()) {
                return maxOffset;
            }

            // doesn't fit: the block starts at the next file boundary. The same thing happens
            // to the master's own write path, which marks the rest of the file before rolling
            markEndOfFile(node, shardId, position);
            long nextFileStart = position - position % StorageNode.FILE_SIZE + StorageNode.FILE_SIZE;
            maxOffset = node.getCodec().encode(nextFileStart, shardId);
            result = node.getCommitLogStore().insert(maxOffset, block, 0, block.length);
            if (result.isSuccess()) {
                return maxOffset;
            }
        }
        throw new IllegalStateException("raw write failed, block size=" + block.length);
    }

    /**
     * what the master's write path does when a message doesn't fit: fill the rest of the
     * file with the end-of-file marker and move the write position to the end of the file
     */
    private static void markEndOfFile(StorageNode node, int shardId, long writePosition) {
        var mappedFileQueue = node.shard(shardId).getMappedFileQueue();
        var last = mappedFileQueue.getLastMappedFile();
        // the marker takes room behind the write position, a rest too short for it can't appear
        // with the block sizes of these tests
        if (null != last && last.getWritePosition() == (int) (writePosition % StorageNode.FILE_SIZE)) {
            last.markEndOfFile();
        }
    }

    /**
     * write real encoded messages (decoded by CommitListener / CommitLog.select) into the node,
     * through the store's own write path.
     *
     * @return the messages that were written, in write order
     */
    public static List<MessageBO> writeMessages(StorageNode node, int count, int bodySize) throws Exception {
        List<MessageBO> written = new ArrayList<>();
        while (written.size() < count) {
            MessageBO messageBO = MessageMock.createMessage("HA_TEST", bodySize, 0, written.size());
            EnqueueFuture future = node.getFacade().insert(messageBO);
            EnqueueResult result = future.get();

            if (!result.isSuccess()) {
                // END_OF_FILE: the commitLog rolled to a new file, retry the same message
                continue;
            }
            written.add(messageBO);
        }
        return written;
    }

    public static byte[] randomBytes(int size, Random random) {
        byte[] bytes = new byte[size];
        random.nextBytes(bytes);
        return bytes;
    }
}
