package com.NTOUMarketplace.backend.report;

import com.NTOUMarketplace.backend.admin.AdminReportController;
import com.NTOUMarketplace.backend.auth.*;
import java.util.List;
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

@WebMvcTest({ReportController.class, AdminReportController.class, AuthController.class})
@ContextConfiguration(classes={ReportController.class, AdminReportController.class, AuthController.class, SecurityConfig.class, LoginThrottle.class})
@EnableWebSecurity
class ReportSecurityTest {
    @Autowired MockMvc mvc;
    @Autowired PasswordEncoder encoder;
    @Autowired ReportController controller;
    @MockitoBean MemberRepository members;
    @MockitoBean SchoolVerification verification;
    @MockitoBean ReportService service;
    private static final String ADMIN = "/api/admin/reports";
    private static final String REVIEW = ADMIN + "/one/review";
    private static final String BODY = "{\"decision\":\"WARN\",\"reason\":\"確認未付款\"}";

    @Test void evidenceUsesMemberSessionCsrfAndValidatedText() throws Exception {
        String path = "/api/reports/attachments";
        var png = new org.springframework.mock.web.MockMultipartFile("images", "a.png", "image/png",
                java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="));
        var member = user("reporter").roles("MEMBER");
        mvc.perform(get("/api/reports/r/images/file")).andExpect(status().isUnauthorized());
        mvc.perform(get(ADMIN + "/r/images/file").with(member)).andExpect(status().isForbidden());
        mvc.perform(multipart(path).file(png).with(member)).andExpect(status().isForbidden());
        mvc.perform(multipart(path).file(png).with(member).with(csrf()).param("orderId", "o")
                .param("violationType", "OTHER").param("description", "說明"))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart(path).file(png).file(png).file(png).file(png).with(member).with(csrf())
                .param("orderId", "o").param("violationType", "OTHER").param("description", "說明")
                .param("evidenceText", "文字證據")).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
        mvc.perform(multipart(path).file(png).file(png).file(png).with(member).with(csrf())
                .param("orderId", "o").param("violationType", "OTHER").param("description", "說明")
                .param("evidenceText", "文字證據")).andExpect(status().isOk());
        verify(service).submit(any(), eq(new ReportService.Submission("o", null, Report.Violation.OTHER,
                "說明", "文字證據")), argThat(list -> list.size() == 3));
    }

    @Test void reportAttachmentsAreOptional() {
        var body = new ReportService.Submission("o", null, Report.Violation.OTHER, "說明", "文字證據");
        controller.submitImages(null, body, new org.springframework.mock.web.MockMultipartHttpServletRequest());
        verify(service).submit(isNull(), eq(body), eq(List.of()));
    }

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
