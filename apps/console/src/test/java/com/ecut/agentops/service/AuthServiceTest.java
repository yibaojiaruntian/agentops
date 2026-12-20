package com.ecut.agentops.service;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.mapper.AuthSessionMapper;
import com.ecut.agentops.mapper.OrgMemberMapper;
import com.ecut.agentops.mapper.OrganizationMapper;
import com.ecut.agentops.mapper.UserMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;

/** 认证与组织服务集成测试（H2 内存库）。 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class AuthServiceTest {

    @Autowired private AuthService authService;
    @Autowired private OrganizationService orgService;
    @Autowired private UserMapper userMapper;
    @Autowired private OrganizationMapper orgMapper;
    @Autowired private OrgMemberMapper memberMapper;
    @Autowired private AuthSessionMapper sessionMapper;

    @Test
    void firstUserJoinsDefaultOrgAsAdmin() {
        AuthService.LoginResult result = authService.register(
                new AuthService.RegisterCommand("alice", "password123", "Alice", null));
        assertNotNull(result.token());
        assertEquals("alice", result.user().getUsername());
        assertNotNull(result.currentOrg());
        assertEquals("default", result.currentOrg().slug());
        assertEquals(AuthContext.ROLE_ADMIN, result.currentOrg().role());
    }

    @Test
    void secondUserGetsPersonalOrg() {
        authService.register(new AuthService.RegisterCommand("alice", "password123", "Alice", null));
        AuthService.LoginResult second = authService.register(
                new AuthService.RegisterCommand("bob", "password123", "Bob", null));
        assertNotEquals(1L, second.currentOrg().id());
        assertEquals(AuthContext.ROLE_ADMIN, second.currentOrg().role());
        assertNotNull(orgMapper.selectBySlug(second.currentOrg().slug()));
    }

    @Test
    void loginWithWrongPasswordFailsWithoutRevealingUser() {
        authService.register(new AuthService.RegisterCommand("alice", "password123", "Alice", null));
        AuthService.AuthException wrong = assertThrows(AuthService.AuthException.class,
                () -> authService.login("alice", "bad-password"));
        assertEquals("用户名或密码错误", wrong.getMessage());
        AuthService.AuthException missing = assertThrows(AuthService.AuthException.class,
                () -> authService.login("nobody", "bad-password"));
        assertEquals(wrong.getMessage(), missing.getMessage());
    }

    @Test
    void logoutRevokesToken() {
        AuthService.LoginResult result = authService.register(
                new AuthService.RegisterCommand("alice", "password123", "Alice", null));
        authService.logout(result.token());
        AuthService.AuthException ex = assertThrows(AuthService.AuthException.class,
                () -> authService.authenticate(result.token(), null));
        assertTrue(ex.getMessage().contains("未登录"));
    }

    @Test
    void authenticateRejectsNonMemberOrg() {
        AuthService.LoginResult alice = authService.register(
                new AuthService.RegisterCommand("alice", "password123", "Alice", null));
        AuthService.LoginResult bob = authService.register(
                new AuthService.RegisterCommand("bob", "password123", "Bob", null));
        AuthService.AuthException ex = assertThrows(AuthService.AuthException.class,
                () -> authService.authenticate(alice.token(), bob.currentOrg().id()));
        assertTrue(ex.getMessage().contains("不属于该组织"));
    }

    @Test
    void lastAdminCannotBeDemotedOrRemoved() {
        AuthService.LoginResult alice = authService.register(
                new AuthService.RegisterCommand("alice", "password123", "Alice", null));
        Long orgId = alice.currentOrg().id();
        AuthContext.set(new AuthContext.Principal(alice.user().getId(), "alice", "Alice", orgId, AuthContext.ROLE_ADMIN));
        try {
            assertThrows(RuntimeException.class,
                    () -> orgService.updateRole(orgId, alice.user().getId(), AuthContext.ROLE_VIEWER));
            assertThrows(RuntimeException.class,
                    () -> orgService.removeMember(orgId, alice.user().getId()));
        } finally {
            AuthContext.clear();
        }
    }

    @Test
    void adminCanAddMemberAndChangeRole() {
        AuthService.LoginResult alice = authService.register(
                new AuthService.RegisterCommand("alice", "password123", "Alice", null));
        AuthService.LoginResult bob = authService.register(
                new AuthService.RegisterCommand("bob", "password123", "Bob", null));
        Long orgId = alice.currentOrg().id();
        AuthContext.set(new AuthContext.Principal(alice.user().getId(), "alice", "Alice", orgId, AuthContext.ROLE_ADMIN));
        try {
            var added = orgService.addMember(orgId, "bob", "editor");
            assertEquals("editor", added.get("role"));
            assertNotNull(memberMapper.select(orgId, bob.user().getId()));
            orgService.updateRole(orgId, bob.user().getId(), "viewer");
            assertEquals("viewer", memberMapper.select(orgId, bob.user().getId()).getRole());
            orgService.removeMember(orgId, bob.user().getId());
            assertNull(memberMapper.select(orgId, bob.user().getId()));
        } finally {
            AuthContext.clear();
        }
    }
}
