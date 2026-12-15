package com.NTOUMarketplace.backend.auth;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminBootstrapTest {
    @Test void createsOnlyFreshAdminWithHash() {
        var members = mock(MemberRepository.class);
        var db = mock(MongoTemplate.class);
        var encoder = mock(PasswordEncoder.class);
        var init = new AdminBootstrapInitializer(members, encoder, db);
        String password = UUID.randomUUID().toString();
        when(encoder.encode(password)).thenReturn("encoded");
        when(members.find("fresh")).thenReturn(Optional.empty()).thenReturn(Optional.of(
                new MemberRepository.Member(7L, "fresh", "管理", "encoded", null, null)));
        init.provision("FRESH", password, "管理");
        verify(members).create("fresh", "管理", "encoded");
        verify(db).insert(argThat((MemberRepository.Role r) -> r.id() == 7L && r.role().equals("ADMIN")));
    }

    @Test void neverPromotesAnExistingAccountOrUsesDefaultPassword() {
        var members = mock(MemberRepository.class);
        var db = mock(MongoTemplate.class);
        var encoder = mock(PasswordEncoder.class);
        var init = new AdminBootstrapInitializer(members, encoder, db);
        when(members.find("taken")).thenReturn(Optional.of(new MemberRepository.Member(
                9L, "taken", "原會員", "hash", null, null)));
        assertThrows(IllegalStateException.class, () -> init.provision("TAKEN", UUID.randomUUID().toString(), "管理"));
        assertThrows(IllegalArgumentException.class, () -> init.provision("fresh", null, "管理"));
        verifyNoInteractions(db, encoder);
    }
}
