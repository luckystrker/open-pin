package com.openpin.ui

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.activityViewModels
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.openpin.protocol.gateway.AuthConfig
import com.openpin.protocol.gateway.AuthType
import com.openpin.protocol.gateway.ConfirmationPolicy
import com.openpin.protocol.gateway.Endpoint
import com.openpin.protocol.gateway.EndpointType
import com.openpin.ui.databinding.DialogEndpointBinding
import java.util.UUID

/** Add/edit one webhook or agent endpoint. Secrets are write-only. */
class EndpointEditorDialog : DialogFragment() {

    private var _binding: DialogEndpointBinding? = null
    private val binding get() = _binding!!
    private val model: MainViewModel by activityViewModels()

    private var existing: Endpoint? = null
    private var type = EndpointType.WEBHOOK
    private var policy = ConfirmationPolicy.VOICE
    private var authType = AuthType.NONE
    private var cloudConfigured = false

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        _binding = DialogEndpointBinding.inflate(LayoutInflater.from(requireContext()))
        existing = model.endpoint(arguments?.getString(ARG_ID))
        setupDropdowns()
        prefill()
        applyVisibility()

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(
                if (existing == null) R.string.endpoint_editor_add
                else R.string.endpoint_editor_edit
            )
            .setView(binding.root)
            .setPositiveButton(R.string.action_save, null)
            .setNegativeButton(R.string.action_cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { save(dialog) }
        }
        dialog.setOnDismissListener { _binding = null }
        return dialog
    }

    private fun setupDropdowns() {
        val context = requireContext()
        binding.dropdownEndpointType.setAdapter(
            ArrayAdapter(
                context,
                android.R.layout.simple_dropdown_item_1line,
                listOf(getString(R.string.endpoint_type_webhook), getString(R.string.endpoint_type_agent)),
            )
        )
        binding.dropdownEndpointType.setOnItemClickListener { _, _, position, _ ->
            type = if (position == 0) EndpointType.WEBHOOK else EndpointType.OPENAI_COMPATIBLE
            applyVisibility()
        }
        binding.dropdownPolicy.setAdapter(
            ArrayAdapter(
                context,
                android.R.layout.simple_dropdown_item_1line,
                listOf(
                    getString(R.string.policy_voice),
                    getString(R.string.policy_app),
                    getString(R.string.policy_none),
                ),
            )
        )
        binding.dropdownPolicy.setOnItemClickListener { _, _, position, _ ->
            policy = when (position) {
                0 -> ConfirmationPolicy.VOICE
                1 -> ConfirmationPolicy.APP
                else -> ConfirmationPolicy.NONE
            }
        }
        binding.dropdownAuth.setAdapter(
            ArrayAdapter(
                context,
                android.R.layout.simple_dropdown_item_1line,
                listOf(
                    getString(R.string.auth_none),
                    getString(R.string.auth_bearer),
                    getString(R.string.auth_header),
                    getString(R.string.auth_basic),
                ),
            )
        )
        binding.dropdownAuth.setOnItemClickListener { _, _, position, _ ->
            authType = when (position) {
                1 -> AuthType.BEARER
                2 -> AuthType.HEADER
                3 -> AuthType.BASIC
                else -> AuthType.NONE
            }
            applyVisibility()
        }
    }

    private fun prefill() {
        val ep = existing
        val context = requireContext()
        type = ep?.type ?: EndpointType.WEBHOOK
        policy = ep?.effectivePolicy ?: ConfirmationPolicy.VOICE
        authType = ep?.auth?.type ?: AuthType.NONE

        binding.inputEndpointName.setText(ep?.name.orEmpty())
        binding.dropdownEndpointType.setText(
            getString(
                if (type == EndpointType.WEBHOOK) R.string.endpoint_type_webhook
                else R.string.endpoint_type_agent
            ),
            false,
        )
        binding.inputEndpointUrl.setText(
            when (type) {
                EndpointType.WEBHOOK -> ep?.url.orEmpty()
                EndpointType.OPENAI_COMPATIBLE -> ep?.baseUrl.orEmpty()
            }
        )
        binding.inputEndpointMethod.setText(ep?.method ?: "POST")
        binding.dropdownPolicy.setText(
            getString(
                when (policy) {
                    ConfirmationPolicy.VOICE -> R.string.policy_voice
                    ConfirmationPolicy.APP -> R.string.policy_app
                    ConfirmationPolicy.NONE -> R.string.policy_none
                }
            ),
            false,
        )
        binding.dropdownAuth.setText(
            getString(
                when (authType) {
                    AuthType.NONE -> R.string.auth_none
                    AuthType.BEARER -> R.string.auth_bearer
                    AuthType.HEADER -> R.string.auth_header
                    AuthType.BASIC -> R.string.auth_basic
                }
            ),
            false,
        )
        binding.inputHeaderName.setText(ep?.auth?.headerName.orEmpty())
        binding.inputAuthUser.setText(ep?.auth?.user.orEmpty())
        binding.inputAgentModel.setText(ep?.model ?: "gpt-4o-mini")
        binding.inputSystemPrompt.setText(ep?.systemPrompt.orEmpty())
        binding.inputPayloadTemplate.setText(ep?.payloadTemplate.orEmpty())
        binding.inputResultExtract.setText(ep?.resultExtract.orEmpty())
        binding.switchTtsResult.isChecked = ep?.ttsResult ?: true
        binding.switchEnabled.isChecked = ep?.enabled ?: true

        val masked = ep?.let { model.maskedSecret(it) }.orEmpty()
        binding.textEndpointSecretHint.text =
            if (masked.isNotBlank()) getString(R.string.endpoint_secret_set, masked)
            else getString(R.string.endpoint_secret_missing)
        if (masked.isNotBlank()) {
            binding.inputAuthToken.hint = getString(R.string.endpoint_secret_keep)
        }
        cloudConfigured = model.cloudSettings().configured
        binding.layoutEndpointUrl.hint = context.getString(
            if (type == EndpointType.WEBHOOK) R.string.field_url else R.string.field_base_url
        )
    }

    private fun applyVisibility() {
        val webhook = type == EndpointType.WEBHOOK
        binding.layoutEndpointMethod.visibility = if (webhook) View.VISIBLE else View.GONE
        binding.layoutPayloadTemplate.visibility = if (webhook) View.VISIBLE else View.GONE
        binding.layoutResultExtract.visibility = if (webhook) View.VISIBLE else View.GONE
        binding.layoutAgentModel.visibility = if (webhook) View.GONE else View.VISIBLE
        binding.layoutSystemPrompt.visibility = if (webhook) View.GONE else View.VISIBLE
        binding.layoutEndpointUrl.hint = getString(
            if (webhook) R.string.field_url else R.string.field_base_url
        )
        binding.layoutHeaderName.visibility =
            if (authType == AuthType.HEADER) View.VISIBLE else View.GONE
        binding.layoutAuthUser.visibility =
            if (authType == AuthType.BASIC) View.VISIBLE else View.GONE
        binding.layoutAuthPassword.visibility =
            if (authType == AuthType.BASIC) View.VISIBLE else View.GONE
        binding.layoutAuthToken.visibility =
            if (authType == AuthType.NONE) View.GONE else View.VISIBLE
        binding.textEndpointSecretHint.visibility =
            if (authType != AuthType.NONE || (!webhook && !cloudConfigured)) View.VISIBLE
            else View.GONE
    }

    private fun save(dialog: Dialog) {
        val name = binding.inputEndpointName.text?.toString().orEmpty().trim()
        if (name.isEmpty()) {
            binding.inputEndpointName.error = getString(R.string.validation_name)
            return
        }
        val url = binding.inputEndpointUrl.text?.toString().orEmpty().trim()
        if (url.isEmpty() || !url.startsWith("http://") && !url.startsWith("https://")) {
            binding.inputEndpointUrl.error = getString(R.string.validation_url)
            return
        }
        val id = existing?.id ?: UUID.randomUUID().toString()
        if (authType == AuthType.HEADER &&
            binding.inputHeaderName.text?.toString()?.trim().isNullOrEmpty()
        ) {
            binding.inputHeaderName.error = getString(R.string.validation_header)
            return
        }
        val auth = if (authType == AuthType.NONE) null else AuthConfig(
            type = authType,
            tokenRef = existing?.auth?.tokenRef,
            headerName = binding.inputHeaderName.text?.toString()?.trim()
                ?.takeIf { it.isNotEmpty() },
            user = binding.inputAuthUser.text?.toString()?.trim()
                ?.takeIf { it.isNotEmpty() },
            passwordRef = existing?.auth?.passwordRef,
        )
        val endpoint = Endpoint(
            id = id,
            name = name,
            type = type,
            enabled = binding.switchEnabled.isChecked,
            confirmation = policy,
            method = binding.inputEndpointMethod.text?.toString()
                ?.trim()?.uppercase()?.ifBlank { "POST" } ?: "POST",
            url = if (type == EndpointType.WEBHOOK) url else "",
            auth = auth,
            payloadTemplate = binding.inputPayloadTemplate.text?.toString()
                ?.takeIf { type == EndpointType.WEBHOOK && it.isNotBlank() },
            resultExtract = binding.inputResultExtract.text?.toString()
                ?.takeIf { type == EndpointType.WEBHOOK && it.isNotBlank() },
            baseUrl = if (type == EndpointType.OPENAI_COMPATIBLE) url else "",
            model = binding.inputAgentModel.text?.toString()?.trim()
                ?.ifBlank { "gpt-4o-mini" } ?: "gpt-4o-mini",
            systemPrompt = binding.inputSystemPrompt.text?.toString()
                ?.takeIf { type == EndpointType.OPENAI_COMPATIBLE && it.isNotBlank() },
            apiKeyRef = existing?.apiKeyRef
                ?: model.cloudSettings().apiKeyRef.takeIf { type == EndpointType.OPENAI_COMPATIBLE },
            ttsResult = binding.switchTtsResult.isChecked,
        )
        model.saveEndpoint(
            endpoint,
            secret = binding.inputAuthToken.text?.toString()?.takeIf { it.isNotBlank() },
            password = binding.inputAuthPassword.text?.toString()?.takeIf { it.isNotBlank() },
        )
        dialog.dismiss()
    }

    companion object {
        private const val ARG_ID = "endpoint_id"

        fun newInstance(id: String?): EndpointEditorDialog = EndpointEditorDialog().apply {
            arguments = Bundle().apply { putString(ARG_ID, id) }
        }
    }
}
