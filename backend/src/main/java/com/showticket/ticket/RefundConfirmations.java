package com.showticket.ticket;

import com.showticket.entity.Ticket;
import com.showticket.utils.RedisConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;
import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
public class RefundConfirmations {
    static final Duration TTL = Duration.ofMinutes(5);
    private static final Pattern TOKEN = Pattern.compile("[0-9a-f]{32}");
    private final StringRedisTemplate redis;

    String issue(Ticket ticket, RefundEvaluator.Decision decision) {
        String token = UUID.randomUUID().toString().replace("-", "");
        redis.opsForValue().set(key(ticket, token), quote(ticket, decision), TTL);
        return token;
    }

    String consume(Ticket ticket, String token) {
        if (token == null || !TOKEN.matcher(token).matches()) return null;
        return redis.opsForValue().getAndDelete(key(ticket, token));
    }

    private String key(Ticket ticket, String token) {
        return RedisConstants.KEY_PREFIX + "refund:confirm:" + ticket.getUserId() + ":" + ticket.getId() + ":" + token;
    }

    static String quote(Ticket ticket, RefundEvaluator.Decision decision) {
        return ticket.getOrderId() + ":" + ticket.getShowId() + ":" + decision.amountFen() + ":"
                + decision.beforeHours() + ":" + decision.refundPercent().stripTrailingZeros().toPlainString()
                + ":" + decision.refundFen() + ":" + decision.refundDeadline();
    }
}
