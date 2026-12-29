package com.NTOUMarketplace.backend.message;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import com.NTOUMarketplace.backend.product.Product;
import com.NTOUMarketplace.backend.product.ProductService;
import com.NTOUMarketplace.backend.notification.Notification;
import com.NTOUMarketplace.backend.notification.NotificationRepository;
import com.NTOUMarketplace.backend.notification.NotificationService;
import com.NTOUMarketplace.backend.notification.OrderNotificationStream;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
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
    private NotificationRepository notifications;
    private OrderNotificationStream stream;
    private PlatformTransactionManager transactions;

    @BeforeEach
    void setUp() {
        messages = mock(MessageRepository.class);
        queries = mock(MessageQueryRepository.class);
        members = mock(MessageMemberQueryRepository.class);
        products = mock(ProductService.class);
        notifications = mock(NotificationRepository.class);
        stream = mock(OrderNotificationStream.class);
        transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any(TransactionDefinition.class)))
            .thenAnswer(call -> new SimpleTransactionStatus());
        service = new MessageService(messages, queries, members, products,
            new NotificationService(notifications), stream, transactions);
        when(members.find(2L)).thenReturn(Optional.of(new MessageView.Peer(2L, "會員乙")));
        when(messages.insert(any(Message.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void attachmentIsPrivateAndRetriedWithTheOriginalMessage() {
        var image = new com.NTOUMarketplace.backend.image.ImageUpload("image/png", new byte[]{1, 2});
        var result = service.send(1, 2, UUID, "", null, image);
        var capture = ArgumentCaptor.forClass(Message.class);
        verify(messages).insert(capture.capture());
        var saved = capture.getValue();
        assertNotNull(result.message().imageId());
        assertEquals("", result.message().content());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service.image(1, ID, saved.getImageId()));

        when(messages.findById(ID)).thenReturn(Optional.of(saved));
        service.image(1, ID, saved.getImageId());
        service.image(2, ID, saved.getImageId());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service.image(3, ID, saved.getImageId()));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service.image(1, ID, "another"));
        verify(queries, times(2)).image(saved);
        assertFalse(service.send(1, 2, UUID, "", null, image).created());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service.send(1, 2, UUID, "", null,
                    new com.NTOUMarketplace.backend.image.ImageUpload("image/png", new byte[]{3})));
        verify(queries).insertImage(any());
    }

    @Test
    void textAndImageAreSentTogetherAndEmptyPayloadIsRejected() {
        var image = new com.NTOUMarketplace.backend.image.ImageUpload("image/png", new byte[]{1, 2});
        var result = service.send(1, 2, UUID, " 附上照片 ", null, image);

        assertEquals("附上照片", result.message().content());
        assertNotNull(result.message().imageId());
        var attachment = ArgumentCaptor.forClass(
                com.NTOUMarketplace.backend.image.PrivateImage.class);
        verify(queries).insertImage(attachment.capture());
        assertEquals("MESSAGE", attachment.getValue().ownerType());
        assertEquals(result.message().id(), attachment.getValue().ownerId());
        assertEquals(1L, attachment.getValue().uploaderId());
        verify(transactions).commit(any());

        assertStatus(400, () -> service.send(1, 2, UUID, " ", null));
        verify(messages, times(1)).insert(any(Message.class));
    }

    @Test
    void messageAndAttachmentRollBackTogetherWhenNotificationFails() {
        var image = new com.NTOUMarketplace.backend.image.ImageUpload("image/png", new byte[]{1, 2});
        when(notifications.insert(any(Notification.class)))
            .thenThrow(new DataAccessResourceFailureException("unavailable"));

        assertThrows(DataAccessResourceFailureException.class,
                () -> service.send(1, 2, UUID, "附圖", null, image));

        var saved = ArgumentCaptor.forClass(Message.class);
        verify(messages).insert(saved.capture());
        assertEquals("附圖", saved.getValue().getContent());
        assertNotNull(saved.getValue().getImageId());
        verify(queries).insertImage(argThat(attachment ->
                attachment.id().equals(saved.getValue().getImageId())
                        && attachment.ownerId().equals(saved.getValue().getId())));
        verify(transactions).rollback(any());
        verify(transactions, never()).commit(any());
        verifyNoInteractions(stream);
    }

    @Test
    void sendsTextWithServerTimeAndNoImage() {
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
        assertEquals(8, Message.class.getDeclaredFields().length);
        assertNull(result.message().imageId());
        verifyNoInteractions(products);
        var notice = ArgumentCaptor.forClass(Notification.class);
        verify(notifications).insert(notice.capture());
        assertEquals("chat-message:" + ID, notice.getValue().getId());
        assertEquals(2L, notice.getValue().getRecipientId());
        assertEquals("CHAT_MESSAGE", notice.getValue().getType());
        assertEquals("CHAT", notice.getValue().getTargetType());
        assertEquals("1", notice.getValue().getTargetId());
        assertFalse(notice.getValue().getContent().contains("你好"));
        var order = inOrder(messages, notifications, transactions, stream);
        order.verify(messages).insert(any(Message.class));
        order.verify(notifications).insert(any(Notification.class));
        order.verify(transactions).commit(any());
        order.verify(stream).chatChanged(2L);
        verifyNoMoreInteractions(stream);
    }

    @Test
    void retriesReturnOriginalAndDifferentPayloadConflicts() {
        Message original = message(ID, "你好", Instant.parse("2026-12-14T01:00:00Z"));
        when(messages.findById(ID)).thenReturn(Optional.of(original));
        assertFalse(service.send(1, 2, UUID, "你好", null).created());
        assertEquals(original.getSentAt(), service.send(1, 2, UUID, "你好", null).message().sentAt());
        assertStatus(409, () -> service.send(1, 2, UUID, "不同內容", null));
        verify(messages, never()).insert(any(Message.class));
        verifyNoInteractions(notifications, stream);
    }

    @Test
    void concurrentInsertRaceReturnsExistingMessage() {
        when(messages.findById(ID)).thenReturn(Optional.empty(), Optional.of(message(ID, "你好", Instant.now())));
        when(messages.insert(any(Message.class))).thenThrow(new DuplicateKeyException("duplicate"));
        assertFalse(service.send(1, 2, UUID, "你好", null).created());
        verify(transactions).rollback(any());
        verifyNoInteractions(notifications, stream);
    }

    @Test
    void simultaneousRequestsOnlyCreateOneNotification() throws Exception {
        // 兩個請求都先查無紀錄，模擬唯一鍵由其中一筆交易先提交。
        var initial = new CountDownLatch(2);
        var committed = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var stored = new AtomicReference<Message>();
        when(messages.findById(ID)).thenAnswer(call -> {
            if (calls.incrementAndGet() <= 2) {
                initial.countDown();
                assertTrue(initial.await(5, TimeUnit.SECONDS));
                return Optional.empty();
            }
            return Optional.ofNullable(stored.get());
        });
        when(messages.insert(any(Message.class))).thenAnswer(call -> {
            Message candidate = call.getArgument(0);
            if (stored.compareAndSet(null, candidate)) return candidate;
            assertTrue(committed.await(5, TimeUnit.SECONDS));
            throw new DuplicateKeyException("duplicate");
        });
        doAnswer(call -> { committed.countDown(); return null; }).when(transactions).commit(any());
        var first = CompletableFuture.supplyAsync(() -> service.send(1, 2, UUID, "你好", null));
        var second = CompletableFuture.supplyAsync(() -> service.send(1, 2, UUID, "你好", null));
        var a = first.get(10, TimeUnit.SECONDS);
        var b = second.get(10, TimeUnit.SECONDS);
        assertNotEquals(a.created(), b.created());
        assertEquals(a.message(), b.message());
        verify(notifications, times(1)).insert(any(Notification.class));
        verify(stream, times(1)).chatChanged(2L);
        verify(transactions, times(1)).rollback(any());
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
        verifyNoInteractions(notifications, stream);
    }

    @Test
    void notificationFailureRollsBackAndSameUuidCanRetry() {
        // 模擬通知寫入失敗，驗證交易回滾及重試仍使用同一訊息 ID。
        when(notifications.insert(any(Notification.class)))
            .thenThrow(new DataAccessResourceFailureException("unavailable"))
            .thenAnswer(call -> call.getArgument(0));
        assertThrows(DataAccessResourceFailureException.class,
            () -> service.send(1, 2, UUID, "你好", null));
        verify(transactions).rollback(any());
        verify(transactions, never()).commit(any());
        verifyNoInteractions(stream);
        var retry = service.send(1, 2, UUID, "你好", null);
        assertTrue(retry.created());
        assertEquals(ID, retry.message().id());
        verify(transactions).commit(any());
        verify(stream).chatChanged(2L);
        var notices = ArgumentCaptor.forClass(Notification.class);
        verify(notifications, times(2)).insert(notices.capture());
        assertEquals("chat-message:" + ID, notices.getAllValues().get(0).getId());
        assertEquals(notices.getAllValues().get(0).getId(), notices.getAllValues().get(1).getId());
    }

    @Test
    void streamFailureDoesNotChangeCommittedSendResult() {
        doThrow(new IllegalStateException("stream unavailable")).when(stream).chatChanged(2L);
        assertTrue(service.send(1, 2, UUID, "你好", null).created());
        verify(transactions).commit(any());
        verify(transactions, never()).rollback(any());
        verify(notifications).insert(any(Notification.class));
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
