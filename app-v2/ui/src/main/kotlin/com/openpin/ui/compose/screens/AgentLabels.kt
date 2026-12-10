package com.openpin.ui.compose.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.openpin.protocol.gateway.CommandStatus
import com.openpin.protocol.gateway.ConfirmationPolicy
import com.openpin.ui.R
@Composable
fun commandStatusLabel(status: CommandStatus): String = stringResource(
    when (status) {
        CommandStatus.PENDING_CONFIRM -> R.string.command_status_pending
        CommandStatus.QUEUED -> R.string.command_status_queued
        CommandStatus.DISPATCHING -> R.string.command_status_dispatching
        CommandStatus.SUCCESS -> R.string.command_status_success
        CommandStatus.FAILED -> R.string.command_status_failed
        CommandStatus.CANCELLED -> R.string.command_status_cancelled
        CommandStatus.REJECTED -> R.string.command_status_rejected
        CommandStatus.DRY_RUN -> R.string.command_status_dry_run
    }
)

@Composable
fun policyLabel(policy: ConfirmationPolicy): String = stringResource(
    when (policy) {
        ConfirmationPolicy.NONE -> R.string.policy_none
        ConfirmationPolicy.APP -> R.string.policy_app
        ConfirmationPolicy.VOICE -> R.string.policy_voice
    }
)

@Composable
fun auditActionLabel(action: String): String {
    val id = when (action.uppercase()) {
        "SUBMITTED" -> R.string.audit_action_submitted
        "CONFIRM_DECISION" -> R.string.audit_action_confirm_decision
        "CANCELLED" -> R.string.audit_action_cancelled
        "DISPATCH" -> R.string.audit_action_dispatch
        "DRY_RUN" -> R.string.audit_action_dry_run
        "REJECTED" -> R.string.audit_action_rejected
        "RETRY" -> R.string.audit_action_retry
        else -> null
    }
    return if (id != null) stringResource(id) else action.lowercase().replace('_', ' ')
}

@Composable
fun auditOutcomeLabel(outcome: String): String {
    val id = when (outcome.lowercase()) {
        "accepted" -> R.string.audit_outcome_accepted
        "rejected" -> R.string.audit_outcome_rejected
        "cancelled" -> R.string.audit_outcome_cancelled
        "timeout" -> R.string.audit_outcome_timeout
        "unknown_endpoint" -> R.string.audit_outcome_unknown_endpoint
        "queue_full" -> R.string.audit_outcome_queue_full
        "requested" -> R.string.audit_outcome_requested
        "request_error" -> R.string.audit_outcome_request_error
        "simulated" -> R.string.audit_outcome_simulated
        "network", "cancelled_network" -> R.string.audit_outcome_network
        "http_error" -> R.string.audit_outcome_http_error
        "success" -> R.string.audit_outcome_success
        "expired" -> R.string.audit_outcome_expired
        "ok" -> R.string.audit_outcome_ok
        "failed", "error" -> R.string.audit_outcome_failed
        "app" -> R.string.audit_outcome_policy_app
        "voice" -> R.string.audit_outcome_policy_voice
        "none" -> R.string.audit_outcome_policy_none
        "app_cancel" -> R.string.audit_outcome_app_cancel
        "device_cancel" -> R.string.audit_outcome_device_cancel
        "user_cancel" -> R.string.audit_outcome_user_cancel
        "device_disconnected" -> R.string.audit_outcome_device_disconnected
        else -> null
    }
    return if (id != null) stringResource(id) else outcome
}
