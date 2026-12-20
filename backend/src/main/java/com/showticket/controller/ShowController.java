package com.showticket.controller;

import com.showticket.dto.Result;
import com.showticket.dto.ShowQuery;
import com.showticket.entity.Show;
import com.showticket.service.IShowService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;

@RestController
@RequestMapping("/show")
@RequiredArgsConstructor
public class ShowController {
    private final IShowService showService;

    @PostMapping
    public Result addShow(@RequestBody Show show) {
        showService.create(show, false);
        return Result.ok(show.getId());
    }

    @PostMapping("/grab")
    public Result addGrabShow(@RequestBody Show show) {
        showService.create(show, true);
        return Result.ok(show.getId());
    }

    @GetMapping("/list/{venueId}")
    public Result queryShowOfVenue(@PathVariable Long venueId) {
        return showService.queryShowOfVenue(venueId);
    }

    @GetMapping("/search")
    public Result search(@ModelAttribute ShowQuery query, BindingResult binding) {
        if (binding.hasErrors()) return Result.fail("搜索参数格式错误，请检查时间、票价、售票状态和排序方式");
        return showService.search(query);
    }

    @GetMapping("/{id}/refund-policy")
    public Result policy(@PathVariable Long id) {
        return showService.refundPolicy(id);
    }

    @GetMapping("/{id}/refund-estimate")
    public Result estimate(@PathVariable Long id, @RequestParam("at")
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime at) {
        return showService.estimate(id, at);
    }
}
