package com.wolfmq.common.foundation.lock.server;

import cn.coderule.common.util.io.file.FileUtil;
import cn.coderule.common.util.lang.system.SystemUtil;
import java.io.File;
import java.io.IOException;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class ShutdownLock {
    private final String filePath;
    private final File file;

    public ShutdownLock(String filePath) {
        this.filePath = filePath;
        this.file = new File(filePath);
    }

    public boolean isLocked() {
        return file.exists();
    }

    /**
     * rocketmq-style abort file: create it while RUNNING and delete it only
     * after a completed clean shutdown. its presence on startup therefore
     * means the last run crashed, and recovery must scan instead of trusting
     * the checkpoint.
     */
    public void lock() {
        try {
            boolean result = file.createNewFile();
            log.info("{}{}", filePath, result ? " create OK" : " already exists");

            long pid = SystemUtil.getPID();
            if (pid < 0) {
                pid = 0;
            }
            FileUtil.writeString(Long.toString(pid), file);
        } catch (IOException e) {
            throw new cn.coderule.common.lang.exception.lang.IOException(e.getMessage());
        }
    }

    /**
     * deletes the abort file: reaching this point means the shutdown
     * completed cleanly, so the next startup may trust the checkpoint
     */
    public void unlock() {
        boolean result = file.delete();
        log.info("{}{}", filePath, result ? " delete OK" : " delete Failed");
    }
}
