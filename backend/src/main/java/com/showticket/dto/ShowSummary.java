package com.showticket.dto;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class ShowSummary {
    private Long id;
    private String title;
    private String subTitle;
    private String description;
    private String tags;
    private String rules;
    private Integer type;
    private Long venueId;
    private String venueName;
    private String city;
    private String area;
    private String address;
    private LocalDateTime startTime;
    private LocalDateTime finishTime;
    private LocalDateTime beginTime;
    private LocalDateTime endTime;
    private Long payValue;
    private Long actualValue;
    private Integer stock;
    private ShowQuery.SaleState saleState;
    private boolean refundEnabled;
    private LocalDateTime refundDeadline;
    private boolean withinRefundWindow;
    private String specialRules;
    private String refundDescription;
}
