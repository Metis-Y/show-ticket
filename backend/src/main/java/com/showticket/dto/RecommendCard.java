package com.showticket.dto;

import lombok.Data;

import java.math.BigDecimal;

/** 卡片和模型看到的票务信息都来自最后一次数据库复核。 */
@Data
public class RecommendCard {

    private String showId;
    private String title;
    private String venueId;
    private String venueName;
    private String city;
    private String startTime;
    private BigDecimal priceYuan;
    private Integer stock;
    private String description;
    private String tags;
    private String specialRules;

    public static RecommendCard from(ShowSummary show, boolean special) {
        RecommendCard card = new RecommendCard();
        card.setShowId(show.getId().toString());
        card.setTitle(show.getTitle());
        card.setVenueId(show.getVenueId().toString());
        card.setVenueName(show.getVenueName());
        card.setCity(show.getCity());
        card.setStartTime(show.getStartTime().toString().replace('T', ' '));
        card.setPriceYuan(BigDecimal.valueOf(show.getPayValue(), 2));
        card.setStock(show.getStock());
        if (special) {
            card.setSpecialRules(show.getSpecialRules());
        } else {
            card.setDescription(show.getDescription());
            card.setTags(show.getTags());
        }
        return card;
    }
}
