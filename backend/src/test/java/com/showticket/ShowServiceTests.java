package com.showticket;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.showticket.dto.RefundRules;
import com.showticket.dto.ShowQuery;
import com.showticket.dto.ShowSummary;
import com.showticket.entity.Show;
import com.showticket.entity.ShowStock;
import com.showticket.mapper.ShowMapper;
import com.showticket.service.IShowStockService;
import com.showticket.service.impl.RefundPolicyService;
import com.showticket.service.impl.ShowServiceImpl;
import com.showticket.ticket.RefundEvaluator;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static com.showticket.config.BusinessTime.BEIJING;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ShowServiceTests {
    private final LocalDateTime now = LocalDateTime.of(2026, 12, 19, 17, 0);
    private final ShowMapper mapper = mock(ShowMapper.class);
    private final IShowStockService stocks = mock(IShowStockService.class);
    private final RefundPolicyService policies = mock(RefundPolicyService.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ShowServiceImpl service = new ShowServiceImpl(mapper, stocks, policies, new RefundEvaluator(), events,
            Clock.fixed(now.atZone(BEIJING).toInstant(), BEIJING));
    private final RefundRules rule = new RefundRules(1, 1, null,
            List.of(new RefundRules.Tier(1, BigDecimal.valueOf(80))));
    private final Show show = new Show().setId(7L).setStatus(1).setPayValue(20000L)
            .setStartTime(now.plusHours(3)).setFinishTime(now.plusHours(5))
            .setBeginTime(now.plusMinutes(20)).setEndTime(now.plusHours(3)).setStock(10);

    @Test
    void bothCreationPathsRequireExplicitRulesBeforeAnyInsert() {
        assertThrows(IllegalArgumentException.class, () -> service.create(show, false));
        assertThrows(IllegalArgumentException.class, () -> service.create(show, true));
        show.setRefundPolicy(rule).setEndTime(show.getStartTime().plusSeconds(1));
        assertThrows(IllegalArgumentException.class, () -> service.create(show, true));
        verifyNoInteractions(mapper, stocks, policies, events);
    }

    @Test
    void reschedulingCannotBypassOriginalSaleOpening() {
        show.setRefundPolicy(rule);
        for (var opening : List.of(now, now.minusSeconds(1))) {
            when(mapper.lockStock(7L)).thenReturn(new ShowStock().setBeginTime(opening));
            assertThrows(IllegalStateException.class, () -> service.reviseBeforeSale(show));
        }
        verify(mapper, never()).updateById(any(Show.class));
        verifyNoInteractions(stocks, policies, events);
    }

    @Test
    void publicEstimateUsesListPriceAndCannotReadDelistedShow() {
        when(mapper.selectById(7L)).thenReturn(show);
        when(policies.resolve(7L)).thenReturn(rule);
        assertFalse(service.estimate(7L, now.minusSeconds(1)).getSuccess());
        var estimate = (ShowServiceImpl.Estimate) service.estimate(7L, now.plusHours(1)).getData();
        assertEquals(16000L, estimate.estimate().refundFen());
        assertTrue(service.refundPolicy(7L).getSuccess());
        show.setStatus(0);
        assertFalse(service.refundPolicy(7L).getSuccess());
        assertFalse(service.estimate(7L, now.plusHours(1)).getSuccess());
    }

    @Test
    void invalidFiltersDoNotLookLikeEmptyResults() {
        var q = new ShowQuery();
        q.setCurrent(0);
        assertFalse(service.search(q).getSuccess());
        q.setCurrent(1);
        q.setStart(now);
        q.setEnd(now);
        assertFalse(service.search(q).getSuccess());
        q.setEnd(now.minusHours(1));
        assertFalse(service.search(q).getSuccess());
        q.setEnd(now.plusDays(1));
        q.setMaxPriceFen(-1L);
        assertFalse(service.search(q).getSuccess());
        q.setMaxPriceFen(300L);
        q.setMinPriceFen(500L);
        assertFalse(service.search(q).getSuccess());
        verifyNoInteractions(mapper);
        q.setMinPriceFen(300L);
        var empty = (Page<?>) service.search(q).getData();
        assertEquals(0, empty.getTotal());
        assertTrue(empty.getRecords().isEmpty());
    }

    @Test
    void venueAndSearchUseSameDeadlineAndExplanation() {
        var row = new ShowSummary();
        row.setId(7L);
        row.setStartTime(show.getStartTime());
        row.setFinishTime(show.getFinishTime());
        row.setRefundDeadline(show.getStartTime().minusHours(1));
        when(mapper.findShows(any(), any(), eq(now))).thenReturn(List.of(row));
        when(policies.resolveAll(List.of(7L))).thenReturn(Map.of(7L, rule));
        service.queryShowOfVenue(2L);
        assertTrue(row.isWithinRefundWindow());
        var text = row.getRefundDescription();
        assertTrue(text.contains("80%"));
        row.setRefundDescription(null);
        service.search(new ShowQuery());
        assertEquals(text, row.getRefundDescription());
    }
}
