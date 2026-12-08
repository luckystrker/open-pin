package com.openpin.ui

import android.animation.ObjectAnimator
import android.os.Bundle
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.openpin.ui.databinding.FragmentCaptureBinding
import kotlinx.coroutines.launch

class CaptureFragment : Fragment() {

    private var _binding: FragmentCaptureBinding? = null
    private val binding get() = _binding!!
    private val model: MainViewModel by activityViewModels()
    private var pulse: ObjectAnimator? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentCaptureBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        observe()
    }

    private fun observe() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { model.capture.collect { renderCapture() } }
                launch { model.status.collect { renderCapture() } }
                launch { model.snapshot.collect { renderCapture() } }
                launch {
                    model.partial.collect { partial ->
                        val visible = partial.isNotBlank()
                        binding.textTranscriptPartialLabel.visibility =
                            if (visible) View.VISIBLE else View.GONE
                        binding.textTranscriptPartial.visibility =
                            if (visible) View.VISIBLE else View.GONE
                        binding.textTranscriptPartial.text = partial
                        renderEmpty()
                    }
                }
                launch {
                    model.finalTranscript.collect { text ->
                        val visible = text.isNotBlank()
                        binding.textTranscriptFinalLabel.visibility =
                            if (visible) View.VISIBLE else View.GONE
                        binding.textTranscriptFinal.visibility =
                            if (visible) View.VISIBLE else View.GONE
                        binding.dividerTranscript.visibility =
                            if (visible && binding.textTranscriptPartial.visibility == View.VISIBLE)
                                View.VISIBLE else View.GONE
                        binding.textTranscriptFinal.text = text
                        renderEmpty()
                    }
                }
            }
        }
    }

    private fun renderEmpty() {
        val empty = binding.textTranscriptPartial.text.isNullOrBlank() &&
            binding.textTranscriptFinal.text.isNullOrBlank()
        binding.textTranscriptEmpty.visibility = if (empty) View.VISIBLE else View.GONE
    }

    private fun renderCapture() {
        val capture = model.capture.value
        val snapshot = model.snapshot.value
        val recording = capture != null || snapshot.recording
        val state = model.status.value?.state

        binding.textCaptureState.setText(
            when {
                recording -> R.string.capture_recording
                state == com.openpin.protocol.Op2Status.State.WAITING -> R.string.capture_processing
                else -> R.string.capture_idle
            }
        )
        if (recording) startPulse() else stopPulse()

        binding.textCaptureMode.text = capture?.let {
            getString(
                R.string.capture_mode_label,
                getString(
                    if (it.mode == "command") R.string.capture_mode_command
                    else R.string.capture_mode_dictation
                ),
            )
        }.orEmpty()

        binding.textCaptureDetail.text = buildString {
            capture?.let {
                append(getString(R.string.capture_session, Formatters.shortId(it.sessionId)))
                append("  ·  ")
            }
            append(
                getString(
                    R.string.capture_chunks,
                    snapshot.chunks,
                    Formatters.bytes(snapshot.pcmBytes),
                )
            )
        }

        if (capture != null) {
            val elapsed = System.currentTimeMillis() - capture.startedAtMs
            binding.chronometer.visibility = View.VISIBLE
            binding.chronometer.base = SystemClock.elapsedRealtime() - elapsed
            binding.chronometer.start()
        } else {
            binding.chronometer.stop()
            binding.chronometer.visibility = View.GONE
        }

        binding.viewRecordDot.alpha = if (recording) 1f else 0.35f
        binding.viewRecordDot.backgroundTintList = androidx.core.content.ContextCompat
            .getColorStateList(
                requireContext(),
                if (recording) R.color.recording else R.color.status_idle,
            )
    }

    private fun startPulse() {
        if (pulse?.isRunning == true) return
        binding.viewRecordDot.alpha = 1f
        pulse = ObjectAnimator.ofFloat(binding.viewRecordDot, View.ALPHA, 1f, 0.55f).apply {
            duration = 900
            repeatMode = ObjectAnimator.REVERSE
            repeatCount = ObjectAnimator.INFINITE
            start()
        }
    }

    private fun stopPulse() {
        pulse?.cancel()
        pulse = null
        binding.viewRecordDot.alpha = 0.35f
    }

    override fun onDestroyView() {
        stopPulse()
        super.onDestroyView()
        _binding = null
    }
}
