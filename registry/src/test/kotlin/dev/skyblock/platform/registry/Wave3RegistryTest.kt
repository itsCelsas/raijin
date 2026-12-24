package dev.skyblock.platform.registry

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Wave3RegistryTest {

    @Test
    fun `parses websocket_domains normalized and updates PermissionManifest isEmpty`() {
        val emptyPerms = PermissionManifest()
        assertTrue(emptyPerms.isEmpty())

        val wsOnly = PermissionManifest(websocketDomains = listOf("ws.example.com"))
        assertFalse(wsOnly.isEmpty())

        val toml = """
            [module]
            id = "ws-test"
            name = "WS Test"
            version = "1.0.0"
            sdk_version = "^1.0"
            repository = "https://github.com/example/ws-test"
            license = "MIT"
            entrypoint = "com.example.WsMod"

            [permissions]
            http_domains = ["API.Example.com"]
            websocket_domains = ["  WS.Example.COM  ", "", "realtime.skyblock.dev"]
        """.trimIndent()

        val manifest = ModuleTomlParser.parse(toml)
        assertEquals(listOf("api.example.com"), manifest.permissions.httpDomains)
        assertEquals(listOf("ws.example.com", "realtime.skyblock.dev"), manifest.permissions.websocketDomains)
        assertFalse(manifest.permissions.isEmpty())
    }
}
