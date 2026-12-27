package com.ecut.agentops.service;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.mapper.OrgMemberMapper;
import com.ecut.agentops.mapper.OrganizationMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;

/** 组织邀请服务集成测试（H2 内存库）。 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class InvitationServiceTest {

    @Autowired private AuthService authService;
    @Autowired private InvitationService invitationService;
    @Autowired private OrgMemberMapper memberMapper;
    @Autowired private OrganizationMapper orgMapper;
    @Autowired private ManagedTopologyService managedTopologyService;

    private AuthContext.Principal principal(AuthService.LoginResult login, String role) {
        return new AuthContext.Principal(login.user().getId(), login.user().getUsername(),
                login.user().getDisplayName(), login.currentOrg().id(), role);
    }

    @Test
    void adminCreatesAndListsInviteWithoutPlaintextCode() {
        AuthService.LoginResult alice = authService.register(
                new AuthService.RegisterCommand("alice", "password123", "Alice", null));
        AuthContext.set(principal(alice, AuthContext.ROLE_ADMIN));
        try {
            InvitationService.CreatedInvite created = invitationService.create(alice.currentOrg().id(), "viewer", 7);
            assertNotNull(created.code());
            assertTrue(created.code().matches("AOP-[A-Z0-9]{4}-[A-Z0-9]{4}"));
            assertEquals("viewer", created.invite().role());
            assertFalse(created.invite().revoked());
            var list = invitationService.list(alice.currentOrg().id());
            assertEquals(1, list.size());
            // 列表视图（InviteView）没有明文 code 字段
            assertFalse(java.util.Arrays.stream(InvitationService.InviteView.class.getRecordComponents())
                    .anyMatch(c -> c.getName().equals("code")));
        } finally {
            AuthContext.clear();
        }
    }

    @Test
    void nonAdminCannotCreateInvite() {
        AuthService.LoginResult alice = authService.register(
                new AuthService.RegisterCommand("alice", "password123", "Alice", null));
        AuthService.LoginResult bob = authService.register(
                new AuthService.RegisterCommand("bob", "password123", "Bob", null));
        authService.addMember(alice.currentOrg().id(), bob.user().getId(), AuthContext.ROLE_VIEWER, java.time.LocalDateTime.now());
        AuthContext.set(principal(bob, AuthContext.ROLE_VIEWER));
        try {
            var ex = assertThrows(RuntimeException.class,
                    () -> invitationService.create(alice.currentOrg().id(), "viewer", 7));
            assertTrue(ex.getMessage().contains("仅组织 admin"));
        } finally {
            AuthContext.clear();
        }
    }

    @Test
    void previewValidAndRevokedInvite() {
        AuthService.LoginResult alice = authService.register(
                new AuthService.RegisterCommand("alice", "password123", "Alice", null));
        AuthContext.set(principal(alice, AuthContext.ROLE_ADMIN));
        InvitationService.CreatedInvite created;
        try {
            created = invitationService.create(alice.currentOrg().id(), "editor", 7);
        } finally {
            AuthContext.clear();
        }
        var preview = invitationService.preview(created.code());
        assertTrue(preview.valid());
        assertEquals(alice.currentOrg().id(), preview.orgId());
        assertEquals("editor", preview.role());
        assertNotNull(preview.orgName());

        AuthContext.set(principal(alice, AuthContext.ROLE_ADMIN));
        try {
            invitationService.revoke(alice.currentOrg().id(), created.invite().id());
        } finally {
            AuthContext.clear();
        }
        var afterRevoke = invitationService.preview(created.code());
        assertFalse(afterRevoke.valid());
        assertNull(afterRevoke.orgName());
    }

    @Test
    void registerWithInviteCodeJoinsOrgAsInvitedRoleWithoutPersonalOrg() {
        AuthService.LoginResult alice = authService.register(
                new AuthService.RegisterCommand("alice", "password123", "Alice", null));
        AuthContext.set(principal(alice, AuthContext.ROLE_ADMIN));
        InvitationService.CreatedInvite created;
        try {
            created = invitationService.create(alice.currentOrg().id(), "viewer", 7);
        } finally {
            AuthContext.clear();
        }
        long orgCountBefore = orgMapper.count();
        AuthService.LoginResult carol = authService.register(new AuthService.RegisterCommand(
                "carol", "password123", "Carol", null, created.code(), null));
        assertEquals(alice.currentOrg().id(), carol.currentOrg().id());
        assertEquals("viewer", carol.currentOrg().role());
        assertEquals(1, carol.orgs().size());
        assertEquals(orgCountBefore, orgMapper.count(), "带邀请码注册不应创建个人组织");
        assertNotNull(memberMapper.select(alice.currentOrg().id(), carol.user().getId()));
    }

    @Test
    void registerWithInvalidInviteCodeIsRejected() {
        authService.register(new AuthService.RegisterCommand("alice", "password123", "Alice", null));
        assertThrows(RuntimeException.class, () -> authService.register(new AuthService.RegisterCommand(
                "dave", "password123", "Dave", null, "AOP-NOPE-NOPE", null)));
        // 无效邀请码不创建用户：登录应失败
        assertThrows(AuthService.AuthException.class, () -> authService.login("dave", "password123"));
    }

    @Test
    void acceptInviteSwitchesSessionOrgAndIsIdempotent() {
        AuthService.LoginResult alice = authService.register(
                new AuthService.RegisterCommand("alice", "password123", "Alice", null));
        AuthContext.set(principal(alice, AuthContext.ROLE_ADMIN));
        InvitationService.CreatedInvite created;
        try {
            created = invitationService.create(alice.currentOrg().id(), "viewer", 7);
        } finally {
            AuthContext.clear();
        }
        AuthService.LoginResult bob = authService.register(
                new AuthService.RegisterCommand("bob", "password123", "Bob", null));
        assertNotEquals(alice.currentOrg().id(), bob.currentOrg().id());

        var accepted = invitationService.accept(created.code(), bob.token(), bob.user().getId());
        assertFalse(accepted.alreadyMember());
        assertEquals(alice.currentOrg().id(), accepted.orgId());
        assertEquals("viewer", accepted.role());
        var auth = authService.authenticate(bob.token(), null);
        assertEquals(alice.currentOrg().id(), auth.orgId());
        assertEquals("viewer", auth.role());
        var again = invitationService.accept(created.code(), bob.token(), bob.user().getId());
        assertTrue(again.alreadyMember());
    }

    @Test
    void newUserOrgIsInitializedWithConnectorsAndTopology() {
        authService.register(new AuthService.RegisterCommand("alice", "password123", "Alice", null));
        AuthService.LoginResult bob = authService.register(new AuthService.RegisterCommand(
                "bob", "password123", "Bob", null, null, "运维一组"));
        assertEquals("运维一组", bob.currentOrg().name());
        AuthContext.set(principal(bob, AuthContext.ROLE_ADMIN));
        try {
            // 新组织拓扑懒初始化在 currentView 中可写（不再因只读事务 500）
            var view = managedTopologyService.currentView();
            assertNotNull(view);
            assertEquals(1, view.versionNo());
            assertEquals(7, view.nodes().size());
        } finally {
            AuthContext.clear();
        }
    }
}
