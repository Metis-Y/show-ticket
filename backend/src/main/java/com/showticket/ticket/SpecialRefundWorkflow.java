package com.showticket.ticket;

import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.checkpoint.config.SaverConfig;
import com.alibaba.cloud.ai.graph.exception.GraphStateException;
import com.showticket.dto.Result;
import com.showticket.entity.RefundDraft;
import com.showticket.mapper.RefundDraftMapper;
import com.showticket.service.impl.PermissionService;
import io.opentelemetry.api.trace.Span;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Map;
import java.util.Set;

import static com.alibaba.cloud.ai.graph.action.AsyncEdgeAction.edge_async;
import static com.alibaba.cloud.ai.graph.action.AsyncNodeActionWithConfig.node_async;

@Service
public class SpecialRefundWorkflow {

    @Resource
    private SpecialRefundService refunds;
    @Resource
    private RefundDraftMapper drafts;
    @Resource
    private PermissionService permissions;

    private CompiledGraph workflow;

    @PostConstruct
    public void buildWorkflow() throws GraphStateException {
        StateGraph graph = new StateGraph();
        graph.addNode("check", node_async((state, config) -> check(state)));
        graph.addNode("draft", node_async((state, config) -> createDraft(state)));
        graph.addEdge(StateGraph.START, "check");
        graph.addConditionalEdges("check", edge_async(state -> state.value("route", "stop")),
                Map.of("stop", StateGraph.END, "continue", "draft"));
        graph.addEdge("draft", StateGraph.END);

        // 等待用户时只保留数据库草稿，下一次申请不复用图状态。
        CompileConfig config = CompileConfig.builder().saverConfig(new SaverConfig()).build();
        workflow = graph.compile(config);
    }

    /** 由助手调用。userId 只能取自登录上下文，确认凭据只通过前端预览接口签发。 */
    public Result prepare(Long userId, Long ticketId, String reason) {
        if (userId == null) {
            return Result.fail("请先登录");
        }
        Set<String> codes = permissions.findCodes(userId);
        if (!codes.contains("ticket:read") || !codes.contains("order:buy")) {
            return Result.fail("没有退票申请权限");
        }
        if (ticketId == null || ticketId <= 0 || !StringUtils.hasText(reason)) {
            return Result.fail("请先确认电子票编号并说明申请理由");
        }
        if (reason.length() > 1000) {
            return Result.fail("申请理由请控制在 1000 字以内");
        }

        Map<String, Object> input = Map.of("userId", userId, "ticketId", ticketId, "reason", reason.strip());
        OverAllState result = workflow.invoke(input, RunnableConfig.builder().build()).orElseThrow();
        String draftId = result.value("draftId", "");
        Span.current().setAttribute("langfuse.observation.metadata.draftCreated", !draftId.isEmpty());
        if (draftId.isEmpty()) {
            return Result.fail(result.value("error", "暂时无法准备申请"));
        }
        return Result.ok(Map.of("draftId", draftId, "nextAction", "CHOOSE_MATERIALS"));
    }

    private Map<String, Object> check(OverAllState state) {
        Result result = refunds.checkEligibility(state.value("userId", 0L), state.value("ticketId", 0L));
        if (!result.getSuccess()) {
            return Map.of("route", "stop", "error", result.getErrorMsg());
        }
        SpecialRefundService.Eligibility info = (SpecialRefundService.Eligibility) result.getData();
        if (!info.allowed()) {
            return Map.of("route", "stop", "error", info.reason());
        }
        return Map.of("route", "continue", "rules", info.specialRules());
    }

    private Map<String, Object> createDraft(OverAllState state) {
        RefundDraft draft = new RefundDraft();
        draft.setUserId(state.value("userId", 0L));
        draft.setTicketId(state.value("ticketId", 0L));
        draft.setReason(state.value("reason", ""));
        draft.setSpecialRules(state.value("rules", ""));
        draft.setStatus(RefundDraft.Status.DRAFT);
        if (drafts.insert(draft) != 1) {
            throw new IllegalStateException("保存申请草稿失败");
        }
        return Map.of("draftId", draft.getId().toString());
    }
}
