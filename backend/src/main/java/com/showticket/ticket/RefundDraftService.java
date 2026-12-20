package com.showticket.ticket;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.showticket.dto.Result;
import com.showticket.entity.RefundCase;
import com.showticket.entity.RefundDraft;
import com.showticket.entity.RefundMaterial;
import com.showticket.entity.Ticket;
import com.showticket.mapper.RefundCaseMapper;
import com.showticket.mapper.RefundMaterialMapper;
import com.showticket.mapper.RefundWorkflowMapper;
import com.showticket.mapper.TicketMapper;
import com.showticket.ticket.SpecialRefundService.Eligibility;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static com.showticket.entity.RefundDraft.Status.*;

@Service
@RequiredArgsConstructor
public class RefundDraftService {

    private final RefundWorkflowMapper drafts;
    private final RefundCaseMapper cases;
    private final RefundMaterialMapper materials;
    private final TicketMapper tickets;
    private final SpecialRefundService refunds;
    private final Clock clock;

    public record Preview(String draftId, String title, String ticketId, String reason, String specialRules,
                          int imageCount, String summary, String confirmationToken, LocalDateTime expiresAt) {}

    // 文件先写到私有目录。拿到草稿锁后再绑定，防止预览后继续追加材料。
    @Transactional
    public Result attach(Long userId, Long id, List<RefundMaterial> images) {
        RefundDraft draft = drafts.lockDraft(id, userId);
        if (draft == null) {
            return Result.fail("申请草稿不存在");
        }
        if (draft.getStatus() != DRAFT) {
            return Result.fail("草稿已锁定，不能继续上传");
        }
        for (RefundMaterial image : images) {
            image.setUserId(userId);
            image.setDraftId(id);
            TicketService.requireWrite(materials.insert(image), "保存材料失败");
        }
        return Result.ok(Map.of("imageCount", drafts.countImages(id, userId)));
    }

    // 用户选择跳过上传时，直接预览。重新预览同一份草稿会替换旧凭据。
    @Transactional
    public Result preview(Long userId, Long id) {
        RefundDraft draft = drafts.lockDraft(id, userId);
        if (draft == null) {
            return Result.fail("申请草稿不存在");
        }
        if (draft.getStatus() != DRAFT && draft.getStatus() != READY) {
            return Result.fail("该申请已经提交或取消");
        }
        Result check = refunds.checkEligibility(userId, draft.getTicketId());
        String error = checkReason(check, draft);
        if (error != null) {
            return Result.fail(error);
        }

        Eligibility info = (Eligibility) check.getData();
        int count = drafts.countImages(id, userId);
        String summary = info.title() + "，用户自述：" + draft.getReason() + "。图片材料 " + count + " 张。";
        DraftConfirmation confirmation = DraftConfirmation.issue(LocalDateTime.now(clock));
        String hash = DraftConfirmation.hash(confirmation.token());
        TicketService.requireWrite(drafts.preview(id, userId, summary, hash, confirmation.expiresAt()), "保存预览失败");
        return Result.ok(new Preview(id.toString(), info.title(), info.ticketId(), draft.getReason(),
                draft.getSpecialRules(), count, summary, confirmation.token(), confirmation.expiresAt()));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Result confirm(Long userId, Long id, String token) {
        // 与普通退票和核销一样先锁票，再锁本人草稿。等待锁结束后重新检查时间和资格。
        Long ticketId = drafts.findTicketId(id, userId);
        if (ticketId == null) {
            return Result.fail("申请草稿不存在");
        }
        Ticket ticket = tickets.lockOwned(ticketId, userId);
        if (ticket == null) {
            return Result.fail("票券不存在");
        }
        RefundDraft draft = drafts.lockDraft(id, userId);
        if (draft == null || !ticketId.equals(draft.getTicketId())) {
            return Result.fail("申请草稿已变化");
        }
        if (draft.getStatus() == SUBMITTED) {
            return result(userId, id);
        }
        if (draft.getStatus() != READY) {
            return Result.fail("请先预览有效的申请草稿");
        }
        if (!DraftConfirmation.valid(token, draft.getConfirmationHash(), draft.getConfirmExpiresAt(),
                LocalDateTime.now(clock))) {
            return Result.fail("确认凭据无效或已过期，请重新预览");
        }
        Result check = refunds.checkEligibility(userId, ticketId);
        String error = checkReason(check, draft);
        if (error != null) {
            return Result.fail(error);
        }

        RefundCase refundCase = new RefundCase();
        refundCase.setUserId(userId);
        refundCase.setTicketId(ticketId);
        refundCase.setDraftId(id);
        refundCase.setStatus("PENDING");
        TicketService.requireWrite(cases.insert(refundCase), "创建工单失败");
        drafts.bindImages(id, userId, refundCase.getId());
        TicketService.requireWrite(drafts.finish(id, userId, SUBMITTED), "提交申请失败");
        return caseResult(refundCase);
    }

    @Transactional
    public Result cancel(Long userId, Long id) {
        RefundDraft draft = drafts.lockDraft(id, userId);
        if (draft == null) {
            return Result.fail("申请草稿不存在");
        }
        if (draft.getStatus() == SUBMITTED) {
            return result(userId, id);
        }
        if (draft.getStatus() != CANCELLED) {
            TicketService.requireWrite(drafts.finish(id, userId, CANCELLED), "取消草稿失败");
        }
        return Result.ok(Map.of("status", "CANCELLED"));
    }

    public Result result(Long userId, Long id) {
        RefundCase refundCase = cases.selectOne(Wrappers.<RefundCase>lambdaQuery()
                .eq(RefundCase::getUserId, userId).eq(RefundCase::getDraftId, id));
        if (refundCase == null) {
            String status = drafts.findStatus(id, userId);
            if (status == null) {
                return Result.fail("申请草稿不存在");
            }
            return Result.ok(Map.of("status", status));
        }
        return caseResult(refundCase);
    }

    private Result caseResult(RefundCase refundCase) {
        return Result.ok(Map.of("caseId", refundCase.getId().toString(), "status", refundCase.getStatus()));
    }

    private String checkReason(Result check, RefundDraft draft) {
        if (!check.getSuccess()) {
            return check.getErrorMsg();
        }
        Eligibility info = (Eligibility) check.getData();
        if (!info.allowed()) {
            return info.reason();
        }
        if (!draft.getSpecialRules().equals(info.specialRules())) {
            return "场次特殊条款已变化，请重新申请";
        }
        return null;
    }
}
