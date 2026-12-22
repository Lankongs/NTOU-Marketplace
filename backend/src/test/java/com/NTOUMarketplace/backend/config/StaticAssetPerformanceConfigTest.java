package com.NTOUMarketplace.backend.config;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.auth.PageController;
import com.NTOUMarketplace.backend.auth.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = PageController.class)
@EnableWebSecurity
@Import({SecurityConfig.class, StaticAssetPerformanceConfig.class})
class StaticAssetPerformanceConfigTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MemberRepository memberRepository;

    @Test
    void cssAssetsUseRevalidatingPublicCache() throws Exception {
        mockMvc.perform(get("/ocean.css"))
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", containsString("must-revalidate")))
            .andExpect(header().string("Cache-Control", not(containsString("no-store"))));

        mockMvc.perform(get("/loading.css"))
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", containsString("must-revalidate")))
            .andExpect(header().string("Cache-Control", not(containsString("no-store"))));
    }

    @Test
    void htmlAndApiKeepNoStoreSecurityHeaders() throws Exception {
        mockMvc.perform(get("/index.html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", containsString("no-store")));

        mockMvc.perform(get("/api/auth/me"))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("Cache-Control", containsString("no-store")));
    }

    @Test
    void unauthenticatedRequestsToProtectedPagesRedirectDirectlyToLogin() throws Exception {
        for (String path : new String[]{
            "/cart.html", "/checkout.html", "/selfPage.html",
            "/messages.html", "/notifications.html", "/myReports.html",
            "/addProducts.html", "/admin.html"
        }) {
            mockMvc.perform(get(path))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "/login.html"));
        }
    }

    @Test
    void unauthenticatedRequestsToDemoAndPublicPagesAreAllowed() throws Exception {
        for (String path : new String[]{
            "/cart.html?demo=1", "/checkout.html?demo=multi", "/addProducts.html?demo=1",
            "/index.html", "/cardInfo.html", "/login.html", "/register.html"
        }) {
            mockMvc.perform(get(path))
                .andExpect(status().isOk());
        }
    }
}
