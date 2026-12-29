package com.wolfmq.store.server.ha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.wolfmq.common.server.store.api.CommitLogStore;
import com.wolfmq.store.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.store.server.ha.support.StorageNode;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * the append rule of the slave path, FileCommitLog.insert(offset, bytes), checked on the real
 * file stack: data is written only right behind what the shard holds, and files are only
 * created forwardly.
 */
class HASlaveAppendRuleTest {

    private static final int SHARDS = 3;
    private static final int MAX_SHARDING_NUMBER = 100;
    private static final int FILE_SIZE = StorageNode.FILE_SIZE;
    private static final int BLOCK = 60 * 1024;

    @TempDir
    Path tmpDir;

    @Test
    void appendGoesOnlyRightBehindTheDataAndOnlyForward() throws Exception {
        StorageNode node = StorageNode.create(tmpDir, "append", SHARDS, MAX_SHARDING_NUMBER);
        try {
            CommitLogStore store = node.getCommitLogStore();
            OffsetCodec codec = node.getCodec();
            byte[] block = new byte[BLOCK];

            // an empty shard (a fresh slave) only takes the start of a file, nothing else is created
            assertFalse(store.insert(codec.encode(5, 0), block, 0, 100).isSuccess(), "not a file start");
            assertEquals(0, node.shardFileCount(0));

            assertTrue(store.insert(codec.encode(0, 0), block, 0, BLOCK).isSuccess(),
                "the first frame creates the file");
            assertEquals(1, node.shardFileCount(0));
            assertEquals(BLOCK, codec.decode(store.getMaxOffset(0)));

            // over written data, not right behind the data, not at a file start: all refused
            assertFalse(store.insert(codec.encode(0, 0), block, 0, BLOCK).isSuccess(), "over written data");
            assertFalse(store.insert(codec.encode(BLOCK + 1, 0), block, 0, BLOCK).isSuccess(), "not contiguous");
            assertFalse(store.insert(codec.encode(FILE_SIZE + 1, 0), block, 0, BLOCK).isSuccess(),
                "not a file start");
            assertFalse(store.insert(codec.encode(2L * FILE_SIZE, 0), block, 0, BLOCK).isSuccess(),
                "a file behind the next one");
            assertEquals(BLOCK, codec.decode(store.getMaxOffset(0)), "nothing moved");
            assertEquals(1, node.shardFileCount(0), "no file was created");

            // the offset picks the shard
            assertTrue(store.insert(codec.encode(0, 2), block, 0, BLOCK).isSuccess());
            assertEquals(BLOCK, codec.decode(store.getMaxOffset(2)));
            assertEquals(BLOCK, codec.decode(store.getMaxOffset(0)), "shard 0 untouched");
            assertEquals(0, node.shardFileCount(1), "shard 1 untouched");
        } finally {
            node.close();
        }
    }

    @Test
    void theNextFileIsCreatedWhenTheDataRollsOver() throws Exception {
        StorageNode node = StorageNode.create(tmpDir, "roll", 1, 1);
        try {
            CommitLogStore store = node.getCommitLogStore();
            OffsetCodec codec = node.getCodec();
            byte[] block = new byte[BLOCK];

            // the master's write path fills a file and marks its end before it rolls. The slave
            // receives the whole file including the marker, so for it the file is simply full
            assertTrue(store.insert(codec.encode(0), block, 0, BLOCK).isSuccess());
            long written = BLOCK;
            while (written + BLOCK <= FILE_SIZE) {
                assertTrue(store.insert(codec.encode(written), block, 0, BLOCK).isSuccess());
                written += BLOCK;
            }
            // the rest of the file is the end-of-file marker and zeros behind it
            byte[] tail = new byte[(int) (FILE_SIZE - written)];
            assertTrue(tail.length > 0);
            assertTrue(store.insert(codec.encode(written), tail, 0, tail.length).isSuccess(),
                "the marker fills the file");
            assertEquals(FILE_SIZE, codec.decode(store.getMaxOffset(0)));
            assertEquals(1, node.shardFileCount(0));

            // a frame that doesn't fit into the full file is refused, the master rolled to a new one
            assertFalse(store.insert(codec.encode(written), block, 0, BLOCK).isSuccess(),
                "the file is full");

            // ... so the next frame starts the next file, which is created on demand
            assertTrue(store.insert(codec.encode(FILE_SIZE), block, 0, BLOCK).isSuccess(),
                "the next file start");
            assertEquals(FILE_SIZE + BLOCK, codec.decode(store.getMaxOffset(0)));
            assertEquals(2, node.shardFileCount(0));

            // once a newer file exists, nothing goes into an older one any more
            assertFalse(store.insert(codec.encode(written), block, 0, 100).isSuccess(),
                "into a finished file");
        } finally {
            node.close();
        }
    }
}
