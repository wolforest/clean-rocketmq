package com.wolfmq.common.domain.timer;

/**
 * contract for objects whose buffered state can be flushed
 * (moved here from the removed cn.coderule.common ability contracts)
 *
 * @author Wingle
 * @since 2026/12/20
 **/
public interface Flushable {
    void flush() throws Exception;
}
