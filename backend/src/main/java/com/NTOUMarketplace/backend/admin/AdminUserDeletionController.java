package com.NTOUMarketplace.backend.admin;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 測試／開發階段專用端點：管理員查詢與刪除一般使用者。
 * 正式版透過 app.admin.user-deletion.enabled=false 即可完全停用。
 */
@RestController
@RequestMapping("/api/admin/dev-tools/users")
@ConditionalOnProperty(name = "app.admin.user-deletion.enabled", havingValue = "true")
public class AdminUserDeletionController {

    private final AdminUserDeletionService service;
    private final MemberRepository members;

    public AdminUserDeletionController(AdminUserDeletionService service, MemberRepository members) {
        this.service = service;
        this.members = members;
    }

    @GetMapping
    public List<AdminUserDeletionService.DeletableMember> list(
            Authentication auth,
            @RequestParam(required = false) String q) {
        requireAdminId(auth);
        return service.listDeletableMembers(q);
    }

    @PostMapping("/{id}/delete")
    public AdminUserDeletionService.DeleteSummary delete(
            Authentication auth,
            @PathVariable long id) {
        long adminId = requireAdminId(auth);
        return service.deleteMemberCascade(adminId, id);
    }

    private long requireAdminId(Authentication auth) {
        if (auth == null || !auth.isAuthenticated()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        long id = members.find(auth.getName())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .id();
        boolean hasAdminAuthority = auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        if (!members.isAdmin(id) || !hasAdminAuthority) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return id;
    }
}
