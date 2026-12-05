package com.showticket.audit;

import com.showticket.dto.Result;
import com.showticket.dto.UserDTO;
import com.showticket.entity.OperationLogEntry;
import com.showticket.utils.UserHolder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.NoTransactionException;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

@Slf4j
@Aspect
@Component
@Order(300)
@RequiredArgsConstructor
public class OperationLogAspect {
    private final OperationLogWriter writer;

    @Around("@annotation(operation)")
    public Object record(ProceedingJoinPoint joinPoint, OperationLog operation) throws Throwable {
        OperationLogEntry entry = capture(joinPoint, operation);
        if (entry == null) {
            return joinPoint.proceed();
        }

        long started = System.nanoTime();
        Object result;
        try {
            result = joinPoint.proceed();
        } catch (Throwable error) {
            finish(entry, started, operation, null, error);
            throw error;
        }
        finish(entry, started, operation, result, null);
        return result;
    }

    private String failureReason(Object result, OperationLog operation) {
        if (result instanceof Result response && !Boolean.TRUE.equals(response.getSuccess())) {
            return Arrays.stream(operation.allowedFailureReasons())
                    .filter(reason -> reason.equals(response.getErrorMsg()))
                    .findFirst().orElse("业务返回失败");
        }
        return Boolean.FALSE.equals(result) ? "业务返回失败" : null;
    }

    private OperationLogEntry capture(ProceedingJoinPoint joinPoint, OperationLog operation) {
        try {
            UserDTO user = UserHolder.getUser();
            if (user == null) {
                return null;
            }
            OperationLogEntry entry = new OperationLogEntry();
            entry.setUserId(user.getId());
            entry.setModule(limit(operation.module(), 64));
            entry.setAction(limit(operation.action(), 64));
            entry.setCreateTime(LocalDateTime.now());
            int index = operation.targetArg();
            Object[] args = joinPoint.getArgs();
            if (index >= 0 && index < args.length) {
                Object target = args[index];
                if (target instanceof Long id) {
                    entry.setTargetId(id);
                } else if (target instanceof Integer id) {
                    entry.setTargetId(id.longValue());
                }
            }
            if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
                var request = attributes.getRequest();
                Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
                if (route != null) {
                    entry.setPath(limit(route.toString(), 255));
                }
                entry.setMethod(limit(request.getMethod(), 16));
            }
            return entry;
        } catch (RuntimeException e) {
            log.warn("采集审计上下文失败，type={}", e.getClass().getSimpleName());
            return null;
        }
    }

    private void finish(OperationLogEntry entry, long started, OperationLog operation, Object result,
                        Throwable error) {
        try {
            String reason = error == null ? failureReason(result, operation) : error.getClass().getSimpleName();
            entry.setDurationMs(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            entry.setSuccess(reason == null);
            entry.setReason(reason == null ? null : limit(reason, 160));
            if (reason == null && result instanceof Result response
                    && response.getData() instanceof ReplayResult replay && replay.replayed()) {
                entry.setAction(limit(operation.action() + "_retry", 64));
            }
            if (!TransactionSynchronizationManager.isActualTransactionActive()) {
                save(entry);
                return;
            }
            if (entry.getSuccess() && isRollbackOnly()) {
                entry.setSuccess(false);
                entry.setReason("事务已标记回滚");
            }
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (entry.getSuccess() && status != STATUS_COMMITTED) {
                        entry.setSuccess(false);
                        entry.setReason(status == STATUS_ROLLED_BACK ? "事务已回滚" : "事务提交状态未知");
                    }
                    save(entry);
                }
            });
        } catch (RuntimeException e) {
            log.warn("提交操作审计日志失败，type={}", e.getClass().getSimpleName());
        }
    }

    private void save(OperationLogEntry entry) {
        try {
            writer.save(entry);
        } catch (RuntimeException e) {
            log.warn("审计日志写入失败，userId={}，action={}，type={}",
                    entry.getUserId(), entry.getAction(), e.getClass().getSimpleName());
        }
    }

    private boolean isRollbackOnly() {
        try {
            return TransactionAspectSupport.currentTransactionStatus().isRollbackOnly();
        } catch (NoTransactionException ignored) {
            // TransactionTemplate 创建的事务通过 afterCompletion 确认最终状态。
            return false;
        }
    }

    private String limit(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
