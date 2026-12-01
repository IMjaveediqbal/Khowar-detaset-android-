package com.example.data.remote

import org.junit.Assert.assertEquals
import org.junit.Test

class AuditLogMapperTest {
    @Test fun roleChangeShowsTransitionReasonAndTargetUser() {
        val log = AuditLogMapper.fromFirestore("a1", mapOf(
            "action" to "ROLE_CHANGED", "actorUid" to "admin", "targetUid" to "user-7",
            "previousRole" to "CONTRIBUTOR", "newRole" to "VALIDATOR", "reason" to "Trusted reviewer", "createdAt" to 42L
        ))
        assertEquals("Role CONTRIBUTOR → VALIDATOR — Trusted reviewer", log.details)
        assertEquals("user", log.entityType)
        assertEquals("user-7", log.entityId)
        assertEquals("admin", log.actorId)
        assertEquals(42L, log.createdAt)
    }

    @Test fun recordActionsReferenceTheRecord() {
        val review = AuditLogMapper.fromFirestore("a2", mapOf("action" to "REVIEW", "collection" to "lexicon", "recordId" to "w1", "decision" to "APPROVED"))
        assertEquals("Review APPROVED on lexicon/w1", review.details)
        assertEquals("lexicon", review.entityType)

        val stage = AuditLogMapper.fromFirestore("a3", mapOf("action" to "DATA_STAGE_TRANSITION", "collection" to "speech", "recordId" to "s1", "previousStage" to "RAW", "newStage" to "QUALITY_CHECKED"))
        assertEquals("Stage RAW → QUALITY_CHECKED on speech/s1", stage.details)
    }

    @Test fun releaseAndProvisioningEntriesAreNotBlank() {
        assertEquals("Draft release v1 created", AuditLogMapper.fromFirestore("a4", mapOf("action" to "CREATE_DATASET_DRAFT", "version" to "v1")).details)
        assertEquals("ADMIN account provisioned for new@example.org",
            AuditLogMapper.fromFirestore("a5", mapOf("action" to "MANAGED_ACCOUNT_PROVISIONED", "role" to "ADMIN", "targetUid" to "u", "targetEmail" to "new@example.org")).details)
    }

    @Test fun moderationOutcomeAndBootstrapAreDescribed() {
        assertEquals("Reports resolved on images/i1 (record removed) — Offensive",
            AuditLogMapper.fromFirestore("m1", mapOf("action" to "RESOLVE_REPORTS", "collection" to "images", "recordId" to "i1", "outcome" to "REMOVE", "notes" to "Offensive")).details)
        assertEquals("Reports resolved on images/i2 — Fine",
            AuditLogMapper.fromFirestore("m2", mapOf("action" to "RESOLVE_REPORTS", "collection" to "images", "recordId" to "i2", "outcome" to "KEEP", "notes" to "Fine")).details)
        val bootstrap = AuditLogMapper.fromFirestore("b1", mapOf("action" to "SUPER_ADMIN_BOOTSTRAPPED", "actorUid" to "bootstrap-script", "targetUid" to "u1", "targetEmail" to "owner@example.org"))
        assertEquals("Super admin granted to owner@example.org by bootstrap script", bootstrap.details)
        assertEquals("user", bootstrap.entityType)
    }

    @Test fun unknownActionsFallBackToAvailableText() {
        assertEquals("Custom note", AuditLogMapper.fromFirestore("a6", mapOf("action" to "SOMETHING_NEW", "notes" to "Custom note")).details)
        assertEquals("SOMETHING_NEW", AuditLogMapper.fromFirestore("a7", mapOf("action" to "SOMETHING_NEW")).details)
        assertEquals(0L, AuditLogMapper.fromFirestore("a8", emptyMap()).createdAt)
    }

    @Test fun actionLabelIsReadable() {
        assertEquals("Managed account provisioned", AuditLogMapper.label("MANAGED_ACCOUNT_PROVISIONED"))
        assertEquals("Review", AuditLogMapper.label("REVIEW"))
    }
}
