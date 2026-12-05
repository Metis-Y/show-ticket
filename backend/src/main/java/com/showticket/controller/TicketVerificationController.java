package com.showticket.controller;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.showticket.dto.Result;
import com.showticket.entity.Show;
import com.showticket.mapper.ShowMapper;
import com.showticket.mapper.TicketVerifyMapper;
import com.showticket.ticket.TicketVerificationService;
import com.showticket.utils.UserHolder;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;

@RestController
@RequestMapping("/staff")
@RequiredArgsConstructor
public class TicketVerificationController {
    private static final int PAGE_SIZE = 15;
    private final TicketVerificationService verification;
    private final TicketVerifyMapper records;
    private final ShowMapper shows;

    public record VerifyRequest(Long showId, String code, String requestId) {}
    public record ShowOption(String id, String title, LocalDateTime startTime, LocalDateTime finishTime) {}
    public record Stats(long sold, long used, long pending, BigDecimal rate) {}

    @PostMapping("/ticket-verifications")
    @PreAuthorize("hasAuthority('ticket:verify')")
    public Result verify(@RequestBody VerifyRequest request) {
        return verification.verify(request.showId(), UserHolder.getUser().getId(), request.code(), request.requestId());
    }

    @GetMapping("/shows")
    @PreAuthorize("hasAuthority('ticket:verification:read')")
    public Result shows() {
        return Result.ok(shows.selectList(Wrappers.<Show>lambdaQuery().select(Show::getId, Show::getTitle,
                        Show::getStartTime, Show::getFinishTime).orderByDesc(Show::getStartTime, Show::getId))
                .stream().map(show -> new ShowOption(show.getId().toString(), show.getTitle(),
                        show.getStartTime(), show.getFinishTime())).toList());
    }

    @GetMapping("/shows/{id}/admission")
    @PreAuthorize("hasAuthority('ticket:verification:read')")
    public Result admission(@PathVariable Long id) {
        if (!shows.exists(Wrappers.<Show>lambdaQuery().eq(Show::getId, id))) {
            return Result.fail("演出不存在");
        }
        var counts = records.countAdmission(id);
        BigDecimal rate = counts.sold() == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(counts.used())
                .multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(counts.sold()), 2, RoundingMode.HALF_UP);
        return Result.ok(new Stats(counts.sold(), counts.used(), counts.sold() - counts.used(), rate));
    }

    @GetMapping("/shows/{id}/verifications")
    @PreAuthorize("hasAuthority('ticket:verification:read')")
    public Result records(@PathVariable Long id, @RequestParam(defaultValue = "1") int page) {
        if (page < 1) {
            return Result.fail("页码无效");
        }
        var pagination = new Page<TicketVerifyMapper.Entry>(page, PAGE_SIZE);
        return Result.ok(records.findPage(pagination, id), pagination.getTotal());
    }
}
