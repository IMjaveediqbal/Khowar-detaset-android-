package com.example.ui.screens

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.data.model.AuditLog
import com.example.data.model.DatasetVersion
import com.example.data.model.ModerationReport
import com.example.data.model.User
import com.example.data.model.UserRole
import com.example.data.remote.AuditLogMapper
import com.example.security.RbacPermission
import com.example.security.RbacPolicy
import com.example.ui.components.EmptyStateView
import com.example.ui.theme.*
import com.example.ui.viewmodel.KhowarViewModel
import java.security.SecureRandom
import java.text.DateFormat
import java.util.Date

private enum class AdminTab { USERS, REPORTS, RELEASES, AUDIT }

/** Open reports for one record; resolving acts on all of them at once on the server. */
private data class ReportGroup(val collection: String, val recordId: String, val reports: List<ModerationReport>) {
    val key get() = "$collection/$recordId"
}

@Composable
fun AdminScreen(viewModel: KhowarViewModel, modifier: Modifier = Modifier) {
    val currentUser by viewModel.currentUser.collectAsState()
    val users by viewModel.allUsers.collectAsState()
    val auditLogs by viewModel.allAuditLogs.collectAsState()
    val versions by viewModel.datasetVersions.collectAsState()
    val reports by viewModel.pendingModerationReports.collectAsState()
    var tab by rememberSaveable { mutableStateOf(AdminTab.USERS) }
    var userQuery by rememberSaveable { mutableStateOf("") }
    var showReleaseDialog by rememberSaveable { mutableStateOf(false) }
    var showProvisionDialog by rememberSaveable { mutableStateOf(false) }
    var roleTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var resolveTargetKey by rememberSaveable { mutableStateOf<String?>(null) }
    val actorRole = currentUser?.role

    if (!RbacPolicy.canOpenAdminConsole(actorRole)) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyStateView(title = "Administrator access required", subtitle = "This workspace is protected by server-authoritative RBAC.")
        }
        return
    }

    val canManageUsers = RbacPolicy.can(actorRole, RbacPermission.MANAGE_USERS)
    val canRelease = RbacPolicy.can(actorRole, RbacPermission.RELEASE_DATASET)
    val canModerate = RbacPolicy.can(actorRole, RbacPermission.MODERATE_COMMUNITY)
    val canAudit = RbacPolicy.can(actorRole, RbacPermission.VIEW_AUDIT_LOGS)
    // Each tab is shown only to roles its server data and actions allow (moderators: Reports only).
    val tabs = AdminTab.entries.filter {
        when (it) {
            AdminTab.USERS -> canManageUsers
            AdminTab.REPORTS -> canModerate
            AdminTab.RELEASES -> canRelease
            AdminTab.AUDIT -> canAudit
        }
    }
    val activeTab = if (tab in tabs) tab else tabs.first()
    val namesById = remember(users) { users.associate { it.id to it.displayName.ifBlank { it.email } } }
    fun nameOf(uid: String) = namesById[uid] ?: when {
        uid == "bootstrap-script" -> "Bootstrap script"
        uid.length > 10 -> "${uid.take(8)}…"
        else -> uid.ifBlank { "Unknown" }
    }
    val sortedUsers = remember(users) { users.sortedWith(compareByDescending<User> { it.role.ordinal }.thenBy { it.displayName.lowercase() }) }
    val visibleUsers = remember(sortedUsers, userQuery) {
        val q = userQuery.trim()
        if (q.isEmpty()) sortedUsers else sortedUsers.filter { it.displayName.contains(q, true) || it.email.contains(q, true) || it.username.contains(q, true) }
    }
    val reportGroups = remember(reports) {
        reports.groupBy { it.recordType to it.recordId }
            .map { (key, list) -> ReportGroup(key.first, key.second, list.sortedByDescending { it.createdAt }) }
            .sortedByDescending { group -> group.reports.maxOf { it.createdAt } }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = CoralAccent, modifier = Modifier.size(22.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(if (canManageUsers) "Administration" else "Moderation", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                        Text("${currentUser?.displayName.orEmpty()} · ${actorRole?.name.orEmpty()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { viewModel.retrySync(); viewModel.showStatus("Refreshing administration data from the server…") }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh from server")
                    }
                }
                ScrollableTabRow(selectedTabIndex = tabs.indexOf(activeTab), edgePadding = 0.dp, containerColor = Color.Transparent, contentColor = TealAccent) {
                    tabs.forEach { t ->
                        when (t) {
                            AdminTab.USERS -> AdminTabItem(activeTab == t, "Users", users.size) { tab = t }
                            AdminTab.REPORTS -> AdminTabItem(activeTab == t, "Reports", reportGroups.size, highlight = reportGroups.isNotEmpty()) { tab = t }
                            AdminTab.RELEASES -> AdminTabItem(activeTab == t, "Releases", versions.size) { tab = t }
                            AdminTab.AUDIT -> AdminTabItem(activeTab == t, "Audit log", null) { tab = t }
                        }
                    }
                }
            }
        }

        LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (activeTab) {
                AdminTab.USERS -> {
                    item(key = "users-toolbar") {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = userQuery, onValueChange = { userQuery = it }, singleLine = true,
                                placeholder = { Text("Search name or email") },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                modifier = Modifier.weight(1f)
                            )
                            if (canManageUsers) {
                                FilledTonalButton(onClick = { showProvisionDialog = true }, shape = RoundedCornerShape(8.dp)) {
                                    Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("New admin", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    if (visibleUsers.isEmpty()) item(key = "users-empty") {
                        EmptyStateView(
                            title = if (users.isEmpty()) "No accounts synced yet" else "No matching accounts",
                            subtitle = if (users.isEmpty()) "Account profiles download during sync. Tap refresh to sync now." else "No account matches \"${userQuery.trim()}\".",
                            icon = Icons.Outlined.PersonSearch
                        )
                    } else items(visibleUsers, key = { it.id }) { u ->
                        val isSelf = u.id == currentUser?.id
                        val editable = canManageUsers && !isSelf && RbacPolicy.assignableRoles(actorRole, u.role).isNotEmpty()
                        UserRowCard(user = u, isSelf = isSelf, canEditRole = editable, onRoleChange = { roleTargetId = u.id })
                    }
                }
                AdminTab.REPORTS -> {
                    item(key = "reports-info") {
                        InfoNote("A reported record cannot advance to the next dataset stage until its reports are resolved. Resolving closes every open report on the record: keep the record, or remove it from the public and research dataset. You cannot moderate your own records.")
                    }
                    if (reportGroups.isEmpty()) item(key = "reports-empty") {
                        EmptyStateView(title = "No open reports", subtitle = "Reports submitted by the community appear here after sync.", icon = Icons.Outlined.Flag)
                    } else items(reportGroups, key = { it.key }) { group ->
                        val preview by produceState<String?>(initialValue = null, group.collection, group.recordId) {
                            value = viewModel.recordPreview(group.collection, group.recordId)
                        }
                        ReportGroupCard(group = group, preview = preview, reporterName = ::nameOf, canResolve = canModerate, onResolve = { resolveTargetKey = group.key })
                    }
                }
                AdminTab.RELEASES -> {
                    item(key = "releases-toolbar") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            InfoNote("A draft is an immutable server snapshot of approved, consented, research-ready records (pilot limit: 100 per collection). Creating a draft does not publish it.")
                            if (canRelease && versions.isNotEmpty()) {
                                Button(onClick = { showReleaseDialog = true }, colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen, contentColor = Navy900), shape = RoundedCornerShape(8.dp)) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("New draft release", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    if (versions.isEmpty()) item(key = "releases-empty") {
                        EmptyStateView(
                            title = "No releases yet",
                            subtitle = "Create a draft once records have reached the research-ready stage.",
                            icon = Icons.Outlined.Inventory2,
                            actionText = if (canRelease) "Create draft release" else null,
                            onAction = if (canRelease) ({ showReleaseDialog = true }) else null
                        )
                    } else items(versions, key = { it.id }) { v -> DatasetVersionCard(v, createdByName = nameOf(v.createdBy)) }
                }
                AdminTab.AUDIT -> {
                    if (auditLogs.isEmpty()) item(key = "audit-empty") {
                        EmptyStateView(title = "No audit entries yet", subtitle = "Privileged actions are recorded by the server and appear here after sync.", icon = Icons.Outlined.History)
                    } else {
                        item(key = "audit-count") { Text("Newest ${auditLogs.size} entries", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        items(auditLogs, key = { it.id }) { log -> AuditLogItemCard(log, actorName = nameOf(log.actorId)) }
                    }
                }
            }
        }
    }

    if (showReleaseDialog) {
        CreateReleaseDialog(viewModel = viewModel, existingVersions = versions.map { it.versionNumber }.toSet(), onDismiss = { showReleaseDialog = false })
    }
    if (showProvisionDialog) {
        ProvisionAccountDialog(viewModel = viewModel, onDismiss = { showProvisionDialog = false })
    }
    val roleTarget = roleTargetId?.let { id -> users.firstOrNull { it.id == id } }
    if (roleTarget != null) {
        RoleChangeDialog(viewModel = viewModel, actorRole = actorRole, targetUser = roleTarget, onDismiss = { roleTargetId = null })
    }
    val resolveTarget = resolveTargetKey?.let { key -> reportGroups.firstOrNull { it.key == key } }
    if (resolveTarget != null) {
        ResolveReportsDialog(viewModel = viewModel, group = resolveTarget, onDismiss = { resolveTargetKey = null })
    }
}

@Composable
private fun AdminTabItem(selected: Boolean, label: String, count: Int?, highlight: Boolean = false, onClick: () -> Unit) {
    Tab(selected = selected, onClick = onClick, text = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label)
            if (count != null) {
                Spacer(Modifier.width(6.dp))
                Badge(containerColor = if (highlight) AmberAccent else MaterialTheme.colorScheme.surfaceVariant, contentColor = if (highlight) Navy900 else MaterialTheme.colorScheme.onSurfaceVariant) {
                    Text(count.toString())
                }
            }
        }
    })
}

@Composable
private fun InfoNote(text: String) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)).padding(10.dp)) {
        Icon(Icons.Outlined.Info, contentDescription = null, tint = TealAccent, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AdminCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(10.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth()
    ) { Column(modifier = Modifier.padding(12.dp), content = content) }
}

@Composable
fun AuditLogItemCard(log: AuditLog, actorName: String) {
    AdminCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(32.dp).clip(CircleShape).background(Navy800)) {
                Icon(imageVector = auditIcon(log), contentDescription = null, tint = TealAccent, modifier = Modifier.size(16.dp))
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(AuditLogMapper.label(log.action), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Text(log.details, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                Text("By $actorName · ${relativeTime(log.createdAt)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun auditIcon(log: AuditLog): ImageVector = when (log.action) {
    "REVIEW" -> if (log.details.contains("APPROVED")) Icons.Default.Check else Icons.Default.RateReview
    "ROLE_CHANGED" -> Icons.Default.ManageAccounts
    "MANAGED_ACCOUNT_PROVISIONED" -> Icons.Default.PersonAdd
    "MANAGED_ACCOUNT_PASSWORD_CHANGED" -> Icons.Default.Key
    "CREATE_DATASET_DRAFT" -> Icons.Default.Inventory2
    "DATA_STAGE_TRANSITION" -> Icons.Default.Timeline
    "RESOLVE_REPORTS" -> Icons.Default.Flag
    "WITHDRAW_CONSENT" -> Icons.Default.RemoveCircleOutline
    else -> Icons.Default.History
}

@Composable
fun UserRowCard(user: User, isSelf: Boolean, canEditRole: Boolean, onRoleChange: () -> Unit) {
    AdminCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(user.displayName.ifBlank { "Unnamed account" }, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (isSelf) {
                        Spacer(Modifier.width(6.dp))
                        Text("You", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = TealAccent)
                    }
                }
                Text(user.email, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (user.region.isNotBlank()) Text(user.region, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(onClick = onRoleChange, enabled = canEditRole, shape = RoundedCornerShape(6.dp), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                Text(user.role.name, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                if (canEditRole) {
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Default.Edit, contentDescription = "Change role of ${user.displayName}", modifier = Modifier.size(12.dp))
                } else if (!isSelf) {
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Default.Lock, contentDescription = "Protected role", modifier = Modifier.size(12.dp))
                }
            }
        }
    }
}

@Composable
private fun ReportGroupCard(group: ReportGroup, preview: String?, reporterName: (String) -> String, canResolve: Boolean, onResolve: () -> Unit) {
    AdminCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Flag, contentDescription = null, tint = CoralAccent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("${collectionLabel(group.collection)} · ${group.reports.size} open report${if (group.reports.size == 1) "" else "s"}", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text("ID ${group.recordId}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(preview ?: "Record is not cached on this device. Sync to load it.", fontSize = 12.sp, color = if (preview == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface, maxLines = 3, overflow = TextOverflow.Ellipsis)
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
        group.reports.take(3).forEach { report ->
            Column(Modifier.padding(bottom = 6.dp)) {
                if (report.category.isNotBlank()) Text(report.category, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AmberAccent)
                Text(report.description, fontSize = 12.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                Text("Reported by ${reporterName(report.reporterId)} · ${relativeTime(report.createdAt)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (group.reports.size > 3) Text("+${group.reports.size - 3} more", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (canResolve) {
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                FilledTonalButton(onClick = onResolve, shape = RoundedCornerShape(8.dp)) {
                    Icon(Icons.Default.TaskAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Resolve", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun DatasetVersionCard(version: DatasetVersion, createdByName: String) {
    AdminCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.NewReleases, contentDescription = null, tint = EmeraldGreen, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(version.versionNumber, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            val draft = version.status.equals("DRAFT", ignoreCase = true)
            Surface(color = if (draft) AmberAccent.copy(alpha = 0.2f) else EmeraldGreen.copy(alpha = 0.2f), shape = RoundedCornerShape(4.dp)) {
                Text(version.status.ifBlank { "UNKNOWN" }, color = if (draft) AmberAccent else EmeraldGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(version.releaseName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        if (version.description.isNotBlank()) Text(version.description, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.height(8.dp))
        Text("${version.recordCount} records in snapshot", fontSize = 11.sp, color = EmeraldGreen, fontWeight = FontWeight.Medium)
        Text("Created by $createdByName · ${absoluteTime(version.createdAt)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DialogFrame(title: String, subtitle: String, content: @Composable ColumnScope.() -> Unit) {
    Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable
private fun DialogActions(busy: Boolean, error: String, confirmText: String, busyText: String, enabled: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
    Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") }
        Spacer(Modifier.width(8.dp))
        Button(onClick = onConfirm, enabled = enabled && !busy) {
            if (busy) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(if (busy) busyText else confirmText)
        }
    }
}

private val emailPattern = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")

@Composable
fun ProvisionAccountDialog(viewModel: KhowarViewModel, onDismiss: () -> Unit) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var displayName by rememberSaveable { mutableStateOf("") }
    var region by rememberSaveable { mutableStateOf("Chitral") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val emailValid = emailPattern.matches(email.trim())
    val passwordValid = password.length in 12..128
    val nameValid = displayName.trim().length in 2..100
    val regionValid = region.isNotBlank() && region.length <= 100

    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        DialogFrame("Create administrator account", "Creates an Admin account only; Super Admin cannot be created from the app. The account has no administrator authority until its owner signs in and replaces the temporary password.") {
            OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true, enabled = !busy,
                isError = email.isNotBlank() && !emailValid, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(password, { password = it }, label = { Text("Temporary password") }, singleLine = true, enabled = !busy,
                isError = password.isNotEmpty() && !passwordValid,
                supportingText = { Text("12–128 characters. Share it privately.") },
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = if (showPassword) "Hide password" else "Show password")
                    }
                },
                modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { password = generateTemporaryPassword(); showPassword = true }, enabled = !busy) {
                Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Generate strong password")
            }
            OutlinedTextField(displayName, { displayName = it }, label = { Text("Display name") }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(region, { region = it }, label = { Text("Region / community") }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
            DialogActions(busy, error, "Create account", "Creating…", emailValid && passwordValid && nameValid && regionValid, onDismiss) {
                busy = true
                error = ""
                viewModel.provisionAdminAccount(email, password, displayName, region) { result ->
                    busy = false
                    result.onSuccess { onDismiss() }.onFailure { error = it.message ?: "Account could not be created." }
                }
            }
        }
    }
}

private fun generateTemporaryPassword(): String {
    val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789-_!@#%"
    val random = SecureRandom()
    return (1..16).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
}

private val versionPattern = Regex("^[A-Za-z0-9._-]{1,64}$")

@Composable
fun CreateReleaseDialog(viewModel: KhowarViewModel, existingVersions: Set<String>, onDismiss: () -> Unit) {
    var tag by rememberSaveable { mutableStateOf(if (existingVersions.isEmpty()) "v1.0.0" else "") }
    var name by rememberSaveable { mutableStateOf("") }
    var desc by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val tagError = when {
        tag.isBlank() -> null
        !versionPattern.matches(tag.trim()) -> "Use letters, numbers, dot, dash or underscore (max 64)."
        tag.trim() in existingVersions -> "This version already exists."
        else -> null
    }
    val valid = tag.isNotBlank() && tagError == null && name.trim().length in 1..160 && desc.length <= 4000

    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        DialogFrame("Create draft release", "The server snapshots approved, consented, research-ready records with a SHA-256 checksum. Drafts are not published.") {
            OutlinedTextField(tag, { tag = it }, label = { Text("Version tag") }, singleLine = true, enabled = !busy,
                isError = tagError != null, supportingText = if (tagError != null) { { Text(tagError) } } else null, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(name, { name = it }, label = { Text("Release title") }, singleLine = true, enabled = !busy,
                placeholder = { Text("e.g. Chitral Valley initial corpus") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(desc, { desc = it }, label = { Text("Description (optional)") }, enabled = !busy, minLines = 2, modifier = Modifier.fillMaxWidth())
            DialogActions(busy, error, "Create draft", "Creating…", valid, onDismiss) {
                busy = true
                error = ""
                viewModel.createDatasetRelease(tag, name, desc) { result ->
                    busy = false
                    result.onSuccess { onDismiss() }.onFailure { error = it.message ?: "Draft could not be created." }
                }
            }
        }
    }
}

@Composable
fun RoleChangeDialog(viewModel: KhowarViewModel, actorRole: UserRole?, targetUser: User, onDismiss: () -> Unit) {
    val options = remember(actorRole, targetUser.role) { RbacPolicy.assignableRoles(actorRole, targetUser.role) }
    var selected by rememberSaveable { mutableStateOf<UserRole?>(null) }
    var reason by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        DialogFrame("Change role: ${targetUser.displayName}", "Currently ${targetUser.role.name}. The server verifies the change, updates the account's claims and records it in the audit log.") {
            options.forEach { role ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()
                    .selectable(selected = selected == role, enabled = !busy, role = Role.RadioButton, onClick = { selected = role })
                    .padding(vertical = 6.dp)) {
                    RadioButton(selected = selected == role, onClick = null, enabled = !busy)
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(role.name, fontWeight = FontWeight.Medium)
                        Text(roleDescription(role), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (selected == UserRole.ADMIN) {
                Text("Admins can manage users, appoint other admins, resolve reports and create releases.", fontSize = 11.sp, color = CoralAccent, fontWeight = FontWeight.SemiBold)
            }
            OutlinedTextField(reason, { reason = it }, label = { Text("Reason (recorded in audit log)") }, enabled = !busy,
                isError = reason.isNotEmpty() && reason.trim().length < 5, supportingText = { Text("5–1000 characters") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            DialogActions(busy, error, "Change role", "Saving…", selected != null && reason.trim().length in 5..1000, onDismiss) {
                val role = selected ?: return@DialogActions
                busy = true
                error = ""
                viewModel.updateUserRole(targetUser.id, role, reason.trim()) { result ->
                    busy = false
                    result.onSuccess { onDismiss() }.onFailure { error = it.message ?: "Role change was rejected." }
                }
            }
        }
    }
}

@Composable
private fun ResolveReportsDialog(viewModel: KhowarViewModel, group: ReportGroup, onDismiss: () -> Unit) {
    var notes by rememberSaveable { mutableStateOf("") }
    var removeRecord by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        DialogFrame("Resolve ${group.reports.size} report${if (group.reports.size == 1) "" else "s"}", "${collectionLabel(group.collection)} ${group.recordId}. All open reports on this record close with these notes.") {
            OutcomeOption(selected = !removeRecord, enabled = !busy, title = "Keep the record", detail = "The reports were unfounded or the issue is fixed. The record may move through review stages again.") { removeRecord = false }
            OutcomeOption(selected = removeRecord, enabled = !busy, title = "Remove from the dataset", detail = "Unpublishes the record and excludes it from research exports. Devices that downloaded it delete their copy on next sync. Existing draft snapshots are not changed.") { removeRecord = true }
            OutlinedTextField(notes, { notes = it }, label = { Text("Resolution notes") }, enabled = !busy,
                placeholder = { Text("What was checked and decided") },
                isError = notes.isNotEmpty() && notes.trim().length < 5, supportingText = { Text("5–4000 characters, recorded in the audit log") },
                minLines = 3, modifier = Modifier.fillMaxWidth())
            DialogActions(busy, error, if (removeRecord) "Remove record" else "Keep record", "Resolving…", notes.trim().length in 5..4000, onDismiss) {
                busy = true
                error = ""
                viewModel.resolveModerationReports(group.collection, group.recordId, notes, removeRecord) { result ->
                    busy = false
                    result.onSuccess { onDismiss() }.onFailure { error = it.message ?: "Reports could not be resolved." }
                }
            }
        }
    }
}

@Composable
private fun OutcomeOption(selected: Boolean, enabled: Boolean, title: String, detail: String, onSelect: () -> Unit) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()
        .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
        .padding(vertical = 4.dp)) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, fontWeight = FontWeight.Medium)
            Text(detail, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun collectionLabel(collection: String) = when (collection) {
    "lexicon" -> "Word"
    "sentences" -> "Sentence"
    "speech" -> "Recording"
    "stories" -> "Story"
    "knowledge" -> "Cultural knowledge"
    "images" -> "Image"
    else -> collection.ifBlank { "Record" }
}

private fun relativeTime(millis: Long): String =
    if (millis <= 0) "time unknown" else DateUtils.getRelativeTimeSpanString(millis, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

private fun absoluteTime(millis: Long): String =
    if (millis <= 0) "date unknown" else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))

private fun roleDescription(role: UserRole): String = when (role) {
    UserRole.VISITOR -> "Public browsing only"
    UserRole.CONTRIBUTOR -> "Submit and manage contributions"
    UserRole.VALIDATOR -> "Peer validation of submissions"
    UserRole.EXPERT -> "Linguistic and cultural expert verification"
    UserRole.RESEARCHER -> "Research access and exports"
    UserRole.MODERATOR -> "Community moderation and reports"
    UserRole.DATA_STEWARD -> "Research quality and metadata"
    UserRole.AUDITOR -> "Audit history"
    UserRole.ADMIN -> "Platform governance and administration"
    UserRole.SUPER_ADMIN -> "Full platform authority"
}
