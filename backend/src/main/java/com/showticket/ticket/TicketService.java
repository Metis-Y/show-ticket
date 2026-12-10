package com.showticket.ticket;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.showticket.dto.Result;
import com.showticket.entity.Show;
import com.showticket.entity.Ticket;
import com.showticket.entity.TicketOrder;
import com.showticket.mapper.ShowMapper;
import com.showticket.mapper.TicketMapper;
import com.showticket.mapper.TicketOrderMapper;
import com.showticket.service.IShowStockService;
import com.showticket.service.StockReleaseOutbox;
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
    private final StockReleaseOutbox stockReleaseOutbox;
    private final ApplicationEventPublisher events;

    public record View(String id, String orderId, String showId, String title, String status, String code,
                       LocalDateTime startTime, LocalDateTime finishTime, LocalDateTime verifyFrom,
                       LocalDateTime createdAt, boolean refundable) {}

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
        LocalDateTime now = LocalDateTime.now();
        return owned.stream().map(ticket -> view(ticket, schedule.get(ticket.getShowId()), now, false)).toList();
    }

    public Result detail(Long userId, Long ticketId) {
        Ticket ticket = tickets.selectOne(Wrappers.<Ticket>lambdaQuery().eq(Ticket::getId, ticketId)
                .eq(Ticket::getUserId, userId));
        return ticket == null ? Result.fail("票券不存在")
                : Result.ok(view(ticket, shows.selectById(ticket.getShowId()), LocalDateTime.now(), true));
    }

    @Transactional
    public Result refund(Long userId, Long ticketId) {
        Ticket ticket = tickets.lockOwned(ticketId, userId);
        if (ticket == null) {
            return Result.fail("票券不存在");
        }
        if (ticket.getStatus() == Ticket.Status.CANCELLED) {
            return Result.fail("该票已退票");
        }
        if (ticket.getStatus() == Ticket.Status.USED) {
            return Result.fail("已核销票券不能退票");
        }
        TicketWindow window = TicketWindow.from(shows.selectById(ticket.getShowId()));
        LocalDateTime now = LocalDateTime.now();
        if (!window.configured()) {
            return Result.fail("演出时间尚未配置");
        }
        if (!window.beforeOpen(now)) {
            return Result.fail("退票时间已截止");
        }
        TicketOrder order = orders.selectById(ticket.getOrderId());
        if (order == null || !userId.equals(order.getUserId()) || !ticket.getShowId().equals(order.getShowId())
                || order.getStatus() != 2) {
            return Result.fail("订单状态不允许退票");
        }

        if (tickets.transition(ticketId, ticket.getShowId(), Ticket.Status.CANCELLED) != 1) {
            return Result.fail("票券状态已变化，请刷新");
        }
        requireWrite(orders.markRefunded(order.getId(), userId, now), "订单退票状态更新失败");
        if (!stock.update().setSql("stock = stock + 1").eq("show_id", ticket.getShowId())
                .isNotNull("stock").update()) {
            throw new IllegalStateException("数据库库存回补失败");
        }
        stockReleaseOutbox.enqueue(order.getId(), ticket.getShowId(), userId);
        events.publishEvent(new TicketChanged(ticketId, order.getId(), userId, ticket.getShowId(),
                TicketChanged.Kind.REFUNDED));
        return Result.ok();
    }

    private View view(Ticket ticket, Show show, LocalDateTime now, boolean includeCode) {
        TicketWindow window = TicketWindow.from(show);
        boolean unused = ticket.getStatus() == Ticket.Status.UNUSED;
        boolean expired = unused && window.ended(now);
        boolean refundable = unused && window.beforeOpen(now);
        String credential = includeCode && unused && !expired ? ticket.getCode() : null;
        return new View(ticket.getId().toString(), ticket.getOrderId().toString(), ticket.getShowId().toString(),
                show == null ? null : show.getTitle(), expired ? "EXPIRED" : ticket.getStatus().name(), credential,
                show == null ? null : show.getStartTime(), show == null ? null : show.getFinishTime(),
                window.opensAt(), ticket.getCreatedAt(), refundable);
    }

    static void requireWrite(int affected, String message) {
        if (affected != 1) {
            throw new IllegalStateException(message);
        }
    }
}
