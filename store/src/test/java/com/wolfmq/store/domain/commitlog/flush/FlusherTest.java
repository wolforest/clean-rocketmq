package com.wolfmq.store.domain.commitlog.flush;

import com.wolfmq.store.domain.commitlog.file.flush.flusher.Flusher;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class FlusherTest {

    @Test
    void testGetServiceName() {
        TestFlusher flusher = new TestFlusher();
        assertEquals("TestFlusher", flusher.getServiceName());
    }

    @Test
    void testAddRequestDoesNotThrow() {
        TestFlusher flusher = new TestFlusher();
        assertDoesNotThrow(() -> flusher.addRequest(null));
    }

    private static class TestFlusher extends Flusher {
        public String getServiceName() {
            return "TestFlusher";
        }

        @Override
        public void run() {
        }
    }
}
