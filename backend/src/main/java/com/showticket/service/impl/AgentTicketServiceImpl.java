package com.showticket.service.impl;

import cn.hutool.core.util.StrUtil;
import com.showticket.dto.AgentOrder;
import com.showticket.dto.AgentRefund;
import com.showticket.dto.AgentShow;
import com.showticket.dto.Result;
import com.showticket.dto.ShowSummary;
import com.showticket.mapper.AgentOrderMapper;
import com.showticket.mapper.RefundCaseMapper;
import com.showticket.service.IAgentTicketService;
import com.showticket.service.IShowService;
import com.showticket.ticket.RefundEvaluator;
import com.showticket.ticket.SpecialRefundService;
import com.showticket.ticket.SpecialRefundWorkflow;
import com.showticket.ticket.TicketService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class AgentTicketServiceImpl implements IAgentTicketService {

    private static final int PAGE_SIZE = 5;

    @Resource
    private IShowService showService;
    @Resource
    private AgentOrderMapper orderMapper;
    @Resource
    private TicketService ticketService;
    @Resource
    private PermissionService permissionService;
    @Resource
    private SpecialRefundService specialRefundService;
    @Resource
    private SpecialRefundWorkflow specialRefundWorkflow;
    @Resource
    private RefundCaseMapper refundCaseMapper;

    @Override
    public Result queryShow(String showId, String keyword) {
        Long id = parseId(showId);
        if (StrUtil.isNotBlank(showId) && id == null) {
            return Result.fail("场次编号无效，请核对编号");
        }
        if (id == null && StrUtil.isBlank(keyword)) {
            return Result.fail("请提供演出名称或场次编号");
        }

        // 编号优先，按名称查询时只看尚未开演的场次。
        String name = id == null ? keyword.strip() : null;
        List<ShowSummary> rows = showService.findForAssistant(id, name);
        if (rows.isEmpty()) {
            return Result.fail("没有找到匹配的上架场次，请核对名称或场次编号");
        }

        List<AgentShow> shows = new ArrayList<>();
        for (ShowSummary row : rows) {
            if (shows.size() == PAGE_SIZE) {
                break;
            }
            shows.add(toShow(row));
        }
        return Result.ok(Map.of("shows", shows, "hasMore", rows.size() > PAGE_SIZE));
    }

    private AgentShow toShow(ShowSummary row) {
        AgentShow show = new AgentShow();
        show.setShowId(row.getId().toString());
        show.setTitle(row.getTitle());
        show.setSubTitle(row.getSubTitle());
        show.setVenueId(row.getVenueId().toString());
        show.setVenueName(row.getVenueName());
        show.setAddress(row.getAddress());
        show.setStartTime(time(row.getStartTime()));
        show.setFinishTime(time(row.getFinishTime()));
        show.setSaleStart(time(row.getBeginTime()));
        show.setSaleEnd(time(row.getEndTime()));
        show.setSaleState(row.getSaleState());
        show.setPriceYuan(yuan(row.getPayValue()));
        show.setStock(row.getStock());
        show.setAdmissionRules(row.getRules());
        show.setRefundRules(row.getRefundDescription());
        show.setSpecialRules(row.getSpecialRules());
        return show;
    }

    @Override
    public Result queryMyOrders(Long userId, String orderId, String title, Integer page) {
        if (userId == null) {
            return Result.fail("请先登录");
        }
        Set<String> permissions = permissionService.findCodes(userId);
        if (!permissions.contains("order:read")) {
            return Result.fail("没有订单查询权限");
        }

        Long id = parseId(orderId);
        if (StrUtil.isNotBlank(orderId) && id == null) {
            return Result.fail("订单号无效，请核对订单号");
        }

        int current = page == null || id != null ? 1 : page;
        if (current < 1) {
            return Result.fail("页码必须大于零");
        }
        String name = null;
        if (id == null && StrUtil.isNotBlank(title)) {
            name = title.strip();
        }

        boolean includeTicket = permissions.contains("ticket:read");
        long offset = (current - 1L) * PAGE_SIZE;
        List<AgentOrder> orders = orderMapper.findOwned(userId, id, name, includeTicket, offset);
        if (id != null && orders.isEmpty()) {
            return Result.fail("未找到本人订单，请核对订单号");
        }

        boolean hasMore = orders.size() > PAGE_SIZE;
        if (hasMore) {
            orders = orders.subList(0, PAGE_SIZE);
        }
        return Result.ok(Map.of("orders", orders, "page", current, "hasMore", hasMore,
                "canReadTickets", includeTicket));
    }

    @Override
    public Result calculateRefund(Long userId, String ticketId) {
        if (userId == null) {
            return Result.fail("请先登录");
        }
        if (!hasRefundPermission(userId)) {
            return Result.fail("没有退票试算权限");
        }

        Long id = parseId(ticketId);
        if (id == null) {
            return Result.fail("请先确认电子票编号");
        }
        RefundEvaluator.Decision decision = ticketService.calculateRefund(userId, id);
        if (decision == null) {
            return Result.fail("未找到本人电子票，请核对票券编号");
        }

        AgentRefund refund = new AgentRefund();
        refund.setTicketId(id.toString());
        refund.setAllowed(decision.allowed());
        refund.setReason(decision.reason());
        refund.setPaidYuan(yuan(decision.amountFen()));
        refund.setRefundPercent(decision.refundPercent());
        refund.setRefundYuan(yuan(decision.refundFen()));
        refund.setRefundDeadline(time(decision.refundDeadline()));
        refund.setNextChangeAt(time(decision.nextChangeAt()));
        return Result.ok(refund);
    }

    @Override
    public Result querySpecialRefundEligibility(Long userId, String ticketId) {
        if (userId == null) {
            return Result.fail("请先登录");
        }
        if (!hasRefundPermission(userId)) {
            return Result.fail("没有退票申请权限");
        }
        Long id = parseId(ticketId);
        if (id == null) {
            return Result.fail("请先确认电子票编号");
        }
        return specialRefundService.checkEligibility(userId, id);
    }

    @Override
    public Result submitSpecialRefund(Long userId, String ticketId, String reason) {
        return specialRefundWorkflow.prepare(userId, parseId(ticketId), reason);
    }

    @Override
    public Result queryRefundCase(Long userId, String caseId, String ticketId) {
        if (userId == null) {
            return Result.fail("请先登录");
        }
        if (!hasRefundPermission(userId)) {
            return Result.fail("没有退票工单查询权限");
        }
        Long id = parseId(caseId);
        Long ticket = parseId(ticketId);
        if (StrUtil.isNotBlank(caseId) && id == null) {
            return Result.fail("请核对工单编号");
        }
        if (StrUtil.isNotBlank(ticketId) && ticket == null) {
            return Result.fail("请核对电子票编号");
        }
        return Result.ok(Map.of("cases", refundCaseMapper.findOwnedCases(userId, id, ticket)));
    }

    private boolean hasRefundPermission(Long userId) {
        Set<String> permissions = permissionService.findCodes(userId);
        return permissions.contains("ticket:read") && permissions.contains("order:buy");
    }

    private Long parseId(String value) {
        if (StrUtil.isBlank(value)) {
            return null;
        }
        try {
            long id = Long.parseLong(value.strip());
            return id > 0 ? id : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private BigDecimal yuan(Long fen) {
        return fen == null ? null : BigDecimal.valueOf(fen, 2);
    }

    private String time(LocalDateTime value) {
        return value == null ? null : value.toString().replace('T', ' ');
    }
}
