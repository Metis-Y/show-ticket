package com.showticket.dto;

import com.showticket.entity.Ticket;
import lombok.Data;

import java.time.LocalDateTime;

/** 特殊退款资格校验使用的票务信息，不查询核销码。 */
@Data
public class SpecialRefundTicket {

    private Ticket.Status ticketStatus;
    private Integer orderStatus;
    private Long payAmount;
    private String title;
    private LocalDateTime startTime;
    private LocalDateTime finishTime;
    private String specialRules;
    private Long pendingCaseId;
}
