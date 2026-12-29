package com.wolfmq.store.server.ha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.wolfmq.store.server.ha.support.StorageNode;
import com.wolfmq.store.server.ha.support.Writer;
import java.nio.file.Path;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * what a master holds after it comes back decides what its slaves can be brought up to,
 * so the restart of a shard that spans several files matters to HA. Both ways of coming back
 * lose the tail of the last file today; the assertions below state the correct behaviour.
 *
 * <p>this is a defect of the commitLog's recovery and shutdown flush, not of HA. It is kept
 * here next to the restart test of the replication (HAMasterRestartTest) that ran into it.
 */
@Disabled("the commitLog doesn't bring back the tail of a shard that spans several files: "
    + "remove this once CommitLogRecovery and the shutdown flush are fixed")
class HAMasterRecoveryOfSeveralFilesTest {

    private static final int BODY = 10 * 1024;

    @TempDir
    Path tmpDir;

    /**
     * a shutdown forces one file: IntervalFlusher.forceFlush repeats fileQueue.flush(0) until it
     * returns true, and one flush(0) only forces the file the flush position sits in, returning
     * true as soon as that file is up to date. The files written behind it are never forced and
     * the checkpoint written afterwards stops at the flush position. Coming back from a
     * checkpoint that far behind loses the tail: a checkpoint at the start of a file resets that
     * file's write position to 0, while the last file is still taken as full.
     */
    @Test
    void cleanStopThenStart_BringsBackEverythingThatWasWritten() throws Exception {
        StorageNode first = StorageNode.create(tmpDir, "node", 1, 1);
        long maxBefore;
        try {
            Writer.writeMessages(first, 600, BODY);
            maxBefore = first.getCommitLogStore().getMaxOffset(0);
            assertTrue(first.shardFileCount(0) > 1, "the test needs several files");
        } finally {
            first.flushAndStopServices();
        }

        StorageNode restarted = StorageNode.create(tmpDir, "node", 1, 1);
        try {
            assertEquals(maxBefore, restarted.getCommitLogStore().getMaxOffset(0),
                "everything that was written must be back after a clean stop");
        } finally {
            restarted.close();
        }
    }

    /**
     * by scanning, a full file is read up to its end-of-file marker and findMaxOffsetInFile
     * answers null for it: the files behind are taken as dirty and the last file is never
     * recalibrated. It stays as full as it was loaded.
     */
    @Test
    void crashThenStart_BringsBackEverythingThatWasWritten() throws Exception {
        StorageNode first = StorageNode.create(tmpDir, "node", 1, 1);
        long maxBefore;
        try {
            Writer.writeMessages(first, 600, BODY);
            maxBefore = first.getCommitLogStore().getMaxOffset(0);
            assertTrue(first.shardFileCount(0) > 1, "the test needs several files");
        } finally {
            first.crash();
        }

        StorageNode restarted = StorageNode.create(tmpDir, "node", 1, 1);
        try {
            assertEquals(maxBefore, restarted.getCommitLogStore().getMaxOffset(0),
                "everything that was written must be back after a crash");
        } finally {
            restarted.close();
        }
    }
}
