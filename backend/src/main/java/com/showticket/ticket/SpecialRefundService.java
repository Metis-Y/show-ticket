package com.showticket.ticket;

import com.showticket.dto.Result;
import com.showticket.dto.SpecialRefundTicket;
import com.showticket.entity.Ticket;
import com.showticket.mapper.RefundCaseMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class SpecialRefundService {

    private final RefundCaseMapper cases;
    private final Clock clock;

    public record Eligibility(boolean allowed, String reason, String ticketId, String title,
                              LocalDateTime finishTime, String specialRules, String pendingCaseId) {}

    /** 只检查能否申请，不判断用户自述是否符合条款，也不创建工单。 */
    public Result checkEligibility(Long userId, Long ticketId) {
        SpecialRefundTicket ticket = cases.findOwnedTicket(userId, ticketId);
        if (ticket == null) {
            return Result.fail("票券不存在");
        }

        String reason = rejectionReason(ticket, LocalDateTime.now(clock));
        Long caseId = ticket.getPendingCaseId();
        return Result.ok(new Eligibility(reason == null, reason, ticketId.toString(), ticket.getTitle(),
                ticket.getFinishTime(), ticket.getSpecialRules(), caseId == null ? null : caseId.toString()));
    }

    private String rejectionReason(SpecialRefundTicket ticket, LocalDateTime now) {
        if (ticket.getTicketStatus() == Ticket.Status.USED) {
            return "票券已核销";
        }
        if (ticket.getTicketStatus() == Ticket.Status.CANCELLED) {
            return "票券已退票";
        }
        if (ticket.getTicketStatus() != Ticket.Status.UNUSED || !Integer.valueOf(2).equals(ticket.getOrderStatus())) {
            return "订单状态不允许申请";
        }
        if (ticket.getPayAmount() == null || ticket.getPayAmount() < 0) {
            return "无法核实订单实付金额";
        }
        if (ticket.getPendingCaseId() != null) {
            return "该票已有待审核工单，请查看申请进度";
        }

        // 特殊申请只看演出结束时间，不受普通退票截止时间和退款档位限制。
        LocalDateTime finish = ticket.getFinishTime();
        if (finish == null || ticket.getStartTime() == null || !finish.isAfter(ticket.getStartTime())) {
            return "演出时间尚未正确配置";
        }
        if (!now.isBefore(finish)) {
            return "演出已结束，不能再申请特殊退款";
        }
        if (!StringUtils.hasText(ticket.getSpecialRules())) {
            return "本场未设置特殊退款条款";
        }
        return null;
    }
}
