package com.wolfmq.store.domain.consumequeue.it;

import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.commitlog.dispatch.CommitEvent;
import com.wolfmq.common.domain.consumequeue.QueueUnit;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.offset.DefaultQueueProgress;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.common.domain.offset.checkpoint.store.FileCheckpointStore;
import com.wolfmq.common.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.common.domain.offset.consumequeue.QueueOffset;
import com.wolfmq.common.domain.offset.consumequeue.QueueOffsetManager;
import com.wolfmq.common.domain.offset.index.IndexOffsetManager;
import com.wolfmq.common.domain.offset.utils.OffsetUtils;
import com.wolfmq.common.testing.ConfigMock;
import com.wolfmq.store.domain.consumequeue.file.ConsumeQueueRecovery;
import com.wolfmq.store.domain.consumequeue.file.FileConsumeQueue;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * restart of a consume queue: units are written through FileConsumeQueue.enqueue, the progress
 * is persisted by FileCheckpointStore, then the files are loaded and recovered the way
 * ConsumeQueueBootstrap wires it.
 * None of the messages carries a tag, tagsCode is 0 as it is for a message without tag.
 */
class ConsumeQueueRecoveryIntegrationTest {
    private static final String TOPIC = "RecoveryTopic";
    private static final int QUEUE_ID = 0;
    private static final int UNIT_SIZE = 20;
    // a small file keeps the multi-file cases cheap
    private static final int UNITS_PER_FILE = 200;
    private static final int FILE_SIZE = UNIT_SIZE * UNITS_PER_FILE;
    private static final long FIRST_COMMIT_OFFSET = 1000;

    @TempDir
    Path tmpDir;

    private StoreConfig storeConfig;
    private Path queueDir;
    private Path progressDir;

    private long firstCommitOffset;
    private long seededLastCommitOffset;
    private FileCheckpointStore seedStore;
    private DefaultQueueProgress seedQueueProgress;
    private final List<FileConsumeQueue> openQueues = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        storeConfig = ConfigMock.createStoreConfig(tmpDir.toString());
        storeConfig.getConsumeQueue().setUnitSize(UNIT_SIZE);
        storeConfig.getConsumeQueue().setFileSize(FILE_SIZE);

        queueDir = Paths.get(storeConfig.getPath().getConsumeQueuePath(), TOPIC, String.valueOf(QUEUE_ID));
        progressDir = tmpDir.resolve("progress");
        Files.createDirectories(progressDir);
    }

    @AfterEach
    void tearDown() {
        for (FileConsumeQueue queue : openQueues) {
            queue.getMappedFileQueue().shutdown(0);
        }
    }

    @Test
    void trustsProgressOnCleanShutdown() throws Exception {
        seed(100, FIRST_COMMIT_OFFSET);
        saveProgress();

        FileConsumeQueue queue = restart(true);

        assertFiles(1);
        assertIntact(queue, 0, 100);
        assertNull(queue.get(100));
        assertEquals(0, queue.getMinOffset());
        assertEquals(100, queue.getMaxOffset());
        assertInsertPosition(queue, 0, 100 * UNIT_SIZE);

        assertAppend(queue, 0, 100);
    }

    @Test
    void keepsFileFullWhenLastUnitEndsTheFile() throws Exception {
        seed(UNITS_PER_FILE, FIRST_COMMIT_OFFSET);
        saveProgress();

        FileConsumeQueue queue = restart(true);

        assertIntact(queue, 0, UNITS_PER_FILE);
        assertNull(queue.get(UNITS_PER_FILE));
        assertEquals(UNITS_PER_FILE, queue.getMaxOffset());
        assertInsertPosition(queue, 0, FILE_SIZE);

        // the unit behind the last one of the file goes to a new file
        assertAppend(queue, 0, UNITS_PER_FILE);
        assertFiles(2);
        assertInsertPosition(queue, 0, FILE_SIZE);
        assertInsertPosition(queue, 1, UNIT_SIZE);
    }

    @Test
    void recoversWhenFirstFileExpired() throws Exception {
        seed(300, FIRST_COMMIT_OFFSET);
        saveProgress();
        // the oldest file is expired before the restart
        Files.delete(queueDir.resolve(fileName(0)));

        FileConsumeQueue queue = restart(true);

        assertFiles(1);
        assertEquals(200, queue.getMinOffset());
        assertEquals(300, queue.getMaxOffset());
        assertInsertPosition(queue, 0, 100 * UNIT_SIZE);
        assertNull(queue.get(199));
        assertIntact(queue, 200, 300);

        assertAppend(queue, 200, 300);
    }

    @Test
    void scansWhenProgressUnitIsNotWritten() throws Exception {
        seed(300, FIRST_COMMIT_OFFSET);
        // the progress runs ahead of the data: the checkpoint claims unit 349
        // was written while the data ends at 299, 350 is published as the
        // write position and unit 350 was never written
        saveProgress(349);

        FileConsumeQueue queue = restart(true);

        assertFiles(2);
        assertEquals(350, queue.getMaxOffset());
        assertInsertPosition(queue, 1, 150 * UNIT_SIZE);
        assertIntact(queue, 0, 300);
        assertNull(queue.get(350));
    }

    @Test
    void scansWhenProgressFileExpired() throws Exception {
        seed(300, FIRST_COMMIT_OFFSET);
        saveProgress(150);
        Files.delete(queueDir.resolve(fileName(0)));

        FileConsumeQueue queue = restart(false);

        assertFiles(1);
        assertEquals(200, queue.getMinOffset());
        assertEquals(300, queue.getMaxOffset());
        assertInsertPosition(queue, 0, 100 * UNIT_SIZE);
        assertIntact(queue, 200, 300);
    }

    @Test
    void scansFromProgressOnAbnormalExit() throws Exception {
        seed(100, FIRST_COMMIT_OFFSET);
        saveProgress();

        FileConsumeQueue queue = restart(false);

        assertFiles(1);
        assertIntact(queue, 0, 100);
        assertNull(queue.get(100));
        assertEquals(100, queue.getMaxOffset());
        assertInsertPosition(queue, 0, 100 * UNIT_SIZE);

        assertAppend(queue, 0, 100);
    }

    @Test
    void keepsLaterFileWithDataOnAbnormalExit() throws Exception {
        seed(300, FIRST_COMMIT_OFFSET);
        saveProgress();

        FileConsumeQueue queue = restart(false);

        assertFiles(2);
        assertIntact(queue, 0, 300);
        assertEquals(300, queue.getMaxOffset());
        assertInsertPosition(queue, 0, FILE_SIZE);
        assertInsertPosition(queue, 1, 100 * UNIT_SIZE);
    }

    @Test
    void removesEmptyFileOnAbnormalExit() throws Exception {
        seed(UNITS_PER_FILE, FIRST_COMMIT_OFFSET);
        saveProgress();
        // a file was allocated behind the data, nothing was written into it
        createEmptyFile(1);

        FileConsumeQueue queue = restart(false);

        assertFiles(1);
        assertEquals(1, queue.getMappedFileQueue().size());
        assertIntact(queue, 0, UNITS_PER_FILE);
        assertNull(queue.get(UNITS_PER_FILE));
        assertEquals(UNITS_PER_FILE, queue.getMaxOffset());
        assertInsertPosition(queue, 0, FILE_SIZE);
    }

    @Test
    void scansForwardFromStaleProgress() throws Exception {
        seed(150, FIRST_COMMIT_OFFSET);
        // the progress was saved before the last units were written
        saveProgress(99);

        FileConsumeQueue queue = restart(false);

        assertIntact(queue, 0, 150);
        assertNull(queue.get(150));
        assertEquals(150, queue.getMaxOffset());
        assertInsertPosition(queue, 0, 150 * UNIT_SIZE);
    }

    @Test
    void truncatesAtDataWhenProgressIsAheadOnAbnormalExit() throws Exception {
        seed(150, FIRST_COMMIT_OFFSET);
        // the progress runs ahead of the data and the exit was not clean:
        // the data on disk is the source of truth
        saveProgress(350);

        FileConsumeQueue queue = restart(false);

        assertFiles(1);
        assertIntact(queue, 0, 150);
        assertNull(queue.get(150));
        assertEquals(150, queue.getMaxOffset());
        assertInsertPosition(queue, 0, 150 * UNIT_SIZE);
    }

    @Test
    void truncatesAtProgressWhenItIsAheadOfData() throws Exception {
        seed(150, FIRST_COMMIT_OFFSET);
        saveProgress(150);

        FileConsumeQueue queue = restart(false);

        assertFiles(1);
        assertIntact(queue, 0, 150);
        assertNull(queue.get(150));
        assertEquals(150, queue.getMaxOffset());
        assertInsertPosition(queue, 0, 150 * UNIT_SIZE);

        assertAppend(queue, 0, 150);
    }

    @Test
    void truncatesAtTornUnit() throws Exception {
        seed(150, FIRST_COMMIT_OFFSET);
        // unit 120 is damaged, the units behind it can't be trusted
        blankUnit(120);
        saveProgress(99);

        FileConsumeQueue queue = restart(false);

        assertEquals(120, queue.getMaxOffset());
        assertInsertPosition(queue, 0, 120 * UNIT_SIZE);
        assertIntact(queue, 0, 120);
        assertNull(queue.get(120));
    }

    @Test
    void removesEmptyFileOnCleanShutdown() throws Exception {
        seed(UNITS_PER_FILE, FIRST_COMMIT_OFFSET);
        saveProgress();
        // a file was allocated behind the data, nothing was written into it
        createEmptyFile(1);

        FileConsumeQueue queue = restart(true);

        assertFiles(1);
        assertEquals(1, queue.getMappedFileQueue().size());
        assertIntact(queue, 0, UNITS_PER_FILE);
        assertNull(queue.get(UNITS_PER_FILE));
        assertEquals(UNITS_PER_FILE, queue.getMaxOffset());
        assertInsertPosition(queue, 0, FILE_SIZE);
    }

    @Test
    void resetsProgressWhenNoValidUnitExists() throws Exception {
        seed(5, FIRST_COMMIT_OFFSET);
        for (int index = 0; index < 5; index++) {
            blankUnit(index);
        }
        saveProgress(3);

        FileConsumeQueue queue = restart(false);

        assertFiles(0);
        assertEquals(0, queue.getMaxOffset());
        assertNull(queue.get(0));
    }

    @Test
    void truncatesAtUnitWithNegativeCommitOffset() throws Exception {
        seed(5, FIRST_COMMIT_OFFSET);
        corruptUnit(2, -1, 256);

        FileConsumeQueue queue = restart(false);

        assertFiles(1);
        assertEquals(2, queue.getMaxOffset());
        assertInsertPosition(queue, 0, 2 * UNIT_SIZE);
        assertIntact(queue, 0, 2);
        assertNull(queue.get(2));
    }

    @Test
    void scansLastThreeFilesWhenProgressHasNoRecord() throws Exception {
        // four files, no checkpoint at all
        seed(700, FIRST_COMMIT_OFFSET);

        FileConsumeQueue queue = restart(true);

        assertFiles(4);
        assertIntact(queue, 0, 700);
        assertNull(queue.get(700));
        assertEquals(700, queue.getMaxOffset());
        assertInsertPosition(queue, 0, FILE_SIZE);
        assertInsertPosition(queue, 1, FILE_SIZE);
        assertInsertPosition(queue, 2, FILE_SIZE);
        assertInsertPosition(queue, 3, 100 * UNIT_SIZE);
    }

    @Test
    void scansWhenProgressIsZero() throws Exception {
        seed(1, FIRST_COMMIT_OFFSET);
        // the only unit written is index 0, 0 can't be told apart from a queue never seen
        saveProgress();

        FileConsumeQueue queue = restart(true);

        assertIntact(queue, 0, 1);
        assertNull(queue.get(1));
        assertEquals(1, queue.getMaxOffset());
        assertInsertPosition(queue, 0, UNIT_SIZE);

        assertAppend(queue, 0, 1);
    }

    @Test
    void scansUnitWhoseCommitLogOffsetIsZero() throws Exception {
        // the first message of a fresh store sits at commitLog offset 0
        seed(5, 0);

        FileConsumeQueue queue = restart(false);

        assertIntact(queue, 0, 5);
        assertEquals(5, queue.getMaxOffset());
        assertInsertPosition(queue, 0, 5 * UNIT_SIZE);
    }

    // ---------------------------------------------------------------- the run and the restart

    /**
     * the run before the restart: units [0, units) are written, their commitLog offsets
     * start at firstCommitOffset, then the process exits
     */
    private void seed(long units, long firstCommitOffset) throws Exception {
        this.firstCommitOffset = firstCommitOffset;
        this.seededLastCommitOffset = firstCommitOffset + units - 1;

        seedStore = new FileCheckpointStore(ConfigMock.createStoreConfig(progressDir.toString()));
        QueueOffsetManager assigner = new QueueOffsetManager(seedStore, 1);
        assigner.initialize();
        seedQueueProgress = new DefaultQueueProgress(seedStore, new OffsetCodec(1), assigner, new IndexOffsetManager(seedStore, 1));

        FileConsumeQueue queue = openQueue(seedQueueProgress);
        for (long index = 0; index < units; index++) {
            long commitOffset = firstCommitOffset + index;
            long queueOffset = seedQueueProgress.assignQueueOffset(TOPIC, QUEUE_ID);
            queue.enqueue(event(queueOffset, commitOffset));
            seedQueueProgress.updateQueueCommitOffset(TOPIC, QUEUE_ID, commitOffset);
        }

        queue.getMappedFileQueue().flush(0);
        queue.getMappedFileQueue().shutdown(0);
    }

    /** the checkpoint holds what enqueue reported: the index of the last written unit */
    private void saveProgress() {
        seedQueueProgress.saveQueueSnapshot(
            TOPIC, QUEUE_ID, seedQueueProgress.getQueueSnapshot(TOPIC, QUEUE_ID)
        );
        seedStore.save();
    }

    /** the checkpoint doesn't match the data: it lags behind or runs ahead of it */
    private void saveProgress(long offset) {
        QueueOffset snapshot = new QueueOffset(1);
        snapshot.updateQueueOffset(offset);
        snapshot.updateCommitOffset(0, seededLastCommitOffset);

        seedStore.saveQueueSnapshot(TOPIC, QUEUE_ID, snapshot.getSnapshot());
        seedStore.save();
    }

    /** the restart as ConsumeQueueBootstrap wires it: the loader loads the files, the recovery runs behind */
    private FileConsumeQueue restart(boolean shutdownSuccessfully) throws Exception {
        QueueProgress queueProgress = newProgress(shutdownSuccessfully);
        FileConsumeQueue queue = openQueue(queueProgress);

        queue.getMappedFileQueue().load();
        queue.getMappedFileQueue().checkSelf();

        ConsumeQueueRecovery recovery = new ConsumeQueueRecovery(storeConfig.getConsumeQueue(), queueProgress);
        recovery.register(queue);
        recovery.recover();
        return queue;
    }

    /** what OffsetBootstrap hands out on a start: the progress is loaded from the checkpoint file */
    private QueueProgress newProgress(boolean shutdownSuccessfully) throws Exception {
        FileCheckpointStore checkpointStore = new FileCheckpointStore(ConfigMock.createStoreConfig(progressDir.toString()));
        checkpointStore.load();
        QueueOffsetManager assigner = new QueueOffsetManager(checkpointStore, 1);
        assigner.initialize();

        DefaultQueueProgress queueProgress = new DefaultQueueProgress(checkpointStore, new OffsetCodec(1), assigner, new IndexOffsetManager(checkpointStore, 1));
        queueProgress.setShutdownSuccessfully(shutdownSuccessfully);
        return queueProgress;
    }

    private FileConsumeQueue openQueue(QueueProgress queueProgress) {
        FileConsumeQueue queue = new FileConsumeQueue(TOPIC, QUEUE_ID, storeConfig, queueProgress);
        openQueues.add(queue);
        return queue;
    }

    private CommitEvent event(long queueOffset, long commitOffset) {
        MessageBO messageBO = MessageBO.builder()
            .topic(TOPIC)
            .queueId(QUEUE_ID)
            .commitOffset(commitOffset)
            .messageLength(256)
            .queueOffset(queueOffset)
            .assignedQueueOffset(true)
            .build();
        messageBO.setSysFlag(0);

        return CommitEvent.of(messageBO);
    }

    // ---------------------------------------------------------------- checks

    /** increaseOffset() hands out the index behind the recovered units, a unit written there is readable */
    private void assertAppend(FileConsumeQueue queue, long firstReadable, long nextIndex) {
        assertEquals(nextIndex, queue.assignOffset());
        queue.enqueue(event(nextIndex, firstCommitOffset + nextIndex));

        assertIntact(queue, firstReadable, nextIndex + 1);
        assertNull(queue.get(nextIndex + 1));
    }

    /** the units [from, to) are readable and hold what was written into them */
    private void assertIntact(FileConsumeQueue queue, long from, long to) {
        for (long index = from; index < to; index++) {
            long expected = firstCommitOffset + index;
            QueueUnit unit = queue.get(index);
            assertNotNull(unit, "unit " + index + " should be readable");
            assertEquals(expected, unit.getCommitOffset(), "commitLog offset of unit " + index);
        }
    }

    private void assertInsertPosition(FileConsumeQueue queue, int fileIndex, int expected) {
        assertEquals(expected, queue.getMappedFileQueue().getMappedFileByIndex(fileIndex).getInsertPosition());
    }

    private void assertFiles(int count) throws IOException {
        List<String> files = filesOnDisk();
        assertEquals(count, files.size(), () -> "files on disk: " + files);
    }

    // ---------------------------------------------------------------- file manipulation

    private String fileName(int fileIndex) {
        return OffsetUtils.offsetToFileName((long) fileIndex * FILE_SIZE);
    }

    private List<String> filesOnDisk() throws IOException {
        if (!Files.exists(queueDir)) {
            return List.of();
        }

        List<String> names = new ArrayList<>();
        try (Stream<Path> files = Files.list(queueDir)) {
            files.forEach(file -> names.add(file.getFileName().toString()));
        }
        Collections.sort(names);
        return names;
    }

    /** a file of the queue size which holds nothing but zeros */
    private void createEmptyFile(int fileIndex) throws IOException {
        Path path = queueDir.resolve(fileName(fileIndex));
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw")) {
            file.setLength(FILE_SIZE);
        }
    }

    /** overwrites the unit with zeros: it reads as unwritten */
    private void blankUnit(int index) throws IOException {
        Path path = queueDir.resolve(fileName(index / UNITS_PER_FILE));
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw")) {
            file.seek((long) (index % UNITS_PER_FILE) * UNIT_SIZE);
            file.write(new byte[UNIT_SIZE]);
        }
    }

    /** overwrites the unit with the given record fields */
    private void corruptUnit(int index, long commitOffset, int messageSize) throws IOException {
        Path path = queueDir.resolve(fileName(index / UNITS_PER_FILE));
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw")) {
            file.seek((long) (index % UNITS_PER_FILE) * UNIT_SIZE);
            file.writeLong(commitOffset);
            file.writeInt(messageSize);
            file.writeLong(0L);
        }
    }
}
