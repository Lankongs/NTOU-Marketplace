package com.NTOUMarketplace.backend.report;

import com.NTOUMarketplace.backend.admin.AdminReportController;
import com.NTOUMarketplace.backend.auth.*;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({AdminReportController.class, AuthController.class})
@ContextConfiguration(classes={AdminReportController.class, AuthController.class, SecurityConfig.class, LoginThrottle.class})
@EnableWebSecurity
class ReportSecurityTest {
    @Autowired MockMvc mvc;
    @Autowired PasswordEncoder encoder;
    @MockitoBean MemberRepository members;
    @MockitoBean SchoolVerification verification;
    @MockitoBean ReportService service;
    private static final String ADMIN = "/api/admin/reports";
    private static final String REVIEW = ADMIN + "/one/review";
    private static final String BODY = "{\"decision\":\"WARN\",\"reason\":\"確認未付款\"}";

    @Test void guestAndMemberCannotManage() throws Exception {
        mvc.perform(get(ADMIN)).andExpect(status().isUnauthorized());
        mvc.perform(get(ADMIN).with(user("normal"))).andExpect(status().isForbidden());
        mvc.perform(post(REVIEW).with(csrf()).with(user("normal")).contentType("application/json")
                .content(BODY)).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/members/1/restore").with(csrf()).with(user("normal")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test void adminRequiresCsrfAndReason() throws Exception {
        mvc.perform(post(REVIEW).with(user("manager").roles("ADMIN")).contentType("application/json")
                .content(BODY)).andExpect(status().isForbidden());
        mvc.perform(post(REVIEW).with(user("manager").roles("ADMIN")).with(csrf()).contentType("application/json")
                .content(BODY.replace("確認未付款"," "))).andExpect(status().isBadRequest());
        mvc.perform(post(REVIEW).with(user("manager").roles("ADMIN")).with(csrf()).contentType("application/json")
                .content(BODY)).andExpect(status().isOk());
        verify(service).review(any(), eq("one"), eq(new ReportService.Review(Report.Decision.WARN, "確認未付款")));
    }

    @Test void forgedRegistrationCannotGrantRole() throws Exception {
        when(verification.consume("test@mail.ntou.edu.tw", "123456")).thenReturn(true);
        mvc.perform(post("/api/auth/register").with(csrf()).contentType("application/json")
                .content("""
                    {"account":"newuser","displayName":"新會員","email":"test@mail.ntou.edu.tw",
                     "password":"test-only-value","code":"123456","role":"ADMIN","tradingStatus":"ACTIVE"}
                    """)).andExpect(status().isCreated());
        verify(members).create(eq("newuser"), eq("新會員"), anyString(), eq("test@mail.ntou.edu.tw"));
        verify(members).schoolEmailInUse("test@mail.ntou.edu.tw");
        verify(members).find("newuser");
        verifyNoMoreInteractions(members);
    }

    @Test void adminIsRedirectedAwayFromNonAdminPages() throws Exception {
        for (String path : new String[]{"/", "/home", "/login", "/index.html", "/cardInfo.html",
                "/adminDemo.html", "/cart.html", "/login.html", "/register.html"}) {
            mvc.perform(get(path).with(user("manager").roles("ADMIN")))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "/admin.html"));
        }
        mvc.perform(get("/admin.html").with(user("manager").roles("ADMIN")))
            .andExpect(status().isOk());
        mvc.perform(get("/index.html").with(user("normal").roles("MEMBER")))
            .andExpect(status().isOk());
        mvc.perform(get("/cardInfo.html").with(user("normal").roles("MEMBER")))
            .andExpect(status().isOk());
    }

    @Test void adminProductsEndpointRequiresAdminRole() throws Exception {
        mvc.perform(get("/api/admin/reports/one/products")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/reports/one/products").with(user("normal"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/reports/one/products").with(user("manager").roles("ADMIN")))
            .andExpect(status().isOk());
        verify(service).relatedProducts("one");
    }

    @Test void legacyAndSuspendedMemberCanLogin() throws Exception {
        when(members.find("legacy")).thenReturn(Optional.of(new MemberRepository.Member(
                8L, "legacy", "會員", encoder.encode("test-only-value"), null, null)));
        for (boolean suspended : new boolean[]{false, true}) {
            when(members.isSuspended(8L)).thenReturn(suspended);
            mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json")
                    .content("{\"account\":\"legacy\",\"password\":\"test-only-value\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.user.role").value("MEMBER"))
                    .andExpect(jsonPath("$.user.tradingStatus").value(suspended ? "SUSPENDED" : "ACTIVE"));
        }
    }
}
