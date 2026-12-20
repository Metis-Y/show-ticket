package com.showticket.agent;

import com.alibaba.cloud.ai.graph.agent.tools.ToolContextHelper;
import com.showticket.dto.Result;
import com.showticket.service.IAgentTicketService;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class TicketQueryTools {

    static final String USER_ID = "ticketLoginUserId";
    private final IAgentTicketService service;

    @Tool(description = "按场次编号或演出名称查询票价、余票、时间、场馆、入场须知及退票规则。按名称只查未开演场次。传本人电子票编号时只查特殊退款资格和条款。")
    public Result queryShow(
            @ToolParam(required = false, description = "场次编号，优先使用") String showId,
            @ToolParam(required = false, description = "演出名称或标题片段") String keyword,
            @ToolParam(required = false, description = "查询本人特殊退款资格时单独传电子票编号") String ticketId,
            ToolContext context) {
        if (ticketId != null && !ticketId.isBlank()) {
            return service.querySpecialRefundEligibility(currentUser(context), ticketId);
        }
        return service.queryShow(showId, keyword);
    }

    @Tool(description = "查询本人订单、支付状态及关联电子票。按下单时间倒序，每页五笔。试算前可用订单号或演出名查 ticketId。")
    public Result queryMyOrders(
            @ToolParam(required = false, description = "完整订单号，按原文传字符串") String orderId,
            @ToolParam(required = false, description = "演出名称片段") String title,
            @ToolParam(required = false, description = "页码，从1开始") Integer page,
            ToolContext context) {
        return service.queryMyOrders(currentUser(context), orderId, title, page);
    }

    @Tool(description = "按本人电子票编号、订单实付与当前时间试算普通退票资格、退款金额、比例和原因。仅咨询，不办理退票。")
    public Result calculateRefund(
            @ToolParam(description = "已确认的电子票 ticketId，不能填写订单号或场次编号") String ticketId,
            ToolContext context) {
        return service.calculateRefund(currentUser(context), ticketId);
    }

    @Tool(description = "用户明确申请特殊退款且事由符合本票条款时，准备申请草稿。仅咨询时禁止调用。正式建单须用户在页面确认。")
    public Result submitSpecialRefund(
            @ToolParam(description = "已核对特殊条款的本人电子票编号") String ticketId,
            @ToolParam(description = "用户本人提供的申请理由，不补充推测") String reason,
            ToolContext context) {
        return service.submitSpecialRefund(currentUser(context), ticketId, reason);
    }

    @Tool(description = "查询本人已提交的特殊退款工单进度，不含草稿。未指定编号时返回最近五笔。")
    public Result queryRefundCase(
            @ToolParam(required = false, description = "工单编号") String caseId,
            @ToolParam(required = false, description = "电子票编号") String ticketId,
            ToolContext context) {
        return service.queryRefundCase(currentUser(context), caseId, ticketId);
    }

    // 工具在异步线程执行。用户身份只取自本次请求的服务端元数据。
    private Long currentUser(ToolContext context) {
        return ToolContextHelper.getMetadata(context, USER_ID, Long.class).orElse(null);
    }
}
