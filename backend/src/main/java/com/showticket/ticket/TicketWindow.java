package com.showticket.ticket;

import com.showticket.entity.Show;

import java.time.LocalDateTime;

record TicketWindow(LocalDateTime opensAt, LocalDateTime endsAt) {
    static TicketWindow from(Show show) {
        if (show == null || show.getStartTime() == null || show.getFinishTime() == null
                || !show.getFinishTime().isAfter(show.getStartTime())) {
            return new TicketWindow(null, null);
        }
        return new TicketWindow(show.getStartTime().minusHours(2), show.getFinishTime());
    }

    boolean configured() {
        return opensAt != null;
    }

    boolean beforeOpen(LocalDateTime time) {
        return configured() && time.isBefore(opensAt);
    }

    boolean ended(LocalDateTime time) {
        return configured() && !time.isBefore(endsAt);
    }
}
