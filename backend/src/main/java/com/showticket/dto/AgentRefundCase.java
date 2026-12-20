package com.showticket.dto;

import lombok.Data;

@Data
public class AgentRefundCase {

    private String caseId;
    private String ticketId;
    private String title;
    private String status;
    private String createdAt;
}
