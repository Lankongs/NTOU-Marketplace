package com.NTOUMarketplace.backend.message;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import com.NTOUMarketplace.backend.image.PrivateImage;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationOperation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Repository;

// 所有查詢都先限制登入會員，不能只憑前端傳入的訊息 ID 存取資料
@Repository
public class MessageQueryRepository {
    private final MongoTemplate mongo;

    public MessageQueryRepository(MongoTemplate mongo) { this.mongo = mongo; }

    void insertImage(PrivateImage image) {
        mongo.insert(image);
    }

    // 訊息已確認屬於目前會員，再檢查圖片指向的原始訊息與傳送者。
    ResponseEntity<byte[]> image(Message message) {
        return PrivateImage.read(mongo, "MESSAGE", message.getId(), message.getSenderId(), message.getImageId());
    }

    public boolean hasConversation(long me, long peer) {
        return mongo.exists(Query.query(pair(me, peer)), Message.class);
    }

    public List<Message> history(long me, long peer, MessageCursor cursor, boolean after, int limit) {
        Criteria criteria = pair(me, peer);
        if (cursor != null) criteria = new Criteria().andOperator(criteria,
            boundary("sentAt", "_id", cursor, after));
        Query query = Query.query(criteria);
        Sort.Direction direction = after ? Sort.Direction.ASC : Sort.Direction.DESC;
        return mongo.find(query.with(Sort.by(direction, "sentAt", "_id")).limit(limit), Message.class);
    }

    public List<Message> unreadMessages(long me, long peer, int limit) {
        Query query = Query.query(Criteria.where("receiverId").is(me).and("senderId").is(peer)
            .and("readAt").is(null));
        return mongo.find(query.with(Sort.by(Sort.Direction.ASC, "sentAt", "_id"))
            .limit(limit), Message.class);
    }

    public List<MessageView.UnreadCount> unreadCounts(long me) {
        var rows = mongo.aggregate(Aggregation.newAggregation(
            Aggregation.match(Criteria.where("receiverId").is(me).and("readAt").is(null)),
            Aggregation.group("senderId").count().as("count"),
            Aggregation.sort(Sort.Direction.ASC, "_id")), Message.class, Document.class);
        return rows.getMappedResults().stream().map(row -> new MessageView.UnreadCount(
            ((Number) row.get("_id")).longValue(), ((Number) row.get("count")).longValue())).toList();
    }

    public record ConversationRow(long peerId, Message lastMessage, long unreadCount) {}

    // 先篩選自己的訊息，再按對方會員分組；商品與訂單不參與分組
    public List<ConversationRow> conversations(long me, MessageCursor cursor, int limit) {
        List<AggregationOperation> stages = new ArrayList<>();
        stages.add(Aggregation.match(new Criteria().orOperator(
            Criteria.where("senderId").is(me), Criteria.where("receiverId").is(me))));
        stages.add(Aggregation.sort(Sort.Direction.DESC, "sentAt", "_id"));
        Document peer = new Document("$cond", List.of(new Document("$eq", List.of("$senderId", me)),
            "$receiverId", "$senderId"));
        Document isUnread = new Document("$and", List.of(new Document("$eq", List.of("$receiverId", me)),
            new Document("$eq", java.util.Arrays.asList(new Document("$ifNull",
                java.util.Arrays.asList("$readAt", null)), null))));
        stages.add(context -> new Document("$group", new Document("_id", peer)
            .append("lastMessage", new Document("$first", "$$ROOT"))
            .append("unreadCount", new Document("$sum", new Document("$cond", List.of(isUnread, 1, 0))))));
        if (cursor != null) stages.add(Aggregation.match(
            boundary("lastMessage.sentAt", "lastMessage._id", cursor, false)));
        stages.add(Aggregation.sort(Sort.Direction.DESC, "lastMessage.sentAt", "lastMessage._id"));
        stages.add(Aggregation.limit(limit));
        return mongo.aggregate(Aggregation.newAggregation(stages), "messages", Document.class)
            .getMappedResults().stream().map(row -> new ConversationRow(
                ((Number) row.get("_id")).longValue(),
                mongo.getConverter().read(Message.class, row.get("lastMessage", Document.class)),
                ((Number) row.get("unreadCount")).longValue())).toList();
    }

    public boolean ownsReceivedMessages(long me, long peer, Collection<String> ids) {
        Query query = Query.query(Criteria.where("_id").in(ids).and("receiverId").is(me)
            .and("senderId").is(peer));
        return mongo.count(query, Message.class) == ids.size();
    }

    // 不以時間範圍整批標記，避免把請求期間新到、尚未顯示的訊息設為已讀
    public void markRead(long me, long peer, Collection<String> ids, Instant now) {
        Query query = Query.query(Criteria.where("_id").in(ids).and("receiverId").is(me)
            .and("senderId").is(peer).and("readAt").is(null));
        mongo.updateMulti(query, Update.update("readAt", now), Message.class);
    }

    private Criteria pair(long me, long peer) {
        return new Criteria().orOperator(
            Criteria.where("senderId").is(me).and("receiverId").is(peer),
            Criteria.where("senderId").is(peer).and("receiverId").is(me));
    }

    private Criteria boundary(String timeField, String idField, MessageCursor cursor, boolean after) {
        return new Criteria().orOperator(
            after ? Criteria.where(timeField).gt(cursor.sentAt()) : Criteria.where(timeField).lt(cursor.sentAt()),
            new Criteria().andOperator(Criteria.where(timeField).is(cursor.sentAt()),
                after ? Criteria.where(idField).gt(cursor.id()) : Criteria.where(idField).lt(cursor.id())));
    }
}
