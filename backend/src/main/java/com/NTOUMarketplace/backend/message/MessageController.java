package com.NTOUMarketplace.backend.message;

import java.util.List;
import com.NTOUMarketplace.backend.image.ImageUpload;
import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.order.OrderRepository;
import com.NTOUMarketplace.backend.product.ProductService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

// 登入會員只能查看自己參與的對話，寫入請求沿用既有 CSRF 保護
@RestController
@RequestMapping("/api/messages")
public class MessageController {
    private final MessageService messages;
    private final MemberRepository members;
    private final OrderRepository orders;
    private final ProductService products;

    public MessageController(MessageService messages, MemberRepository members,
            OrderRepository orders, ProductService products) {
        this.messages = messages;
        this.members = members;
        this.orders = orders;
        this.products = products;
    }

    public record SendRequest(String clientMessageId, String content, String productId) {}
    public record ReadRequest(List<String> messageIds) {}
    public record ChatContext(long peerId) {}

    // 沿用商品可見性規則，從實際商品取得賣家。
    @GetMapping("/context/product/{productId}")
    public ChatContext productContext(Authentication auth, @PathVariable String productId) {
        long me = memberId(auth);
        return chatContext(me, products.getProductById(productId, me).getSellerId());
    }

    // 只查登入會員參與的訂單，不向第三方揭露訂單或交易對象。
    @GetMapping("/context/order/{orderId}")
    public ChatContext orderContext(Authentication auth, @PathVariable String orderId) {
        long me = memberId(auth);
        var order = orders.findVisibleOrderById(orderId, me).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到訂單。"));
        return chatContext(me, Long.valueOf(me).equals(order.getBuyerId())
            ? order.getSellerId() : order.getBuyerId());
    }

    private ChatContext chatContext(long me, Long peerId) {
        if (peerId == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到聊天對象。");
        }
        return new ChatContext(messages.resolvePeer(me, peerId).id());
    }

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

    @GetMapping("/{id}/images/{imageId}")
    public ResponseEntity<byte[]> image(Authentication auth, @PathVariable String id, @PathVariable String imageId) {
        return messages.image(memberId(auth), id, imageId);
    }

    @PostMapping(value = "/with/{peerId}", consumes = "multipart/form-data")
    public ResponseEntity<MessageView> sendImage(Authentication auth, @PathVariable long peerId,
            @RequestParam String clientMessageId, @RequestParam(defaultValue = "") String content,
            @RequestParam(required = false) String productId, MultipartHttpServletRequest request) {
        long me = memberId(auth);
        var image = ImageUpload.read(ImageUpload.files(request, "image", 1).get(0));
        var result = messages.send(me, peerId, clientMessageId, content, productId, image);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.message());
    }

    @PostMapping(value = "/with/{peerId}", consumes = "application/json")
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
