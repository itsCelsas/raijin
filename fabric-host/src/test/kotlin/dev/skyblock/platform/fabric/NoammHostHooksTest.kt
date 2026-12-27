package dev.skyblock.platform.fabric

import dev.skyblock.platform.fabric.adapter.FabricHudRenderContext2D
import dev.skyblock.platform.registry.ModuleTomlParser
import dev.skyblock.platform.sdk.PlayerSnapshot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

class NoammHostHooksTest {

    private data class FakeOnlinePlayer(
        val name: String,
        val uuid: UUID,
    )

    @Test
    fun `player head lookup matches by case-insensitive name, formatted name, and dashed or undashed uuid`() {
        val aliceId = UUID.fromString("12345678-1234-4abc-8def-0123456789ab")
        val bobId = UUID.fromString("abcdef01-2345-4678-9abc-def012345678")
        val entries = listOf(
            FakeOnlinePlayer("Alice_SB", aliceId),
            FakeOnlinePlayer("BobBuilder", bobId),
        )

        val exact = FabricHudRenderContext2D.findMatchingOnlinePlayer(
            "Alice_SB",
            entries,
            nameOf = { it.name },
            uuidOf = { it.uuid },
        )
        assertEquals(aliceId, exact?.uuid)

        val caseInsensitive = FabricHudRenderContext2D.findMatchingOnlinePlayer(
            "  alice_sb  ",
            entries,
            nameOf = { it.name },
            uuidOf = { it.uuid },
        )
        assertEquals(aliceId, caseInsensitive?.uuid)

        val formatted = FabricHudRenderContext2D.findMatchingOnlinePlayer(
            "§bBobBuilder",
            entries,
            nameOf = { it.name },
            uuidOf = { it.uuid },
        )
        assertEquals(bobId, formatted?.uuid)

        val dashedUuid = FabricHudRenderContext2D.findMatchingOnlinePlayer(
            aliceId.toString(),
            entries,
            nameOf = { it.name },
            uuidOf = { it.uuid },
        )
        assertEquals(aliceId, dashedUuid?.uuid)

        val undashedUuid = FabricHudRenderContext2D.findMatchingOnlinePlayer(
            bobId.toString().replace("-", ""),
            entries,
            nameOf = { it.name },
            uuidOf = { it.uuid },
        )
        assertEquals(bobId, undashedUuid?.uuid)

        assertNull(
            FabricHudRenderContext2D.findMatchingOnlinePlayer(
                "OfflinePlayer",
                entries,
                nameOf = { it.name },
                uuidOf = { it.uuid },
            )
        )
        assertNull(
            FabricHudRenderContext2D.findMatchingOnlinePlayer(
                "   ",
                entries,
                nameOf = { it.name },
                uuidOf = { it.uuid },
            )
        )
    }

    @Test
    fun `player snapshot walkingSpeed defaults to 0_1f and maps to SkyBlock speed`() {
        val defaultSnap = PlayerSnapshot()
        assertEquals(0.1f, defaultSnap.walkingSpeed)
        assertEquals(100, (defaultSnap.walkingSpeed * 1000).toInt())

        val speedSnap = PlayerSnapshot(username = "Noamm", walkingSpeed = 0.425f)
        assertEquals(425, (speedSnap.walkingSpeed * 1000).toInt())
    }

    @Test
    fun `module manifest parser accepts multi-line hud_anchors from fabric host consumer`() {
        val toml = """
            [module]
            id = "noamm-addons"
            name = "NoammAddons"
            version = "1.0.0"
            sdk_version = "^1.0"
            repository = "https://github.com/example/noamm-addons"
            license = "MIT"
            entrypoint = "dev.noamm.NoammAddonsModule"

            [[features]]
            id = "noamm.hud"
            canonical = false
            name = "Noamm HUD"
            description = "HUD pack"
            category = "ECONOMY_HUD"
            hud_anchors = [
              "noamm.speed",
              "noamm.fps",
            ]
        """.trimIndent()

        val manifest = ModuleTomlParser.parse(toml)
        assertEquals(listOf("noamm.speed", "noamm.fps"), manifest.features.single().hudAnchors)
    }
}
