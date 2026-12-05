package com.showticket.controller;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.showticket.dto.Result;
import com.showticket.entity.OperationLogEntry;
import com.showticket.mapper.OperationLogMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;

@RestController
@RequestMapping("/admin/operation-logs")
@PreAuthorize("hasAuthority('audit:read')")
@RequiredArgsConstructor
public class OperationLogController {
    private static final int PAGE_SIZE = 15;
    private final OperationLogMapper mapper;

    @GetMapping
    public Result list(@RequestParam(defaultValue = "1") int page,
                       @RequestParam(required = false) Long userId,
                       @RequestParam(required = false) String module,
                       @RequestParam(required = false) Boolean success,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
                       LocalDateTime startTime,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
                       LocalDateTime endTime) {
        if (page < 1 || userId != null && userId < 1
                || startTime != null && endTime != null && startTime.isAfter(endTime)) {
            return Result.fail("页码、操作人或时间范围无效");
        }
        String moduleFilter = module == null ? "" : module.strip();
        var query = Wrappers.<OperationLogEntry>lambdaQuery()
                .select(OperationLogEntry::getId, OperationLogEntry::getUserId, OperationLogEntry::getModule,
                        OperationLogEntry::getAction, OperationLogEntry::getTargetId, OperationLogEntry::getSuccess,
                        OperationLogEntry::getDurationMs, OperationLogEntry::getCreateTime)
                .eq(userId != null, OperationLogEntry::getUserId, userId)
                .eq(!moduleFilter.isEmpty(), OperationLogEntry::getModule, moduleFilter)
                .eq(success != null, OperationLogEntry::getSuccess, success)
                .ge(startTime != null, OperationLogEntry::getCreateTime, startTime)
                .le(endTime != null, OperationLogEntry::getCreateTime, endTime)
                .orderByDesc(OperationLogEntry::getCreateTime, OperationLogEntry::getId);
        var result = mapper.selectPage(new Page<>(page, PAGE_SIZE), query);
        return Result.ok(result.getRecords(), result.getTotal());
    }

    @GetMapping("/{id}")
    public Result detail(@PathVariable Long id) {
        OperationLogEntry entry = mapper.selectById(id);
        return entry == null ? Result.fail("操作日志不存在") : Result.ok(entry);
    }
}
