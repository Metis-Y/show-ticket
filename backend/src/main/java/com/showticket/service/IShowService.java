package com.showticket.service;

import com.showticket.dto.Result;
import com.showticket.dto.ShowQuery;
import com.showticket.dto.ShowSummary;
import java.util.List;
import com.showticket.entity.Show;

import java.time.LocalDateTime;

public interface IShowService {
    Result queryShowOfVenue(Long venueId);
    Result search(ShowQuery query);
    List<ShowSummary> findForAssistant(Long showId, String keyword);
    Result refundPolicy(Long showId);
    Result estimate(Long showId, LocalDateTime at);
    void create(Show show, boolean withStock);
    void reviseBeforeSale(Show show);
}
