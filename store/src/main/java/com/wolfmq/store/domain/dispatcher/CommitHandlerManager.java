package com.wolfmq.store.domain.dispatcher;

import com.wolfmq.common.domain.commitlog.dispatch.CommitEvent;
import com.wolfmq.common.domain.commitlog.dispatch.CommitHandler;
import com.wolfmq.common.domain.offset.QueueProgress;
import java.util.ArrayList;
import lombok.extern.slf4j.Slf4j;

/**
 * @renamed from CommitEventHandlerManager to CommitHandlerManager
 */
@Slf4j
public class CommitHandlerManager implements CommitHandler {
    // question: list -> set ?
    private final ArrayList<CommitHandler> handlerList = new ArrayList<>();
    private final QueueProgress queueProgress;

    public CommitHandlerManager(QueueProgress queueProgress) {
        this.queueProgress = queueProgress;
    }

    /**
     * register CommitHandler, and receive CommitEvent
     *
     * @renamed from registerHandler to register
     */
    public void register(CommitHandler handler) {
        handlerList.add(handler);
    }

    public boolean isEmpty() {
        return handlerList.isEmpty();
    }

    @Override
    public void handle(CommitEvent event) {
        if (handlerList.isEmpty()) return;

        for (CommitHandler handler : handlerList) {
            try {
                handler.handle(event);
            } catch (Exception e) {
                log.error("Error handling commit", e);
            }
        }

        // todo: to be deleted
        long offset = event.getMessageBO().getCommitOffset();
        queueProgress.updateDispatchedOffset(offset);
    }
}
