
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
}
