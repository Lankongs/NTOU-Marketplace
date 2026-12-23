
package com.NTOUMarketplace.backend.order;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

public class OrderSubmissionServiceTest {

    private OrderSubmissionRepository repository;
    private OrderSubmissionService service;

    private static final String REQUEST_KEY =
            "8f84d60c-e540-4a9e-a8be-4719112c863d";

    // 每次測試前建立假的 Repository
    @BeforeEach
    void setUp() {

        repository = mock(OrderSubmissionRepository.class);

        service = new OrderSubmissionService(repository);
    }

    // 測試 1：正常請求可以建立提交紀錄
    @Test
    void validRequestShouldReserve() {

        when(repository.insert(any(OrderSubmission.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        OrderSubmission result =
                service.reserve(1001L, REQUEST_KEY);

        assertEquals(1001L, result.getBuyerId());
        assertEquals(REQUEST_KEY, result.getRequestKey());

        assertEquals("1001:" + REQUEST_KEY, result.getId());
        assertEquals("processing", result.getStatus());

        verify(repository, times(1))
                .insert(any(OrderSubmission.class));
    }

    // 測試 2：重複的請求應被拒絕
    @Test
    void duplicateRequestShouldFail() {

        when(repository.insert(any(OrderSubmission.class)))
                .thenThrow(new DuplicateKeyException(
                        "Duplicate submission ID"));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.reserve(1001L, REQUEST_KEY)
        );

        assertEquals(
                HttpStatus.CONFLICT,
                ex.getStatusCode()
        );
    }

    // 測試 3：不合法的 UUID 應被拒絕
    @Test
    void invalidUuidShouldFail() {

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.reserve(1001L, "abc")
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                ex.getStatusCode()
        );

        verifyNoInteractions(repository);
    }

    // 測試 4：沒有買家 ID 應被拒絕
    @Test
    void invalidBuyerShouldFail() {

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.reserve(null, REQUEST_KEY)
        );

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                ex.getStatusCode()
        );

        verifyNoInteractions(repository);
    }

    // 測試 5：完成提交後應記錄訂單 ID
    @Test
    void shouldMarkSubmissionCompleted() {

        OrderSubmission submission =
                OrderSubmission.create(1001L, REQUEST_KEY);

        submission.markCompleted(
                java.util.List.of("order001", "order002")
        );

        assertEquals("completed", submission.getStatus());
        assertEquals(2, submission.getOrderIds().size());

        assertEquals(
                "order001",
                submission.getOrderIds().get(0)
        );
    }

    // 測試 6：買家可以查詢自己已完成的結帳
    @Test
    void buyerShouldFindOwnCompletedSubmission() {

        OrderSubmission submission =
                OrderSubmission.create(1001L, REQUEST_KEY);

        submission.markCompleted(
                java.util.List.of("order001", "order002")
        );

        when(repository.findById("1001:" + REQUEST_KEY))
                .thenReturn(java.util.Optional.of(submission));

        var result = service.findByBuyerAndRequestKey(
                1001L, REQUEST_KEY
        );

        assertTrue(result.isPresent());
        assertEquals("completed", result.get().getStatus());
        assertEquals(2, result.get().getOrderIds().size());

        verify(repository).findById(
                "1001:" + REQUEST_KEY
        );
    }

    // 測試 7：不能讀取其他買家的結帳紀錄
    @Test
    void buyerShouldNotReadOtherBuyersSubmission() {

        OrderSubmission otherBuyersSubmission =
                OrderSubmission.create(1001L, REQUEST_KEY);

        // 模擬 Repository 意外回傳不屬於買家的資料
        when(repository.findById("1002:" + REQUEST_KEY))
                .thenReturn(
                    java.util.Optional.of(otherBuyersSubmission)
                );

        var result = service.findByBuyerAndRequestKey(
                1002L, REQUEST_KEY
        );

        // 即使 Repository 回傳資料，Service 仍應拒絕
        assertTrue(result.isEmpty());
    }

    @Test
    void cancelledSubmissionShouldNotReserveAgain() {

        when(repository.insert(any(OrderSubmission.class)))
                .thenAnswer(invocation -> {
                    OrderSubmission submission =
                            invocation.getArgument(0);

                    if ("processing".equals(submission.getStatus())) {
                        throw new DuplicateKeyException(
                                "UUID already cancelled"
                        );
                    }

                    return submission;
                });

        OrderSubmission cancelled =
                service.cancelSubmission(1001L, REQUEST_KEY);

        assertEquals("cancelled", cancelled.getStatus());

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.reserve(
                        1001L,
                        REQUEST_KEY
                )
        );

        assertEquals(
                HttpStatus.CONFLICT,
                ex.getStatusCode()
        );
    }

    // 測試 8：查無 UUID 時，建立取消紀錄
    @Test
    void missingSubmissionShouldCreateCancellationRecord() {

        when(repository.findById("1001:" + REQUEST_KEY))
                .thenReturn(java.util.Optional.empty());

        when(repository.insert(any(OrderSubmission.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        OrderSubmission result =
                service.cancelSubmission(1001L, REQUEST_KEY);

        assertEquals("cancelled", result.getStatus());
        assertEquals("1001:" + REQUEST_KEY, result.getId());
        assertTrue(result.getOrderIds().isEmpty());

        verify(repository).insert(any(OrderSubmission.class));
    }

    // 測試 9：已完成訂單不能取消
    @Test
    void completedSubmissionShouldNotBeCancelled() {

        OrderSubmission completed =
                OrderSubmission.create(1001L, REQUEST_KEY);

        completed.markCompleted(
                java.util.List.of("order001")
        );

        when(repository.findById("1001:" + REQUEST_KEY))
                .thenReturn(java.util.Optional.of(completed));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.cancelSubmission(1001L, REQUEST_KEY)
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());

        verify(repository, never())
                .insert(any(OrderSubmission.class));
    }

    // 測試 10：已在處理中的 UUID 不能取消
    @Test
    void processingSubmissionShouldNotBeCancelled() {

        OrderSubmission processing =
                OrderSubmission.create(1001L, REQUEST_KEY);

        when(repository.findById("1001:" + REQUEST_KEY))
                .thenReturn(java.util.Optional.of(processing));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.cancelSubmission(1001L, REQUEST_KEY)
        );

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());

        verify(repository, never())
                .insert(any(OrderSubmission.class));
    }

    // 測試 11：已取消 UUID 再次取消應維持原狀
    @Test
    void alreadyCancelledSubmissionShouldBeIdempotent() {

        OrderSubmission cancelled =
                OrderSubmission.createCancelled(1001L, REQUEST_KEY);

        when(repository.findById("1001:" + REQUEST_KEY))
                .thenReturn(java.util.Optional.of(cancelled));

        OrderSubmission result =
                service.cancelSubmission(1001L, REQUEST_KEY);

        assertEquals("cancelled", result.getStatus());

        // 不需要再次插入，也不能建立新訂單
        verify(repository, never())
                .insert(any(OrderSubmission.class));
    }



    // B 方案：先持久化 pending，讓交易前就能查詢到 UUID。
    @Test
    void registerShouldInsertPendingBeforeCheckoutTransaction() {
        when(repository.insert(any(OrderSubmission.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        OrderSubmission result = service.register(1001L, REQUEST_KEY);

        assertEquals("pending", result.getStatus());
        assertEquals("1001:" + REQUEST_KEY, result.getId());
        verify(repository).insert(any(OrderSubmission.class));
    }

    @Test
    void registerShouldRejectExistingUuid() {
        when(repository.insert(any(OrderSubmission.class)))
                .thenThrow(new DuplicateKeyException("duplicate"));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.register(1001L, REQUEST_KEY));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
    }

    // B 方案：交易與取消必須對同一文件進行條件式原子修改。
    @Test
    void cancellationMustUseConditionalAtomicWriteForPending() {
        var mongo = mock(org.springframework.data.mongodb.core.MongoOperations.class);
        var atomicService = new OrderSubmissionService(repository, mongo);
        OrderSubmission cancelled = OrderSubmission.createCancelled(1001L, REQUEST_KEY);

        when(mongo.findAndModify(
                any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.UpdateDefinition.class),
                any(org.springframework.data.mongodb.core.FindAndModifyOptions.class),
                eq(OrderSubmission.class)))
                .thenReturn(cancelled);

        OrderSubmission result = atomicService.cancelSubmission(1001L, REQUEST_KEY);
        assertEquals("cancelled", result.getStatus());
        verify(repository, never()).insert(any(OrderSubmission.class));

        var queryCaptor = org.mockito.ArgumentCaptor.forClass(
                org.springframework.data.mongodb.core.query.Query.class);
        verify(mongo).findAndModify(queryCaptor.capture(),
                any(org.springframework.data.mongodb.core.query.UpdateDefinition.class),
                any(org.springframework.data.mongodb.core.FindAndModifyOptions.class),
                eq(OrderSubmission.class));
        assertEquals("pending", queryCaptor.getValue().getQueryObject().getString("status"));
    }

    @Test
    void databaseWriteConflictMustNotBeReportedAsSuccessfulCancellation() {
        var mongo = mock(org.springframework.data.mongodb.core.MongoOperations.class);
        var atomicService = new OrderSubmissionService(repository, mongo);
        when(mongo.findAndModify(
                any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.UpdateDefinition.class),
                any(org.springframework.data.mongodb.core.FindAndModifyOptions.class),
                eq(OrderSubmission.class)))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("write conflict"));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> atomicService.cancelSubmission(1001L, REQUEST_KEY));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(repository, never()).insert(any(OrderSubmission.class));
    }

}
