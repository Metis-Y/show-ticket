package com.showticket.controller;

import com.showticket.dto.Result;
import com.showticket.ticket.RefundDraftService;
import com.showticket.ticket.RefundImageService;
import com.showticket.utils.UserHolder;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/support/drafts/{id}")
@PreAuthorize("hasAuthority('ticket:read') and hasAuthority('order:buy')")
@RequiredArgsConstructor
public class RefundDraftController {

    private final RefundDraftService drafts;
    private final RefundImageService images;

    public record Confirmation(String confirmationToken) {}

    @PostMapping("/materials")
    public Result upload(@PathVariable Long id,
                         @RequestParam(value = "images", required = false) List<MultipartFile> files) {
        return images.upload(UserHolder.getUser().getId(), id, files);
    }

    @PostMapping("/preview")
    public Result preview(@PathVariable Long id) {
        return drafts.preview(UserHolder.getUser().getId(), id);
    }

    @PostMapping("/confirm")
    public Result confirm(@PathVariable Long id, @RequestBody(required = false) Confirmation confirmation) {
        String token = confirmation == null ? null : confirmation.confirmationToken();
        return drafts.confirm(UserHolder.getUser().getId(), id, token);
    }

    @PostMapping("/cancel")
    public Result cancel(@PathVariable Long id) {
        return drafts.cancel(UserHolder.getUser().getId(), id);
    }

    @GetMapping("/result")
    public Result result(@PathVariable Long id) {
        return drafts.result(UserHolder.getUser().getId(), id);
    }
}
