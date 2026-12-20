package com.showticket.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.showticket.dto.AgentOrder;
import com.showticket.dto.AgentRefundCase;
import com.showticket.dto.ShowSummary;
import com.showticket.dto.SpecialRefundTicket;
import com.showticket.entity.RefundDraft;
import com.showticket.entity.Ticket;
import com.showticket.mapper.AgentOrderMapper;
import com.showticket.mapper.RefundCaseMapper;
import com.showticket.mapper.RefundDraftMapper;
import com.showticket.service.impl.PermissionService;
import com.showticket.ticket.TicketService;
import org.springframework.context.annotation.Bean;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 只把 fixtures.json 中本人的订单和工单交给工具，所有写操作留在内存。 */
class AgentFixtures {

    static final long USER = 7L;

    record Order(String orderId, String ticketId, long showId, String createdAt, String paidAt,
                 long paidFen, int orderStatus, Ticket.Status ticketStatus) {}

    private final AgentCatalog catalog;
    private final List<Order> orders;
    private final List<AgentRefundCase> cases;
    private final AtomicLong draftId = new AtomicLong();

    AgentFixtures(AgentCatalog catalog, ObjectMapper json) throws IOException {
        this.catalog = catalog;
        var data = json.readTree(EvaluationFiles.read("fixtures.json"));
        orders = Arrays.stream(json.treeToValue(data.get("orders"), Order[].class))
                .sorted(Comparator.comparing(Order::createdAt).reversed()).toList();
        cases = Arrays.asList(json.treeToValue(data.get("refundCases"), AgentRefundCase[].class));
        for (AgentRefundCase item : cases) {
            Order order = ticket(Long.valueOf(item.getTicketId()));
            item.setTitle(catalog.show(order.showId()).getTitle());
        }
    }

    @Bean
    PermissionService permissionService() {
        PermissionService permissions = mock(PermissionService.class);
        when(permissions.findCodes(USER)).thenReturn(Set.of("order:read", "ticket:read", "order:buy"));
        return permissions;
    }

    @Bean
    AgentOrderMapper orderMapper() {
        AgentOrderMapper mapper = mock(AgentOrderMapper.class);
        when(mapper.findOwned(eq(USER), any(), any(), anyBoolean(), anyLong())).thenAnswer(call -> {
            Long id = call.getArgument(1);
            String title = call.getArgument(2);
            boolean includeTicket = call.getArgument(3);
            long offset = call.getArgument(4);
            return orders.stream()
                    .filter(o -> id == null || o.orderId().equals(id.toString()))
                    .filter(o -> title == null || catalog.show(o.showId()).getTitle().contains(title))
                    .skip(offset).limit(6).map(o -> toOrder(o, includeTicket)).toList();
        });
        return mapper;
    }

    private AgentOrder toOrder(Order order, boolean includeTicket) {
        ShowSummary show = catalog.show(order.showId());
        AgentOrder row = new AgentOrder();
        row.setOrderId(order.orderId());
        row.setShowId(show.getId().toString());
        row.setTitle(show.getTitle());
        row.setStartTime(show.getStartTime().toString().replace('T', ' '));
        row.setCreatedAt(order.createdAt());
        row.setPaidAt(order.paidAt());
        row.setPaidYuan(BigDecimal.valueOf(order.paidFen(), 2));
        row.setOrderStatus(order.orderStatus() == 2 ? "已支付" : "未支付");
        if (includeTicket) {
            row.setTicketId(order.ticketId());
            row.setTicketStatus(switch (order.ticketStatus()) {
                case UNUSED -> "未核销";
                case USED -> "已核销";
                case CANCELLED -> "已退票";
            });
        }
        return row;
    }

    private Order ticket(Long id) {
        return orders.stream().filter(o -> o.ticketId().equals(id.toString())).findFirst().orElse(null);
    }

    @Bean
    TicketService ticketService() {
        TicketService service = mock(TicketService.class);
        when(service.calculateRefund(eq(USER), anyLong())).thenAnswer(call -> {
            Order order = ticket(call.getArgument(1));
            return order == null ? null : catalog.quote(order.showId(), order.paidFen());
        });
        return service;
    }

    @Bean
    RefundCaseMapper refundCaseMapper() {
        RefundCaseMapper mapper = mock(RefundCaseMapper.class);
        when(mapper.findOwnedCases(eq(USER), any(), any())).thenAnswer(call -> {
            Long caseId = call.getArgument(1);
            Long ticketId = call.getArgument(2);
            return cases.stream()
                    .filter(c -> caseId == null || c.getCaseId().equals(caseId.toString()))
                    .filter(c -> ticketId == null || c.getTicketId().equals(ticketId.toString()))
                    .limit(5).toList();
        });
        when(mapper.findOwnedTicket(eq(USER), anyLong())).thenAnswer(call -> {
            Order order = ticket(call.getArgument(1));
            if (order == null) return null;
            ShowSummary show = catalog.show(order.showId());
            SpecialRefundTicket ticket = new SpecialRefundTicket();
            ticket.setTicketStatus(order.ticketStatus());
            ticket.setOrderStatus(order.orderStatus());
            ticket.setPayAmount(order.paidFen());
            ticket.setTitle(show.getTitle());
            ticket.setStartTime(show.getStartTime());
            ticket.setFinishTime(show.getFinishTime());
            ticket.setSpecialRules(show.getSpecialRules());
            cases.stream().filter(c -> order.ticketId().equals(c.getTicketId()) && "PENDING".equals(c.getStatus()))
                    .findFirst().ifPresent(c -> ticket.setPendingCaseId(Long.valueOf(c.getCaseId())));
            return ticket;
        });
        return mapper;
    }

    void resetDrafts() {
        draftId.set(0);
    }

    @Bean
    RefundDraftMapper drafts() {
        RefundDraftMapper mapper = mock(RefundDraftMapper.class);
        when(mapper.insert(any(RefundDraft.class))).thenAnswer(call -> {
            RefundDraft draft = call.getArgument(0);
            draft.setId(draftId.incrementAndGet());
            return 1;
        });
        return mapper;
    }
}
