package com.showticket.ticket;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.showticket.dto.Result;
import com.showticket.dto.RefundRules;
import com.showticket.service.impl.RefundPolicyService;
import com.showticket.ticket.RefundEvaluator.Decision;
import java.time.Clock;
import java.math.BigDecimal;
import com.showticket.entity.Show;
import com.showticket.entity.Ticket;
import com.showticket.entity.TicketOrder;
import com.showticket.mapper.ShowMapper;
import com.showticket.mapper.TicketMapper;
import com.showticket.mapper.TicketOrderMapper;
import com.showticket.service.IShowStockService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class TicketService {
    private final TicketMapper tickets;
    private final TicketOrderMapper orders;
    private final ShowMapper shows;
    private final IShowStockService stock;
    private final ApplicationEventPublisher events;
    private final RefundEvaluator refundEvaluator;
    private final RefundPolicyService policies;
    private final RefundConfirmations confirmations;
    private final Clock clock;

    public record View(String id, String orderId, String showId, String title, String status, String code,
                       LocalDateTime startTime, LocalDateTime finishTime, LocalDateTime verifyFrom,
                       LocalDateTime createdAt, boolean refundable, LocalDateTime refundDeadline,
                       String reasonCode, String reason, Long paidFen, Long refundedFen) {}

    public record Preview(String ticketId, boolean allowed, String reasonCode, String reason, Long paidFen,
                          BigDecimal refundPercent, Long refundFen, LocalDateTime refundDeadline,
                          LocalDateTime nextChangeAt, String confirmationToken, LocalDateTime expiresAt) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public void issue(TicketOrder order, LocalDateTime paidAt) {
        Ticket ticket = new Ticket().setOrderId(order.getId()).setUserId(order.getUserId()).setShowId(order.getShowId())
                .setStatus(Ticket.Status.UNUSED).setCode(UUID.randomUUID().toString()).setCreatedAt(paidAt);
        try {
            requireWrite(tickets.insert(ticket), "出票失败");
        } catch (DataAccessException e) {
            log.error("出票失败，orderId={}，type={}", order.getId(), e.getClass().getSimpleName());
            throw new IllegalStateException("出票失败");
        }
    }

    public List<View> list(Long userId) {
        List<Ticket> owned = tickets.selectList(Wrappers.<Ticket>lambdaQuery().eq(Ticket::getUserId, userId)
                .orderByDesc(Ticket::getCreatedAt, Ticket::getId));
        if (owned.isEmpty()) {
            return List.of();
        }
        List<Long> showIds = owned.stream().map(Ticket::getShowId).distinct().toList();
        Map<Long, Show> schedule = shows.selectBatchIds(showIds).stream()
                .collect(Collectors.toMap(Show::getId, Function.identity()));
        var rules = policies.resolveAll(showIds);
        var purchases = orders.selectBatchIds(owned.stream().map(Ticket::getOrderId).toList()).stream()
                .collect(Collectors.toMap(TicketOrder::getId, Function.identity()));
        LocalDateTime now = LocalDateTime.now(clock);
        return owned.stream().map(ticket -> view(ticket, schedule.get(ticket.getShowId()),
                purchases.get(ticket.getOrderId()), rules.get(ticket.getShowId()), now, false)).toList();
    }

    public Result detail(Long userId, Long ticketId) {
        Ticket ticket = owned(userId, ticketId);
        if (ticket == null) return Result.fail("票券不存在");
        return Result.ok(view(ticket, shows.selectById(ticket.getShowId()), orders.selectById(ticket.getOrderId()),
                policies.resolve(ticket.getShowId()), LocalDateTime.now(clock), true));
    }

    private Ticket owned(Long userId, Long ticketId) {
        return tickets.selectOne(Wrappers.<Ticket>lambdaQuery().eq(Ticket::getId, ticketId)
                .eq(Ticket::getUserId, userId));
    }

    public Result preview(Long userId, Long ticketId) {
        Ticket ticket = owned(userId, ticketId);
        if (ticket == null) return Result.fail("票券不存在");
        LocalDateTime now = LocalDateTime.now(clock);
        Decision decision = currentDecision(ticket, now);
        return Result.ok(previewOf(ticket, decision, now));
    }

    /** 助手咨询只返回试算结果，不签发凭据、不锁票、不执行退款。 */
    public Decision calculateRefund(Long userId, Long ticketId) {
        Ticket ticket = owned(userId, ticketId);
        if (ticket == null) {
            return null;
        }
        return currentDecision(ticket, LocalDateTime.now(clock));
    }

    private Decision currentDecision(Ticket ticket, LocalDateTime now) {
        Show show = shows.selectById(ticket.getShowId());
        TicketOrder order = orders.selectById(ticket.getOrderId());
        RefundRules rules = policies.resolve(ticket.getShowId());
        return decide(ticket, show, order, rules, now);
    }

    private Preview previewOf(Ticket ticket, Decision d, LocalDateTime now) {
        return new Preview(ticket.getId().toString(), d.allowed(), d.reasonCode(), d.reason(), d.amountFen(),
                d.refundPercent(), d.refundFen(), d.refundDeadline(), d.nextChangeAt(),
                d.allowed() ? confirmations.issue(ticket, d) : null,
                d.allowed() ? now.plus(RefundConfirmations.TTL) : null);
    }

    @Transactional
    public Result refund(Long userId, Long ticketId, String token) {
        Ticket ticket = tickets.lockOwned(ticketId, userId);
        if (ticket == null) return Result.fail("票券不存在");
        TicketOrder order = orders.selectById(ticket.getOrderId());
        Show show = shows.selectById(ticket.getShowId());
        RefundRules rules = policies.resolve(ticket.getShowId());
        // 在锁内读取一次性凭据，再取当前时间，防止排队或网络等待期间跨档。
        String expected = confirmations.consume(ticket, token);
        LocalDateTime now = LocalDateTime.now(clock);
        Decision d = decide(ticket, show, order, rules, now);
        if (!d.allowed()) {
            return new Result(false, d.reason(), previewOf(ticket, d, now), null);
        }
        if (token == null || token.isBlank()) return Result.fail("请先预览并确认退款金额");
        if (!RefundConfirmations.quote(ticket, d).equals(expected)) {
            String reason = expected == null ? "确认已失效，请重新确认" : "退款档位或金额已变化，请重新确认";
            return new Result(false, reason, previewOf(ticket, d, now), null);
        }
        if (tickets.transition(ticketId, ticket.getShowId(), Ticket.Status.CANCELLED) != 1) {
            return Result.fail("票券状态已变化，请刷新");
        }
        requireWrite(orders.markRefunded(order.getId(), userId, now, d.refundFen()), "订单退票状态更新失败");
        stock.releaseForOrder(order);
        events.publishEvent(new TicketChanged(ticketId, order.getId(), userId, ticket.getShowId(),
                TicketChanged.Kind.REFUNDED));
        return Result.ok(Map.of("refundFen", d.refundFen(), "refundTime", now));
    }

    private boolean sameOrder(Ticket ticket, TicketOrder order) {
        return order != null && ticket.getUserId().equals(order.getUserId())
                && ticket.getShowId().equals(order.getShowId()) && ticket.getOrderId().equals(order.getId());
    }

    private Decision decide(Ticket ticket, Show show, TicketOrder order, RefundRules rules, LocalDateTime now) {
        Long paid = sameOrder(ticket, order) ? order.getPayAmount() : null;
        LocalDateTime deadline = rules != null && rules.deadlineHours() != null && show != null && show.getStartTime() != null
                ? show.getStartTime().minusHours(rules.deadlineHours()) : null;
        if (ticket.getStatus() == Ticket.Status.CANCELLED) {
            return Decision.denied("REFUNDED", "该票已退票", paid, deadline);
        }
        if (ticket.getStatus() == Ticket.Status.USED) {
            return Decision.denied("USED", "已核销票券不能退票", paid, deadline);
        }
        if (ticket.getStatus() != Ticket.Status.UNUSED || !sameOrder(ticket, order)
                || !Integer.valueOf(2).equals(order.getStatus())) {
            return Decision.denied("INVALID_ORDER", "订单状态不允许退票", paid, deadline);
        }
        return refundEvaluator.decide(show, rules, paid, now);
    }

    private View view(Ticket ticket, Show show, TicketOrder order, RefundRules rules, LocalDateTime now,
                      boolean includeCode) {
        TicketWindow window = TicketWindow.from(show);
        boolean unused = ticket.getStatus() == Ticket.Status.UNUSED;
        boolean expired = unused && window.ended(now);
        Decision d = decide(ticket, show, order, rules, now);
        String credential = includeCode && unused && !expired ? ticket.getCode() : null;
        return new View(ticket.getId().toString(), ticket.getOrderId().toString(), ticket.getShowId().toString(),
                show == null ? null : show.getTitle(), expired ? "EXPIRED" : ticket.getStatus().name(), credential,
                show == null ? null : show.getStartTime(), show == null ? null : show.getFinishTime(),
                window.opensAt(), ticket.getCreatedAt(), d.allowed(), d.refundDeadline(), d.reasonCode(), d.reason(),
                d.amountFen(), sameOrder(ticket, order) ? order.getRefundAmount() : null);
    }

    static void requireWrite(int affected, String message) {
        if (affected != 1) {
            throw new IllegalStateException(message);
        }
    }
}
