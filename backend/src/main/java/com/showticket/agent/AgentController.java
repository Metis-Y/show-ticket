package com.showticket.agent;

import com.showticket.dto.Result;
import com.showticket.service.IAgentChatService;
import com.showticket.utils.UserHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/agent")
public class AgentController {
    private final IAgentChatService chatService;

    public AgentController(IAgentChatService chatService) {
        this.chatService = chatService;
    }

    @GetMapping("/history")
    public Result history() {
        return chatService.history(UserHolder.getUser().getId());
    }

    @DeleteMapping("/history")
    public Result clear() {
        return chatService.clear(UserHolder.getUser().getId());
    }

    public record ChatRequest(String message) {}

    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<Flux<ServerSentEvent<Object>>> chat(@RequestBody ChatRequest request) {
        String message = request.message();
        if (message == null || message.isBlank() || message.length() > 500) {
            return ResponseEntity.badRequest().build();
        }
        // 在请求线程读取登录用户，客户端不能指定其他用户的会话。
        Long userId = UserHolder.getUser().getId();
        Flux<ServerSentEvent<Object>> events = chatService.chat(userId, message.strip())
                .map(event -> ServerSentEvent.builder(event.data()).event(event.name()).build());
        return ResponseEntity.ok().header("X-Accel-Buffering", "no")
                .header("Cache-Control", "no-store, no-transform").body(events);
    }
}
