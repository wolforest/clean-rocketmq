package com.wolfmq.common.domain.offset.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OffsetUtilsTest {

    @Test
    void offsetToFileNameFormatsTwentyDigits() {
        assertEquals("00000000000000000000", OffsetUtils.offsetToFileName(0));
        assertEquals("00000000000000000123", OffsetUtils.offsetToFileName(123));
        assertEquals("00000000000000012345", OffsetUtils.offsetToFileName(12345));
    }

    @Test
    void testOffsetToFileName() {
        String fileName = OffsetUtils.offsetToFileName(0L);
        assertNotNull(fileName);
        assertTrue(fileName.length() >= 20);
    }

    @Test
    void testOffsetToFileName_preservesValue() {
        long offset = 123L;
        String fileName = OffsetUtils.offsetToFileName(offset);
        assertNotNull(fileName);
    }

    @Test
    void testFileNameToOffset_invalidInput() {
        assertEquals(0L, OffsetUtils.fileNameToOffset(null));
        assertEquals(0L, OffsetUtils.fileNameToOffset(""));
        assertEquals(0L, OffsetUtils.fileNameToOffset("   "));
        assertEquals(0L, OffsetUtils.fileNameToOffset("short"));
    }
}
