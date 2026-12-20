package com.showticket.controller;

import com.showticket.dto.Result;
import com.showticket.ticket.SpecialRefundService;
import com.showticket.ticket.TicketService;
import com.showticket.utils.UserHolder;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/tickets")
@RequiredArgsConstructor
public class TicketController {
    private final TicketService tickets;
    private final SpecialRefundService specialRefunds;

    @GetMapping
    @PreAuthorize("hasAuthority('ticket:read')")
    public Result list() {
        return Result.ok(tickets.list(UserHolder.getUser().getId()));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('ticket:read')")
    public Result detail(@PathVariable Long id) {
        return tickets.detail(UserHolder.getUser().getId(), id);
    }

    public record Confirmation(String confirmationToken) {}

    @GetMapping("/{id}/refund-preview")
    @PreAuthorize("hasAuthority('ticket:read') and hasAuthority('order:buy')")
    public Result preview(@PathVariable Long id) {
        return tickets.preview(UserHolder.getUser().getId(), id);
    }

    @GetMapping("/{id}/special-refund-eligibility")
    @PreAuthorize("hasAuthority('ticket:read') and hasAuthority('order:buy')")
    public Result specialRefundEligibility(@PathVariable Long id) {
        return specialRefunds.checkEligibility(UserHolder.getUser().getId(), id);
    }

    @PostMapping("/{id}/refund")
    @PreAuthorize("hasAuthority('ticket:read') and hasAuthority('order:buy')")
    public Result refund(@PathVariable Long id, @RequestBody(required = false) Confirmation confirmation) {
        return tickets.refund(UserHolder.getUser().getId(), id,
                confirmation == null ? null : confirmation.confirmationToken());
    }
}
