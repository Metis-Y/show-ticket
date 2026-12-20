package com.showticket.ticket;

import com.showticket.audit.OperationLog;
import com.showticket.audit.ReplayResult;
import com.showticket.dto.Result;
import com.showticket.entity.Ticket;
import com.showticket.entity.TicketVerify;
import com.showticket.mapper.ShowMapper;
import com.showticket.mapper.TicketMapper;
import com.showticket.mapper.TicketOrderMapper;
import com.showticket.mapper.TicketVerifyMapper;
import com.showticket.mapper.TicketVerifyMapper.Replay;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.regex.Pattern;

@Slf4j
@Service
public class TicketVerificationService {
    static final String INVALID_REQUEST = "核销请求 ID 无效";
    static final String NOT_FOUND = "票券不存在";
    static final String WRONG_SHOW = "演出场次不匹配";
    static final String NO_SCHEDULE = "演出时间尚未配置";
    static final String TOO_EARLY = "尚未开放核销";
    static final String CLOSED = "核销已截止";
    static final String USED = "票券已核销";
    static final String CANCELLED = "票券已作废";
    static final String ID_CONFLICT = "核销请求 ID 冲突";

    private static final Pattern UUID_V4 = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
    private final TicketMapper tickets;
    private final TicketVerifyMapper verifies;
    private final TicketOrderMapper orders;
    private final ShowMapper shows;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;

    public record Verification(String ticketId, String showId, String staffId, LocalDateTime verifiedAt,
                               boolean replayed) implements ReplayResult {}

    public TicketVerificationService(TicketMapper tickets, TicketVerifyMapper verifies, TicketOrderMapper orders,
                                     ShowMapper shows, ApplicationEventPublisher events, PlatformTransactionManager manager) {
        this.tickets = tickets;
        this.verifies = verifies;
        this.orders = orders;
        this.shows = shows;
        this.events = events;
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @OperationLog(module = "ticket", action = "verify", targetArg = 0, allowedFailureReasons = {
            INVALID_REQUEST, NOT_FOUND, WRONG_SHOW, NO_SCHEDULE, TOO_EARLY, CLOSED, USED, CANCELLED, ID_CONFLICT
    })
    public Result verify(Long showId, Long staffId, String suppliedCode, String suppliedRequestId) {
        String requestId = uuid(suppliedRequestId);
        if (requestId == null || showId == null || showId <= 0) {
            return Result.fail(INVALID_REQUEST);
        }
        String code = uuid(suppliedCode);
        try {
            try {
                return transaction.execute(status -> process(showId, staffId, code, requestId));
            } catch (DuplicateKeyException conflict) {
                // 冲突的写事务已回滚，再读取竞争请求提交的记录。
                Replay existing = transaction.execute(status -> verifies.findReplay(requestId));
                if (existing != null) {
                    return replay(existing, showId, staffId, code);
                }
                throw conflict;
            }
        } catch (DataAccessException e) {
            log.error("核销事务失败，showId={}，staffId={}，type={}", showId, staffId, e.getClass().getSimpleName());
            throw new IllegalStateException("核销事务失败");
        }
    }

    private Result process(Long showId, Long staffId, String code, String requestId) {
        Replay existing = verifies.findReplay(requestId);
        if (existing != null) {
            return replay(existing, showId, staffId, code);
        }
        Ticket ticket = code == null ? null : tickets.lockByCode(code);
        if (ticket == null) {
            return Result.fail(NOT_FOUND);
        }
        if (ticket.getStatus() == Ticket.Status.USED) {
            // 同票的并发请求可能已在等待行锁期间提交。
            existing = verifies.findReplay(requestId);
            if (existing != null) {
                return replay(existing, showId, staffId, code);
            }
        }
        if (!showId.equals(ticket.getShowId())) {
            return Result.fail(WRONG_SHOW);
        }
        if (ticket.getStatus() == Ticket.Status.USED) {
            return Result.fail(USED);
        }
        if (ticket.getStatus() == Ticket.Status.CANCELLED) {
            return Result.fail(CANCELLED);
        }
        TicketWindow window = TicketWindow.from(shows.selectById(showId));
        LocalDateTime now = LocalDateTime.now(com.showticket.config.BusinessTime.BEIJING).truncatedTo(ChronoUnit.MILLIS);
        if (!window.configured()) {
            return Result.fail(NO_SCHEDULE);
        }
        if (window.beforeOpen(now)) {
            return Result.fail(TOO_EARLY);
        }
        if (window.ended(now)) {
            return Result.fail(CLOSED);
        }

        if (tickets.transition(ticket.getId(), showId, Ticket.Status.USED) != 1) {
            existing = verifies.findReplay(requestId);
            return existing != null ? replay(existing, showId, staffId, code) : Result.fail(USED);
        }
        TicketService.requireWrite(verifies.insert(new TicketVerify().setTicketId(ticket.getId())
                .setRequestId(requestId).setStaffId(staffId).setCreatedAt(now)), "核销记录写入失败");
        TicketService.requireWrite(orders.markUsed(ticket.getOrderId(), now), "订单核销状态更新失败");
        events.publishEvent(new TicketChanged(ticket.getId(), ticket.getOrderId(), ticket.getUserId(), showId,
                TicketChanged.Kind.VERIFIED));
        return Result.ok(new Verification(ticket.getId().toString(), showId.toString(), staffId.toString(), now, false));
    }

    private Result replay(Replay existing, Long showId, Long staffId, String code) {
        if (!existing.showId().equals(showId) || !existing.staffId().equals(staffId) || !existing.code().equals(code)) {
            return Result.fail(ID_CONFLICT);
        }
        return Result.ok(new Verification(existing.ticketId().toString(), showId.toString(), staffId.toString(),
                existing.createdAt(), true));
    }

    private String uuid(String value) {
        if (value == null || value.length() != 36) {
            return null;
        }
        String normalized = value.toLowerCase(Locale.ROOT);
        return UUID_V4.matcher(normalized).matches() ? normalized : null;
    }
}
