package com.wolfmq.store.domain.dispatcher.dispatch;

import java.io.Serializable;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.Builder;
import lombok.Data;

@Data
public class DecodeTask implements Serializable {
    private int shardId;
    private ByteBuffer[] buffers;

    private final int size;
    private final AtomicInteger counter;

    public DecodeTask(int shardId, int size) {
        this.size = size;
        this.shardId = shardId;
        this.buffers = new ByteBuffer[size];
        this.counter = new AtomicInteger(0);
    }

    public void addBuffer(ByteBuffer buffer) {
        if (counter.get() == size) {
            throw new IllegalArgumentException("DecodeTask is full.");
        }

        int index = counter.getAndIncrement();
        this.buffers[index] = buffer;
    }

    public List<Task> getTaskList() {
        List<Task> tasks = new ArrayList<Task>();
        for (int i = 0; i < size; i++) {
            Task task = Task.builder()
                .shardId(shardId)
                .index(i)
                .buffer(buffers[i])
                .build();

            tasks.add(task);
        }

        return tasks;
    }

    public void reset(int shardId) {
        this.shardId = shardId;
        counter.set(0);

        Arrays.fill(buffers, null);
    }

    @Builder
    public static class Task implements Serializable {
        private int shardId;
        private int index;
        private ByteBuffer buffer;
    }

}
