package com.NTOUMarketplace.backend.message;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.auth.SecurityConfig;
import com.NTOUMarketplace.backend.product.ProductService;
import com.NTOUMarketplace.backend.product.Product;
import com.NTOUMarketplace.backend.order.Order;
import com.NTOUMarketplace.backend.order.OrderRepository;
import com.NTOUMarketplace.backend.notification.NotificationService;
import com.NTOUMarketplace.backend.notification.OrderNotificationStream;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

// 使用真正 Controller、Service 與安全過濾器，資料存取全部以 Mock 隔離
class MessageHttpTests {
    private static final String UUID = "12345678-1234-4234-8234-123456789abc";
    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private MemberRepository members;
    private MessageRepository messages;
    private MessageQueryRepository queries;

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({SecurityConfig.class, MessageController.class, MessageService.class,
        MessageErrors.class, TestCsrfController.class})
    static class TestConfig {
        @Bean MemberRepository memberRepository() { return mock(MemberRepository.class); }
        @Bean MessageRepository messages() { return mock(MessageRepository.class); }
        @Bean MessageQueryRepository queries() { return mock(MessageQueryRepository.class); }
        @Bean MessageMemberQueryRepository peers() { return mock(MessageMemberQueryRepository.class); }
        @Bean ProductService products() { return mock(ProductService.class); }
        @Bean OrderRepository orders() { return mock(OrderRepository.class); }
        @Bean NotificationService notifications() { return mock(NotificationService.class); }
        @Bean OrderNotificationStream noticeStream() { return mock(OrderNotificationStream.class); }
        @Bean PlatformTransactionManager mongoTransactionManager() {
            var manager = mock(PlatformTransactionManager.class);
            when(manager.getTransaction(any(TransactionDefinition.class)))
                .thenAnswer(call -> new SimpleTransactionStatus());
            return manager;
        }
    }

    @RestController
    static class TestCsrfController {
        @GetMapping("/api/auth/csrf")
        public void csrf(CsrfToken token) { token.getToken(); }
    }

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestConfig.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context)
            .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        members = context.getBean(MemberRepository.class);
        messages = context.getBean(MessageRepository.class);
        queries = context.getBean(MessageQueryRepository.class);
        for (long id : List.of(1L, 2L, 3L)) {
            when(members.find("member-" + id)).thenReturn(Optional.of(
                new MemberRepository.Member(id, "member-" + id, "會員", "unused", null, null)));
            when(context.getBean(MessageMemberQueryRepository.class).find(id))
                .thenReturn(Optional.of(new MessageView.Peer(id, "會員")));
        }
        when(messages.insert(any(Message.class))).thenAnswer(call -> call.getArgument(0));
    }

    @AfterEach
    void closeContext() {
        SecurityContextHolder.clearContext();
        context.close();
    }

    @Test
    void multipartRequiresSessionCsrfAndOneImage() throws Exception {
        var user = session("member-1");
        String path = "/api/messages/with/2";
        var file = new org.springframework.mock.web.MockMultipartFile("image", "a.png", "image/png",
                java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="));
        assertEquals(401, mvc.perform(MockMvcRequestBuilders.get("/api/messages/id/images/img"))
                .andReturn().getResponse().getStatus());
        assertEquals(403, mvc.perform(MockMvcRequestBuilders.multipart(path).file(file).session(user)
                .param("clientMessageId", UUID)).andReturn().getResponse().getStatus());
        var req = mvc.perform(MockMvcRequestBuilders.get("/api/auth/csrf").session(user)).andReturn().getRequest();
        var csrf = (CsrfToken) req.getAttribute(CsrfToken.class.getName());
        assertEquals(400, mvc.perform(MockMvcRequestBuilders.multipart(path)
                .param("clientMessageId", UUID).session(user).header(csrf.getHeaderName(), csrf.getToken()))
                .andReturn().getResponse().getStatus());
        assertEquals(400, mvc.perform(MockMvcRequestBuilders.multipart(path).file(file).file(file)
                .param("clientMessageId", UUID).session(user).header(csrf.getHeaderName(), csrf.getToken()))
                .andReturn().getResponse().getStatus());
        verify(messages, never()).insert(any(Message.class));
        var result = mvc.perform(MockMvcRequestBuilders.multipart(path).file(file)
                .param("clientMessageId", UUID).session(user).header(csrf.getHeaderName(), csrf.getToken()))
                .andReturn().getResponse();
        assertEquals(201, result.getStatus());
        assertTrue(result.getContentAsString().contains("imageId"));
        verify(queries).insertImage(any());
    }

    private MockHttpSession session(String account) {
        var security = SecurityContextHolder.createEmptyContext();
        security.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
            account, null, AuthorityUtils.createAuthorityList("ROLE_MEMBER")));
        var session = new MockHttpSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, security);
        return session;
    }

    private MockHttpServletRequestBuilder write(String method, String path, MockHttpSession session,
            String body) throws Exception {
        var request = mvc.perform(MockMvcRequestBuilders.get("/api/auth/csrf").session(session))
            .andReturn().getRequest();
        var csrf = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        var builder = "POST".equals(method) ? MockMvcRequestBuilders.post(path) : MockMvcRequestBuilders.patch(path);
        return builder.session(session).header(csrf.getHeaderName(), csrf.getToken())
            .contentType("application/json").content(body);
    }

    @Test
    void allEndpointsRequireLoginAndWritesRequireCsrf() throws Exception {
        for (String path : List.of("/api/messages/conversations", "/api/messages/unread", "/api/messages/with/2",
                "/api/messages/context/product/p", "/api/messages/context/order/o")) {
            assertEquals(401, mvc.perform(MockMvcRequestBuilders.get(path)).andReturn().getResponse().getStatus());
        }
        for (String method : List.of("POST", "PATCH")) {
            String path = "/api/messages/with/2" + (method.equals("PATCH") ? "/read" : "");
            assertEquals(401, mvc.perform(write(method, path, new MockHttpSession(), "{}"))
                .andReturn().getResponse().getStatus());
            var noCsrf = method.equals("POST") ? MockMvcRequestBuilders.post(path) : MockMvcRequestBuilders.patch(path);
            assertEquals(403, mvc.perform(noCsrf.session(session("member-1"))
                .contentType("application/json").content("{}")).andReturn().getResponse().getStatus());
        }
        verifyNoInteractions(messages, queries);
    }

    @Test
    void contextResolvesTheSamePeerAcrossOrdersAndProductsWithoutCreatingMessages() throws Exception {
        var products = context.getBean(ProductService.class);
        var orders = context.getBean(OrderRepository.class);
        var product = mock(Product.class);
        var order = mock(Order.class);
        when(product.getSellerId()).thenReturn(2L);
        when(products.getProductById("p", 1L)).thenReturn(product);
        when(products.getProductById("p", 2L)).thenReturn(product);
        when(order.getBuyerId()).thenReturn(1L);
        when(order.getSellerId()).thenReturn(2L);
        when(orders.findVisibleOrderById("o", 1L)).thenReturn(Optional.of(order));
        when(orders.findVisibleOrderById("o", 2L)).thenReturn(Optional.of(order));

        // 不同交易入口只回傳對象，首次與既有對話均沿用同一組會員。
        for (String path : List.of("product/p", "order/o")) {
            var response = mvc.perform(MockMvcRequestBuilders.get("/api/messages/context/" + path)
                .session(session("member-1"))).andReturn().getResponse();
            assertEquals(200, response.getStatus());
            assertEquals("{\"peerId\":2}", response.getContentAsString());
        }
        assertEquals("{\"peerId\":1}", mvc.perform(MockMvcRequestBuilders.get("/api/messages/context/order/o")
            .session(session("member-2"))).andReturn().getResponse().getContentAsString());
        assertEquals(404, mvc.perform(MockMvcRequestBuilders.get("/api/messages/context/order/o")
            .session(session("member-3"))).andReturn().getResponse().getStatus());
        assertEquals(400, mvc.perform(MockMvcRequestBuilders.get("/api/messages/context/product/p")
            .session(session("member-2"))).andReturn().getResponse().getStatus());
        verifyNoInteractions(messages, queries);
    }

    @Test
    void notificationWriteFailureReturnsRetryableServiceUnavailable() throws Exception {
        var notifications = context.getBean(NotificationService.class);
        when(notifications.notifyChatMessage(2L, 1L, "msg:1:" + UUID))
            .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("unavailable"));
        String body = "{\"clientMessageId\":\"" + UUID + "\",\"content\":\"hello\"}";
        var response = mvc.perform(write("POST", "/api/messages/with/2", session("member-1"), body))
            .andReturn().getResponse();
        assertEquals(503, response.getStatus());
        verify(context.getBean(PlatformTransactionManager.class)).rollback(any());
        verifyNoInteractions(context.getBean(OrderNotificationStream.class));
    }

    @Test
    void senderComesFromSessionAndRetryReturnsOriginal() throws Exception {
        String body = "{\"clientMessageId\":\"" + UUID + "\",\"content\":\"hello\",\"senderId\":3}";
        var first = mvc.perform(write("POST", "/api/messages/with/2", session("member-1"), body))
            .andReturn().getResponse();
        assertEquals(201, first.getStatus());
        assertTrue(first.getContentAsString().contains("\"senderId\":1"));
        assertFalse(first.getContentAsString().contains("password"));
        var original = new Message("msg:1:" + UUID, 1L, 2L, null, "hello", Instant.now());
        when(messages.findById("msg:1:" + UUID)).thenReturn(Optional.of(original));
        assertEquals(200, mvc.perform(write("POST", "/api/messages/with/2", session("member-1"), body))
            .andReturn().getResponse().getStatus());
        verify(messages, times(1)).insert(any(Message.class));
    }

    @Test
    void historyQueriesOnlyCurrentPairAndEmptyHistoryReturnsArray() throws Exception {
        var a = mvc.perform(MockMvcRequestBuilders.get("/api/messages/with/2")
            .param("senderId", "3").session(session("member-1"))).andReturn().getResponse();
        assertEquals(200, a.getStatus());
        assertTrue(a.getContentAsString().contains("\"items\":[]"));
        mvc.perform(MockMvcRequestBuilders.get("/api/messages/with/2").session(session("member-3")));
        verify(queries).history(1, 2, null, false, 51);
        verify(queries).history(3, 2, null, false, 51);
        verify(messages, never()).findAll();
    }

    @Test
    void readCannotModifyForeignMessagesAndRepeatsHaveNoBody() throws Exception {
        String body = "{\"messageIds\":[\"received\"]}";
        assertEquals(404, mvc.perform(write("PATCH", "/api/messages/with/2/read", session("member-3"), body))
            .andReturn().getResponse().getStatus());
        verify(queries, never()).markRead(anyLong(), anyLong(), any(), any());
        when(queries.ownsReceivedMessages(1, 2, java.util.Set.of("received"))).thenReturn(true);
        for (int i = 0; i < 2; i++) {
            var response = mvc.perform(write("PATCH", "/api/messages/with/2/read", session("member-1"), body))
                .andReturn().getResponse();
            assertEquals(204, response.getStatus());
            assertEquals("", response.getContentAsString());
        }
        verify(queries, times(2)).markRead(eq(1L), eq(2L), any(), any(Instant.class));
    }

    @Test
    void deletedMemberInvalidInputSelfChatAndMissingPeer() throws Exception {
        assertEquals(401, mvc.perform(MockMvcRequestBuilders.get("/api/messages/unread")
            .session(session("removed"))).andReturn().getResponse().getStatus());
        for (String path : List.of("/api/messages/with/1", "/api/messages/with/bad",
                "/api/messages/with/2?before=bad", "/api/messages/unread?limit=0")) {
            assertEquals(400, mvc.perform(MockMvcRequestBuilders.get(path).session(session("member-1")))
                .andReturn().getResponse().getStatus());
        }
        assertEquals(404, mvc.perform(MockMvcRequestBuilders.get("/api/messages/with/99")
            .session(session("member-1"))).andReturn().getResponse().getStatus());
        assertEquals(400, mvc.perform(write("POST", "/api/messages/with/2", session("member-1"), "{}"))
            .andReturn().getResponse().getStatus());
    }

    @Test
    void summaryAndUnreadAreSessionScopedAndDoNotExposeMemberSecrets() throws Exception {
        for (String path : List.of("/api/messages/conversations", "/api/messages/unread")) {
            var response = mvc.perform(MockMvcRequestBuilders.get(path).session(session("member-1")))
                .andReturn().getResponse();
            assertEquals(200, response.getStatus());
            assertFalse(response.getContentAsString().contains("passwordHash"));
            assertFalse(response.getContentAsString().contains("schoolEmail"));
        }
        verify(queries).conversations(1, null, 21);
        verify(queries).unreadCounts(1);
    }

    @Test
    void deletedPeerCanBeReadButCannotReceiveNewMessages() throws Exception {
        when(context.getBean(MessageMemberQueryRepository.class).find(2L)).thenReturn(Optional.empty());
        when(queries.hasConversation(1, 2)).thenReturn(true);
        var history = mvc.perform(MockMvcRequestBuilders.get("/api/messages/with/2")
            .session(session("member-1"))).andReturn().getResponse();
        assertEquals(200, history.getStatus());
        when(queries.ownsReceivedMessages(1, 2, java.util.Set.of("received"))).thenReturn(true);
        assertEquals(204, mvc.perform(write("PATCH", "/api/messages/with/2/read", session("member-1"),
            "{\"messageIds\":[\"received\"]}")).andReturn().getResponse().getStatus());
        assertEquals(200, mvc.perform(MockMvcRequestBuilders.get("/api/messages/unread?peerId=2")
            .session(session("member-1"))).andReturn().getResponse().getStatus());
        String body = "{\"clientMessageId\":\"" + UUID + "\",\"content\":\"hello\"}";
        assertEquals(404, mvc.perform(write("POST", "/api/messages/with/2", session("member-1"), body))
            .andReturn().getResponse().getStatus());
        assertEquals(404, mvc.perform(MockMvcRequestBuilders.get("/api/messages/with/2")
            .session(session("member-3"))).andReturn().getResponse().getStatus());
        verify(messages, never()).insert(any(Message.class));
    }
}
