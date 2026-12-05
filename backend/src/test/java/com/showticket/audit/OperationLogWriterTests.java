package com.showticket.audit;

import com.showticket.entity.OperationLogEntry;
import com.showticket.mapper.OperationLogMapper;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OperationLogWriterTests {
    @Test
    void savesOnCallingThreadInAnIndependentTransaction() throws Exception {
        OperationLogMapper mapper = mock(OperationLogMapper.class);
        OperationLogWriter writer = new OperationLogWriter(mapper);
        var entry = new OperationLogEntry();
        Thread caller = Thread.currentThread();
        when(mapper.insert(entry)).thenAnswer(call -> {
            assertSame(caller, Thread.currentThread());
            return 1;
        }).thenReturn(0);
        writer.save(entry);
        assertThrows(IllegalStateException.class, () -> writer.save(entry));
        assertEquals(Propagation.REQUIRES_NEW, OperationLogWriter.class.getMethod("save", OperationLogEntry.class)
                .getAnnotation(Transactional.class).propagation());
    }
}
