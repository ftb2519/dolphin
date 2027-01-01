// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.settings.ui

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.DialogFragment
import org.dolphinemu.dolphinemu.R
import org.dolphinemu.dolphinemu.databinding.DialogBluetoothDsuBinding
import org.dolphinemu.dolphinemu.features.settings.model.DsuClientSettings
import org.dolphinemu.dolphinemu.features.settings.model.DsuServer
import org.dolphinemu.dolphinemu.services.BluetoothDeviceInfo
import org.dolphinemu.dolphinemu.services.BluetoothDsuClient

class BluetoothDsuSettingsDialogFragment : DialogFragment() {
    private var _binding: DialogBluetoothDsuBinding? = null
    private val binding get() = _binding!!
    private val dsuSettings = DsuClientSettings()
    private var devices = listOf<BluetoothDeviceInfo>()
    private var selectedDevice: BluetoothDeviceInfo? = null
    private var updatingEnabledState = false

    private val bluetoothPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!isAdded || _binding == null) return@registerForActivityResult
        if (!granted) {
            setEnabledChecked(false)
            Toast.makeText(
                requireContext(), R.string.bluetooth_dsu_permission_denied, Toast.LENGTH_LONG
            ).show()
            return@registerForActivityResult
        }
        loadDevices()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogBluetoothDsuBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        dialog?.setTitle(R.string.bluetooth_dsu_client)
        binding.bluetoothDsuEnabled.setOnCheckedChangeListener { _, checked ->
            if (updatingEnabledState) return@setOnCheckedChangeListener
            if (checked) enableBluetoothDsu() else disableBluetoothDsu()
        }
        binding.bluetoothDsuDeviceList.setOnItemClickListener { _, _, position, _ ->
            selectedDevice = devices.getOrNull(position)
        }
        binding.bluetoothDsuPair.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            } catch (e: Exception) {
                Toast.makeText(requireContext(), e.message, Toast.LENGTH_LONG).show()
            }
        }
        binding.bluetoothDsuClose.setOnClickListener { dismiss() }
        BluetoothDsuClient.statusListener = { status, message -> updateStatus(status, message) }

        if (!BluetoothDsuClient.hasBluetoothPermission(requireContext())) {
            setEnabledChecked(false)
            bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            loadDevices()
            setEnabledChecked(BluetoothDsuClient.isRunning)
            binding.bluetoothDsuDeviceList.isEnabled = !BluetoothDsuClient.isRunning
        }
    }

    private fun loadDevices() {
        devices = BluetoothDsuClient.getPairedDevices(requireContext())
        if (devices.isEmpty()) {
            selectedDevice = null
            binding.bluetoothDsuEnabled.isEnabled = false
            binding.bluetoothDsuDeviceList.adapter = ArrayAdapter(
                requireContext(),
                android.R.layout.simple_list_item_single_choice,
                listOf(getString(R.string.bluetooth_dsu_no_devices))
            )
            binding.bluetoothDsuStatus.setText(R.string.bluetooth_dsu_no_devices)
            return
        }

        binding.bluetoothDsuEnabled.isEnabled = true
        val savedDevice = BluetoothDsuClient.getSavedDevice(requireContext())
        selectedDevice = devices.firstOrNull { it.address == savedDevice?.address } ?: devices.first()
        binding.bluetoothDsuDeviceList.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_list_item_single_choice,
            devices.map { "${it.name}\n${it.address}" }
        )
        val selectedIndex = devices.indexOfFirst { it.address == selectedDevice?.address }
        if (selectedIndex >= 0) binding.bluetoothDsuDeviceList.setItemChecked(selectedIndex, true)
        binding.bluetoothDsuStatus.setText(R.string.bluetooth_dsu_pair_first)
    }

    private fun enableBluetoothDsu() {
        if (!BluetoothDsuClient.hasBluetoothPermission(requireContext())) {
            setEnabledChecked(false)
            bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            return
        }
        val deviceInfo = selectedDevice
        if (deviceInfo == null) {
            setEnabledChecked(false)
            Toast.makeText(
                requireContext(), R.string.bluetooth_dsu_select_device, Toast.LENGTH_LONG
            ).show()
            return
        }
        try {
            val device = BluetoothDsuClient.findPairedDevice(requireContext(), deviceInfo.address)
                ?: throw IllegalStateException("The selected device is no longer paired")
            addDsuServer()
            BluetoothDsuClient.start(requireContext(), device)
            BluetoothDsuClient.saveConfiguration(requireContext(), true, deviceInfo)
            binding.bluetoothDsuDeviceList.isEnabled = false
        } catch (e: Exception) {
            removeDsuServer()
            setEnabledChecked(false)
            Toast.makeText(
                requireContext(), e.message ?: getString(R.string.bluetooth_dsu_status_error),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun disableBluetoothDsu() {
        BluetoothDsuClient.stop()
        BluetoothDsuClient.saveConfiguration(requireContext(), false, selectedDevice)
        removeDsuServer()
        binding.bluetoothDsuDeviceList.isEnabled = true
    }

    private fun addDsuServer() {
        val server = DsuServer(
            BluetoothDsuClient.DESCRIPTION,
            BluetoothDsuClient.LOOPBACK_ADDRESS,
            BluetoothDsuClient.PORT
        )
        if (dsuSettings.getServers().none {
                it.description == server.description && it.address == server.address && it.port == server.port
            }
        ) {
            dsuSettings.addServer(server)
        }
        dsuSettings.setEnabled(true)
    }

    private fun removeDsuServer() {
        val servers = dsuSettings.getServers()
        val index = servers.indexOfFirst {
            it.description == BluetoothDsuClient.DESCRIPTION &&
                it.address == BluetoothDsuClient.LOOPBACK_ADDRESS &&
                it.port == BluetoothDsuClient.PORT
        }
        if (index >= 0) dsuSettings.removeServer(index)
        if (dsuSettings.getServers().isEmpty()) dsuSettings.setEnabled(false)
    }

    private fun updateStatus(status: String, message: String?) {
        if (!isAdded || _binding == null) return
        requireActivity().runOnUiThread {
            val binding = _binding ?: return@runOnUiThread
            val device = message?.let { " $it" }.orEmpty()
            binding.bluetoothDsuStatus.text = when (status) {
                "off" -> getString(R.string.bluetooth_dsu_status_off)
                "connecting" -> getString(R.string.bluetooth_dsu_status_connecting) + device
                "connected" -> getString(R.string.bluetooth_dsu_status_connected) + device
                "disconnected" -> getString(R.string.bluetooth_dsu_status_disconnected)
                "error" -> getString(R.string.bluetooth_dsu_status_error) +
                    (message?.let { ": $it" }.orEmpty())
                else -> status
            }
            if (status == "off") {
                setEnabledChecked(false)
            } else if (status == "connecting" || status == "connected") {
                setEnabledChecked(true)
            }
            binding.bluetoothDsuDeviceList.isEnabled = !BluetoothDsuClient.isRunning
        }
    }

    private fun setEnabledChecked(checked: Boolean) {
        updatingEnabledState = true
        binding.bluetoothDsuEnabled.isChecked = checked
        updatingEnabledState = false
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    override fun onDestroyView() {
        BluetoothDsuClient.statusListener = null
        _binding = null
        super.onDestroyView()
    }
}
