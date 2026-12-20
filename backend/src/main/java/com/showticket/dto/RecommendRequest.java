package com.showticket.dto;

import lombok.Data;
import org.springframework.ai.tool.annotation.ToolParam;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
public class RecommendRequest {

    @ToolParam(required = false, description = "城市，如上海")
    private String city;

    @ToolParam(required = false, description = "商圈或区域")
    private String area;

    @ToolParam(required = false, description = "已确认的场馆编号")
    private Long venueId;

    @ToolParam(required = false, description = "明确指定的演出分类编号，1演唱会、2话剧歌剧、3音乐节、4展览")
    private Integer type;

    @ToolParam(required = false, description = "开演时间下限，包含，格式yyyy-MM-dd或ISO本地日期时间")
    private String start;

    @ToolParam(required = false, description = "开演时间上限，不含，按天查询时填最后一天的次日")
    private String end;

    @ToolParam(required = false, description = "最低票价，单位元")
    private BigDecimal minPrice;

    @ToolParam(required = false, description = "最高票价，单位元。以退款额为上限时使用本轮试算的refundYuan")
    private BigDecimal maxPrice;

    @ToolParam(required = false, description = "仅填氛围、风格、模糊描述或特殊退票事由。纯条件查询留空")
    private String semanticQuery;

    @ToolParam(required = false, description = "跨场次查找特殊退款条款才填true，事由写入semanticQuery")
    private Boolean searchSpecialRules;

    public ShowQuery toQuery() {
        ShowQuery query = new ShowQuery();
        query.setCity(city);
        query.setArea(area);
        query.setVenueId(venueId);
        query.setType(type);
        query.setStart(parseTime(start));
        query.setEnd(parseTime(end));
        query.setMinPriceFen(toFen(minPrice));
        query.setMaxPriceFen(toFen(maxPrice));
        query.setSaleState(ShowQuery.SaleState.ON_SALE);
        return query;
    }

    private LocalDateTime parseTime(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String value = text.strip();
        if (value.length() == 10) {
            return LocalDate.parse(value).atStartOfDay();
        }
        return LocalDateTime.parse(value.replace(' ', 'T'));
    }

    private Long toFen(BigDecimal price) {
        return price == null ? null : price.movePointRight(2).longValueExact();
    }
}
