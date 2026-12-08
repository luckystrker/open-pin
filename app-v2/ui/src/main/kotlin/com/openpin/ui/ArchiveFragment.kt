package com.openpin.ui

import android.media.MediaPlayer
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.openpin.archive.SessionEntity
import com.openpin.ui.databinding.DialogSessionBinding
import com.openpin.ui.databinding.FragmentArchiveBinding
import kotlinx.coroutines.launch

class ArchiveFragment : Fragment() {

    private var _binding: FragmentArchiveBinding? = null
    private val binding get() = _binding!!
    private val model: MainViewModel by activityViewModels()

    private lateinit var adapter: SessionAdapter
    private var player: MediaPlayer? = null
    private var playerDialog: AlertDialog? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentArchiveBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        adapter = SessionAdapter { showDetail(it) }
        binding.recyclerSessions.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerSessions.adapter = adapter

        binding.buttonAsk.setOnClickListener {
            ask()
        }
        binding.inputSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                ask()
                true
            } else {
                false
            }
        }

        observe()
    }

    private fun ask() {
        val question = binding.inputSearch.text?.toString().orEmpty().trim()
        if (question.isEmpty()) {
            binding.inputSearchLayout.error = getString(R.string.archive_ask_hint)
            return
        }
        binding.inputSearchLayout.error = null
        hideKeyboard()
        model.askArchive(question)
    }

    private fun observe() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    model.sessions.collect { sessions ->
                        adapter.submitList(sessions)
                        binding.textSessionsCount.text =
                            getString(R.string.archive_count, sessions.size)
                        binding.textArchiveEmpty.visibility =
                            if (sessions.isEmpty()) View.VISIBLE else View.GONE
                    }
                }
                launch {
                    model.asking.collect { asking ->
                        binding.progressAsk.visibility =
                            if (asking) View.VISIBLE else View.GONE
                        binding.buttonAsk.isEnabled = !asking
                    }
                }
                launch {
                    model.answer.collect { answer ->
                        if (answer == null) {
                            binding.cardAnswer.visibility = View.GONE
                            return@collect
                        }
                        binding.cardAnswer.visibility = View.VISIBLE
                        binding.textAnswer.text = answer.text
                        binding.textCitations.text = if (answer.citations.isEmpty()) {
                            getString(R.string.archive_answer_no_citations)
                        } else {
                            getString(
                                R.string.archive_answer_citations,
                                answer.citations.joinToString(", ") { Formatters.shortId(it) },
                            )
                        }
                    }
                }
            }
        }
    }

    private fun showDetail(session: SessionEntity) {
        val dialogBinding = DialogSessionBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.session_detail_title)
            .setView(dialogBinding.root)
            .setNegativeButton(R.string.action_close, null)
            .create()
        dialog.show()

        dialogBinding.textDialogSessionMeta.text = buildString {
            append(Formatters.dateTime(session.startedAtMs))
            append(" · ")
            append(Formatters.duration(session.durationMs))
            if (session.storedOffline) append(" · ").append(getString(R.string.session_offline))
        }
        dialogBinding.textDialogSessionTranscript.text = session.transcript
            ?.takeIf { it.isNotBlank() }
            ?: getString(
                if (session.audioPath != null) R.string.session_audio_only
                else R.string.transcript_empty
            )
        dialogBinding.textDialogSessionSummary.visibility = View.GONE
        dialogBinding.textDialogSessionSummaryLabel.visibility = View.GONE
        dialogBinding.buttonDialogPlay.visibility =
            if (session.audioPath != null) View.VISIBLE else View.GONE
        dialogBinding.buttonDialogSummary.isEnabled = !session.transcript.isNullOrBlank()
        dialogBinding.buttonDialogSummary.alpha =
            if (session.transcript.isNullOrBlank()) 0.4f else 1f
        dialogBinding.buttonDialogTranscribe.visibility =
            if (session.audioPath != null && session.transcript.isNullOrBlank())
                View.VISIBLE else View.GONE

        dialogBinding.buttonDialogPlay.setOnClickListener {
            val path = session.audioPath ?: return@setOnClickListener
            play(path, dialog)
        }
        dialogBinding.buttonDialogSummary.setOnClickListener {
            dialogBinding.textDialogSessionSummaryLabel.visibility = View.VISIBLE
            dialogBinding.textDialogSessionSummary.visibility = View.VISIBLE
            dialogBinding.textDialogSessionSummary.setText(R.string.session_summary_loading)
            viewLifecycleOwner.lifecycleScope.launch {
                val text = model.summarizeSession(session.id)
                if (dialog.isShowing) {
                    dialogBinding.textDialogSessionSummary.text =
                        text ?: getString(R.string.summary_failed)
                }
            }
        }
        dialogBinding.buttonDialogTranscribe.setOnClickListener {
            dialogBinding.textDialogSessionTranscript.setText(R.string.ask_loading)
            dialogBinding.buttonDialogTranscribe.isEnabled = false
            viewLifecycleOwner.lifecycleScope.launch {
                val text = model.transcribeSession(session.id)
                if (dialog.isShowing) {
                    if (text != null) {
                        dialogBinding.textDialogSessionTranscript.text = text
                        dialogBinding.buttonDialogTranscribe.visibility = View.GONE
                        dialogBinding.buttonDialogSummary.isEnabled = true
                        dialogBinding.buttonDialogSummary.alpha = 1f
                    } else {
                        dialogBinding.textDialogSessionTranscript.setText(R.string.transcript_empty)
                        dialogBinding.buttonDialogTranscribe.isEnabled = true
                    }
                }
            }
        }
        dialogBinding.buttonDialogDelete.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.session_delete_title)
                .setMessage(R.string.session_delete_message)
                .setPositiveButton(R.string.action_delete) { _, _ ->
                    model.deleteSession(session.id)
                    dialog.dismiss()
                }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
        }
        dialog.setOnDismissListener {
            if (playerDialog === dialog) {
                player?.release()
                player = null
                playerDialog = null
            }
        }
    }

    private fun play(path: String, dialog: AlertDialog) {
        player?.release()
        player = try {
            MediaPlayer().apply {
                setDataSource(path)
                setOnCompletionListener {
                    it.release()
                    if (playerDialog === dialog) {
                        player = null
                        playerDialog = null
                    }
                }
                prepare()
                start()
            }.also { playerDialog = dialog }
        } catch (e: Exception) {
            Snackbar.make(binding.root, "Не удалось воспроизвести запись", Snackbar.LENGTH_LONG)
                .show()
            null
        }
    }

    private fun hideKeyboard() {
        val manager = requireContext()
            .getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as InputMethodManager
        manager.hideSoftInputFromWindow(binding.inputSearch.windowToken, 0)
    }

    override fun onDestroyView() {
        player?.release()
        player = null
        playerDialog?.dismiss()
        playerDialog = null
        super.onDestroyView()
        _binding = null
    }
}
