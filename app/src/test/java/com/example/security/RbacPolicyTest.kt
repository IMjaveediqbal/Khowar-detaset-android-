package com.example.security

import com.example.data.model.UserRole
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RbacPolicyTest {
    @Test fun contributorCannotValidateOrManageUsers() {
        assertFalse(RbacPolicy.can(UserRole.CONTRIBUTOR, RbacPermission.VALIDATE_COMMUNITY))
        assertFalse(RbacPolicy.can(UserRole.CONTRIBUTOR, RbacPermission.MANAGE_USERS))
    }

    @Test fun validatorCanValidateButNotRelease() {
        assertTrue(RbacPolicy.can(UserRole.VALIDATOR, RbacPermission.VALIDATE_COMMUNITY))
        assertFalse(RbacPolicy.can(UserRole.VALIDATOR, RbacPermission.VERIFY_EXPERT))
        assertFalse(RbacPolicy.can(UserRole.VALIDATOR, RbacPermission.RELEASE_DATASET))
    }

    @Test fun expertCanResearchButCannotRelease() {
        assertTrue(RbacPolicy.can(UserRole.EXPERT, RbacPermission.VERIFY_EXPERT))
        assertTrue(RbacPolicy.can(UserRole.EXPERT, RbacPermission.ACCESS_RESEARCH_HUB))
        assertFalse(RbacPolicy.can(UserRole.EXPERT, RbacPermission.RELEASE_DATASET))
    }

    @Test fun researcherCannotModerate() {
        assertTrue(RbacPolicy.can(UserRole.RESEARCHER, RbacPermission.ACCESS_RESEARCH_HUB))
        assertFalse(RbacPolicy.can(UserRole.RESEARCHER, RbacPermission.MODERATE_COMMUNITY))
    }

    @Test fun onlyAdministratorsRelease() {
        assertTrue(RbacPolicy.can(UserRole.ADMIN, RbacPermission.RELEASE_DATASET))
        assertTrue(RbacPolicy.can(UserRole.SUPER_ADMIN, RbacPermission.MANAGE_SECURITY))
        assertFalse(RbacPolicy.can(UserRole.MODERATOR, RbacPermission.RELEASE_DATASET))
    }

    @Test fun consoleOpensForAdministratorsAndModeratorsOnly() {
        for (role in listOf(UserRole.ADMIN, UserRole.SUPER_ADMIN, UserRole.MODERATOR)) assertTrue(RbacPolicy.canOpenAdminConsole(role))
        for (role in listOf(UserRole.VISITOR, UserRole.CONTRIBUTOR, UserRole.VALIDATOR, UserRole.EXPERT, UserRole.RESEARCHER, UserRole.DATA_STEWARD, UserRole.AUDITOR)) assertFalse(RbacPolicy.canOpenAdminConsole(role))
        assertFalse(RbacPolicy.canOpenAdminConsole(null))
        // Moderators reach only the moderation queue, never user management or releases.
        assertFalse(RbacPolicy.can(UserRole.MODERATOR, RbacPermission.MANAGE_USERS))
        assertFalse(RbacPolicy.can(UserRole.MODERATOR, RbacPermission.VIEW_AUDIT_LOGS))
    }

    @Test fun roleChangeAffordancesMirrorServerPolicy() {
        // Admins manage non-admin accounts and may appoint admins.
        assertTrue(UserRole.ADMIN in RbacPolicy.assignableRoles(UserRole.ADMIN, UserRole.CONTRIBUTOR))
        assertTrue(UserRole.VALIDATOR in RbacPolicy.assignableRoles(UserRole.ADMIN, UserRole.CONTRIBUTOR))
        // Admins cannot modify other admins; only a super admin can.
        assertTrue(RbacPolicy.assignableRoles(UserRole.ADMIN, UserRole.ADMIN).isEmpty())
        assertTrue(UserRole.CONTRIBUTOR in RbacPolicy.assignableRoles(UserRole.SUPER_ADMIN, UserRole.ADMIN))
        // Super admin is never assignable and never modifiable; visitor is never assignable.
        assertTrue(RbacPolicy.assignableRoles(UserRole.SUPER_ADMIN, UserRole.SUPER_ADMIN).isEmpty())
        for (actor in listOf(UserRole.ADMIN, UserRole.SUPER_ADMIN)) {
            assertFalse(UserRole.SUPER_ADMIN in RbacPolicy.assignableRoles(actor, UserRole.CONTRIBUTOR))
            assertFalse(UserRole.VISITOR in RbacPolicy.assignableRoles(actor, UserRole.CONTRIBUTOR))
        }
        // The current role is not offered as a "change", and non-admins can change nothing.
        assertFalse(UserRole.CONTRIBUTOR in RbacPolicy.assignableRoles(UserRole.ADMIN, UserRole.CONTRIBUTOR))
        assertTrue(RbacPolicy.assignableRoles(UserRole.MODERATOR, UserRole.CONTRIBUTOR).isEmpty())
        assertTrue(RbacPolicy.assignableRoles(null, UserRole.CONTRIBUTOR).isEmpty())
    }

    @Test fun adminsCanAssignAdminButNeverSuperAdmin() {
        assertTrue(com.example.data.model.RbacPolicy.canAssignRole(UserRole.ADMIN, UserRole.ADMIN))
        assertFalse(com.example.data.model.RbacPolicy.canAssignRole(UserRole.ADMIN, UserRole.SUPER_ADMIN))
        assertFalse(com.example.data.model.RbacPolicy.canAssignRole(UserRole.SUPER_ADMIN, UserRole.SUPER_ADMIN))
    }
}
