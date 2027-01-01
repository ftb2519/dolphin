// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.settings.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.DialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.dolphinemu.dolphinemu.R
import org.dolphinemu.dolphinemu.databinding.DialogDsuClientBinding
import org.dolphinemu.dolphinemu.databinding.DialogDsuServerBinding
import org.dolphinemu.dolphinemu.features.settings.model.DsuClientSettings
import org.dolphinemu.dolphinemu.features.settings.model.DsuServer

class DsuClientSettingsDialogFragment : DialogFragment() {
    private var _binding: DialogDsuClientBinding? = null
    private val binding get() = _binding!!
    private val settings = DsuClientSettings()
    private var servers = listOf<DsuServer>()
    private var selectedServer = -1
    private var updatingEnabledState = false
    private val localNetworkPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!isAdded || _binding == null) return@registerForActivityResult
        setEnabledChecked(granted && settings.isEnabled())
        if (!granted) {
            Toast.makeText(
                requireContext(), R.string.dsu_local_network_permission_denied, Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogDsuClientBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        dialog?.setTitle(R.string.dsu_client)
        setEnabledChecked(hasLocalNetworkPermission() && settings.isEnabled())
        binding.dsuEnabled.setOnCheckedChangeListener { _, checked ->
            if (updatingEnabledState) return@setOnCheckedChangeListener
            if (checked && !hasLocalNetworkPermission()) {
                setEnabledChecked(false)
                requestLocalNetworkPermission()
                return@setOnCheckedChangeListener
            }
            if (checked != settings.isEnabled()) settings.setEnabled(checked)
        }
        binding.dsuServerList.setOnItemClickListener { _, _, position, _ ->
            selectedServer = position
            updateButtonStates()
        }
        binding.dsuAdd.setOnClickListener { showServerEditor(null) }
        binding.dsuEdit.setOnClickListener { showServerEditor(selectedServer) }
        binding.dsuRemove.setOnClickListener {
            if (selectedServer in servers.indices) {
                settings.removeServer(selectedServer)
                refreshServers()
            }
        }
        binding.dsuClose.setOnClickListener { dismiss() }
        refreshServers()
        requestLocalNetworkPermissionIfNeeded()
    }

    private fun hasLocalNetworkPermission(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN ||
            ContextCompat.checkSelfPermission(
                requireContext(), Manifest.permission.ACCESS_LOCAL_NETWORK
            ) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestLocalNetworkPermissionIfNeeded() {
        if (!hasLocalNetworkPermission()) {
            setEnabledChecked(false)
            requestLocalNetworkPermission()
        }
    }

    private fun requestLocalNetworkPermission() {
        localNetworkPermissionLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
    }

    private fun setEnabledChecked(checked: Boolean) {
        updatingEnabledState = true
        binding.dsuEnabled.isChecked = checked
        updatingEnabledState = false
    }

    private fun refreshServers() {
        servers = settings.getServers()
        selectedServer = -1
        binding.dsuServerList.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_list_item_single_choice,
            servers.map { it.toString() }
        )
        binding.dsuServerList.clearChoices()
        updateButtonStates()
    }

    private fun updateButtonStates() {
        val hasSelection = selectedServer in servers.indices
        binding.dsuEdit.isEnabled = hasSelection
        binding.dsuRemove.isEnabled = hasSelection
    }

    private fun showServerEditor(index: Int?) {
        val editorBinding = DialogDsuServerBinding.inflate(layoutInflater)
        val existing = index?.let { servers.getOrNull(it) }
        editorBinding.dsuDescription.setText(existing?.description.orEmpty())
        editorBinding.dsuAddress.setText(existing?.address ?: DEFAULT_ADDRESS)
        editorBinding.dsuPort.setText((existing?.port ?: DEFAULT_PORT).toString())

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(
                if (existing == null) R.string.dsu_add_new_server else R.string.dsu_edit_server_title
            )
            .setView(editorBinding.root)
            .setPositiveButton(if (existing == null) R.string.dsu_add else R.string.dsu_apply, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val description = editorBinding.dsuDescription.text.toString().trim()
                val address = editorBinding.dsuAddress.text.toString().trim()
                val port = editorBinding.dsuPort.text.toString().toIntOrNull() ?: -1
                val descriptionValid = isValidField(description)
                val addressValid = isValidField(address)
                val portValid = port in 0..65535

                editorBinding.dsuDescriptionLayout.error = if (descriptionValid) {
                    null
                } else getString(R.string.dsu_invalid_server_fields)
                editorBinding.dsuAddressLayout.error = if (addressValid) {
                    null
                } else getString(R.string.dsu_invalid_server_fields)
                editorBinding.dsuPortLayout.error = if (portValid) {
                    null
                } else getString(R.string.dsu_invalid_port)

                if (!descriptionValid || !addressValid || !portValid) return@setOnClickListener

                val server = DsuServer(description, address, port)
                if (index == null) {
                    settings.addServer(server)
                } else {
                    settings.replaceServer(index, server)
                }
                dialog.dismiss()
                refreshServers()
            }
        }
        dialog.show()
    }

    private fun isValidField(value: String): Boolean {
        return value.isNotEmpty() && !value.contains(':') && !value.contains(';')
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val DEFAULT_ADDRESS = "127.0.0.1"
        private const val DEFAULT_PORT = 26760
    }
}
