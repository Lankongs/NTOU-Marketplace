package com.NTOUMarketplace.backend.message;

import java.util.List;
import com.NTOUMarketplace.backend.auth.MemberRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

// 登入會員只能查看自己參與的對話，寫入請求沿用既有 CSRF 保護
@RestController
@RequestMapping("/api/messages")
public class MessageController {
    private final MessageService messages;
    private final MemberRepository members;

    public MessageController(MessageService messages, MemberRepository members) {
        this.messages = messages;
        this.members = members;
    }

    public record SendRequest(String clientMessageId, String content, String productId) {}
    public record ReadRequest(List<String> messageIds) {}

    @GetMapping("/conversations")
    public MessageView.Conversations conversations(Authentication auth,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit) {
        return messages.conversations(memberId(auth), cursor, limit);
    }

    @GetMapping("/with/{peerId}")
    public MessageView.Page history(Authentication auth, @PathVariable long peerId,
            @RequestParam(required = false) String before, @RequestParam(required = false) String after,
            @RequestParam(defaultValue = "50") int limit) {
        return messages.history(memberId(auth), peerId, before, after, limit);
    }

    @PostMapping("/with/{peerId}")
    public ResponseEntity<MessageView> send(Authentication auth, @PathVariable long peerId,
            @RequestBody SendRequest body) {
        var result = messages.send(memberId(auth), peerId, body.clientMessageId(), body.content(), body.productId());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.message());
    }

    @GetMapping("/unread")
    public MessageView.Unread unread(Authentication auth, @RequestParam(required = false) Long peerId,
            @RequestParam(defaultValue = "50") int limit) {
        return messages.unread(memberId(auth), peerId, limit);
    }

    @PatchMapping("/with/{peerId}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void read(Authentication auth, @PathVariable long peerId, @RequestBody ReadRequest body) {
        messages.markRead(memberId(auth), peerId, body.messageIds());
    }

    // 不接受前端指定 senderId，以 Session 帳號重新確認真正的會員 ID
    private long memberId(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "請先登入。");
        }
        return members.find(auth.getName()).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.UNAUTHORIZED, "會員已不存在，請重新登入。")).id();
    }
}
