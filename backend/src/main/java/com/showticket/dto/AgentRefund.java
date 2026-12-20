package com.showticket.dto;

import lombok.Data;

import java.math.BigDecimal;

/** 当前时刻的普通退票试算。没有可提交的确认凭据。 */
@Data
public class AgentRefund {

    private String ticketId;
    private boolean allowed;
    private String reason;
    private BigDecimal paidYuan;
    private BigDecimal refundPercent;
    private BigDecimal refundYuan;
    private String refundDeadline;
    private String nextChangeAt;
}
