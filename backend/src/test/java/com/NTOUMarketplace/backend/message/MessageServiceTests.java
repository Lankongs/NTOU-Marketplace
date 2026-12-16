package com.NTOUMarketplace.backend.message;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import com.NTOUMarketplace.backend.product.Product;
import com.NTOUMarketplace.backend.product.ProductService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.server.ResponseStatusException;

// 只使用 Mock，不啟動 Spring Boot 或連線開發資料庫
class MessageServiceTests {
    private static final String UUID = "12345678-1234-4234-8234-123456789abc";
    private static final String ID = "msg:1:" + UUID;
    private MessageRepository messages;
    private MessageQueryRepository queries;
    private MessageMemberQueryRepository members;
    private ProductService products;
    private MessageService service;

    @BeforeEach
    void setUp() {
        messages = mock(MessageRepository.class);
        queries = mock(MessageQueryRepository.class);
        members = mock(MessageMemberQueryRepository.class);
        products = mock(ProductService.class);
        service = new MessageService(messages, queries, members, products);
        when(members.find(2L)).thenReturn(Optional.of(new MessageView.Peer(2L, "會員乙")));
        when(messages.insert(any(Message.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void sendsTextWithServerTimeAndOnlySevenModelFields() {
        Instant before = Instant.now().minusMillis(1);
        var result = service.send(1, 2, UUID, " 你好 ", null);
        assertTrue(result.created());
        assertEquals(ID, result.message().id());
        assertEquals(1L, result.message().senderId());
        assertEquals(2L, result.message().receiverId());
        assertEquals("你好", result.message().content());
        assertNull(result.message().readAt());
        assertFalse(result.message().sentAt().isBefore(before));
        assertFalse(result.message().sentAt().isAfter(Instant.now()));
        assertEquals(7, Message.class.getDeclaredFields().length);
        verifyNoInteractions(products);
    }

    @Test
    void retriesReturnOriginalAndDifferentPayloadConflicts() {
        Message original = message(ID, "你好", Instant.parse("2026-12-14T01:00:00Z"));
        when(messages.findById(ID)).thenReturn(Optional.of(original));
        assertFalse(service.send(1, 2, UUID, "你好", null).created());
        assertEquals(original.getSentAt(), service.send(1, 2, UUID, "你好", null).message().sentAt());
        assertStatus(409, () -> service.send(1, 2, UUID, "不同內容", null));
        verify(messages, never()).insert(any(Message.class));
    }

    @Test
    void concurrentInsertRaceReturnsExistingMessage() {
        when(messages.findById(ID)).thenReturn(Optional.empty(), Optional.of(message(ID, "你好", Instant.now())));
        when(messages.insert(any(Message.class))).thenThrow(new DuplicateKeyException("duplicate"));
        assertFalse(service.send(1, 2, UUID, "你好", null).created());
    }

    @Test
    void rejectsSelfMissingPeerInvalidUuidAndInvalidContent() {
        assertStatus(400, () -> service.send(1, 1, UUID, "你好", null));
        assertStatus(404, () -> service.send(1, 3, UUID, "你好", null));
        assertStatus(400, () -> service.send(1, 2, "bad", "你好", null));
        assertStatus(400, () -> service.send(1, 2, null, "你好", null));
        assertStatus(400, () -> service.send(1, 2, UUID, " ", null));
        assertStatus(400, () -> service.send(1, 2, UUID, "a".repeat(2001), null));
        verify(messages, never()).insert(any(Message.class));
    }

    @Test
    void validatesProductVisibilityAndParticipantSeller() {
        when(products.getProductById("p", 1L)).thenReturn(product(2L));
        assertEquals("p", service.send(1, 2, UUID, "你好", "p").message().productId());
        when(products.getProductById("p", 1L)).thenReturn(product(3L));
        assertStatus(400, () -> service.send(1, 2, UUID, "你好", "p"));
        when(products.getProductById("missing", 1L)).thenThrow(
            new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND));
        assertStatus(404, () -> service.send(1, 2, UUID, "你好", "missing"));
        verify(messages, times(1)).insert(any(Message.class));
    }

    @Test
    void historyUsesStableCursorAndReturnsChronologicalPage() {
        Instant time = Instant.parse("2026-12-14T01:00:00Z");
        Message a = message("msg:1:00000000-0000-4000-8000-000000000001", "a", time);
        Message b = message("msg:1:00000000-0000-4000-8000-000000000002", "b", time);
        Message c = message("msg:1:00000000-0000-4000-8000-000000000003", "c", time);
        when(queries.history(1, 2, null, false, 3)).thenReturn(List.of(c, b, a));
        var page = service.history(1, 2, null, null, 2);
        assertEquals(List.of("b", "c"), page.items().stream().map(MessageView::content).toList());
        assertTrue(page.hasMore());
        assertEquals(MessageCursor.from(b), MessageCursor.parse(page.nextCursor()));
        assertEquals(MessageCursor.from(c), MessageCursor.parse(page.latestCursor()));
        when(queries.history(1, 2, MessageCursor.from(a), true, 3)).thenReturn(List.of(b, c));
        assertEquals(List.of("b", "c"), service.history(1, 2, null,
            MessageCursor.from(a).encode(), 2).items().stream().map(MessageView::content).toList());
    }

    @Test
    void emptyHistoryAndInvalidPagination() {
        assertTrue(service.history(1, 2, null, null, 50).items().isEmpty());
        assertStatus(400, () -> service.history(1, 2, "x", "y", 50));
        assertStatus(400, () -> service.history(1, 2, "bad", null, 50));
        assertStatus(400, () -> service.history(1, 2, null, null, 101));
        assertStatus(400, () -> service.conversations(1, null, 0));
    }

    @Test
    void unreadCountsAreNotLimitedByMessagePage() {
        when(queries.unreadCounts(1)).thenReturn(List.of(new MessageView.UnreadCount(2, 120),
            new MessageView.UnreadCount(3, 5)));
        when(queries.unreadMessages(1, 2, 2)).thenReturn(List.of(
            message(ID, "a", Instant.now()), message("other", "b", Instant.now())));
        var unread = service.unread(1, 2L, 1);
        assertEquals(125, unread.totalUnread());
        assertEquals(1, unread.items().size());
        assertTrue(unread.hasMore());
    }

    @Test
    void readValidatesEntireBatchAndScopesUpdateToReceiver() {
        assertStatus(404, () -> service.markRead(1, 2, List.of(ID)));
        verify(queries, never()).markRead(anyLong(), anyLong(), any(), any());
        when(queries.ownsReceivedMessages(1, 2, Set.of(ID))).thenReturn(true);
        service.markRead(1, 2, List.of(ID, ID));
        service.markRead(1, 2, List.of(ID));
        verify(queries, times(2)).markRead(eq(1L), eq(2L), eq(Set.of(ID)), any(Instant.class));
        assertStatus(400, () -> service.markRead(1, 2, List.of()));
        assertStatus(400, () -> service.markRead(1, 2, java.util.Collections.nCopies(101, ID)));
    }

    @Test
    void conversationSummariesBatchLoadOnlyPeersAndRetainDeletedMemberHistory() {
        var row = new MessageQueryRepository.ConversationRow(2, message(ID, "a", Instant.now()), 3);
        var deleted = new MessageQueryRepository.ConversationRow(3, message("other", "b", Instant.now()), 0);
        when(queries.conversations(1, null, 21)).thenReturn(List.of(row, deleted));
        when(members.findAll(List.of(2L, 3L))).thenReturn(List.of(new MessageView.Peer(2, "會員乙")));
        var result = service.conversations(1, null, 20);
        assertEquals(2, result.items().size());
        assertEquals(3, result.items().get(0).unreadCount());
        assertEquals("會員已不存在", result.items().get(1).peer().displayName());
        verify(members).findAll(List.of(2L, 3L));
    }

    private Message message(String id, String content, Instant time) {
        return new Message(id, 1L, 2L, null, content, time);
    }

    @Test
    void deletedPeerHistoryUnreadAndReadRemainAccessibleButNewSendIsRejected() {
        when(members.find(2L)).thenReturn(Optional.empty());
        when(queries.hasConversation(1, 2)).thenReturn(true);
        Message received = new Message(ID, 2L, 1L, null, "舊訊息", Instant.now());
        when(queries.history(1, 2, null, false, 51)).thenReturn(List.of(received));
        assertEquals("會員已不存在", service.history(1, 2, null, null, 50).peer().displayName());
        when(queries.unreadMessages(1, 2, 51)).thenReturn(List.of(received));
        assertEquals(1, service.unread(1, 2L, 50).items().size());
        when(queries.ownsReceivedMessages(1, 2, Set.of(ID))).thenReturn(true);
        service.markRead(1, 2, List.of(ID));
        verify(queries).markRead(eq(1L), eq(2L), eq(Set.of(ID)), any());
        assertStatus(404, () -> service.send(1, 2, UUID, "新訊息", null));
        assertStatus(404, () -> service.history(3, 2, null, null, 50));
        verify(messages, never()).insert(any(Message.class));
    }

    @Test
    void successfulRetryStillWorksAfterPeerDeletion() {
        when(members.find(2L)).thenReturn(Optional.empty());
        when(messages.findById(ID)).thenReturn(Optional.of(message(ID, "你好", Instant.now())));
        assertFalse(service.send(1, 2, UUID, "你好", null).created());
        verify(messages, never()).insert(any(Message.class));
    }

    private Product product(long seller) {
        return Product.createDirect(seller, "商品", "", List.of("meet"), "", List.of("test"), 10, 1);
    }

    private void assertStatus(int status, org.junit.jupiter.api.function.Executable action) {
        assertEquals(status, assertThrows(ResponseStatusException.class, action).getStatusCode().value());
    }
}
