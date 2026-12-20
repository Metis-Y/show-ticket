package com.showticket.dto;

import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

@Data
public class ShowQuery {
    public enum SaleState { UPCOMING, ON_SALE, SOLD_OUT, STOPPED, ENDED, INCOMPLETE }
    public enum Sort { START_ASC, START_DESC, PRICE_ASC, PRICE_DESC }

    private Long showId;
    private String keyword;
    private String city;
    private String area;
    private Long venueId;
    private Integer type;
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private LocalDateTime start;
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private LocalDateTime end;
    private Long minPriceFen;
    private Long maxPriceFen;
    private SaleState saleState;
    private Boolean refundEnabled;
    private Boolean withinRefundWindow;
    private Sort sort = Sort.START_ASC;
    private Integer current = 1;

    public String validate() {
        if (current == null || current < 1) return "页码必须大于 0";
        if (start != null && end != null && !start.isBefore(end)) return "开始时间必须早于结束时间";
        if ((minPriceFen != null && minPriceFen < 0) || (maxPriceFen != null && maxPriceFen < 0)) {
            return "价格不能为负数";
        }
        if (minPriceFen != null && maxPriceFen != null && minPriceFen > maxPriceFen) return "最低价不能超过最高价";
        if (keyword != null) keyword = keyword.strip();
        if (city != null) city = city.strip();
        if (area != null) area = area.strip();
        return null;
    }
}
