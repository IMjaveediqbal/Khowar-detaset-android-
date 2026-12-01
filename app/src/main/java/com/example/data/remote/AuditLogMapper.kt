package com.example.data.remote

import com.example.data.model.AuditLog

/**
 * Converts server-written `auditLogs` documents into readable ledger entries.
 * Each backend action stores different fields, so details are composed per action.
 */
object AuditLogMapper {
    fun fromFirestore(id: String, data: Map<String, Any?>): AuditLog {
        fun str(key: String) = data[key]?.toString()?.trim().orEmpty()
        val action = str("action")
        val collection = str("collection")
        val recordId = str("recordId")
        val record = if (collection.isNotEmpty()) "$collection/$recordId" else recordId
        val (entityType, entityId) = when {
            collection.isNotEmpty() -> collection to recordId
            str("targetUid").isNotEmpty() -> "user" to str("targetUid")
            str("version").isNotEmpty() -> "dataset_version" to str("version")
            else -> "" to ""
        }
        val details = when (action) {
            "ROLE_CHANGED" -> "Role ${str("previousRole")} → ${str("newRole")}" + note(str("reason"))
            "REVIEW" -> "Review ${str("decision")} on $record"
            "DATA_STAGE_TRANSITION" -> "Stage ${str("previousStage")} → ${str("newStage")} on $record" + note(str("comments"))
            "WITHDRAW_CONSENT" -> "Consent withdrawn for $record"
            "CREATE_DATASET_DRAFT" -> "Draft release ${str("version")} created"
            "RESOLVE_REPORTS" -> "Reports resolved on $record" + (if (str("outcome") == "REMOVE") " (record removed)" else "") + note(str("notes"))
            "SUPER_ADMIN_BOOTSTRAPPED" -> "Super admin granted to ${str("targetEmail").ifEmpty { str("targetUid") }} by bootstrap script"
            "MANAGED_ACCOUNT_PROVISIONED" -> "${str("role").ifEmpty { "Managed" }} account provisioned for ${str("targetEmail").ifEmpty { str("targetUid") }}"
            "MANAGED_ACCOUNT_PASSWORD_CHANGED" -> "Temporary password replaced"
            else -> listOf(str("notes"), str("reason"), str("comments")).firstOrNull { it.isNotEmpty() }
                ?: action.ifEmpty { "Unknown action" }
        }
        return AuditLog(
            id = id,
            actorId = str("actorUid"),
            actorName = str("actorUid"),
            action = action,
            entityType = entityType,
            entityId = entityId,
            details = details,
            createdAt = (data["createdAt"] as? Number)?.toLong() ?: 0L
        )
    }

    /** "MANAGED_ACCOUNT_PROVISIONED" -> "Managed account provisioned". */
    fun label(action: String): String =
        action.lowercase().split('_').filter { it.isNotEmpty() }.joinToString(" ").replaceFirstChar { it.uppercase() }

    private fun note(text: String) = if (text.isEmpty()) "" else " — $text"
}
