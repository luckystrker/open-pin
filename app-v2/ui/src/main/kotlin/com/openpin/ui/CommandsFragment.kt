package com.openpin.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.openpin.protocol.gateway.Command
import com.openpin.protocol.gateway.Endpoint
import com.openpin.ui.databinding.DialogCommandBinding
import com.openpin.ui.databinding.FragmentCommandsBinding
import kotlinx.coroutines.launch

class CommandsFragment : Fragment() {

    private var _binding: FragmentCommandsBinding? = null
    private val binding get() = _binding!!
    private val model: MainViewModel by activityViewModels()

    private lateinit var endpointAdapter: EndpointAdapter
    private lateinit var commandAdapter: CommandAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentCommandsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        endpointAdapter = EndpointAdapter(
            onToggle = { endpoint, enabled -> model.setEndpointEnabled(endpoint.id, enabled) },
            onEdit = { endpoint -> openEditor(endpoint) },
            onDelete = { endpoint -> confirmDelete(endpoint) },
        )
        binding.recyclerEndpoints.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerEndpoints.adapter = endpointAdapter

        commandAdapter = CommandAdapter(
            onClick = { command -> showCommand(command) },
            onRetry = { command -> model.retryCommand(command.id) },
        )
        binding.recyclerCommands.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerCommands.adapter = commandAdapter

        binding.buttonAddEndpoint.setOnClickListener { openEditor(null) }
        binding.switchDryRun.setOnCheckedChangeListener { _, checked ->
            model.setDryRun(checked)
        }

        observe()
    }

    private fun observe() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    model.endpoints.collect { endpoints ->
                        endpointAdapter.submitList(endpoints)
                        binding.textEndpointsEmpty.visibility =
                            if (endpoints.isEmpty()) View.VISIBLE else View.GONE
                    }
                }
                launch {
                    model.commands.collect { commands ->
                        commandAdapter.submitList(commands)
                        binding.textCommandsEmpty.visibility =
                            if (commands.isEmpty()) View.VISIBLE else View.GONE
                    }
                }
                launch {
                    model.dryRun.collect { enabled ->
                        binding.switchDryRun.setOnCheckedChangeListener(null)
                        binding.switchDryRun.isChecked = enabled
                        binding.switchDryRun.setOnCheckedChangeListener { _, checked ->
                            model.setDryRun(checked)
                        }
                    }
                }
            }
        }
    }

    private fun openEditor(endpoint: Endpoint?) {
        EndpointEditorDialog.newInstance(endpoint?.id)
            .show(parentFragmentManager, "endpoint-editor")
    }

    private fun confirmDelete(endpoint: Endpoint) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.endpoint_delete_title)
            .setMessage(R.string.endpoint_delete_message)
            .setPositiveButton(R.string.action_delete) { _, _ -> model.deleteEndpoint(endpoint.id) }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showCommand(command: Command) {
        val dialogBinding = DialogCommandBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.command_detail_title)
            .setView(dialogBinding.root)
            .setNegativeButton(R.string.action_close, null)
            .create()

        dialogBinding.textDialogCommandMeta.text = buildString {
            append(Formatters.dateTime(command.createdAtMs))
            append(" · ")
            append(command.status.name.lowercase().replace('_', ' '))
            command.endpointId?.let {
                append(" · ")
                append(it)
            }
        }
        command.result?.takeIf { it.isNotBlank() }?.let {
            dialogBinding.textDialogCommandResultLabel.visibility = View.VISIBLE
            dialogBinding.textDialogCommandResult.visibility = View.VISIBLE
            dialogBinding.textDialogCommandResult.text = it
        }
        command.error?.takeIf { it.isNotBlank() }?.let {
            dialogBinding.textDialogCommandErrorLabel.visibility = View.VISIBLE
            dialogBinding.textDialogCommandError.visibility = View.VISIBLE
            dialogBinding.textDialogCommandError.text = it
        }

        dialog.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val detail = model.commandDetail(command.id) ?: return@launch
            if (detail.audit.isEmpty() || !dialog.isShowing) return@launch
            dialogBinding.textDialogCommandAuditLabel.visibility = View.VISIBLE
            dialogBinding.textDialogCommandAudit.visibility = View.VISIBLE
            dialogBinding.textDialogCommandAudit.text = detail.audit.joinToString("\n") {
                Formatters.time(it.createdAtMs) + "  " +
                    it.action.lowercase().replace('_', ' ') + " · " + it.outcome
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
