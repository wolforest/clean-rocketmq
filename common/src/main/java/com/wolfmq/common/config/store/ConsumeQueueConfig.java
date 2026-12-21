package com.wolfmq.common.config.store;

import com.wolfmq.common.config.base.ConfigAttribute;
import java.io.Serializable;
import lombok.Data;

@Data
public class ConsumeQueueConfig implements Serializable {
    private boolean enableRocksDB = ConfigAttribute.ENABLE_ROCKSDB;

    private boolean enableInsertByFileChannel = true;

    private int unitSize = 20;
    // fileSize = unitNum * unitSize
    private int fileSize = 300_000 * 20;

    private int flushRetryTimes = 1000;
    private int minFlushPages = 2;
    private int flushInterval = 1000;
    private int flushAllInterval = 10_000;

    private int maxEnqueueRetry = 30;



}
