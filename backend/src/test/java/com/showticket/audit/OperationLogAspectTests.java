package com.showticket.audit;

import com.showticket.dto.Result;
import com.showticket.dto.UserDTO;
import com.showticket.entity.OperationLogEntry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@SpringJUnitConfig(OperationLogAspectTests.Config.class)
class OperationLogAspectTests {
    @Autowired private StaffOperations service;
    @Autowired private OperationLogWriter writer;
    @Autowired private PlatformTransactionManager transactions;

    @BeforeEach
    void setUp() {
        reset(writer);
        UserDTO user = new UserDTO();
        user.setId(17L);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                user, null, List.of(new SimpleGrantedAuthority("ticket:verify"))));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/private/full-ticket-value");
        request.setQueryString("code=full-ticket-value");
        request.addHeader("authorization", "Bearer sensitive-jwt");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/private/{id}");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void capturesSafeContextAndBusinessResult() {
        assertTrue(service.complete(24L).getSuccess());
        OperationLogEntry log = writtenEntry();
        assertEquals(17L, log.getUserId());
        assertEquals(24L, log.getTargetId());
        assertEquals("/private/{id}", log.getPath());
        assertEquals("POST", log.getMethod());
        assertTrue(log.getSuccess());
        assertNull(log.getReason());
        assertFalse(log.toString().contains("sensitive-jwt"));
        assertFalse(log.toString().contains("full-ticket-value"));
    }

    @Test
    void returnedFailureUsesOnlyAllowlistedReason() {
        assertFalse(service.reject("票券已使用").getSuccess());
        assertFalse(service.reject("密码 secret").getSuccess());
        ArgumentCaptor<OperationLogEntry> captured = ArgumentCaptor.forClass(OperationLogEntry.class);
        verify(writer, times(2)).save(captured.capture());
        assertEquals(List.of("票券已使用", "业务返回失败"),
                captured.getAllValues().stream().map(OperationLogEntry::getReason).toList());
        assertTrue(captured.getAllValues().stream().noneMatch(OperationLogEntry::getSuccess));
    }

    @Test
    void exceptionsKeepBusinessThrowableAndLogOnlyItsType() {
        IllegalStateException error = new IllegalStateException("票券凭证");
        assertSame(error, assertThrows(IllegalStateException.class, () -> service.abort(error)));
        OperationLogEntry log = writtenEntry();
        assertFalse(log.getSuccess());
        assertEquals("IllegalStateException", log.getReason());
    }

    @Test
    void commitProducesSuccessAndRollbackOnlyProducesFailure() {
        assertTrue(service.commit().getSuccess());
        assertTrue(service.rollBack().getSuccess());
        ArgumentCaptor<OperationLogEntry> captured = ArgumentCaptor.forClass(OperationLogEntry.class);
        verify(writer, times(2)).save(captured.capture());
        assertTrue(captured.getAllValues().get(0).getSuccess());
        assertFalse(captured.getAllValues().get(1).getSuccess());
        assertEquals("事务已标记回滚", captured.getAllValues().get(1).getReason());
    }

    @Test
    void ambientTransactionDefersAuditUntilFinalOutcome() {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertTrue(service.complete(24L).getSuccess());
            verifyNoInteractions(writer);
            status.setRollbackOnly();
        });
        OperationLogEntry log = writtenEntry();
        assertFalse(log.getSuccess());
        assertEquals("事务已回滚", log.getReason());
    }

    @Test
    void noAnnotationOrActorMeansNoAudit() {
        assertTrue(service.query().getSuccess());
        SecurityContextHolder.clearContext();
        assertTrue(service.complete(24L).getSuccess());
        verifyNoInteractions(writer);
    }

    @Test
    void saveExceptionDoesNotChangeReturnValue() {
        doThrow(new IllegalStateException("writer unavailable")).when(writer).save(any());
        assertTrue(service.complete(24L).getSuccess());
        assertTrue(service.commit().getSuccess());
    }

    @Test
    void replayHasItsOwnSuccessfulAuditAction() {
        assertTrue(service.replay().getSuccess());
        OperationLogEntry log = writtenEntry();
        assertEquals("verify_retry", log.getAction());
        assertTrue(log.getSuccess());
    }

    private OperationLogEntry writtenEntry() {
        ArgumentCaptor<OperationLogEntry> captured = ArgumentCaptor.forClass(OperationLogEntry.class);
        verify(writer).save(captured.capture());
        return captured.getValue();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    @EnableTransactionManagement(order = 250)
    static class Config {
        @Bean
        OperationLogWriter writer() {
            return mock(OperationLogWriter.class);
        }

        @Bean
        OperationLogAspect aspect(OperationLogWriter writer) {
            return new OperationLogAspect(writer);
        }

        @Bean
        StaffOperations staffOperations() {
            return new StaffOperations();
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return new AbstractPlatformTransactionManager() {
                @Override
                protected Object doGetTransaction() { return new Object(); }
                @Override
                protected void doBegin(Object transaction, TransactionDefinition definition) {}
                @Override
                protected void doCommit(DefaultTransactionStatus status) {}
                @Override
                protected void doRollback(DefaultTransactionStatus status) {}
            };
        }
    }

    static class StaffOperations {
        @OperationLog(module = "ticket", action = "verify", targetArg = 0)
        public Result complete(Long id) { return Result.ok(); }

        @OperationLog(module = "ticket", action = "verify", allowedFailureReasons = "票券已使用")
        public Result reject(String reason) { return Result.fail(reason); }

        @OperationLog(module = "ticket", action = "verify")
        public Result abort(IllegalStateException error) { throw error; }

        @OperationLog(module = "ticket", action = "verify")
        @Transactional
        public Result commit() { return Result.ok(); }

        @OperationLog(module = "ticket", action = "verify")
        @Transactional
        public Result rollBack() {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return Result.ok();
        }

        public Result query() { return Result.ok(); }

        @OperationLog(module = "ticket", action = "verify")
        public Result replay() { return Result.ok((ReplayResult) () -> true); }
    }
}
