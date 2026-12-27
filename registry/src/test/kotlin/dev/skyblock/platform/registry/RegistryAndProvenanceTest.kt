package dev.skyblock.platform.registry

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.KeyPairGenerator

class RegistryAndProvenanceTest {

    private val specManifestToml = """
        [module]
        id = "acme-dungeons"
        name = "Acme Dungeons"
        version = "1.2.0"
        sdk_version = "^1.0"
        repository = "https://github.com/example/acme-dungeons"
        license = "MIT"
        entrypoint = "dev.skyblock.examples.acmedungeons.AcmeDungeonsModule"

        [dependencies]
        "community-dungeon-core" = "^2.1"

        [exports]
        packages = []

        [permissions]
        http_domains = ["api.hypixel.net"]
        clipboard = ["write"]
        chat = ["chat.send.party", "chat.send.safe_commands"]

        [[features]]
        id = "dungeon.map"
        canonical = true
        name = "Acme Dungeon Map"
        description = "Smooth room map with secret and player markers."
        category = "DUNGEONS"
        hud_anchors = ["dungeon.map.main"]

        [[features]]
        id = "acme-dungeons.score_callout"
        canonical = false
        name = "300 Score Party Callout"
        description = "Posts a party chat message when dungeon score hits 300."
        category = "DUNGEONS"
        required_permissions = ["chat.send.party"]
    """.trimIndent()

    @Test
    fun `parses spec module toml accurately`() {
        val manifest = ModuleTomlParser.parse(specManifestToml)

        assertEquals("acme-dungeons", manifest.id)
        assertEquals("Acme Dungeons", manifest.name)
        assertEquals(SemVer(1, 2, 0), manifest.version)
        assertTrue(manifest.sdkVersion.matches(SemVer(1, 3, 0)))
        assertFalse(manifest.sdkVersion.matches(SemVer(2, 0, 0)))
        assertEquals("https://github.com/example/acme-dungeons", manifest.repository)
        assertEquals("MIT", manifest.license)
        assertEquals("dev.skyblock.examples.acmedungeons.AcmeDungeonsModule", manifest.entrypoint)

        assertEquals(1, manifest.dependencies.size)
        val coreRange = manifest.dependencies["community-dungeon-core"]
        assertNotNull(coreRange)
        assertTrue(coreRange!!.matches(SemVer(2, 1, 0)))
        assertTrue(coreRange.matches(SemVer(2, 9, 4)))
        assertFalse(coreRange.matches(SemVer(3, 0, 0)))
        assertFalse(coreRange.matches(SemVer(2, 0, 9)))

        assertEquals(listOf("api.hypixel.net"), manifest.permissions.httpDomains)
        assertEquals(setOf(ClipboardPermission.WRITE), manifest.permissions.clipboard)
        assertEquals(setOf("chat.send.party", "chat.send.safe_commands"), manifest.permissions.chat)

        assertEquals(2, manifest.features.size)
        assertEquals("dungeon.map", manifest.features[0].id)
        assertTrue(manifest.features[0].canonical)
        assertEquals(listOf("dungeon.map.main"), manifest.features[0].hudAnchors)
        assertEquals("acme-dungeons.score_callout", manifest.features[1].id)
        assertFalse(manifest.features[1].canonical)
        assertEquals(setOf("chat.send.party"), manifest.features[1].requiredPermissions)
        assertFalse(manifest.isAlphaMixinModule)
    }

    @Test
    fun `parses alpha mixin metadata and segregates it from default catalog searches`() {
        val alphaToml = """
            [module]
            id = "kuudra-bossbar-alpha"
            name = "Kuudra Bossbar Alpha"
            version = "0.1.0"
            sdk_version = "^1.0"
            repository = "https://github.com/kuudra-dev/bossbar"
            license = "MIT"
            entrypoint = "dev.kuudra.BossbarAlphaModule"

            [alpha_mixins]
            targets = ["net.minecraft.client.gui.components.BossHealthOverlay"]
            mc_version = "26.3"
            core_pr = "raijin-core#142"
            mixin_config = "kuudra-bossbar-alpha.mixins.json"

            [[features]]
            id = "kuudra-bossbar-alpha.hp_bar"
            canonical = false
            name = "Kuudra Bossbar Hook"
            description = "Experimental Mixin hook for Kuudra bossbar."
            category = "KUUDRA"
        """.trimIndent()

        val alphaManifest = ModuleTomlParser.parse(alphaToml)
        val standardManifest = ModuleTomlParser.parse(specManifestToml)

        assertTrue(alphaManifest.isAlphaMixinModule)
        assertEquals("26.3", alphaManifest.alphaMixins?.mcVersion)
        assertEquals("raijin-core#142", alphaManifest.alphaMixins?.corePr)

        val index = ModuleRegistryIndex()
        index.registerRelease(RegistryRelease(standardManifest, "a8f3c12000000000000000000000000000000001", ModuleChannel.STANDARD_VERIFIED))
        index.registerRelease(RegistryRelease(alphaManifest, "91d4f02000000000000000000000000000000002", ModuleChannel.ALPHA_MIXIN))

        // Default search excludes alpha modules
        val defaultResults = index.search("", includeAlpha = false)
        assertEquals(listOf("acme-dungeons"), defaultResults.map { it.manifest.id })

        // Explicit opt-in returns alpha modules
        val optInResults = index.search("kuudra", includeAlpha = true)
        assertEquals(listOf("kuudra-bossbar-alpha"), optInResults.map { it.manifest.id })

        // Alpha install gate requires both unsafeAlphaEnabled and explicit risk acknowledgement
        assertFalse(AlphaMixinPolicy.canInstall(alphaManifest, unsafeAlphaEnabled = false, userAcknowledgedRisk = true, targetMcVersion = "26.3").allowed)
        assertFalse(AlphaMixinPolicy.canInstall(alphaManifest, unsafeAlphaEnabled = true, userAcknowledgedRisk = false, targetMcVersion = "26.3").allowed)
        assertFalse(AlphaMixinPolicy.canInstall(alphaManifest, unsafeAlphaEnabled = true, userAcknowledgedRisk = true, targetMcVersion = "26.4").allowed)
        val ok = AlphaMixinPolicy.canInstall(alphaManifest, unsafeAlphaEnabled = true, userAcknowledgedRisk = true, targetMcVersion = "26.3")
        assertTrue(ok.allowed)
        assertTrue(ok.restartRequired)
    }

    @Test
    fun `oidc provenance verifier accepts valid pinned workflow attestation and rejects tampered or unpinned builds`() {
        val keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val manifest = ModuleTomlParser.parse(specManifestToml)
        val archiveBytes = "fake-verified-jar-payload".toByteArray()
        val commitSha = "a8f3c12deadbeef00112233445566778899aabb0"

        val verifier = ProvenanceVerifier(
            ProvenancePolicy(
                trustedOidcIssuer = "https://token.actions.githubusercontent.com",
                trustedWorkflowRefPrefix = "https://github.com/itsCelsas/module-builder/.github/workflows/build.yml@refs/tags/v",
                publicKey = keyPair.public,
            )
        )

        val validAttestation = ProvenanceSigner.signEd25519(
            archiveBytes = archiveBytes,
            repositoryUrl = manifest.repository,
            commitSha = commitSha,
            workflowRef = "https://github.com/itsCelsas/module-builder/.github/workflows/build.yml@refs/tags/v1.0.0",
            issuer = "https://token.actions.githubusercontent.com",
            privateKey = keyPair.private,
        )

        val verified = verifier.verify(manifest, archiveBytes, validAttestation)
        assertTrue(verified is ProvenanceResult.Verified, "Expected Verified but got $verified")

        // Tampered archive bytes fail digest verification
        val tampered = verifier.verify(manifest, "malicious-jar-payload".toByteArray(), validAttestation)
        assertTrue(tampered is ProvenanceResult.Rejected)
        assertEquals(ProvenanceFailureCode.DIGEST_MISMATCH, (tampered as ProvenanceResult.Rejected).code)

        // Custom attacker CI workflow fails pinned workflow check
        val attackerWorkflow = ProvenanceSigner.signEd25519(
            archiveBytes = archiveBytes,
            repositoryUrl = manifest.repository,
            commitSha = commitSha,
            workflowRef = "https://github.com/example/acme-dungeons/.github/workflows/evil.yml@refs/heads/main",
            issuer = "https://token.actions.githubusercontent.com",
            privateKey = keyPair.private,
        )
        val rejectedWorkflow = verifier.verify(manifest, archiveBytes, attackerWorkflow)
        assertTrue(rejectedWorkflow is ProvenanceResult.Rejected)
        assertEquals(ProvenanceFailureCode.UNTRUSTED_WORKFLOW, (rejectedWorkflow as ProvenanceResult.Rejected).code)

        // Mismatched repository URL fails repo binding check
        val wrongRepo = ProvenanceSigner.signEd25519(
            archiveBytes = archiveBytes,
            repositoryUrl = "https://github.com/attacker/spoofed-repo",
            commitSha = commitSha,
            workflowRef = "https://github.com/itsCelsas/module-builder/.github/workflows/build.yml@refs/tags/v1.0.0",
            issuer = "https://token.actions.githubusercontent.com",
            privateKey = keyPair.private,
        )
        val rejectedRepo = verifier.verify(manifest, archiveBytes, wrongRepo)
        assertTrue(rejectedRepo is ProvenanceResult.Rejected)
        assertEquals(ProvenanceFailureCode.REPOSITORY_MISMATCH, (rejectedRepo as ProvenanceResult.Rejected).code)
    }

    @Test
    fun `dependency resolver orders libraries before dependents and rejects version mismatch or cycles`() {
        val core = ModuleManifest(
            id = "community-dungeon-core",
            name = "Community Dungeon Core",
            version = SemVer(2, 1, 0),
            sdkVersion = SemVerRange.parse("^1.0"),
            repository = "https://github.com/community/dungeon-core",
            license = "MIT",
            entrypoint = "dev.core.CoreModule",
            exportedPackages = listOf("dev.skyblock.examples.dungeoncore"),
        )
        val acme = ModuleTomlParser.parse(specManifestToml)

        val order = DependencyResolver.resolveLoadOrder(listOf(acme, core))
        assertEquals(listOf("community-dungeon-core", "acme-dungeons"), order.map { it.id })

        val oldCore = core.copy(version = SemVer(1, 9, 0))
        assertThrows(DependencyResolutionException::class.java) {
            DependencyResolver.resolveLoadOrder(listOf(acme, oldCore))
        }
    }

    @Test
    fun `parses multi-line and single-line arrays with blank lines, comments, and trailing commas`() {
        val multilineToml = """
            [module]
            id = "noamm-addons"
            name = "NoammAddons"
            version = "2.0.0"
            sdk_version = "^1.0"
            repository = "https://github.com/example/noamm-addons"
            license = "MIT"
            entrypoint = "dev.noamm.NoammAddonsModule"
            supported_mc_versions = [
              "26.3",

              "26.4", # trailing comma and inline comment
            ]

            [exports]
            packages = [

            ]

            [permissions]
            http_domains = ["api.hypixel.net", "moulberry.codes",]
            chat = [
              # full-line comment inside array
              "chat.send.party",
              "chat.send.safe_commands",
            ]

            [[features]]
            id = "noamm.player_hud"
            canonical = false
            name = "Player HUD"
            description = "HUD widgets for speed and stats."
            category = "ECONOMY_HUD"
            hud_anchors = [
              "noamm.hud.speed",
              "noamm.hud.hp [bar]",

              "noamm.hud.mana",
            ]
            required_permissions = ["chat.send.party"]

            [[features]]
            id = "noamm.inline_start"
            canonical = false
            name = "Inline Start"
            description = "Array starting on assignment line."
            category = "GENERAL"
            hud_anchors = ["anchor.one",
              "anchor.two", "anchor.three"
            ] # closing comment
        """.trimIndent()

        val manifest = ModuleTomlParser.parse(multilineToml)

        assertEquals(listOf("26.3", "26.4"), manifest.supportedMcVersions)
        assertEquals(emptyList<String>(), manifest.exportedPackages)
        assertEquals(listOf("api.hypixel.net", "moulberry.codes"), manifest.permissions.httpDomains)
        assertEquals(setOf("chat.send.party", "chat.send.safe_commands"), manifest.permissions.chat)

        assertEquals(2, manifest.features.size)
        assertEquals(
            listOf("noamm.hud.speed", "noamm.hud.hp [bar]", "noamm.hud.mana"),
            manifest.features[0].hudAnchors,
        )
        assertEquals(setOf("chat.send.party"), manifest.features[0].requiredPermissions)
        assertEquals(
            listOf("anchor.one", "anchor.two", "anchor.three"),
            manifest.features[1].hudAnchors,
        )
    }

    @Test
    fun `rejects unterminated multi-line array and missing comma between elements`() {
        val unterminated = """
            [module]
            id = "broken-mod"
            name = "Broken"
            version = "1.0.0"
            sdk_version = "^1.0"
            repository = "https://github.com/example/broken"
            license = "MIT"
            supported_mc_versions = [
              "26.3",
              "26.4"
        """.trimIndent()

        assertThrows(ManifestParseException::class.java) {
            ModuleTomlParser.parse(unterminated)
        }

        val missingComma = """
            [module]
            id = "broken-mod"
            name = "Broken"
            version = "1.0.0"
            sdk_version = "^1.0"
            repository = "https://github.com/example/broken"
            license = "MIT"
            supported_mc_versions = [
              "26.3"
              "26.4"
            ]
        """.trimIndent()

        assertThrows(ManifestParseException::class.java) {
            ModuleTomlParser.parse(missingComma)
        }
    }
}
