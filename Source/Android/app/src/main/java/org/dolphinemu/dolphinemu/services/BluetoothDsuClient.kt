// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.services

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import org.dolphinemu.dolphinemu.features.settings.model.DsuClientSettings
import org.dolphinemu.dolphinemu.features.settings.model.DsuServer
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

data class BluetoothDeviceInfo(val address: String, val name: String)

object BluetoothDsuClient {
    const val DESCRIPTION = "Bluetooth DSU"
    const val LOOPBACK_ADDRESS = "127.0.0.1"
    const val PORT = 26761

    private const val TAG = "BluetoothDsuClient"
    private const val PREFS_NAME = "bluetooth_dsu"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_DEVICE_ADDRESS = "device_address"
    private const val KEY_DEVICE_NAME = "device_name"
    private const val MAX_PACKET_SIZE = 64 * 1024
    private const val UDP_TIMEOUT_MS = 200
    private const val RECONNECT_DELAY_MS = 2000
    private const val TYPE_VERSION = 0x100000
    private const val TYPE_PORTS = 0x100001
    private const val TYPE_DATA = 0x100002
    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val LOOPBACK: InetAddress = InetAddress.getByName(LOOPBACK_ADDRESS)

    @Volatile
    private var running = false

    private val generation = AtomicInteger(0)

    @Volatile
    private var bluetoothSocket: BluetoothSocket? = null

    @Volatile
    private var udpSocket: DatagramSocket? = null

    @Volatile
    private var listPortsEndpoint: InetSocketAddress? = null

    @Volatile
    private var versionEndpoint: InetSocketAddress? = null

    @Volatile
    private var lastClientEndpoint: InetSocketAddress? = null

    @Volatile
    private var lastPadDataEndpoint: InetSocketAddress? = null

    private val padDataEndpoints = ConcurrentHashMap<Int, InetSocketAddress>()
    private val allPadsEndpoints = ConcurrentHashMap<InetSocketAddress, Boolean>()
    private val writeLock = Any()

    @Volatile
    var statusListener: ((String, String?) -> Unit)? = null

    val isRunning: Boolean
        get() = running

    fun hasBluetoothPermission(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
    }

    fun getPairedDevices(context: Context): List<BluetoothDeviceInfo> {
        if (!hasBluetoothPermission(context)) return emptyList()
        val adapter = getAdapter(context) ?: return emptyList()
        return adapter.bondedDevices.map {
            BluetoothDeviceInfo(it.address, it.name ?: "Unknown device")
        }.sortedBy { it.name.lowercase() }
    }

    fun findPairedDevice(context: Context, address: String): BluetoothDevice? {
        if (!hasBluetoothPermission(context)) return null
        return getAdapter(context)?.bondedDevices?.firstOrNull { it.address == address }
    }

    fun getSavedDevice(context: Context): BluetoothDeviceInfo? {
        val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val address = preferences.getString(KEY_DEVICE_ADDRESS, null) ?: return null
        val name = preferences.getString(KEY_DEVICE_NAME, null) ?: "Unknown device"
        return BluetoothDeviceInfo(address, name)
    }

    fun saveConfiguration(context: Context, enabled: Boolean, device: BluetoothDeviceInfo?) {
        val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = preferences.edit().putBoolean(KEY_ENABLED, enabled)
        if (device != null) {
            editor.putString(KEY_DEVICE_ADDRESS, device.address)
            editor.putString(KEY_DEVICE_NAME, device.name)
        }
        editor.apply()
    }

    fun restore(context: Context) {
        val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!preferences.getBoolean(KEY_ENABLED, false)) return
        if (!hasBluetoothPermission(context)) return
        val address = preferences.getString(KEY_DEVICE_ADDRESS, null) ?: return
        val device = findPairedDevice(context, address) ?: return
        try {
            val settings = DsuClientSettings()
            val server = DsuServer(DESCRIPTION, LOOPBACK_ADDRESS, PORT)
            if (settings.getServers().none {
                    it.description == server.description && it.address == server.address && it.port == server.port
                }
            ) {
                settings.addServer(server)
            }
            settings.setEnabled(true)
            start(context, device)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to restore Bluetooth DSU", e)
        }
    }

    fun start(context: Context, device: BluetoothDevice) {
        if (!hasBluetoothPermission(context)) {
            throw SecurityException("Bluetooth permission is required")
        }
        val adapter = getAdapter(context)
            ?: throw IllegalStateException("Bluetooth is not available on this device")
        if (!adapter.isEnabled) {
            throw IllegalStateException("Turn on Bluetooth before starting DSU over Bluetooth")
        }
        stop()
        running = true
        val currentGeneration = generation.incrementAndGet()
        val udp = DatagramSocket(null)
        try {
            udp.bind(InetSocketAddress(LOOPBACK, PORT))
            udp.soTimeout = UDP_TIMEOUT_MS
            udpSocket = udp
        } catch (e: Exception) {
            running = false
            udp.close()
            throw e
        }
        thread(name = "Dolphin-BluetoothDSU-UDP", isDaemon = true) {
            udpLoop(currentGeneration, udp)
        }
        thread(name = "Dolphin-BluetoothDSU-Bluetooth", isDaemon = true) {
            connectLoop(currentGeneration, device)
        }
        postStatus("connecting", device.name ?: device.address)
    }

    fun stop() {
        if (!running && bluetoothSocket == null && udpSocket == null) return
        running = false
        generation.incrementAndGet()
        try {
            bluetoothSocket?.close()
        } catch (_: IOException) {
        }
        bluetoothSocket = null
        udpSocket?.close()
        udpSocket = null
        listPortsEndpoint = null
        versionEndpoint = null
        lastClientEndpoint = null
        lastPadDataEndpoint = null
        padDataEndpoints.clear()
        allPadsEndpoints.clear()
        postStatus("off")
    }

    private fun getAdapter(context: Context): BluetoothAdapter? {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            ?: return null
        return manager.adapter
    }

    private fun isCurrent(currentGeneration: Int): Boolean {
        return running && generation.get() == currentGeneration
    }

    private fun connectLoop(currentGeneration: Int, device: BluetoothDevice) {
        while (isCurrent(currentGeneration)) {
            var socket: BluetoothSocket? = null
            try {
                val newSocket = device.createRfcommSocketToServiceRecord(SPP_UUID)
                socket = newSocket
                bluetoothSocket = newSocket
                postStatus("connecting", device.name ?: device.address)
                newSocket.connect()
                if (!isCurrent(currentGeneration)) {
                    newSocket.close()
                    break
                }
                postStatus("connected", device.name ?: device.address)
                bluetoothReadLoop(currentGeneration, newSocket)
            } catch (e: Exception) {
                if (isCurrent(currentGeneration)) {
                    postStatus("error", e.message ?: "Bluetooth connection failed")
                }
            } finally {
                try {
                    socket?.close()
                } catch (_: IOException) {
                }
                if (bluetoothSocket === socket) bluetoothSocket = null
            }
            if (isCurrent(currentGeneration)) {
                postStatus("disconnected")
                try {
                    Thread.sleep(RECONNECT_DELAY_MS.toLong())
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }
    }

    private fun bluetoothReadLoop(currentGeneration: Int, socket: BluetoothSocket) {
        val input = socket.inputStream
        while (isCurrent(currentGeneration) && socket.isConnected) {
            val packet = readPacket(input) ?: break
            sendToClient(packet)
        }
    }

    private fun udpLoop(currentGeneration: Int, udp: DatagramSocket) {
        val buffer = ByteArray(MAX_PACKET_SIZE)
        while (isCurrent(currentGeneration) && !udp.isClosed) {
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                udp.receive(packet)
            } catch (_: SocketTimeoutException) {
                continue
            } catch (_: IOException) {
                break
            }
            if (packet.length == 0) continue
            val data = packet.data.copyOf(packet.length)
            val sender = InetSocketAddress(packet.address, packet.port)
            lastClientEndpoint = sender
            when (messageType(data)) {
                TYPE_PORTS -> listPortsEndpoint = sender
                TYPE_DATA -> {
                    val flags = if (data.size > 20) data[20].toInt() and 0xFF else 0
                    val padId = if (data.size > 21) data[21].toInt() and 0xFF else 0
                    if (flags == 0) {
                        allPadsEndpoints[sender] = true
                    } else {
                        padDataEndpoints[padId] = sender
                    }
                    lastPadDataEndpoint = sender
                }
                TYPE_VERSION -> versionEndpoint = sender
            }
            forwardToBluetooth(data)
        }
    }

    private fun forwardToBluetooth(packet: ByteArray) {
        val socket = bluetoothSocket ?: return
        if (!socket.isConnected) return
        try {
            writePacket(socket.outputStream, packet)
        } catch (e: IOException) {
            Log.w(TAG, "Failed to forward DSU packet over Bluetooth", e)
            try {
                socket.close()
            } catch (_: IOException) {
            }
        }
    }

    private fun sendToClient(packet: ByteArray) {
        when (messageType(packet)) {
            TYPE_PORTS -> sendToEndpoint(packet, listPortsEndpoint ?: lastClientEndpoint)
            TYPE_DATA -> {
                val padId = if (packet.size > 20) packet[20].toInt() and 0xFF else -1
                val endpoint = padDataEndpoints[padId]
                if (endpoint != null) {
                    sendToEndpoint(packet, endpoint)
                } else if (allPadsEndpoints.isNotEmpty()) {
                    allPadsEndpoints.keys.forEach { sendToEndpoint(packet, it) }
                } else {
                    sendToEndpoint(packet, lastPadDataEndpoint ?: lastClientEndpoint)
                }
            }
            TYPE_VERSION -> sendToEndpoint(packet, versionEndpoint ?: lastClientEndpoint)
            else -> sendToEndpoint(packet, lastClientEndpoint)
        }
    }

    private fun sendToEndpoint(packet: ByteArray, endpoint: InetSocketAddress?) {
        if (endpoint == null) return
        val udp = udpSocket ?: return
        udp.send(DatagramPacket(packet, packet.size, endpoint.address, endpoint.port))
    }

    private fun messageType(packet: ByteArray): Int? {
        if (packet.size < 20) return null
        return (packet[16].toInt() and 0xFF) or
            ((packet[17].toInt() and 0xFF) shl 8) or
            ((packet[18].toInt() and 0xFF) shl 16) or
            ((packet[19].toInt() and 0xFF) shl 24)
    }

    private fun readPacket(input: InputStream): ByteArray? {
        val header = ByteArray(4)
        if (!readFully(input, header, true)) return null
        val length = (header[0].toInt() and 0xFF) or
            ((header[1].toInt() and 0xFF) shl 8) or
            ((header[2].toInt() and 0xFF) shl 16) or
            ((header[3].toInt() and 0xFF) shl 24)
        if (length <= 0 || length > MAX_PACKET_SIZE) {
            throw IOException("Invalid DSU frame length: $length")
        }
        val packet = ByteArray(length)
        readFully(input, packet, false)
        return packet
    }

    private fun readFully(input: InputStream, buffer: ByteArray, allowEof: Boolean): Boolean {
        var offset = 0
        while (offset < buffer.size) {
            val count = input.read(buffer, offset, buffer.size - offset)
            if (count < 0) {
                if (allowEof && offset == 0) return false
                throw IOException("Bluetooth stream ended unexpectedly")
            }
            offset += count
        }
        return true
    }

    private fun writePacket(output: OutputStream, packet: ByteArray) {
        val frame = ByteArray(packet.size + 4)
        frame[0] = (packet.size and 0xFF).toByte()
        frame[1] = ((packet.size ushr 8) and 0xFF).toByte()
        frame[2] = ((packet.size ushr 16) and 0xFF).toByte()
        frame[3] = ((packet.size ushr 24) and 0xFF).toByte()
        packet.copyInto(frame, 4)
        synchronized(writeLock) {
            output.write(frame)
            output.flush()
        }
    }

    private fun postStatus(status: String, message: String? = null) {
        try {
            statusListener?.invoke(status, message)
        } catch (_: Exception) {
        }
    }
}
