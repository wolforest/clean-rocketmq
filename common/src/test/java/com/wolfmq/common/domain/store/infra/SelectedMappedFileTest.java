package com.wolfmq.common.domain.store.infra;

import com.wolfmq.common.foundation.mmap.MappedFile;
import com.wolfmq.common.foundation.mmap.SelectedMappedFile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SelectedMappedFileTest {

    @Test
    void testBuilder() {
        MappedFile mappedFile = mock(MappedFile.class);
        SelectedMappedFile selected = SelectedMappedFile.builder()
            .size(256)
            .mappedFile(mappedFile)
            .build();

        assertEquals(256, selected.getSize());
        assertEquals(mappedFile, selected.getMappedFile());
    }

    @Test
    void testSetters() {
        MappedFile mappedFile = mock(MappedFile.class);
        SelectedMappedFile selected = new SelectedMappedFile();
        selected.setSize(512);
        selected.setMappedFile(mappedFile);

        assertEquals(512, selected.getSize());
        assertEquals(mappedFile, selected.getMappedFile());
    }

}
