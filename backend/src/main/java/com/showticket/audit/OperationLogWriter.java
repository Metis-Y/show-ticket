package com.showticket.audit;

import com.showticket.entity.OperationLogEntry;
import com.showticket.mapper.OperationLogMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class OperationLogWriter {
    private final OperationLogMapper mapper;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void save(OperationLogEntry entry) {
        if (mapper.insert(entry) != 1) {
            throw new IllegalStateException("审计日志未写入");
        }
    }
}
