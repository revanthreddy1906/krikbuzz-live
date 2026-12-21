package com.krikbuzz.live.controller;

import com.krikbuzz.live.dto.ApiDtos.ChatMessageView;
import com.krikbuzz.live.dto.ApiDtos.ChatRequest;
import com.krikbuzz.live.security.AuthContext;
import com.krikbuzz.live.security.AuthUser;
import com.krikbuzz.live.service.ChatService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/matches/{id}/chat")
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    @GetMapping
    public Map<String, List<ChatMessageView>> history(@PathVariable String id) {
        return Map.of("messages", chatService.getRecentMessages(id));
    }

    @PostMapping
    public ResponseEntity<ChatMessageView> send(
            @PathVariable String id,
            @Valid @RequestBody ChatRequest request,
            HttpServletRequest httpRequest
    ) {
        AuthUser user = AuthContext.requireUser(httpRequest);
        ChatMessageView created = chatService.postMessage(id, user, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }
}
