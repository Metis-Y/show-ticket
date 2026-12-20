package com.showticket.ticket;

import com.showticket.dto.Result;
import com.showticket.entity.Show;
import com.showticket.entity.Ticket;
import com.showticket.entity.TicketVerify;
import com.showticket.mapper.ShowMapper;
import com.showticket.mapper.TicketMapper;
import com.showticket.mapper.TicketOrderMapper;
import com.showticket.mapper.TicketVerifyMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.LocalDateTime;

import static com.showticket.config.BusinessTime.BEIJING;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TicketVerificationTests {
    private static final String CODE = "2b52ddc5-b233-44e0-b997-bfe0c351754b";
    private static final String REQUEST = "2b52ddc5-b233-44e0-b997-bfe0c351754a";
    private final TicketMapper tickets = mock(TicketMapper.class);
    private final TicketVerifyMapper verifies = mock(TicketVerifyMapper.class);
    private final TicketOrderMapper orders = mock(TicketOrderMapper.class);
    private final ShowMapper shows = mock(ShowMapper.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final TicketVerificationService service = new TicketVerificationService(tickets, verifies, orders, shows,
            events, manager);
    private final Ticket ticket = new Ticket().setId(3L).setOrderId(4L).setShowId(9L).setUserId(11L)
            .setStatus(Ticket.Status.UNUSED);

    @BeforeEach
    void setUp() {
        when(manager.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        when(tickets.lockByCode(CODE)).thenReturn(ticket);
        when(shows.selectById(9L)).thenReturn(show(LocalDateTime.now(BEIJING).plusHours(1), LocalDateTime.now(BEIJING).plusHours(3)));
        when(tickets.transition(3L, 9L, Ticket.Status.USED)).thenReturn(1);
        when(verifies.insert(any(TicketVerify.class))).thenReturn(1);
        when(orders.markUsed(eq(4L), any())).thenReturn(1);
    }

    @Test
    void performsOneConditionalWriteAndPublishesOneEventOnSuccess() {
        var result = runVerification();
        assertTrue(result.getSuccess());
        assertFalse(((TicketVerificationService.Verification) result.getData()).replayed());
        verify(tickets).transition(3L, 9L, Ticket.Status.USED);
        verify(verifies).insert(any(TicketVerify.class));
        verify(orders).markUsed(eq(4L), any());
        verify(events).publishEvent(new TicketChanged(3L, 4L, 11L, 9L, TicketChanged.Kind.VERIFIED));
    }

    @Test
    void checksShowTimeAndTicketStatusBeforeWriting() {
        assertEquals("票券不存在", service.verify(9L, 12L, "bad code", REQUEST).getErrorMsg());
        assertEquals("演出场次不匹配", service.verify(8L, 12L, CODE, REQUEST).getErrorMsg());
        when(shows.selectById(9L)).thenReturn(show(LocalDateTime.now(BEIJING).plusHours(3), LocalDateTime.now(BEIJING).plusHours(4)));
        assertEquals("尚未开放核销", runVerification().getErrorMsg());
        when(shows.selectById(9L)).thenReturn(show(LocalDateTime.now(BEIJING).minusHours(3), LocalDateTime.now(BEIJING).minusHours(1)));
        assertEquals("核销已截止", runVerification().getErrorMsg());
        ticket.setStatus(Ticket.Status.CANCELLED);
        assertEquals("票券已作废", runVerification().getErrorMsg());
        ticket.setStatus(Ticket.Status.USED);
        assertEquals("票券已核销", runVerification().getErrorMsg());
        verify(verifies, never()).insert(any(TicketVerify.class));
        verifyNoInteractions(events);
    }

    @Test
    void replayReturnsOriginalResultAndRejectsDifferentActorOrPayload() {
        when(verifies.findReplay(REQUEST)).thenReturn(replay(CODE));
        assertTrue(((TicketVerificationService.Verification) runVerification().getData()).replayed());
        assertEquals("核销请求 ID 冲突", service.verify(9L, 13L, CODE, REQUEST).getErrorMsg());
        assertEquals("核销请求 ID 冲突", service.verify(9L, 12L, REQUEST, REQUEST).getErrorMsg());
        verifyNoInteractions(tickets, events);
    }

    @Test
    void rechecksCommittedRequestAfterWaitingForTheTicket() {
        ticket.setStatus(Ticket.Status.USED);
        when(verifies.findReplay(REQUEST)).thenReturn(null, replay(CODE));
        assertTrue(((TicketVerificationService.Verification) runVerification().getData()).replayed());
        verify(verifies, never()).insert(any(TicketVerify.class));
        verifyNoInteractions(events);
    }

    @Test
    void duplicateRequestRollsBackBeforeReadingTheWinner() {
        when(verifies.findReplay(REQUEST)).thenReturn(null, replay(REQUEST));
        when(verifies.insert(any(TicketVerify.class))).thenThrow(new DuplicateKeyException("duplicate"));
        assertEquals("核销请求 ID 冲突", runVerification().getErrorMsg());
        var order = inOrder(manager, verifies);
        order.verify(verifies).insert(any(TicketVerify.class));
        order.verify(manager).rollback(any());
        order.verify(verifies).findReplay(REQUEST);
        verifyNoInteractions(events);
    }

    @Test
    void failedVerificationInsertRollsBackAndDoesNotPublish() {
        when(verifies.insert(any(TicketVerify.class))).thenReturn(0);
        assertThrows(IllegalStateException.class, this::runVerification);
        verify(manager).rollback(any());
        verifyNoInteractions(orders, events);
    }

    @Test
    void openingIsInclusiveAndClosingIsExclusive() {
        LocalDateTime start = LocalDateTime.of(2026, 12, 5, 19, 0);
        TicketWindow window = TicketWindow.from(show(start, start.plusHours(3)));
        assertTrue(window.beforeOpen(start.minusHours(2).minusNanos(1)));
        assertFalse(window.beforeOpen(start.minusHours(2)));
        assertFalse(window.ended(start.plusHours(3).minusNanos(1)));
        assertTrue(window.ended(start.plusHours(3)));
    }

    private Result runVerification() {
        return service.verify(9L, 12L, CODE, REQUEST);
    }

    private TicketVerifyMapper.Replay replay(String code) {
        return new TicketVerifyMapper.Replay(3L, 9L, 12L, code, LocalDateTime.now(BEIJING));
    }

    private Show show(LocalDateTime start, LocalDateTime finish) {
        return new Show().setStartTime(start).setFinishTime(finish);
    }
}
