package com.showticket.service;

import com.showticket.dto.Result;

public interface IAgentTicketService {

    Result queryShow(String showId, String keyword);

    Result queryMyOrders(Long userId, String orderId, String title, Integer page);

    Result calculateRefund(Long userId, String ticketId);

    Result querySpecialRefundEligibility(Long userId, String ticketId);

    Result submitSpecialRefund(Long userId, String ticketId, String reason);

    Result queryRefundCase(Long userId, String caseId, String ticketId);
}
