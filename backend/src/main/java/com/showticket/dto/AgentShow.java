package com.showticket.dto;

import lombok.Data;

import java.math.BigDecimal;

@Data
public class AgentShow {

    private String showId;
    private String title;
    private String subTitle;
    private String venueId;
    private String venueName;
    private String address;
    private String startTime;
    private String finishTime;
    private String saleStart;
    private String saleEnd;
    private ShowQuery.SaleState saleState;
    private BigDecimal priceYuan;
    private Integer stock;
    private String admissionRules;
    private String refundRules;
    private String specialRules;
}
