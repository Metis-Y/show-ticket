package com.showticket.service;

import com.showticket.dto.RecommendRequest;
import com.showticket.dto.Result;

public interface IRecommendationService {

    Result recommend(RecommendRequest request);
}
