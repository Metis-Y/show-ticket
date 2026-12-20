package com.showticket.dto;

import lombok.Data;
import java.math.BigDecimal;

/** 只读助手可以查看的订单字段。编号统一使用字符串，金额单位为元。 */
@Data
public class AgentOrder {

    private String orderId;
    private String showId;
    private String title;
    private String startTime;
    private String orderStatus;
    private String createdAt;
    private String paidAt;
    private BigDecimal paidYuan;
    private BigDecimal refundedYuan;
    private String refundedAt;
    private String ticketId;
    private String ticketStatus;
}
