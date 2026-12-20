package com.showticket.service;

import com.showticket.agent.VenueAgent;
import com.showticket.dto.Result;
import reactor.core.publisher.Flux;

public interface IAgentChatService {

    Flux<VenueAgent.Event> chat(Long userId, String question);

    Result history(Long userId);

    Result clear(Long userId);
}
