package com.showticket.ticket;

import com.showticket.dto.RefundRules;
import com.showticket.entity.Show;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Service
public class RefundEvaluator {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public record Decision(boolean allowed, String reasonCode, String reason, Long amountFen,
                           BigDecimal refundPercent, Long refundFen, LocalDateTime refundDeadline,
                           LocalDateTime nextChangeAt, Integer beforeHours) {
        static Decision denied(String code, String reason, Long amount, LocalDateTime deadline) {
            return new Decision(false, code, reason, amount, null, null, deadline, null, null);
        }
    }

    /** 购票前传公开售价，已购票只传原订单实付。调用者负责校验订单与票券。 */
    public Decision decide(Show show, RefundRules rules, Long amount, LocalDateTime at) {
        if (!TicketWindow.from(show).configured()) {
            return Decision.denied("INVALID_SCHEDULE", "演出时间尚未配置", amount, null);
        }
        if (rules == null) {
            return Decision.denied("INVALID_POLICY", "退票规则缺失或无效，请联系人工客服", amount, null);
        }
        if (rules.refundEnabled() == 0) {
            return Decision.denied("NON_REFUNDABLE", "该场不支持普通退票", amount, null);
        }
        LocalDateTime start = show.getStartTime();
        LocalDateTime deadline = start.minusHours(rules.deadlineHours());
        if (!at.isBefore(deadline)) {
            return Decision.denied("DEADLINE_PASSED", "已超过退票截止时间", amount, deadline);
        }
        if (amount == null || amount < 0) {
            return Decision.denied("MISSING_AMOUNT", "无法核实金额，请联系人工客服", amount, deadline);
        }
        for (var tier : rules.tiers()) {
            LocalDateTime boundary = start.minusHours(tier.beforeHours());
            if (at.isAfter(boundary)) continue;
            long refund = BigDecimal.valueOf(amount).multiply(tier.refundPercent())
                    .movePointLeft(2).setScale(0, RoundingMode.HALF_UP).longValueExact();
            if (amount > 0 && refund == 0) {
                return Decision.denied("MANUAL_REVIEW", "退款金额不足一分，请联系人工客服", amount, deadline);
            }
            return new Decision(true, "OK", null, amount, tier.refundPercent(), refund, deadline,
                    boundary, tier.beforeHours());
        }
        return Decision.denied("INVALID_POLICY", "未匹配到退款档位，请联系人工客服", amount, deadline);
    }

    public String describe(Show show, RefundRules rules) {
        if (rules == null) return "退票规则缺失或无效，请联系人工客服";
        if (rules.refundEnabled() == 0) return "本场不支持普通退票";
        if (!TicketWindow.from(show).configured()) return "演出时间尚未配置";
        var start = show.getStartTime();
        var text = new StringBuilder(DATE.format(start.minusHours(rules.deadlineHours())) + " 起不可普通退票。");
        if (Long.valueOf(0).equals(show.getPayValue())) return text + "免费票退票后释放名额，实退 0 元。";
        for (var tier : rules.tiers()) {
            boolean last = tier.beforeHours().equals(rules.deadlineHours());
            text.append(last ? (rules.tiers().size() == 1 ? "截止前" : "之后至截止前")
                    : DATE.format(start.minusHours(tier.beforeHours())) + "（含）前")
                    .append("退实付的 ").append(tier.refundPercent().stripTrailingZeros().toPlainString()).append("%。");
        }
        return text.toString();
    }
}
