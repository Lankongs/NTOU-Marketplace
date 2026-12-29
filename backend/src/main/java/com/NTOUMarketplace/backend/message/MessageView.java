package com.NTOUMarketplace.backend.message;

import java.time.Instant;
import java.util.List;

// API 專用資料，不直接回傳會員或 MongoDB Document
public record MessageView(String id, Long senderId, Long receiverId, String productId,
        String content, Instant sentAt, Instant readAt, String imageId) {

    public static MessageView from(Message message) {
        return new MessageView(message.getId(), message.getSenderId(), message.getReceiverId(),
            message.getProductId(), message.getContent(), message.getSentAt(), message.getReadAt(), message.getImageId());
    }

    public record Peer(long id, String displayName) {}
    public record Page(Peer peer, List<MessageView> items, String nextCursor,
            String latestCursor, boolean hasMore) {}
    public record Conversation(Peer peer, MessageView lastMessage, long unreadCount) {}
    public record Conversations(List<Conversation> items, String nextCursor, boolean hasMore) {}
    public record UnreadCount(long peerId, long unreadCount) {}
    public record Unread(long totalUnread, List<UnreadCount> conversations,
            List<MessageView> items, boolean hasMore) {}
}
