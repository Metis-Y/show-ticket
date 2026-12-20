package com.showticket.ticket;

import com.showticket.dto.RefundRules;
import com.showticket.dto.RefundRules.Tier;
import com.showticket.entity.Show;
import com.showticket.entity.Ticket;
import com.showticket.entity.TicketOrder;
import com.showticket.mapper.ShowMapper;
import com.showticket.mapper.TicketMapper;
import com.showticket.mapper.TicketOrderMapper;
import com.showticket.service.IShowStockService;
import com.showticket.service.impl.RefundPolicyService;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import static com.showticket.config.BusinessTime.BEIJING;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TicketRefundRulesTests {
    private final LocalDateTime start = LocalDateTime.of(2026, 12, 20, 20, 0);
    private final Show show = new Show().setId(9L).setPayValue(25000L).setStartTime(start).setFinishTime(start.plusHours(2));
    private final RefundEvaluator evaluator = new RefundEvaluator();
    private final RefundRules rules = new RefundRules(1, 2, null,
            List.of(tier(2, 50), tier(72, 100), tier(24, 80))).validated();

    private static Tier tier(int hours, int percent) {
        return new Tier(hours, BigDecimal.valueOf(percent));
    }

    private RefundRules fixed(int hours) {
        return new RefundRules(1, hours, null, List.of(tier(hours, 80))).validated();
    }

    @Test
    void rejectsMissingOrAmbiguousConfiguration() {
        for (var rule : List.of(new RefundRules(null, null, null, null),
                new RefundRules(1, null, null, List.of(tier(2, 100))),
                new RefundRules(1, 2, null, List.of()),
                new RefundRules(1, 2, null, List.of(tier(3, 100))),
                new RefundRules(1, 2, null, List.of(tier(2, 50), tier(2, 80))),
                new RefundRules(1, 2, null, List.of(tier(2, 90), tier(24, 80))),
                new RefundRules(1, 2, null, List.of(new Tier(2, null))),
                new RefundRules(1, 2, null, List.of(new Tier(2, new BigDecimal("99.991")))),
                new RefundRules(1, 2, null, List.of(tier(2, 0))),
                new RefundRules(1, 2, null, List.of(tier(2, 101))),
                new RefundRules(0, 2, null, null),
                new RefundRules(0, null, null, List.of(tier(2, 80))))) {
            assertThrows(IllegalArgumentException.class, rule::validated, rule.toString());
        }
    }

    @Test
    void cutoffIsExclusiveButTierBoundariesAreInclusive() {
        assertEquals(20000L, evaluator.decide(show, rules, 20000L, start.minusHours(72)).refundFen());
        var at24 = evaluator.decide(show, rules, 20000L, start.minusHours(24));
        assertEquals(16000L, at24.refundFen());
        assertEquals(start.minusHours(24), at24.nextChangeAt());
        assertEquals(10000L, evaluator.decide(show, rules, 20000L, start.minusHours(24).plusSeconds(1)).refundFen());
        assertTrue(evaluator.decide(show, rules, 20000L, start.minusHours(2).minusNanos(1)).allowed());
        assertFalse(evaluator.decide(show, rules, 20000L, start.minusHours(2)).allowed());
    }

    @Test
    void verificationOpeningDoesNotOverrideIndividualDeadline() {
        var at1830 = start.minusMinutes(90);
        assertFalse(evaluator.decide(show, rules, 20000L, at1830).allowed());
        assertEquals(16000L, evaluator.decide(show, fixed(1), 20000L, at1830).refundFen());
        for (int hours : List.of(0, 1, 2, 24)) {
            var at = start.minusHours(hours);
            assertTrue(evaluator.decide(show, fixed(hours), 100L, at.minusSeconds(1)).allowed());
            assertFalse(evaluator.decide(show, fixed(hours), 100L, at).allowed());
        }
    }

    @Test
    void freeAndRoundedToZeroAreDifferentAndMissingAmountNeverUsesShowPrice() {
        var at = start.minusHours(5);
        assertEquals(0L, evaluator.decide(show, rules, 0L, at).refundFen());
        assertEquals(51L, evaluator.decide(show, rules, 101L, at).refundFen());
        var tiny = new RefundRules(1, 0, null, List.of(tier(0, 1))).validated();
        assertEquals("MANUAL_REVIEW", evaluator.decide(show, tiny, 1L, at).reasonCode());
        assertEquals("MISSING_AMOUNT", evaluator.decide(show, rules, null, at).reasonCode());
        assertEquals("INVALID_POLICY", evaluator.decide(show, null, 100L, at).reasonCode());
        assertEquals("INVALID_SCHEDULE", evaluator.decide(new Show(), rules, 100L, at).reasonCode());
        var disabled = new RefundRules(0, null, "可申请人工复核", null).validated();
        assertEquals("NON_REFUNDABLE", evaluator.decide(show, disabled, 100L, at).reasonCode());
    }

    @Test
    @SuppressWarnings("unchecked")
    void confirmationIsBoundToOwnerAndTicketAndExpires() {
        var redis = mock(StringRedisTemplate.class);
        ValueOperations<String,String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        var confirmations = new RefundConfirmations(redis);
        var ticket = new Ticket().setId(4L).setUserId(7L).setShowId(9L).setOrderId(12L);
        var decision = evaluator.decide(show, rules, 20000L, start.minusDays(1));
        var token = confirmations.issue(ticket, decision);
        var key = "show-ticket:refund:confirm:7:4:" + token;
        verify(values).set(key, RefundConfirmations.quote(ticket, decision), java.time.Duration.ofMinutes(5));
        when(values.getAndDelete(key)).thenReturn("quote", (String) null);
        assertNull(confirmations.consume(ticket.setUserId(8L), token));
        assertNull(confirmations.consume(ticket.setUserId(7L).setId(5L), token));
        assertEquals("quote", confirmations.consume(ticket.setId(4L), token));
        assertNull(confirmations.consume(ticket, token));
    }

    @Test
    void staleOrMissingQuoteCannotCancelTicketAndChangedPriceRequiresFreshConsent() {
        var tickets = mock(TicketMapper.class);
        var orders = mock(TicketOrderMapper.class);
        var shows = mock(ShowMapper.class);
        var stock = mock(IShowStockService.class);
        var events = mock(ApplicationEventPublisher.class);
        var policies = mock(RefundPolicyService.class);
        var confirmations = mock(RefundConfirmations.class);
        var now = start.minusHours(24).plusSeconds(1);
        var service = new TicketService(tickets, orders, shows, stock, events, evaluator, policies, confirmations,
                Clock.fixed(now.atZone(BEIJING).toInstant(), BEIJING));
        var ticket = new Ticket().setId(4L).setShowId(9L).setOrderId(12L).setUserId(7L).setStatus(Ticket.Status.UNUSED);
        var order = new TicketOrder().setId(12L).setUserId(7L).setShowId(9L).setStatus(2).setPayAmount(20000L);
        when(tickets.lockOwned(4L, 7L)).thenReturn(ticket);
        when(orders.selectById(12L)).thenReturn(order);
        when(shows.selectById(9L)).thenReturn(show);
        when(policies.resolve(9L)).thenReturn(rules);
        when(confirmations.consume(ticket, "old")).thenReturn(RefundConfirmations.quote(ticket,
                evaluator.decide(show, rules, 20000L, now.minusSeconds(1))));
        when(confirmations.issue(eq(ticket), any())).thenReturn("fresh");
        assertFalse(service.refund(7L, 4L, null).getSuccess());
        assertFalse(service.refund(7L, 4L, "expired").getSuccess());
        var result = service.refund(7L, 4L, "old");
        assertFalse(result.getSuccess());
        var updated = (TicketService.Preview) result.getData();
        assertEquals(10000L, updated.refundFen());
        assertEquals("fresh", updated.confirmationToken());
        verifyNoInteractions(stock, events);
        verify(tickets, never()).transition(any(), any(), any());
        when(confirmations.consume(ticket, "fresh")).thenReturn(RefundConfirmations.quote(ticket,
                evaluator.decide(show, rules, 20000L, now)));
        when(tickets.transition(4L, 9L, Ticket.Status.CANCELLED)).thenReturn(1);
        when(orders.markRefunded(12L, 7L, now, 10000L)).thenReturn(1);
        assertTrue(service.refund(7L, 4L, "fresh").getSuccess());
        verify(stock).releaseForOrder(order);
    }
}
