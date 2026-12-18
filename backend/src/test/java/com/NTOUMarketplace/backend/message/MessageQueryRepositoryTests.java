package com.NTOUMarketplace.backend.message;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Set;
import com.NTOUMarketplace.backend.auth.MemberRepository.Member;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.MongoCustomConversions;
import org.springframework.data.mongodb.core.convert.NoOpDbRefResolver;
import org.springframework.data.mongodb.core.index.IndexDefinition;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import com.mongodb.client.result.UpdateResult;

// 用 Mock Template 與真實映射器驗證篩選、更新與儲存型別，不連線 MongoDB
class MessageQueryRepositoryTests {
    @Test
    void historyRestrictsBothDirectionsAndUsesTimeAndIdBoundary() {
        var mongo = mock(MongoTemplate.class);
        var repository = new MessageQueryRepository(mongo);
        Instant time = Instant.parse("2026-12-14T01:00:00Z");
        repository.history(1, 2, new MessageCursor(time, "same-time-id"), true, 51);
        var captured = ArgumentCaptor.forClass(Query.class);
        verify(mongo).find(captured.capture(), eq(Message.class));
        Query query = captured.getValue();
        List<Document> clauses = query.getQueryObject().getList("$and", Document.class);
        List<Document> pair = clauses.get(0).getList("$or", Document.class);
        assertEquals(List.of(new Document("senderId", 1L).append("receiverId", 2L),
            new Document("senderId", 2L).append("receiverId", 1L)), pair);
        assertTrue(clauses.get(1).toString().contains("$gt"));
        assertTrue(clauses.get(1).toString().contains("same-time-id"));
        assertEquals(new Document("sentAt", 1).append("_id", 1), query.getSortObject());
        assertEquals(51, query.getLimit());
        repository.history(1, 2, null, false, 51);
        verify(mongo, times(2)).find(captured.capture(), eq(Message.class));
        assertEquals(new Document("sentAt", -1).append("_id", -1), captured.getValue().getSortObject());
    }

    @Test
    void unreadQueryCannotIncludeSentOrOtherMembersMessages() {
        var mongo = mock(MongoTemplate.class);
        var repository = new MessageQueryRepository(mongo);
        repository.unreadMessages(1, 2, 51);
        var captured = ArgumentCaptor.forClass(Query.class);
        verify(mongo).find(captured.capture(), eq(Message.class));
        assertEquals(new Document("receiverId", 1L).append("senderId", 2L).append("readAt", null),
            captured.getValue().getQueryObject());
        assertEquals(51, captured.getValue().getLimit());
    }

    @Test
    void repeatedReadPreservesTimeAndDoesNotTouchForeignOrNewMessages() {
        var mongo = mock(MongoTemplate.class);
        var repository = new MessageQueryRepository(mongo);
        Instant first = Instant.parse("2026-12-14T01:00:00Z");
        var documents = List.of(
            new Document("_id", "own").append("senderId", 2L).append("receiverId", 1L),
            new Document("_id", "foreign").append("senderId", 2L).append("receiverId", 3L),
            new Document("_id", "new").append("senderId", 2L).append("receiverId", 1L));
        when(mongo.updateMulti(any(Query.class), any(Update.class), eq(Message.class))).thenAnswer(call -> {
            Query query = call.getArgument(0);
            Update update = call.getArgument(1);
            Document criteria = query.getQueryObject();
            assertEquals(4, criteria.size());
            assertTrue(criteria.containsKey("readAt"));
            assertNull(criteria.get("readAt"));
            var ids = (java.util.Collection<?>) criteria.get("_id", Document.class).get("$in");
            long modified = 0;
            for (var document : documents) {
                if (ids.contains(document.getString("_id"))
                        && document.get("senderId").equals(criteria.get("senderId"))
                        && document.get("receiverId").equals(criteria.get("receiverId"))
                        && document.get("readAt") == null) {
                    document.put("readAt", update.getUpdateObject().get("$set", Document.class).get("readAt"));
                    modified++;
                }
            }
            return UpdateResult.acknowledged(modified, modified, null);
        });
        repository.markRead(1, 2, Set.of("own", "foreign"), first);
        repository.markRead(1, 2, Set.of("own"), first.plusSeconds(60));
        assertEquals(first, documents.get(0).get("readAt"));
        assertNull(documents.get(1).get("readAt"));
        assertNull(documents.get(2).get("readAt"));
    }

    @Test
    void ownershipCountIncludesReceiverAndSenderAndEveryId() {
        var mongo = mock(MongoTemplate.class);
        var repository = new MessageQueryRepository(mongo);
        when(mongo.count(any(Query.class), eq(Message.class))).thenReturn(1L);
        assertFalse(repository.ownsReceivedMessages(1, 2, Set.of("one", "missing")));
        var captured = ArgumentCaptor.forClass(Query.class);
        verify(mongo).count(captured.capture(), eq(Message.class));
        assertEquals(1L, captured.getValue().getQueryObject().get("receiverId"));
        assertEquals(2L, captured.getValue().getQueryObject().get("senderId"));
    }

    @Test
    void memberLookupProjectsOnlyIdAndDisplayName() {
        var mongo = mock(MongoTemplate.class);
        when(mongo.find(any(Query.class), eq(Member.class))).thenReturn(List.of(
            new Member(2, null, "會員乙", null, null, null)));
        var peers = new MessageMemberQueryRepository(mongo).findAll(List.of(2L));
        assertEquals(List.of(new MessageView.Peer(2, "會員乙")), peers);
        var captured = ArgumentCaptor.forClass(Query.class);
        verify(mongo).find(captured.capture(), eq(Member.class));
        assertEquals(new Document("_id", 1).append("displayName", 1), captured.getValue().getFieldsObject());
    }

    @Test
    void conversationPipelineFiltersBeforeGroupingAndPaginatesAfterGrouping() {
        var mongo = mock(MongoTemplate.class);
        when(mongo.aggregate(any(Aggregation.class), eq("messages"), eq(Document.class)))
            .thenReturn(new AggregationResults<>(List.of(), new Document()));
        new MessageQueryRepository(mongo).conversations(1, null, 21);
        var captured = ArgumentCaptor.forClass(Aggregation.class);
        verify(mongo).aggregate(captured.capture(), eq("messages"), eq(Document.class));
        var pipeline = captured.getValue().toPipeline(Aggregation.DEFAULT_CONTEXT);
        assertEquals(new Document("$or", List.of(new Document("senderId", 1L),
            new Document("receiverId", 1L))), pipeline.get(0).get("$match"));
        assertTrue(pipeline.get(2).containsKey("$group"));
        assertEquals(21L, ((Number) pipeline.get(4).get("$limit")).longValue());
        assertFalse(pipeline.get(2).toString().contains("productId"));
    }

    @Test
    void indexesOnlyAddThreeNamedNonTtlIndexesToMessages() {
        var mongo = mock(MongoTemplate.class);
        var indexes = mock(IndexOperations.class);
        when(mongo.indexOps(Message.class)).thenReturn(indexes);
        new MessageIndexInitializer(mongo).initialize();
        var captured = ArgumentCaptor.forClass(IndexDefinition.class);
        verify(indexes, times(3)).createIndex(captured.capture());
        assertEquals(3, captured.getAllValues().stream().map(i -> i.getIndexOptions().getString("name"))
            .distinct().count());
        assertTrue(captured.getAllValues().stream().noneMatch(i -> i.getIndexOptions().containsKey("expireAfterSeconds")));
        verifyNoMoreInteractions(indexes);
        verify(mongo).indexOps(Message.class);
        verifyNoMoreInteractions(mongo);
    }

    @Test
    void mapsStringIdLongMembersAndInstantDatesWithFrameworkMetadata() throws Exception {
        var mapping = new MongoMappingContext();
        var conversions = new MongoCustomConversions(List.of());
        mapping.setSimpleTypeHolder(conversions.getSimpleTypeHolder());
        mapping.setInitialEntitySet(Set.of(Message.class));
        mapping.afterPropertiesSet();
        var converter = new MappingMongoConverter(NoOpDbRefResolver.INSTANCE, mapping);
        converter.setCustomConversions(conversions);
        converter.afterPropertiesSet();
        Instant time = Instant.parse("2026-12-14T01:00:00Z");
        String id = "msg:1:12345678-1234-4234-8234-123456789abc";
        var document = new Document();
        converter.write(new Message(id, 1L, 2L, null, "hello", time), document);
        assertEquals(id, document.get("_id"));
        assertInstanceOf(Long.class, document.get("senderId"));
        assertEquals(Date.from(time), document.get("sentAt"));
        assertNull(document.get("readAt"));
        // 沿用現有 Document 的預設型別中繼資料，不為聊天更改全域映射設定
        assertEquals(Message.class.getName(), document.getString("_class"));
        var restored = converter.read(Message.class, document);
        assertEquals(id, restored.getId());
        assertEquals(time, restored.getSentAt());
        assertEquals(2L, restored.getReceiverId());
        var member = converter.read(Member.class, new Document("_id", 2L).append("displayName", "會員乙"));
        assertEquals(2L, member.id());
        assertEquals("會員乙", member.displayName());
        assertNull(member.passwordHash());
        assertNull(member.schoolEmail());
    }

    @Test
    void indexFailureIsNotSwallowedOrFollowedByDestructiveRecovery() {
        var mongo = mock(MongoTemplate.class);
        var indexes = mock(IndexOperations.class);
        when(mongo.indexOps(Message.class)).thenReturn(indexes);
        when(indexes.createIndex(any(IndexDefinition.class))).thenThrow(
            new org.springframework.dao.PermissionDeniedDataAccessException("index denied", null));
        assertThrows(org.springframework.dao.DataAccessException.class,
            () -> new MessageIndexInitializer(mongo).initialize());
        verify(indexes).createIndex(any(IndexDefinition.class));
        verifyNoMoreInteractions(indexes);
    }

    @Test
    void deletedPeerHistoryExistenceCheckStillRestrictsBothParticipants() {
        var mongo = mock(MongoTemplate.class);
        new MessageQueryRepository(mongo).hasConversation(1, 2);
        var captured = ArgumentCaptor.forClass(Query.class);
        verify(mongo).exists(captured.capture(), eq(Message.class));
        assertEquals(new Document("$or", List.of(
            new Document("senderId", 1L).append("receiverId", 2L),
            new Document("senderId", 2L).append("receiverId", 1L))), captured.getValue().getQueryObject());
    }
}
