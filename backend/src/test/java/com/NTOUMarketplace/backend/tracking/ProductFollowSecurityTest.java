package com.NTOUMarketplace.backend.tracking;

import java.util.Optional;
import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.auth.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ProductFollowController.class)
@Import(SecurityConfig.class)
@EnableWebSecurity
class ProductFollowSecurityTest {
    @Autowired MockMvc mvc;
    @MockitoBean MemberRepository members;
    @MockitoBean ProductFollowService follows;
    private static final String PATH = "/api/products/p/follow";

    private void loginMember() {
        when(members.find("alice")).thenReturn(Optional.of(
            new MemberRepository.Member(10L, "alice", "Alice", "hash", null, null)));
    }

    @Test void listUsesOnlySessionMember() throws Exception {
        mvc.perform(get("/api/me/follows")).andExpect(status().isUnauthorized());
        loginMember();
        mvc.perform(get("/api/me/follows?memberId=999").with(user("alice")))
            .andExpect(status().isOk()).andExpect(jsonPath("$").isArray());
        verify(follows).list(10L);
    }

    @Test void allEndpointsRequireLogin() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(put(PATH).with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(delete(PATH).with(csrf())).andExpect(status().isUnauthorized());
        verifyNoInteractions(follows);
    }

    @Test void mutationsRequireCsrf() throws Exception {
        mvc.perform(put(PATH).with(user("alice"))).andExpect(status().isForbidden());
        mvc.perform(delete(PATH).with(user("alice"))).andExpect(status().isForbidden());
        verifyNoInteractions(follows);
    }

    @Test void readsStateForSessionMember() throws Exception {
        loginMember();
        when(follows.isFollowing(10L, "p")).thenReturn(true);
        mvc.perform(get(PATH).with(user("alice")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.following").value(true));
        verify(follows).isFollowing(10L, "p");
    }

    @Test void ignoresSpoofedMemberIdAndUsesSessionIdentity() throws Exception {
        loginMember();
        mvc.perform(put(PATH).with(user("alice")).with(csrf())
                .contentType("application/json").content("{\"memberId\":999}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.following").value(true));
        mvc.perform(delete(PATH).with(user("alice")).with(csrf()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.following").value(false));
        verify(follows).follow(10L, "p");
        verify(follows).unfollow(10L, "p");
    }

    @Test void deletedMemberCannotChangeTracking() throws Exception {
        mvc.perform(put(PATH).with(user("deleted")).with(csrf()))
            .andExpect(status().isUnauthorized());
        verifyNoInteractions(follows);
    }
}
