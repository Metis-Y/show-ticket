package com.showticket.ticket;

import com.showticket.utils.TicketCompensator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@RequiredArgsConstructor
public class TicketChangeListener {
    private final TicketCompensator compensator;
    private final SimpMessagingTemplate messaging;

    public record Notice(String showId, String ticketId) {}

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void changed(TicketChanged event) {
        if (event.kind() == TicketChanged.Kind.REFUNDED) {
            try {
                compensator.releaseRefund(event.orderId(), event.showId(), event.userId());
            } catch (RuntimeException e) {
                log.error("退票已提交，Redis 回补失败，orderId={}，showId={}，userId={}，type={}",
                        event.orderId(), event.showId(), event.userId(), e.getClass().getSimpleName());
            }
        }
        Notice notice = new Notice(event.showId().toString(), event.ticketId().toString());
        try {
            messaging.convertAndSendToUser(event.userId().toString(), "/queue/ticket-status", notice);
        } catch (RuntimeException e) {
            log.warn("票券状态推送失败，ticketId={}，type={}", event.ticketId(), e.getClass().getSimpleName());
        }
        try {
            messaging.convertAndSend("/topic/admission/" + event.showId(), notice.showId());
        } catch (RuntimeException e) {
            log.warn("入场统计推送失败，showId={}，type={}", event.showId(), e.getClass().getSimpleName());
        }
    }
}
