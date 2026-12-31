package com.wolfmq.store.domain.commitlog.file;

import cn.coderule.common.util.lang.system.SystemUtil;
import com.wolfmq.common.config.server.StoreConfig;
import com.wolfmq.common.domain.message.utils.MessageInstance;
import com.wolfmq.common.domain.message.codec.MessageEncoder;
import com.wolfmq.store.domain.commitlog.file.flush.manager.DefaultFlushManager;
import com.wolfmq.store.domain.commitlog.file.flush.manager.FlushManager;
import com.wolfmq.common.domain.offset.QueueProgress;
import com.wolfmq.store.domain.offset.commitlog.OffsetCodec;
import com.wolfmq.store.domain.commitlog.vo.InsertContext;
import com.wolfmq.common.config.store.CommitConfig;
import com.wolfmq.common.config.business.MessageConfig;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueStatus;
import com.wolfmq.common.foundation.exception.EnqueueException;
import com.wolfmq.common.domain.messagequeue.dto.EnqueueFuture;
import com.wolfmq.common.foundation.mmap.InsertResult;
import com.wolfmq.common.foundation.mmap.SelectedMappedBuffer;
import com.wolfmq.common.foundation.mmap.MappedFile;
import com.wolfmq.common.domain.message.codec.MessageDecoder;
import com.wolfmq.common.foundation.lock.commitlog.CommitLogLock;
import com.wolfmq.common.foundation.lock.commitlog.CommitLogReentrantLock;
import com.wolfmq.common.domain.commitlog.CommitLog;
import com.wolfmq.common.foundation.mmap.MappedFileQueue;
import com.wolfmq.common.domain.message.MessageBO;
import com.wolfmq.common.domain.message.property.MessageConst;
import com.wolfmq.store.domain.commitlog.vo.EnqueueThreadLocal;
import com.wolfmq.store.infra.memory.CLibrary;
import java.nio.ByteBuffer;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * depend on:
 *  - CommitLogConfig
 *  - MappedFileQueue
 *  - FlushManager
 */
@Slf4j
public class FileCommitLog implements CommitLog {
    @Getter
    private final int shardId;
    @Getter
    private final OffsetCodec offsetCodec;

    private final StoreConfig storeConfig;
    @Getter
    private final CommitConfig commitConfig;
    private final MessageConfig messageConfig;

    private final CommitLogRecovery commitLogRecovery;
    private final FlushManager flushManager;

    @Getter
    private final MappedFileQueue mappedFileQueue;
    private final CommitLogLock commitLogLock;
    private ThreadLocal<EnqueueThreadLocal> localEncoder;

    /** max bytes scanned by a single findNextDispatchableOffset call */
    private static final int RESYNC_SCAN_MAX_SIZE = 32 * 1024 * 1024;

    /**
     * the flushManager is replaceable here, it serves the tests and benchmarks
     * which inject their own flush policy.
     */
    public FileCommitLog(
        StoreConfig storeConfig,
        int shardId,
        MappedFileQueue mappedFileQueue,
        FlushManager flushManager
    ) {
        this(storeConfig, shardId, mappedFileQueue, flushManager, null);
    }

    public FileCommitLog(
        StoreConfig storeConfig,
        int shardId,
        MappedFileQueue mappedFileQueue,
        QueueProgress queueProgress
    ) {
        this(storeConfig, shardId, mappedFileQueue, null, queueProgress);
    }

    private FileCommitLog(
        StoreConfig storeConfig,
        int shardId,
        MappedFileQueue mappedFileQueue,
        FlushManager flushManager,
        QueueProgress queueProgress
    ) {
        this.storeConfig = storeConfig;
        this.commitConfig = storeConfig.getCommit();
        this.messageConfig = storeConfig.getMessage();

        this.shardId = shardId;
        this.offsetCodec = new OffsetCodec(shardId, commitConfig.getMaxShardingNumber());

        this.mappedFileQueue = mappedFileQueue;
        this.commitLogRecovery = new CommitLogRecovery(this, queueProgress);

        this.commitLogLock = new CommitLogReentrantLock();
        initLocalEncoder();

        // created last so that it reads a fully assigned commitLog
        this.flushManager = null != flushManager
            ? flushManager
            : new DefaultFlushManager(this, queueProgress);
    }

    @Override
    public EnqueueFuture insert(MessageBO messageBO) {
        InsertContext context = initContext(messageBO);

        this.commitLogLock.lock();
        try {
            byte[] property = messageBO.getPropertiesBytes();
            MessageEncoder.calculateMessageLength(messageBO, property.length);

            MappedFile mappedFile = getAvailableMappedFile(messageBO.getMessageLength());
            assignCommitOffset(messageBO, mappedFile);

            ByteBuffer messageBuffer = context.getEncoder().encode(messageBO, property);
            InsertResult insertResult = mappedFile.insert(messageBuffer);
            handleInsertError(insertResult);

            return flushManager.flush(insertResult, messageBO);
        } catch (EnqueueException messageException) {
            return EnqueueFuture.failure(messageException.getStatus());
        } finally {
            this.commitLogLock.unlock();
        }
    }

    /**
     * slave append path for M/S mode:
     * the data a master pushed is written right behind
     * what the shard already holds, a file is only created forwardly.
     * So an out of order or overlapping frame fails visibly
     * instead of producing a layout the master doesn't have.
     */
    @Override
    public InsertResult insert(long offset, byte[] data, int dataOffset, int dataLength) {
        this.commitLogLock.lock();
        try {
            if (!canAppendAt(offset)) {
                return InsertResult.failure();
            }

            MappedFile mappedFile = mappedFileQueue.getOrCreateLastMappedFile(offset);
            if (mappedFile == null) {
                return InsertResult.failure();
            }

            return mappedFile.insert(data, dataOffset, dataLength);
        } catch (Exception e) {
            log.error("commitLog insert error", e);
            return InsertResult.failure();
        } finally {
            this.commitLogLock.unlock();
        }
    }

    private boolean canAppendAt(long offset) {
        if (mappedFileQueue.isEmpty()) {
            return offset % commitConfig.getFileSize() == 0;   // 空分片：只收文件起点
        }
        return offset == mappedFileQueue.getMaxOffset();        // 非空：只收前沿
    }

    @Override
    public MessageBO select(long offset, int size) {
        MappedFile mappedFile = mappedFileQueue.getMappedFileByOffset(offset);
        if (mappedFile == null) {
            return MessageInstance.unknownError();
        }

        int position = (int) (offset % commitConfig.getFileSize());
        SelectedMappedBuffer buffer = mappedFile.select(position, size);
        if (buffer == null) {
            return MessageInstance.notFound();
        }

        MessageBO messageBO = MessageDecoder.decode(buffer.getByteBuffer());
        messageBO.setStoreGroup(storeConfig.getGroup());
        buffer.release();

        return messageBO;
    }

    @Override
    public MessageBO select(long offset) {
        SelectedMappedBuffer buffer = selectBuffer(offset);
        if (buffer == null) {
            return MessageInstance.notFound();
        }

        ByteBuffer byteBuffer = buffer.getByteBuffer();
        int size = byteBuffer.getInt();
        byteBuffer.limit(size);
        byteBuffer.rewind();

        MessageBO message = MessageDecoder.decode(buffer.getByteBuffer());
        buffer.release();
        return message;
    }

    /**
     * decode the record at the buffer's current position and move the position past it.
     * the buffer must be confined to the written range, as returned by selectBuffer(long).
     *
     * @return the message, a blank instance when the position reaches the zero-filled
     *         tail of a rolled file, or null when no complete record starts there
     *         (still being written or corrupted); the position is untouched when null
     */
    public MessageBO select(ByteBuffer byteBuffer) {
        if (byteBuffer.remaining() < Integer.BYTES) {
            return MessageInstance.notFound();
        }

        int position = byteBuffer.position();
        int size = byteBuffer.getInt(position);
        if (size < 0 || size > byteBuffer.remaining()) {
            return MessageInstance.notFound();
        }

        ByteBuffer record = byteBuffer.slice();
        record.limit(size);
        byteBuffer.position(position + size);

        return MessageDecoder.decode(record);
    }

    @Override
    public SelectedMappedBuffer selectBuffer(long offset) {
        MappedFile mappedFile = mappedFileQueue.getMappedFileByOffset(offset);
        if (mappedFile == null) {
            return null;
        }

        int position = (int) (offset % commitConfig.getFileSize());
        return mappedFile.select(position);
    }

    @Override
    public SelectedMappedBuffer selectBuffer(long offset, int size) {
        MappedFile mappedFile = mappedFileQueue.getMappedFileByOffset(offset);
        if (mappedFile == null) {
            return null;
        }

        int position = (int) (offset % commitConfig.getFileSize());
        return mappedFile.select(position, size);
    }

    /**
     * find the nearest valid record boundary after the dirty data at fromOffset.
     *
     * <p>each call scans at most RESYNC_SCAN_MAX_SIZE bytes
     * and returns the scan end if no valid record is found,
     * so the caller can re-invoke it progressively
     * until a valid record is found or the commitlog maxOffset reached.
     */
    public Long findNextMessageOffset(long fromOffset) {
        if (fromOffset >= getMaxOffset()) {
            return null;
        }

        SelectedMappedBuffer buffer = selectBuffer(fromOffset);
        if (null == buffer) {
            return null;
        }

        try {
            ByteBuffer byteBuffer = buffer.getByteBuffer();
            int windowSize = Math.min(byteBuffer.remaining(), RESYNC_SCAN_MAX_SIZE);

            for (int index = 1; index + 8 <= windowSize; index++) {
                int size = byteBuffer.getInt(index);
                int magicCode = byteBuffer.getInt(index + 4);
                if (!isRecordHeader(size, magicCode)) {
                    continue;
                }

                long candidate = fromOffset + index;
                if (isValidRecord(candidate)) {
                    return candidate;
                }
            }

            return fromOffset + windowSize;
        } finally {
            buffer.release();
        }
    }

    private boolean isRecordHeader(int size, int magicCode) {
        if (size <= 0 || size > messageConfig.getMaxMessageSize()) {
            return false;
        }

        return MessageConst.MESSAGE_MAGIC_CODE_V1 == magicCode
            || MessageConst.MESSAGE_MAGIC_CODE_V2 == magicCode;
    }

    private boolean isValidRecord(long offset) {
        try {
            MessageBO messageBO = select(offset);
            return null != messageBO && messageBO.isValid();
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public void destroy() {
        mappedFileQueue.destroy();
    }

    @Override
    public long getMinOffset() {
        return mappedFileQueue.getMinOffset();
    }

    @Override
    public long getMaxOffset() {
        return mappedFileQueue.getMaxOffset();
    }

    @Override
    public long getFlushedPosition() {
        return mappedFileQueue.getFlushPosition();
    }

    @Override
    public long getUnFlushedSize() {
        return mappedFileQueue.getUnFlushedSize();
    }

   private void initLocalEncoder() {
        localEncoder = ThreadLocal.withInitial(
            () -> new EnqueueThreadLocal(messageConfig)
        );
    }

    private InsertContext initContext(MessageBO messageBO) {
        MessageEncoder encoder = localEncoder.get().getEncoder();

        messageBO.setStoreHost(storeConfig.getHostAddress());
        messageBO.setStoreGroup(storeConfig.getGroup());

        long now = System.currentTimeMillis();
        messageBO.setStoreTimestamp(now);

        return InsertContext.builder()
            .now(now)
            .messageBO(messageBO)
            .encoder(encoder)
            .build();
    }

    private MappedFile getAvailableMappedFile(int size) {
        MappedFile file = mappedFileQueue.getOrCreateMappedFileForSize(size);

        if (shouldSetNewFileReadMode(file)) {
            file.setFileMode(CLibrary.MADV_RANDOM);
        }

        return file;
    }

    private boolean shouldSetNewFileReadMode(MappedFile file) {
        return file.isEmpty() && !SystemUtil.isWindows() && commitConfig.isEnableNewFileReadMode();
    }

    /**
     * @renamed from assignOffset to assignCommitOffset
     */
    private void assignCommitOffset(MessageBO messageBO, MappedFile mappedFile) {
        long commitOffset = mappedFile.getMinOffset() + mappedFile.getInsertPosition();

        commitOffset = offsetCodec.encode(commitOffset);
        messageBO.setCommitOffset(commitOffset);
        messageBO.setCommitShard(this.shardId);
    }

    private void handleInsertError(InsertResult insertResult) {
        switch (insertResult.getStatus()) {
            case PUT_OK -> {}
            case END_OF_FILE ->
                throw new EnqueueException(EnqueueStatus.END_OF_FILE);
            case MESSAGE_SIZE_EXCEEDED, PROPERTIES_SIZE_EXCEEDED ->
                throw new EnqueueException(EnqueueStatus.MESSAGE_ILLEGAL);
            default ->
                throw new EnqueueException(EnqueueStatus.UNKNOWN_ERROR);
        }
    }

    @Override
    public void start() throws Exception {
        flushManager.start();
    }

    @Override
    public void shutdown() throws Exception {
        flushManager.shutdown();
    }

    @Override
    public void initialize() throws Exception {
        load();
        recover();
    }

    private void load() {
        mappedFileQueue.load();

        if (!SystemUtil.isWindows() && commitConfig.isEnableLoadFileReadMode()) {
            mappedFileQueue.setFileMode(CLibrary.MADV_RANDOM);
        }

        mappedFileQueue.checkSelf();
    }

    private void recover() {
        commitLogRecovery.recover();
    }
}
