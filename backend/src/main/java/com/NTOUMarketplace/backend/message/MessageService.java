package com.NTOUMarketplace.backend.message;

import com.NTOUMarketplace.backend.image.ImageUpload;
import com.NTOUMarketplace.backend.image.PrivateImage;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import com.NTOUMarketplace.backend.product.ProductService;
import com.NTOUMarketplace.backend.notification.NotificationService;
import com.NTOUMarketplace.backend.notification.OrderNotificationStream;
import com.NTOUMarketplace.backend.moderation.TradingGuard;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

// 處理會員間訊息，建立成功後同步通知收件人
@Service
public class MessageService {
    private static final Logger log = LoggerFactory.getLogger(MessageService.class);
    private final MessageRepository messages;
    private final MessageQueryRepository queries;
    private final MessageMemberQueryRepository members;
    private final ProductService products;
    private final NotificationService notifications;
    private final OrderNotificationStream noticeStream;
    private final TransactionTemplate transactions;

    public MessageService(MessageRepository messages, MessageQueryRepository queries,
            MessageMemberQueryRepository members, ProductService products,
            NotificationService notifications, OrderNotificationStream noticeStream,
            @Qualifier("mongoTransactionManager") PlatformTransactionManager transactionManager) {
        this.messages = messages;
        this.queries = queries;
        this.members = members;
        this.products = products;
        this.notifications = notifications;
        this.noticeStream = noticeStream;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    public record SendResult(MessageView message, boolean created) {}

    // 同一會員的同一次傳送使用固定 ID，逾時重試也不會新增第二筆
    public SendResult send(long me, long peerId, String clientMessageId, String content, String productId) {
        return send(me, peerId, clientMessageId, content, productId, null);
    }

    public SendResult send(long me, long peerId, String clientMessageId, String content, String productId,
            ImageUpload image) {
        validatePair(me, peerId);
        if (content == null) content = "";
        if ((content.isBlank() && image == null) || content.length() > 2000) {
            throw badRequest("訊息不可空白，且不可超過 2000 字。");
        }
        String requestId;
        try {
            requestId = UUID.fromString(clientMessageId).toString();
            if (!requestId.equalsIgnoreCase(clientMessageId)) throw new IllegalArgumentException();
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw badRequest("clientMessageId 必須為標準 UUID。");
        }
        String validContent = content.strip();
        String validProduct = productId == null ? null : productId.strip();
        if (validProduct != null && (validProduct.isEmpty() || validProduct.length() > 100)) {
            throw badRequest("商品 ID 格式不正確。");
        }
        String id = "msg:" + me + ":" + requestId;
        // 重試時比對原圖內容，避免同一識別碼被拿來傳送另一張圖片。
        String imageId = image == null ? null : id + ":" + imageDigest(image.data());
        var existing = messages.findById(id);
        // 已成功的重試不再驗證商品現況，避免商品下架後無法確認原傳送結果
        if (existing.isPresent()) return replay(existing.get(), me, peerId, validContent, validProduct, imageId);

        // 既有傳送可確認重試結果，但不能再向已刪除會員新增訊息
        resolvePeer(me, peerId);

        if (validProduct != null) {
            var product = products.getProductById(validProduct, me);
            if (product.getSellerId() == null
                    || (product.getSellerId() != me && product.getSellerId() != peerId)) {
                throw badRequest("關聯商品的賣家必須是對話參與者。");
            }
        }
        Message message = new Message(id, me, peerId, validProduct, validContent,
            Instant.now().truncatedTo(ChronoUnit.MILLIS));
        message.setImageId(imageId);
        try {
            // 訊息、私人圖片和通知一併提交，失敗時一起回滾。
            Message saved = transactions.execute(status -> {
                Message inserted = messages.insert(message);
                if (image != null) {
                    queries.insertImage(new PrivateImage(imageId, "MESSAGE", id, me, image.contentType(), image.data()));
                }
                notifications.notifyChatMessage(peerId, me, inserted.getId());
                return inserted;
            });
            // 提交成功才發送即時事件，避免通知頁讀到尚未提交的資料。
            TradingGuard.afterCommit(() -> broadcastChatSafely(peerId));
            return new SendResult(MessageView.from(saved), true);
        } catch (DuplicateKeyException exception) {
            // 交易回滾後才查原訊息，避免在已中止的交易內繼續查詢。
            Message saved = messages.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "訊息暫時無法儲存，請沿用原識別碼重試。"));
            return replay(saved, me, peerId, validContent, validProduct, imageId);
        }
    }

    // 即時連線失敗不影響已提交的訊息與通知，重連時可重新查詢。
    private void broadcastChatSafely(long recipientId) {
        try {
            noticeStream.chatChanged(recipientId);
        } catch (RuntimeException exception) {
            log.warn("聊天通知即時更新失敗", exception);
        }
    }

    public MessageView.Page history(long me, long peerId, String before, String after, int limit) {
        var peer = historyPeer(me, peerId);
        validateLimit(limit, 100);
        if (before != null && after != null) throw badRequest("before 與 after 不可同時使用。");
        boolean forward = after != null;
        MessageCursor cursor = MessageCursor.parse(forward ? after : before);
        var found = queries.history(me, peerId, cursor, forward, limit + 1);
        boolean more = found.size() > limit;
        var page = new ArrayList<>(found.subList(0, Math.min(limit, found.size())));
        String next = more ? MessageCursor.from(page.get(page.size() - 1)).encode() : null;
        if (!forward) Collections.reverse(page);
        String latest = page.isEmpty() ? after : MessageCursor.from(page.get(page.size() - 1)).encode();
        return new MessageView.Page(peer, page.stream().map(MessageView::from).toList(), next, latest, more);
    }

    public MessageView.Conversations conversations(long me, String cursor, int limit) {
        validateMemberId(me);
        validateLimit(limit, 50);
        var found = queries.conversations(me, MessageCursor.parse(cursor), limit + 1);
        boolean more = found.size() > limit;
        var page = found.subList(0, Math.min(limit, found.size()));
        var peers = members.findAll(page.stream().map(MessageQueryRepository.ConversationRow::peerId).toList())
            .stream().collect(Collectors.toMap(MessageView.Peer::id, Function.identity()));
        var items = page.stream().map(row -> new MessageView.Conversation(
            peers.getOrDefault(row.peerId(), new MessageView.Peer(row.peerId(), "會員已不存在")),
            MessageView.from(row.lastMessage()), row.unreadCount())).toList();
        String next = more ? MessageCursor.from(page.get(page.size() - 1).lastMessage()).encode() : null;
        return new MessageView.Conversations(items, next, more);
    }

    // 未讀統計不受分頁大小限制；指定對方時另取未讀訊息供 Polling 補收
    public MessageView.Unread unread(long me, Long peerId, int limit) {
        validateMemberId(me);
        validateLimit(limit, 100);
        if (peerId != null) historyPeer(me, peerId);
        var counts = queries.unreadCounts(me);
        long total = counts.stream().mapToLong(MessageView.UnreadCount::unreadCount).sum();
        var found = peerId == null ? List.<Message>of() : queries.unreadMessages(me, peerId, limit + 1);
        return new MessageView.Unread(total, counts,
            found.stream().limit(limit).map(MessageView::from).toList(), found.size() > limit);
    }

    public void markRead(long me, long peerId, List<String> messageIds) {
        // 對方刪除帳號不影響收件人的已讀權限，後續仍逐批驗證訊息歸屬
        validatePair(me, peerId);
        if (messageIds == null || messageIds.isEmpty() || messageIds.size() > 100
                || messageIds.stream().anyMatch(id -> id == null || id.isBlank() || id.length() > 100)) {
            throw badRequest("請提供 1 至 100 個有效訊息 ID。");
        }
        var ids = new LinkedHashSet<>(messageIds);
        // 先驗證整批歸屬，再更新自己的收件訊息；他人與不存在的 ID 一律回傳 404
        if (!queries.ownsReceivedMessages(me, peerId, ids)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到訊息。");
        }
        queries.markRead(me, peerId, ids, Instant.now().truncatedTo(ChronoUnit.MILLIS));
    }

    private static String imageDigest(byte[] data) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    // 讀取權限取決於所屬對話，知道圖片識別碼仍須驗證雙方身分。
    public ResponseEntity<byte[]> image(long me, String id, String imageId) {
        var message = messages.findById(id).orElseThrow(PrivateImage::missing);
        if ((!Objects.equals(message.getSenderId(), me) && !Objects.equals(message.getReceiverId(), me))
                || !imageId.equals(message.getImageId())) throw PrivateImage.missing();
        return queries.image(message);
    }

    private SendResult replay(Message saved, long me, long peerId, String content, String productId, String imageId) {
        if (!Objects.equals(saved.getSenderId(), me) || !Objects.equals(saved.getReceiverId(), peerId)
                || !Objects.equals(saved.getImageId(), imageId)
                || !Objects.equals(saved.getContent(), content) || !Objects.equals(saved.getProductId(), productId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "同一傳送識別碼不可用於不同訊息。");
        }
        return new SendResult(MessageView.from(saved), false);
    }

    // 新入口與傳送共用對象驗證，既有歷史則允許查閱已刪除會員的對話。
    MessageView.Peer resolvePeer(long me, long peerId) {
        validatePair(me, peerId);
        return members.find(peerId).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到聊天對象。"));
    }

    private MessageView.Peer historyPeer(long me, long peerId) {
        validatePair(me, peerId);
        return members.find(peerId).orElseGet(() -> {
            // 只有自己真正參與過的對話，才提供已刪除會員的歷史摘要
            if (!queries.hasConversation(me, peerId)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到聊天對象。");
            }
            return new MessageView.Peer(peerId, "會員已不存在");
        });
    }

    private void validatePair(long me, long peerId) {
        validateMemberId(me);
        validateMemberId(peerId);
        if (me == peerId) throw badRequest("不能與自己聊天。");
    }

    private void validateMemberId(long id) {
        if (id <= 0) throw badRequest("會員 ID 必須大於零。");
    }

    private void validateLimit(int limit, int max) {
        if (limit < 1 || limit > max) throw badRequest("limit 必須介於 1 與 " + max + " 之間。");
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
