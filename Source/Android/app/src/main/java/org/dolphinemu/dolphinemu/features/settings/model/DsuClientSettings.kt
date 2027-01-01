// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.settings.model

data class DsuServer(
    val description: String,
    val address: String,
    val port: Int
) {
    fun serialize(): String = "$description:$address:$port;"

    override fun toString(): String = "$description:$address - $port"
}

class DsuClientSettings {
    fun isEnabled(): Boolean = NativeConfig.getBoolean(
        NativeConfig.LAYER_ACTIVE, FILE_DSU, SECTION_SERVER, KEY_ENABLED, false
    )

    fun setEnabled(enabled: Boolean) {
        NativeConfig.setBoolean(
            NativeConfig.LAYER_BASE_OR_CURRENT,
            FILE_DSU,
            SECTION_SERVER,
            KEY_ENABLED,
            enabled
        )
        save()
    }

    fun getServers(): List<DsuServer> {
        val value = NativeConfig.getString(
            NativeConfig.LAYER_ACTIVE, FILE_DSU, SECTION_SERVER, KEY_SERVERS, ""
        )
        return value.split(SERVER_SEPARATOR).mapNotNull { detail ->
            val parts = detail.split(FIELD_SEPARATOR)
            if (parts.size < 3) return@mapNotNull null
            val port = parts[2].toIntOrNull() ?: return@mapNotNull null
            DsuServer(parts[0], parts[1], port)
        }
    }

    fun addServer(server: DsuServer) {
        writeServers(getServers() + server)
    }

    fun replaceServer(index: Int, server: DsuServer) {
        val servers = getServers().toMutableList()
        if (index !in servers.indices) return
        servers[index] = server
        writeServers(servers)
    }

    fun removeServer(index: Int) {
        val servers = getServers().toMutableList()
        if (index !in servers.indices) return
        servers.removeAt(index)
        writeServers(servers)
    }

    private fun writeServers(servers: List<DsuServer>) {
        NativeConfig.setString(
            NativeConfig.LAYER_BASE_OR_CURRENT,
            FILE_DSU,
            SECTION_SERVER,
            KEY_SERVERS,
            servers.joinToString(separator = "") { it.serialize() }
        )
        save()
    }

    private fun save() {
        NativeConfig.save(NativeConfig.LAYER_BASE)
        NativeConfig.save(NativeConfig.LAYER_CURRENT)
    }

    companion object {
        private const val FILE_DSU = "DSUClient"
        private const val SECTION_SERVER = "Server"
        private const val KEY_ENABLED = "Enabled"
        private const val KEY_SERVERS = "Entries"
        private const val FIELD_SEPARATOR = ':'
        private const val SERVER_SEPARATOR = ';'
    }
}
