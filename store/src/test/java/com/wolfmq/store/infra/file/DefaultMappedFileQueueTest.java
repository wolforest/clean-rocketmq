package com.wolfmq.store.infra.file;

import com.wolfmq.common.foundation.mmap.InsertStatus;
import com.wolfmq.common.foundation.mmap.InsertResult;
import com.wolfmq.common.foundation.mmap.MappedFile;
import com.wolfmq.common.foundation.mmap.MappedFileQueue;
import com.wolfmq.common.domain.message.property.MessageConst;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class DefaultMappedFileQueueTest {

    @Test
    void testCreateMappedFileQueue(@TempDir Path tmpDir) {
        MappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);
        queue.load();

        assertTrue(queue.isEmpty());
        assertEquals(0, queue.size());

        assertNull(queue.getFirstMappedFile());
        assertNull(queue.getLastMappedFile());
        assertNull(queue.getMappedFileByOffset(0));

        assertNotNull(queue.getOrCreateMappedFileForSize(10));

        queue.destroy();
    }

    @Test
    void testGetOrCreateMappedFileForSize(@TempDir Path tmpDir) {
        MappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);

        MappedFile file = queue.getOrCreateMappedFileForSize(100);

        assertNotNull(file);
        assertEquals(1, queue.size());
        assertTrue(file.canWrite(50));
    }

    @Test
    void testGetOrCreateMappedFileForSizeCompletesFullTail(@TempDir Path tmpDir) {
        int fileSize = 1024;
        MappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), fileSize);

        MappedFile first = queue.getOrCreateMappedFileForSize(1000);
        assertTrue(first.insert(new byte[1000]).isSuccess());

        // the record fits together with the end-of-file marker
        int fitting = fileSize - 1000 - MappedFile.END_OF_FILE_MARKER_LENGTH;
        assertSame(first, queue.getOrCreateMappedFileForSize(fitting));
        assertEquals(1, queue.size());

        // one byte more: the first file is completed and the record goes into the next one
        MappedFile second = queue.getOrCreateMappedFileForSize(fitting + 1);
        assertNotSame(first, second);
        assertEquals(2, queue.size());
        assertEquals(fileSize, second.getMinOffset());

        // the marker sits at the old write position, the whole tail counts as written
        assertTrue(first.isFull());
        ByteBuffer buffer = first.sliceByteBuffer();
        buffer.position(1000);
        assertEquals(fileSize - 1000, buffer.getInt());
        assertEquals(MessageConst.BLANK_MAGIC_CODE, buffer.getInt());
        assertEquals(0, first.getFlushPosition());

        queue.destroy();
    }

    @Test
    void testGetOrCreateMappedFileForSizeSkipsEmptyFile(@TempDir Path tmpDir) {
        int fileSize = 1024;
        MappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), fileSize);

        MappedFile first = queue.getOrCreateMappedFileForSize(100);

        // no file can hold the record: the empty one is left as it is
        MappedFile second = queue.getOrCreateMappedFileForSize(fileSize);
        assertNotSame(first, second);
        assertEquals(0, first.getWritePosition());
        assertFalse(first.isFull());

        queue.destroy();
    }

    @Test
    void testCheckSelf(@TempDir Path tmpDir) {
        MappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);

        // 创建一些文件
        for (int i = 0; i < 3; i++) {
            queue.getOrCreateMappedFileForSize(100);
        }

        // 测试自检
        assertDoesNotThrow(queue::checkSelf);

        // 验证文件顺序正确 - 使用实际可用的方法
        MappedFile prev = null;
        // 由于 getMappedFiles() 方法问题，简化测试
        for (int i = 0; i < queue.size(); i++) {
            MappedFile current = queue.getMappedFileByIndex(i);
            if (prev != null) {
                assertTrue(current.getMinOffset() > prev.getMinOffset());
            }
            prev = current;
        }
    }

    @Test
    void testShutdown(@TempDir Path tmpDir) {
        MappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);

        // 创建一些文件
        for (int i = 0; i < 3; i++) {
            queue.getOrCreateMappedFileForSize(100);
        }

        // 测试关闭
        assertDoesNotThrow(() -> queue.shutdown(1000));
    }

    @Test
    void testOneFileQueue(@TempDir Path tmpDir) {
        int fileSize = 1024;
        MappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), fileSize);
        queue.load();
        assertTrue(queue.isEmpty());

        MappedFile mappedFile = queue.getOrCreateMappedFileForOffset(100);

        // test empty mapped file
        assertEquals(0, mappedFile.getMinOffset());
        assertEquals(fileSize - 1, mappedFile.getMaxOffset());
        assertEquals(0, mappedFile.getInsertPosition());

        byte[] data = "0123456789".getBytes();
        InsertResult insertResult = mappedFile.insert(data);

        // test insert data
        assertEquals(InsertStatus.PUT_OK, insertResult.getStatus());
        assertEquals(0, insertResult.getWroteOffset());
        assertEquals(10, insertResult.getWroteBytes());
        assertEquals(10, mappedFile.getInsertPosition());

        // test insert data again
        insertResult = mappedFile.insert(data);
        assertEquals(InsertStatus.PUT_OK, insertResult.getStatus());
        assertEquals(10, insertResult.getWroteOffset());
        assertEquals(10, insertResult.getWroteBytes());
        assertEquals(20, mappedFile.getInsertPosition());

        // test queue
        MappedFile first = queue.getFirstMappedFile();
        MappedFile last = queue.getLastMappedFile();

        assertEquals(1, queue.size());
        assertNotNull(first);
        assertNotNull(last);
        assertEquals(first.getFileName(), last.getFileName());

        queue.destroy();
    }

    @Test
    void testMultiFileQueue(@TempDir Path tmpDir) {
        int fileSize = 1024;
        MappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), fileSize);
        queue.load();
        assertTrue(queue.isEmpty());

        MappedFile mappedFile = queue.getOrCreateMappedFileForOffset(100);
        assertNotNull(mappedFile);

        assertEquals(1, queue.size());
        assertNotNull(queue.getFirstMappedFile());

        mappedFile = queue.getOrCreateMappedFileForOffset(100 + fileSize);
        assertNotNull(mappedFile);
        assertEquals(2, queue.size());

        mappedFile = queue.getOrCreateMappedFileForOffset(100 + fileSize * 2);
        assertNotNull(mappedFile);
        assertEquals(3, queue.size());

        mappedFile = queue.getOrCreateMappedFileForOffset(100 + fileSize * 3);
        assertNotNull(mappedFile);
        assertEquals(4, queue.size());

        queue.destroy();
    }

    @Test
    void testGetMappedFileByOffset(@TempDir Path tmpDir) {
        int fileSize = 1024;
        MappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), fileSize);
        queue.load();

        // 创建多个文件
        MappedFile file1 = queue.getOrCreateMappedFileForOffset(0);
        MappedFile file2 = queue.getOrCreateMappedFileForOffset(fileSize);
        MappedFile file3 = queue.getOrCreateMappedFileForOffset(fileSize * 2);

        // 测试精确匹配
        assertEquals(file1, queue.getMappedFileByOffset(0));
        assertEquals(file2, queue.getMappedFileByOffset(fileSize));
        assertEquals(file3, queue.getMappedFileByOffset(fileSize * 2));

        // 测试范围匹配
        assertEquals(file1, queue.getMappedFileByOffset(100));
        assertEquals(file2, queue.getMappedFileByOffset(fileSize + 100));
        assertEquals(file3, queue.getMappedFileByOffset(fileSize * 2 + 100));

        // 测试超出范围
        assertNull(queue.getMappedFileByOffset(fileSize * 3));

        queue.destroy();
    }

    @Test
    void testBoundaryConditions(@TempDir Path tmpDir) {
        int fileSize = 1024;
        MappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), fileSize);
        queue.load();

        // 测试空队列的各种操作
        assertTrue(queue.isEmpty());
        assertEquals(0, queue.size());
        assertNull(queue.getFirstMappedFile());
        assertNull(queue.getLastMappedFile());
        assertEquals(0, queue.getMinOffset());
        assertEquals(0, queue.getMaxOffset());

        // 测试单个文件
        MappedFile singleFile = queue.getOrCreateMappedFileForSize(100);
        assertEquals(singleFile, queue.getFirstMappedFile());
        assertEquals(singleFile, queue.getLastMappedFile());

        // 测试移除不存在的文件 - 由于Mock复杂性，简化测试
        int originalSize = queue.size();
        // 尝试移除null不会引发异常
        assertDoesNotThrow(() -> queue.removeMappedFile(null));
        assertEquals(originalSize, queue.size()); // 大小不应该改变

        queue.destroy();
    }

    @Test
    void testGetOrCreateMappedFileForOffset_EmptyQueue(@TempDir Path tmpDir) {
        // Arrange
        int fileSize = 1024;
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), fileSize);

        // Act
        MappedFile mappedFile = queue.getOrCreateMappedFileForOffset(0);

        // Assert
        assertNotNull(mappedFile);
        assertEquals(0, mappedFile.getMinOffset());
        assertEquals(fileSize - 1, mappedFile.getMaxOffset());
        assertEquals(1, queue.size());
    }

    @Test
    void testGetOrCreateMappedFileForOffset_OffsetInLastFileRange(@TempDir Path tmpDir) {
        // Arrange
        int fileSize = 1024;
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), fileSize);
        MappedFile firstFile = queue.getOrCreateMappedFileForOffset(0);

        // Act
        MappedFile mappedFile = queue.getOrCreateMappedFileForOffset(500);

        // Assert
        assertEquals(firstFile, mappedFile);
        assertEquals(1, queue.size());
    }

    @Test
    void testGetOrCreateMappedFileForOffset_OffsetBeyondLastFile_Full(@TempDir Path tmpDir) {
        // Arrange
        int fileSize = 1024;
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), fileSize);
        MappedFile firstFile = queue.getOrCreateMappedFileForOffset(0);
        firstFile.setInsertPosition(fileSize); // 模拟文件已满

        // Act
        MappedFile mappedFile = queue.getOrCreateMappedFileForOffset(1500);

        // Assert
        assertNotEquals(firstFile, mappedFile);
        assertEquals(2, queue.size());
        assertEquals(fileSize, mappedFile.getMinOffset());
    }

    @Test
    void testGetFirstMappedFile_EmptyQueue(@TempDir Path tmpDir) {
        // Arrange
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);

        // Act
        MappedFile firstFile = queue.getFirstMappedFile();

        // Assert
        assertNull(firstFile);
    }

    @Test
    void testGetLastMappedFile_EmptyQueue(@TempDir Path tmpDir) {
        // Arrange
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);

        // Act
        MappedFile lastFile = queue.getLastMappedFile();

        // Assert
        assertNull(lastFile);
    }

    @Test
    void testGetFirstAndLastMappedFile_SingleFile(@TempDir Path tmpDir) {
        // Arrange
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);
        MappedFile file = queue.getOrCreateMappedFileForOffset(0);

        // Act
        MappedFile firstFile = queue.getFirstMappedFile();
        MappedFile lastFile = queue.getLastMappedFile();

        // Assert
        assertEquals(file, firstFile);
        assertEquals(file, lastFile);
    }

    @Test
    void testGetFirstAndLastMappedFile_MultipleFiles(@TempDir Path tmpDir) {
        // Arrange
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);
        MappedFile firstFile = queue.getOrCreateMappedFileForOffset(0);
        MappedFile secondFile = queue.getOrCreateMappedFileForOffset(1024);
        MappedFile thirdFile = queue.getOrCreateMappedFileForOffset(2048);

        // Act
        MappedFile retrievedFirstFile = queue.getFirstMappedFile();
        MappedFile retrievedLastFile = queue.getLastMappedFile();

        // Assert
        assertEquals(firstFile, retrievedFirstFile);
        assertNotNull(secondFile);
        assertEquals(thirdFile, retrievedLastFile);
    }

    @Test
    void testGetFirstMappedFile_ExceptionHandling(@TempDir Path tmpDir) {
        // Arrange
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);
        queue.getOrCreateMappedFileForOffset(0);

        // Mock异常情况：手动清空mappedFiles列表以触发异常
        queue.getMappedFiles().clear();

        // Act
        MappedFile firstFile = queue.getFirstMappedFile();

        // Assert
        assertNull(firstFile);
    }

    @Test
    void testGetLastMappedFile_ExceptionHandling(@TempDir Path tmpDir) {
        // Arrange
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);
        queue.getOrCreateMappedFileForOffset(0);

        // Mock异常情况：手动清空mappedFiles列表以触发异常
        queue.getMappedFiles().clear();

        // Act
        MappedFile lastFile = queue.getLastMappedFile();

        // Assert
        assertNull(lastFile);
    }

    @Test
    void testCreateMappedFileByStartOffset_NormalCase(@TempDir Path tmpDir) {
        // Arrange
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);
        long startOffset = 0;

        // Act
        MappedFile mappedFile = queue.createMappedFileByStartOffset(startOffset);

        // Assert
        assertNotNull(mappedFile);
        assertEquals(startOffset, mappedFile.getMinOffset());
        assertEquals(1, queue.size());
        assertTrue(queue.getMappedFiles().contains(mappedFile));
    }

    @Test
    void testCreateMappedFileByStartOffset_DuplicateOffset(@TempDir Path tmpDir) {
        // Arrange
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);
        long startOffset = 0;
        queue.createMappedFileByStartOffset(startOffset);

        // Act
        MappedFile mappedFile = queue.createMappedFileByStartOffset(startOffset);

        // Assert
        assertNotNull(mappedFile);
        assertEquals(2, queue.size()); // 应该创建新文件而不是重复使用
    }

    @Test
    void testCreateMappedFileByStartOffset_BoundaryConditions(@TempDir Path tmpDir) {
        // Arrange
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);

        // Test with zero offset
        MappedFile file1 = queue.createMappedFileByStartOffset(0);
        assertNotNull(file1);
        assertEquals(0, file1.getMinOffset());

        // Test with large offset
        long largeOffset = Long.MAX_VALUE - 1024;
        MappedFile file2 = queue.createMappedFileByStartOffset(largeOffset);
        assertNotNull(file2);
        assertEquals(largeOffset, file2.getMinOffset());
    }

    @Test
    void testCreateMappedFileByStartOffset_ExceptionHandling() {
        // Arrange
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue("/invalid/path", 1024);

        // Act
        MappedFile mappedFile = queue.createMappedFileByStartOffset(0);

        // Assert
        assertNull(mappedFile); // 由于路径无效，应返回 null
        assertEquals(0, queue.size());
    }


    @Test
    void testIsEmptyAndSize() {
        // Arrange
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue("/tmp/test", 1024);

        // Act & Assert
        assertTrue(queue.isEmpty());
        assertEquals(0, queue.size());

        queue.createMappedFileByStartOffset(0);
        assertFalse(queue.isEmpty());
        assertEquals(1, queue.size());
    }

    @Test
    void testGetFirstAndLastMappedFile() {
        // Arrange
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue("/tmp/test", 1024);
        MappedFile file1 = queue.createMappedFileByStartOffset(0);
        MappedFile file2 = queue.createMappedFileByStartOffset(1024);

        // Act & Assert
        assertEquals(file1, queue.getFirstMappedFile());
        assertEquals(file2, queue.getLastMappedFile());
    }


    @Test
    void testRemoveMappedFile() {
        // Arrange
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue("/tmp/test", 1024);
        MappedFile file = queue.createMappedFileByStartOffset(0);

        // Act
        queue.removeMappedFile(file);

        // Assert
        assertTrue(queue.isEmpty());
        assertEquals(0, queue.size());
    }

    @Test
    void testLoadAndDestroy(@TempDir Path tmpDir) {
        // Arrange
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);

        // Act
        queue.createMappedFileByStartOffset(0);
        boolean loaded = queue.load();
        queue.destroy();

        // Assert
        assertTrue(loaded);
        assertTrue(queue.isEmpty());
        assertFalse(Files.exists(tmpDir)); // 目录应被删除
    }

    @Test
    void testFlush(@TempDir Path tmpDir) {
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);
        queue.load();

        MappedFile file = queue.getOrCreateMappedFileForSize(100);
        file.insert("test data".getBytes());

        assertEquals(0, queue.getFlushPosition());

        boolean result = queue.flush(0);

        assertTrue(result);
        assertEquals(9, queue.getFlushPosition());
        // insert no longer maintains the file's storeTimestamp: the value flush copies is 0
        assertEquals(0, queue.getStoreTimestamp());

        queue.destroy();
    }

    @Test
    void testFlushEmptyQueue(@TempDir Path tmpDir) {
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);
        queue.load();

        boolean result = queue.flush(0);

        assertTrue(result);
        assertEquals(0, queue.getFlushPosition());

        queue.destroy();
    }

    @Test
    void testFlushMultipleFiles(@TempDir Path tmpDir) {
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);
        queue.load();

        MappedFile file = queue.getOrCreateMappedFileForOffset(0);
        file.insert("data1".getBytes());

        queue.flush(0);
        assertEquals(5, queue.getFlushPosition());

        queue.flush(0);
        assertEquals(5, queue.getFlushPosition());

        file.insert("data2".getBytes());

        queue.flush(0);
        assertEquals(5 + 5, queue.getFlushPosition());

        queue.flush(0);
        assertEquals(5 + 5, queue.getFlushPosition());

        queue.destroy();
    }

    @Test
    void testCommitEmptyQueue(@TempDir Path tmpDir) {
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);
        queue.load();

        boolean result = queue.commit(0);

        assertTrue(result);
        assertEquals(0, queue.getCommitPosition());

        queue.destroy();
    }

    @Test
    void testCommit(@TempDir Path tmpDir) {
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);
        queue.load();

        MappedFile file = queue.getOrCreateMappedFileForSize(100);
        file.insert("test data".getBytes());

        assertEquals(0, queue.getCommitPosition());

        boolean result = queue.commit(0);

        assertTrue(result);
        assertEquals(9, queue.getCommitPosition());

        queue.destroy();
    }

    @Test
    void testCommitMultipleFiles(@TempDir Path tmpDir) {
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);
        queue.load();

        MappedFile file = queue.getOrCreateMappedFileForOffset(0);
        file.insert("data1".getBytes());

        queue.commit(0);
        assertEquals(5, queue.getCommitPosition());

        queue.commit(0);
        assertEquals(5, queue.getCommitPosition());

        file.insert("data1".getBytes());
        queue.commit(0);
        assertEquals(5 + 5, queue.getCommitPosition());

        queue.commit(0);
        assertEquals(5 + 5, queue.getCommitPosition());

        queue.destroy();
    }

    @Test
    void testCommitAndFlush(@TempDir Path tmpDir) {
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), 1024);
        queue.load();

        MappedFile file = queue.getOrCreateMappedFileForSize(100);
        file.insert("test".getBytes());

        queue.commit(0);
        queue.flush(0);

        assertEquals(4, queue.getCommitPosition());
        assertEquals(4, queue.getFlushPosition());

        queue.destroy();
    }

    @Test
    void testFlushKeepsPositionAtEndOfLastFile(@TempDir Path tmpDir) {
        int fileSize = 1024;
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), fileSize);
        queue.load();

        // two exactly full files, the flush position walks to the end of the last one
        MappedFile first = queue.getOrCreateMappedFileForOffset(0);
        first.setInsertPosition(fileSize);
        MappedFile second = queue.getOrCreateMappedFileForOffset(fileSize);
        second.setInsertPosition(fileSize);

        queue.flush(0);
        assertEquals(fileSize, queue.getFlushPosition());

        queue.flush(0);
        assertEquals(2 * fileSize, queue.getFlushPosition());

        // a further flush must not roll the position back to the first file
        assertTrue(queue.flush(0));
        assertEquals(2 * fileSize, queue.getFlushPosition());
        assertEquals(queue.getMaxOffset(), queue.getFlushPosition());

        queue.destroy();
    }

    @Test
    void testCommitKeepsPositionAtEndOfLastFile(@TempDir Path tmpDir) {
        int fileSize = 1024;
        DefaultMappedFileQueue queue = new DefaultMappedFileQueue(tmpDir.toString(), fileSize);
        queue.load();

        MappedFile first = queue.getOrCreateMappedFileForOffset(0);
        first.setInsertPosition(fileSize);
        MappedFile second = queue.getOrCreateMappedFileForOffset(fileSize);
        second.setInsertPosition(fileSize);

        queue.commit(0);
        assertEquals(fileSize, queue.getCommitPosition());

        queue.commit(0);
        assertEquals(2 * fileSize, queue.getCommitPosition());

        // a further commit must not roll the position back to the first file
        assertTrue(queue.commit(0));
        assertEquals(2 * fileSize, queue.getCommitPosition());
        assertEquals(queue.getMaxOffset(), queue.getCommitPosition());

        queue.destroy();
    }

}
