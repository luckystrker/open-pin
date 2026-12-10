package com.openpin.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.openpin.ble.AppPrefs
import com.openpin.ui.databinding.FragmentSettingsBinding
import kotlinx.coroutines.launch

class SettingsFragment : Fragment() {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!
    private val model: MainViewModel by activityViewModels()
    private var sttMode = "batch"

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        loadCloud()
        renderToken()
        renderLanguage()

        binding.buttonLangEn.setOnClickListener { switchLanguage("en") }
        binding.buttonLangRu.setOnClickListener { switchLanguage("ru") }

        val modes = listOf(
            getString(R.string.stt_streaming),
            getString(R.string.stt_batch),
        )
        binding.dropdownStt.setAdapter(
            ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, modes)
        )
        binding.dropdownStt.setOnItemClickListener { _, _, position, _ ->
            sttMode = if (position == 0) "streaming" else "batch"
        }

        binding.buttonSaveCloud.setOnClickListener {
            val baseUrl = binding.inputBaseUrl.text?.toString().orEmpty().trim()
            binding.inputBaseUrl.error = null
            if (baseUrl.isNotEmpty() && !baseUrl.startsWith("http://") &&
                !baseUrl.startsWith("https://")
            ) {
                binding.inputBaseUrl.error = getString(R.string.cloud_url_invalid)
                return@setOnClickListener
            }
            model.saveCloudSettings(
                baseUrl = baseUrl,
                apiKey = binding.inputApiKey.text?.toString().orEmpty(),
                chatModel = binding.inputChatModel.text?.toString().orEmpty()
                    .ifBlank { "gpt-4o-mini" },
                ttsModel = binding.inputTtsModel.text?.toString().orEmpty()
                    .ifBlank { "tts-1" },
                ttsVoice = binding.inputTtsVoice.text?.toString().orEmpty()
                    .ifBlank { "alloy" },
                sttModel = binding.inputSttModel.text?.toString().orEmpty()
                    .ifBlank { "whisper-1" },
                sttCapability = sttMode,
            )
            binding.inputApiKey.text?.clear()
            loadCloud()
        }

        binding.buttonForgetCloudKey.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.cloud_key_forget_title)
                .setMessage(R.string.cloud_key_forget_message)
                .setPositiveButton(R.string.action_delete) { _, _ ->
                    model.forgetCloudKey()
                    loadCloud()
                }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
        }

        binding.buttonProvisionToken.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.token_provision_confirm_title)
                .setMessage(R.string.token_provision_confirm_message)
                .setPositiveButton(R.string.action_confirm) { _, _ ->
                    model.provisionToken()
                    renderToken()
                }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
        }
        binding.buttonForgetToken.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.token_forget_confirm_title)
                .setMessage(R.string.token_forget_confirm_message)
                .setPositiveButton(R.string.action_delete) { _, _ ->
                    model.forgetToken()
                    renderToken()
                }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
        }

        binding.textVersion.text = getString(
            R.string.about_version,
            runCatching {
                requireContext().packageManager
                    .getPackageInfo(requireContext().packageName, 0).versionName
            }.getOrNull() ?: "—",
        )

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    model.cloudConfigured.collect { configured ->
                        binding.textCloudStatus.setText(
                            if (configured) R.string.cloud_configured
                            else R.string.cloud_not_configured
                        )
                    }
                }
            }
        }
    }

    private fun loadCloud() {
        val settings = model.cloudSettings()
        binding.inputBaseUrl.setText(settings.baseUrl)
        binding.inputChatModel.setText(settings.chatModel)
        binding.inputTtsModel.setText(settings.ttsModel)
        binding.inputTtsVoice.setText(settings.ttsVoice)
        binding.inputSttModel.setText(settings.sttModel)
        sttMode = settings.sttCapability
        binding.dropdownStt.setText(
            getString(if (sttMode == "streaming") R.string.stt_streaming else R.string.stt_batch),
            false,
        )
        binding.layoutApiKey.helperText = if (settings.maskedKey.isBlank()) {
            getString(R.string.cloud_key_hint)
        } else {
            getString(R.string.cloud_key_saved, settings.maskedKey)
        }
    }

    private fun renderLanguage() {
        val language = AppPrefs(requireContext()).language
        binding.textLanguageStatus.text = getString(
            R.string.language_current,
            getString(
                if (language == "ru") R.string.language_russian else R.string.language_english
            ),
        )
        binding.buttonLangEn.isEnabled = language != "en"
        binding.buttonLangRu.isEnabled = language != "ru"
    }

    /** Persists the choice, then lets AppCompat recreate the activity in place. */
    private fun switchLanguage(tag: String) {
        AppPrefs(requireContext()).setLanguage(tag)
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
    }

    private fun renderToken() {
        binding.textTokenState.setText(
            if (model.hasToken()) R.string.token_saved else R.string.token_missing
        )
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) renderToken()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
