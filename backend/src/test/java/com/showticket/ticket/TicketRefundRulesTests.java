package com.showticket.ticket;

import com.showticket.entity.Show;
import com.showticket.entity.Ticket;
import com.showticket.mapper.ShowMapper;
import com.showticket.mapper.TicketMapper;
import com.showticket.mapper.TicketOrderMapper;
import com.showticket.service.IShowStockService;
import com.showticket.service.StockReleaseOutbox;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class TicketRefundRulesTests {
    private final TicketMapper tickets = mock(TicketMapper.class);
    private final TicketOrderMapper orders = mock(TicketOrderMapper.class);
    private final ShowMapper shows = mock(ShowMapper.class);
    private final IShowStockService stock = mock(IShowStockService.class);
    private final StockReleaseOutbox stockReleaseOutbox = mock(StockReleaseOutbox.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final TicketService service = new TicketService(tickets, orders, shows, stock, stockReleaseOutbox, events);

    @BeforeEach
    void ownedUnusedTicket() {
        when(tickets.lockOwned(4L, 7L)).thenReturn(new Ticket().setId(4L).setShowId(9L)
                .setOrderId(12L).setStatus(Ticket.Status.UNUSED));
    }

    @Test
    void refundRequiresAConfiguredShowWindow() {
        when(shows.selectById(9L)).thenReturn(new Show());
        assertEquals("演出时间尚未配置", service.refund(7L, 4L).getErrorMsg());
        verifyNoInteractions(orders, stock, stockReleaseOutbox, events);
    }

    @Test
    void refundStopsWhenVerificationIsOpen() {
        LocalDateTime now = LocalDateTime.now();
        when(shows.selectById(9L)).thenReturn(new Show().setStartTime(now.plusHours(1)).setFinishTime(now.plusHours(4)));
        assertEquals("退票时间已截止", service.refund(7L, 4L).getErrorMsg());
        verifyNoInteractions(orders, stock, stockReleaseOutbox, events);
    }
}
