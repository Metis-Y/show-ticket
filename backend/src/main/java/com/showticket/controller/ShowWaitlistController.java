package com.showticket.controller;

import com.showticket.dto.Result;
import org.springframework.security.access.prepost.PreAuthorize;
import com.showticket.service.IWaitlistService;
import org.springframework.web.bind.annotation.*;

import jakarta.annotation.Resource;

/**
 * 候补购票接口。
 *
 * <p>路径用 {@code /show-waitlist}（不在 {@code /show/**} 白名单内），必须登录。</p>
 */
@RestController
@PreAuthorize("hasAuthority('order:buy')")
@RequestMapping("/show-waitlist")
public class ShowWaitlistController {

    @Resource
    private IWaitlistService waitlistService;

    /** 登记候补，返回当前排位 */
    @PostMapping("/{showId}")
    public Result join(@PathVariable("showId") Long showId) {
        return waitlistService.join(showId);
    }

    /** 取消候补 */
    @DeleteMapping("/{showId}")
    public Result cancel(@PathVariable("showId") Long showId) {
        return waitlistService.cancel(showId);
    }

    /** 查我的当前排位（0 表示不在队中） */
    @GetMapping("/position/{showId}")
    public Result position(@PathVariable("showId") Long showId) {
        return waitlistService.position(showId);
    }
}