package com.calypsan.listenup.web.features.admin

import com.calypsan.listenup.client.presentation.settings.search.SettingId
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.api.dto.auth.RegistrationPolicy
import com.calypsan.listenup.client.domain.model.AdminUserInfo
import com.calypsan.listenup.client.domain.model.InviteInfo
import com.calypsan.listenup.api.dto.auth.PasswordResetRequest
import com.calypsan.listenup.client.presentation.admin.AdminUiState
import com.calypsan.listenup.client.util.relativeLastActive
import com.calypsan.listenup.web.design.EmptyLook
import com.calypsan.listenup.web.design.EmptyState
import com.calypsan.listenup.web.design.focusAsLanding
import com.calypsan.listenup.web.design.ConfirmDialog
import com.calypsan.listenup.web.design.PageHeader
import com.calypsan.listenup.web.design.SelectField
import com.calypsan.listenup.web.design.SelectOption
import com.calypsan.listenup.web.features.settings.SettingRow
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.H2
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.HTMLElement

/**
 * Admin — the people on this server, and the decisions an admin makes about them.
 *
 * Deliberately just the people. `AdminViewModel` covers users, approvals, invites, password resets
 * and the registration policy as one hub; collections, categories, the inbox, backups, imports and
 * server settings are separate ViewModels and arrive as their own pages rather than being crammed
 * behind one sidebar entry because native happens to.
 *
 * **Every action here lands on a real account.** Deleting a user and revoking an invite are not the
 * same weight, so each says what it does before it does it rather than sharing one generic prompt.
 *
 * [landOnPending] is the approvals notification's arrival: the people waiting sit below the policy
 * and, on a server with members, below the fold. When set, the page brings them into view once and
 * puts focus on their heading. Nobody waiting means nothing to land on, so it opens at the top.
 */
@Composable
fun AdminPage(
    state: AdminUiState,
    nowMs: Long,
    onApproveUser: (String) -> Unit,
    onDenyUser: (String) -> Unit,
    onDeleteUser: (String) -> Unit,
    onRevokeInvite: (String) -> Unit,
    onDecidePasswordReset: (String, Boolean) -> Unit,
    onDismissResetCode: () -> Unit,
    onSetRegistrationPolicy: (RegistrationPolicy) -> Unit,
    onClearError: () -> Unit,
    onRetry: () -> Unit,
    onCopyInviteLink: (String) -> Unit,
    onOpenLibrarySettings: () -> Unit,
    onOpenInbox: () -> Unit,
    onOpenServerSettings: () -> Unit,
    onOpenCategories: () -> Unit,
    onOpenCollections: () -> Unit,
    onOpenBackups: () -> Unit,
    onOpenImports: () -> Unit,
    onOpenInvite: () -> Unit,
    onOpenUpload: () -> Unit,
    onOpenOrganize: () -> Unit,
    onOpenUser: (String) -> Unit,
    landOnPending: Boolean = false,
) {
    Div(attrs = { classes("adm") }) {
        PageHeader(title = "People")

        // The other admin surfaces web has. Links rather than sections: each is its own screen
        // with its own loading and failure states, and this page's own KDoc already says why it
        // is deliberately only the people.
        Div(attrs = { classes("adm-links") }) {
            SettingRow(SettingId.LIBRARY_SETTINGS) { AdminLink("Library folders", onOpenLibrarySettings) }
            AdminLink("Inbox", onOpenInbox)
            AdminLink("Server settings", onOpenServerSettings)
            AdminLink("Categories", onOpenCategories)
            AdminLink("Collections", onOpenCollections)
            AdminLink("Backups", onOpenBackups)
            AdminLink("Imports", onOpenImports)
            AdminLink("Upload books", onOpenUpload)
            SettingRow(SettingId.FILE_ORGANIZATION) { AdminLink("File organization", onOpenOrganize) }
            AdminLink("Invite someone", onOpenInvite)
        }

        when (state) {
            is AdminUiState.Loading -> {
                Div(attrs = { classes("skel", "adm-skel") })
            }

            is AdminUiState.Ready -> {
                ReadyContent(
                    state = state,
                    nowMs = nowMs,
                    onApproveUser = onApproveUser,
                    onDenyUser = onDenyUser,
                    onDeleteUser = onDeleteUser,
                    onRevokeInvite = onRevokeInvite,
                    onDecidePasswordReset = onDecidePasswordReset,
                    onDismissResetCode = onDismissResetCode,
                    onSetRegistrationPolicy = onSetRegistrationPolicy,
                    onClearError = onClearError,
                    onRetry = onRetry,
                    onCopyInviteLink = onCopyInviteLink,
                    onOpenUser = onOpenUser,
                    landOnPending = landOnPending,
                )
            }
        }
    }
}

/**
 * One way out of here, to an admin surface that is its own page.
 *
 * Three of these differing only in label and destination was three copies of the same five lines —
 * the shape that drifts the moment one of them gains a class the others do not.
 */
@Composable
private fun AdminLink(
    label: String,
    onClick: () -> Unit,
) {
    Button(
        kind = ButtonKind.Secondary,
        onClick = { onClick() },
        attrs = {
            classes("adm-link")
        },
    ) { Text(label) }
}

/**
 * The loaded page.
 *
 * Split from [AdminPage] because this screen has five sections and two dialogs, and folding it into
 * the state `when` put the whole thing past its complexity limit — the shape [ShelfEditPage] hit for
 * the same reason.
 */
@Composable
@Suppress("LongParameterList")
private fun ReadyContent(
    state: AdminUiState.Ready,
    nowMs: Long,
    onApproveUser: (String) -> Unit,
    onDenyUser: (String) -> Unit,
    onDeleteUser: (String) -> Unit,
    onRevokeInvite: (String) -> Unit,
    onDecidePasswordReset: (String, Boolean) -> Unit,
    onDismissResetCode: () -> Unit,
    onSetRegistrationPolicy: (RegistrationPolicy) -> Unit,
    onClearError: () -> Unit,
    onRetry: () -> Unit,
    onCopyInviteLink: (String) -> Unit,
    onOpenUser: (String) -> Unit,
    landOnPending: Boolean,
) {
    // Spent on the first landing: approving one of two people recomposes the section, and pulling
    // the admin back to it after they have moved on would be the page fighting them.
    var landingPending by remember { mutableStateOf(landOnPending) }
    // Which row a confirm is about, rather than a bare boolean: two dialogs share this screen and
    // each needs to name its subject in the copy.
    var deleting by remember { mutableStateOf<AdminUserInfo?>(null) }
    var revoking by remember { mutableStateOf<InviteInfo?>(null) }
    var denying by remember { mutableStateOf<AdminUserInfo?>(null) }
    var declining by remember { mutableStateOf<PasswordResetRequest?>(null) }

    ErrorBanner(state.error, onRetry, onClearError)

    Section("Who can join") {
        SettingRow(SettingId.REGISTRATION) {
            SelectField(
                label = "Registration",
                value = state.registrationPolicy.name,
                options = POLICY_OPTIONS,
                onSelect = { raw -> raw?.let { onSetRegistrationPolicy(policyOf(it)) } },
            )
        }
    }

    PendingSection(
        state = state,
        land = landingPending,
        onLanded = { landingPending = false },
        onApprove = onApproveUser,
        onAskDeny = { denying = it },
    )
    ResetsSection(
        state,
        nowMs,
        onApprove = { id -> onDecidePasswordReset(id, true) },
        onAskDecline = { declining = it },
    )
    MembersSection(state, onAskRemove = { deleting = it }, onOpenUser = onOpenUser)
    InvitesSection(state, onAskRevoke = { revoking = it }, onCopyLink = onCopyInviteLink)

    DenyAndDeclineDialogs(
        denying = denying,
        declining = declining,
        onDeny = { user ->
            denying = null
            onDenyUser(user.id)
        },
        onDecline = { request ->
            declining = null
            onDecidePasswordReset(request.id, false)
        },
        onDismiss = {
            denying = null
            declining = null
        },
    )

    ConfirmDialog(
        open = deleting != null,
        title = "Remove ${deleting?.displayName ?: deleting?.email ?: "this person"}?",
        // Names what survives and what does not, because "delete user" alone leaves the important
        // question — what happens to what they listened to — unanswered.
        body =
            "They lose access to this server immediately. Their listening history goes with them; " +
                "the books stay in the library.",
        confirmLabel = "Remove",
        onConfirm = {
            deleting?.let { onDeleteUser(it.id) }
            deleting = null
        },
        onDismiss = { deleting = null },
    )

    ConfirmDialog(
        open = revoking != null,
        title = "Revoke this invite?",
        // Deliberately lighter than removing a person: nobody has used it yet, and the copy should
        // not make an undo-able tidy-up feel like the same act.
        body = "The link stops working. You can always send ${revoking?.email ?: "them"} another.",
        confirmLabel = "Revoke invite",
        onConfirm = {
            revoking?.let { onRevokeInvite(it.id) }
            revoking = null
        },
        onDismiss = { revoking = null },
    )

    ResetCodeDialog(
        code = state.resetCodeToConvey,
        recipientName = state.resetCodeRecipientName,
        onDismiss = onDismissResetCode,
    )
}

/**
 * A load that failed, above the half that worked.
 *
 * There is no Error state: a failed load still arrives as Ready, carrying `error` and whatever it
 * did fetch. So this sits above the sections rather than replacing them — a half-loaded page that
 * says which half is missing beats a blank one that says only that something went wrong.
 */
@Composable
private fun ErrorBanner(
    message: String?,
    onRetry: () -> Unit,
    onClearError: () -> Unit,
) {
    if (message == null) return

    Div(attrs = {
        classes("adm-error")
        attr("role", "alert")
    }) {
        Span(attrs = { classes("adm-error-t") }) { Text(message) }
        Button(kind = ButtonKind.Secondary, onClick = { onRetry() }) { Text("Try again") }
        Button(kind = ButtonKind.Secondary, onClick = { onClearError() }) { Text("Dismiss") }
    }
}

/**
 * People who asked to join. Approving is not confirmed — see the spec that says why.
 *
 * [land] scrolls here and focuses the heading as the section mounts — the same arrival Hardcover's
 * "N need a match" makes. The jump is instant, never smooth: it happens as the page opens, and an
 * animated scroll there is motion nobody asked for, reduced-motion preference or not.
 */
@Composable
private fun PendingSection(
    state: AdminUiState.Ready,
    land: Boolean,
    onLanded: () -> Unit,
    onApprove: (String) -> Unit,
    onAskDeny: (AdminUserInfo) -> Unit,
) {
    if (state.pendingUsers.isEmpty()) return

    Section(
        heading = "Waiting for you",
        anchorId = PENDING_SECTION_ID,
        onMounted = { section ->
            if (land) {
                section.scrollIntoView()
                (section.querySelector("h2") as? HTMLElement)?.let(::focusAsLanding)
                onLanded()
            }
        },
    ) {
        state.pendingUsers.forEach { user ->
            key(user.id) {
                PersonRow(user, subtitle = user.email) {
                    Button(
                        kind = ButtonKind.Primary,
                        onClick = { onApprove(user.id) },
                        attrs = {
                            if (state.approvingUserId == user.id) attr(ATTR_DISABLED, "")
                        },
                    ) { Text(if (state.approvingUserId == user.id) "Approving…" else "Approve") }
                    Button(
                        kind = ButtonKind.Secondary,
                        onClick = { onAskDeny(user) },
                        attrs = {
                            if (state.denyingUserId == user.id) attr(ATTR_DISABLED, "")
                        },
                    ) { Text("Deny") }
                }
            }
        }
    }
}

@Composable
private fun ResetsSection(
    state: AdminUiState.Ready,
    nowMs: Long,
    onApprove: (String) -> Unit,
    onAskDecline: (PasswordResetRequest) -> Unit,
) {
    if (state.pendingPasswordResets.isEmpty()) return

    Section("Password reset requests") {
        state.pendingPasswordResets.forEach { request ->
            key(request.id) {
                // One decision at a time: an approval's code is returned once, and a second would replace it unseen.
                ResetRow(request, nowMs, state.decidingPasswordResetId != null, onApprove, onAskDecline)
            }
        }
    }
}

@Composable
private fun MembersSection(
    state: AdminUiState.Ready,
    onAskRemove: (AdminUserInfo) -> Unit,
    onOpenUser: (String) -> Unit,
) {
    Section("Members") {
        if (state.users.isEmpty()) {
            EmptyState(title = "Nobody has joined yet.", look = EmptyLook.Inline)
            return@Section
        }
        state.users.forEach { user ->
            key(user.id) {
                PersonRow(user, subtitle = user.email, onOpen = { onOpenUser(user.id) }) {
                    // The root account is the server's own owner; removing it would leave nobody able
                    // to administer anything, so it is not offered rather than refused.
                    if (!user.isRoot) {
                        Button(
                            kind = ButtonKind.Secondary,
                            onClick = { onAskRemove(user) },
                            label = "Remove ${user.displayName ?: user.email}",
                            attrs = {
                                if (state.deletingUserId == user.id) attr(ATTR_DISABLED, "")
                            },
                        ) { Text("Remove") }
                    }
                }
            }
        }
    }
}

@Composable
private fun InvitesSection(
    state: AdminUiState.Ready,
    onAskRevoke: (InviteInfo) -> Unit,
    onCopyLink: (String) -> Unit,
) {
    if (state.pendingInvites.isEmpty()) return

    Section("Open invites") {
        state.pendingInvites.forEach { invite ->
            key(invite.id) {
                Div(attrs = { classes("adm-row") }) {
                    Div(attrs = { classes(ROW_TEXT) }) {
                        Span(attrs = { classes("adm-row-t") }) { Text(invite.name) }
                        Span(attrs = { classes("adm-row-sub") }) { Text(invite.email) }
                    }
                    Div(attrs = { classes("adm-row-actions") }) {
                        // The link is otherwise shown once, on the page that made it; an admin who
                        // left that page would have to revoke and re-invite to send it again.
                        Button(
                            kind = ButtonKind.Secondary,
                            onClick = { onCopyLink(invite.url) },
                            label = "Copy the invite link for ${invite.email}",
                        ) { Text("Copy link") }
                        Button(
                            kind = ButtonKind.Secondary,
                            onClick = { onAskRevoke(invite) },
                            label = "Revoke the invite for ${invite.email}",
                            attrs = {
                                if (state.revokingInviteId == invite.id) attr(ATTR_DISABLED, "")
                            },
                        ) { Text("Revoke") }
                    }
                }
            }
        }
    }
}

/**
 * The two refusals on this page, each asked first: neither can be undone — the person has to
 * register, or ask for a reset, all over again. Android's and iOS's wording, so the question reads
 * the same on every client.
 */
@Composable
private fun DenyAndDeclineDialogs(
    denying: AdminUserInfo?,
    declining: PasswordResetRequest?,
    onDeny: (AdminUserInfo) -> Unit,
    onDecline: (PasswordResetRequest) -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        open = denying != null,
        title = "Deny registration",
        body =
            "Are you sure you want to deny the registration request from " +
                "${denying?.displayName ?: denying?.email}? They will need to register again.",
        confirmLabel = "Deny",
        onConfirm = { denying?.let(onDeny) },
        onDismiss = onDismiss,
    )

    ConfirmDialog(
        open = declining != null,
        title = "Deny reset",
        body = "Are you sure you want to deny the password reset for ${declining?.displayName}?",
        confirmLabel = "Deny",
        onConfirm = { declining?.let(onDecline) },
        onDismiss = onDismiss,
    )
}

/**
 * The one-time code an approved reset produces.
 *
 * Shown once, by design: the ViewModel surfaces it exactly once so an admin can convey it out of
 * band, and dismissing is what discards it. Rendered as its own dialog rather than inline so it
 * cannot sit on a shared screen after the conversation that needed it — a credential left visible
 * is a credential shared with whoever walks past.
 */
@Composable
private fun ResetCodeDialog(
    code: String?,
    recipientName: String?,
    onDismiss: () -> Unit,
) {
    if (code == null) return

    ConfirmDialog(
        open = true,
        title = "Reset code for ${recipientName ?: "this person"}",
        body = "Read this to them yourself, not over email: $code — it is shown once and cannot be shown again.",
        confirmLabel = "Done",
        onConfirm = onDismiss,
        onDismiss = onDismiss,
    )
}

@Composable
private fun ResetRow(
    request: PasswordResetRequest,
    nowMs: Long,
    deciding: Boolean,
    onApprove: (String) -> Unit,
    onAskDecline: (PasswordResetRequest) -> Unit,
) {
    Div(attrs = { classes("adm-row") }) {
        Div(attrs = { classes(ROW_TEXT) }) {
            Span(attrs = { classes("adm-row-t") }) { Text(request.displayName) }
            Span(attrs = { classes("adm-row-sub") }) { Text(request.email) }
            Span(attrs = { classes("adm-row-when") }) { Text(relativeLastActive(request.requestedAt, nowMs)) }
        }
        Div(attrs = { classes("adm-row-actions") }) {
            Button(
                kind = ButtonKind.Primary,
                onClick = { onApprove(request.id) },
                attrs = {
                    if (deciding) attr(ATTR_DISABLED, "")
                },
            ) { Text("Approve") }
            Button(
                kind = ButtonKind.Secondary,
                onClick = { onAskDecline(request) },
                attrs = {
                    if (deciding) attr(ATTR_DISABLED, "")
                },
            ) { Text("Decline") }
        }
    }
}

@Composable
private fun PersonRow(
    user: AdminUserInfo,
    subtitle: String,
    onOpen: (() -> Unit)? = null,
    actions: @Composable () -> Unit,
) {
    Div(attrs = { classes("adm-row") }) {
        // ⛔ The name is the control, not the whole row: the row already carries Remove (and
        // Approve/Deny for a pending person), and a row-level click would put a destructive button
        // inside a link. Pending and reset rows pass no [onOpen] at all — there is no page for
        // somebody who has not joined yet.
        if (onOpen == null) {
            Div(attrs = { classes(ROW_TEXT) }) { PersonText(user, subtitle, showAccess = false) }
        } else {
            Button(attrs = {
                classes(ROW_TEXT, "adm-row-open")
                attr(ATTR_TYPE, VALUE_BUTTON)
                onClick { onOpen() }
            }) { PersonText(user, subtitle, showAccess = true) }
        }
        Div(attrs = { classes("adm-row-actions") }) { actions() }
    }
}

@Composable
private fun PersonText(
    user: AdminUserInfo,
    subtitle: String,
    showAccess: Boolean,
) {
    Span(attrs = { classes("adm-row-t") }) { Text(user.displayName ?: user.email) }
    Span(attrs = { classes("adm-row-sub") }) { Text(subtitle) }
    // A member's access is their role, or the preset their flags match. Someone still waiting to be
    // approved has no access yet, so their row names none.
    if (showAccess) {
        Span(attrs = { classes("adm-badge", "adm-badge-${user.access.name.lowercase()}") }) {
            Text(accessTitle(user.access))
        }
    }
}

@Composable
private fun Section(
    heading: String,
    anchorId: String? = null,
    onMounted: (HTMLElement) -> Unit = {},
    content: @Composable () -> Unit,
) {
    Div(attrs = {
        classes("adm-section")
        anchorId?.let { id(it) }
        ref { element ->
            onMounted(element)
            onDispose { }
        }
    }) {
        H2(attrs = { classes("adm-section-h") }) { Text(heading) }
        content()
    }
}

/** The pending section's anchor: what the approvals notification lands on. */
internal const val PENDING_SECTION_ID = "adm-pending"

/** The policies, worded as what they mean rather than as their enum names. */
private val POLICY_OPTIONS =
    [
        SelectOption(RegistrationPolicy.OPEN.name, "Anyone can join"),
        SelectOption(RegistrationPolicy.APPROVAL_QUEUE.name, "Anyone can ask, you approve"),
        SelectOption(RegistrationPolicy.CLOSED.name, "Invite only"),
    ]

/** An unrecognised value closes the door rather than opening it. */
internal fun policyOf(raw: String): RegistrationPolicy =
    RegistrationPolicy.entries.firstOrNull { it.name == raw } ?: RegistrationPolicy.CLOSED

/** The outline button — every action here that is not the affirmative one. */
private const val ROW_TEXT = "adm-row-text"

private const val ATTR_DISABLED = "disabled"

private const val ATTR_TYPE = "type"

private const val VALUE_BUTTON = "button"
