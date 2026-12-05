package com.showticket.ticket;

public record TicketChanged(Long ticketId, Long orderId, Long userId, Long showId, Kind kind) {
    public enum Kind { VERIFIED, REFUNDED }
}
