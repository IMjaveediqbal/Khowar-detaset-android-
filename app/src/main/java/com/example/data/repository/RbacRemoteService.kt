package com.example.data.repository

import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.tasks.await

/**
 * Client gateway for privileged RBAC operations.
 * Authorization is performed by Firebase Functions, never by this class.
 */
class RbacRemoteService(
    private val functions: FirebaseFunctions = FirebaseFunctions.getInstance()
) {
    suspend fun getMyRbac(): Result<Pair<String, String>> = runCatching {
        val result = functions.getHttpsCallable("getMyRbac").call().await()
        val data = result.data as? Map<*, *> ?: error("Invalid RBAC response.")
        val uid = data["uid"]?.toString().orEmpty()
        val role = data["role"]?.toString()?.uppercase().orEmpty()
        require(uid.isNotBlank() && role.isNotBlank()) { "Invalid RBAC identity." }
        uid to role
    }

    suspend fun setUserRole(targetUid: String, role: String, reason: String): Result<Unit> = runCatching {
        require(targetUid.isNotBlank()) { "Target user is required." }
        require(reason.trim().length >= 5) { "A role-change reason is required." }
        functions.getHttpsCallable("setUserRole").call(mapOf("targetUid" to targetUid, "role" to role.uppercase(), "reason" to reason.trim())).await()
        Unit
    }

    /** Creates an ADMIN account that must replace its temporary password; returns the created email. */
    suspend fun provisionManagedAccount(email: String, temporaryPassword: String, displayName: String, region: String): Result<String> = runCatching {
        val normalized = email.trim().lowercase()
        val result = functions.getHttpsCallable("provisionManagedAccount").call(mapOf(
            "email" to normalized,
            "temporaryPassword" to temporaryPassword,
            "displayName" to displayName.trim(),
            "region" to region.trim()
        )).await()
        (result.data as? Map<*, *>)?.get("email")?.toString() ?: normalized
    }

    /** Closes all open reports on a record; [removeRecord] also withdraws it from the public and research dataset. */
    suspend fun resolveDatasetReports(collection: String, recordId: String, notes: String, removeRecord: Boolean): Result<Unit> = runCatching {
        require(notes.trim().length in 5..4000) { "Resolution notes must be 5–4000 characters." }
        functions.getHttpsCallable("resolveDatasetReports").call(mapOf(
            "collection" to collection, "recordId" to recordId, "notes" to notes.trim(),
            "outcome" to if (removeRecord) "REMOVE" else "KEEP"
        )).await()
        Unit
    }

    suspend fun completeManagedPasswordChange(): Result<Unit> = runCatching {
        functions.getHttpsCallable("completeManagedPasswordChange").call().await()
        Unit
    }

    suspend fun transitionDataStage(collection: String, recordId: String, targetStage: String, comments: String = "", confidenceScore: Int = 0): Result<Unit> = runCatching {
        require(collection.isNotBlank()) { "Dataset collection is required." }
        require(recordId.isNotBlank()) { "Record ID is required." }
        functions.getHttpsCallable("transitionDataStage").call(mapOf("collection" to collection.lowercase(), "recordId" to recordId, "targetStage" to targetStage.uppercase(), "comments" to comments, "confidenceScore" to confidenceScore)).await()
        Unit
    }
}
