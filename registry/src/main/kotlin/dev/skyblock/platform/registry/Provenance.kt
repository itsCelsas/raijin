package dev.skyblock.platform.registry

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.util.Base64

enum class ModuleChannel {
    STANDARD_VERIFIED,
    LOCAL_DEV,
    ALPHA_MIXIN,
}

/**
 * Cryptographic OIDC provenance attestation emitted by the pinned platform reusable CI workflow.
 */
data class ProvenanceAttestation(
    val archiveSha256: String,
    val repositoryUrl: String,
    val commitSha: String,
    val workflowRef: String,
    val issuer: String,
    val builtAtEpochSec: Long,
    val signatureBase64: String,
) {
    fun canonicalPayload(): ByteArray {
        val canonical = listOf(
            "v1",
            archiveSha256.lowercase(),
            normalizeRepoUrl(repositoryUrl),
            commitSha.lowercase(),
            workflowRef.trim(),
            issuer.trim(),
            builtAtEpochSec.toString(),
        ).joinToString("\n")
        return canonical.toByteArray(StandardCharsets.UTF_8)
    }

    companion object {
        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }

        fun normalizeRepoUrl(url: String): String =
            url.trim().removeSuffix("/").removeSuffix(".git").lowercase()
    }
}

data class ProvenancePolicy(
    val trustedOidcIssuer: String = DEFAULT_OIDC_ISSUER,
    val trustedWorkflowRefPrefix: String = DEFAULT_WORKFLOW_REF_PREFIX,
    val publicKey: PublicKey,
) {
    companion object {
        const val DEFAULT_OIDC_ISSUER = "https://token.actions.githubusercontent.com"
        const val DEFAULT_WORKFLOW_REF_PREFIX =
            "https://github.com/skyblock-platform/module-builder/.github/workflows/build.yml@refs/tags/v"
    }
}

enum class ProvenanceFailureCode {
    MISSING_ATTESTATION,
    DIGEST_MISMATCH,
    INVALID_SIGNATURE,
    UNTRUSTED_ISSUER,
    UNTRUSTED_WORKFLOW,
    REPOSITORY_MISMATCH,
    INVALID_COMMIT_SHA,
    INVALID_REPOSITORY_URL,
}

sealed interface ProvenanceResult {
    data class Verified(
        val repositoryUrl: String,
        val commitSha: String,
        val shortCommitSha: String,
        val workflowRef: String,
        val archiveSha256: String,
    ) : ProvenanceResult

    data class Rejected(
        val code: ProvenanceFailureCode,
        val reason: String,
    ) : ProvenanceResult
}

/**
 * Signs OIDC provenance attestations (used by platform builder workflow and tests).
 */
object ProvenanceSigner {
    fun signEd25519(
        archiveBytes: ByteArray,
        repositoryUrl: String,
        commitSha: String,
        workflowRef: String,
        issuer: String,
        privateKey: PrivateKey,
        builtAtEpochSec: Long = System.currentTimeMillis() / 1000L,
    ): ProvenanceAttestation {
        val digest = ProvenanceAttestation.sha256Hex(archiveBytes)
        val unsigned = ProvenanceAttestation(
            archiveSha256 = digest,
            repositoryUrl = repositoryUrl,
            commitSha = commitSha,
            workflowRef = workflowRef,
            issuer = issuer,
            builtAtEpochSec = builtAtEpochSec,
            signatureBase64 = "",
        )
        val signer = Signature.getInstance("Ed25519")
        signer.initSign(privateKey)
        signer.update(unsigned.canonicalPayload())
        val sig = Base64.getEncoder().encodeToString(signer.sign())
        return unsigned.copy(signatureBase64 = sig)
    }
}

/**
 * Verifies that a module archive was produced by the pinned platform reusable CI workflow
 * from the exact Git repository and commit declared in `module.toml`.
 */
class ProvenanceVerifier(
    private val policy: ProvenancePolicy,
) {
    private val commitShaRegex = Regex("^[0-9a-fA-F]{40}$")

    fun verify(
        manifest: ModuleManifest,
        archiveBytes: ByteArray,
        attestation: ProvenanceAttestation?,
    ): ProvenanceResult {
        if (attestation == null) {
            return ProvenanceResult.Rejected(
                ProvenanceFailureCode.MISSING_ATTESTATION,
                "Missing OIDC provenance attestation for ${manifest.id}. Unsigned binary uploads are rejected.",
            )
        }

        if (!isValidGitRepoUrl(manifest.repository)) {
            return ProvenanceResult.Rejected(
                ProvenanceFailureCode.INVALID_REPOSITORY_URL,
                "Module repository '${manifest.repository}' is not a valid open-source HTTPS Git repository URL.",
            )
        }

        val actualDigest = ProvenanceAttestation.sha256Hex(archiveBytes)
        if (!actualDigest.equals(attestation.archiveSha256, ignoreCase = true)) {
            return ProvenanceResult.Rejected(
                ProvenanceFailureCode.DIGEST_MISMATCH,
                "Archive SHA-256 ($actualDigest) does not match attested digest (${attestation.archiveSha256}).",
            )
        }

        if (!attestation.issuer.equals(policy.trustedOidcIssuer, ignoreCase = false)) {
            return ProvenanceResult.Rejected(
                ProvenanceFailureCode.UNTRUSTED_ISSUER,
                "Untrusted OIDC issuer '${attestation.issuer}'; expected '${policy.trustedOidcIssuer}'.",
            )
        }

        if (!attestation.workflowRef.startsWith(policy.trustedWorkflowRefPrefix)) {
            return ProvenanceResult.Rejected(
                ProvenanceFailureCode.UNTRUSTED_WORKFLOW,
                "Build workflow '${attestation.workflowRef}' is not pinned to the official platform builder tag (${policy.trustedWorkflowRefPrefix}*).",
            )
        }

        val normalizedManifestRepo = ProvenanceAttestation.normalizeRepoUrl(manifest.repository)
        val normalizedAttestedRepo = ProvenanceAttestation.normalizeRepoUrl(attestation.repositoryUrl)
        if (normalizedManifestRepo != normalizedAttestedRepo) {
            return ProvenanceResult.Rejected(
                ProvenanceFailureCode.REPOSITORY_MISMATCH,
                "Attested repository '${attestation.repositoryUrl}' does not match manifest repository '${manifest.repository}'.",
            )
        }

        if (!commitShaRegex.matches(attestation.commitSha)) {
            return ProvenanceResult.Rejected(
                ProvenanceFailureCode.INVALID_COMMIT_SHA,
                "Commit SHA '${attestation.commitSha}' must be a full 40-character hexadecimal Git SHA.",
            )
        }

        val sigValid = runCatching {
            val sigBytes = Base64.getDecoder().decode(attestation.signatureBase64)
            val verifier = Signature.getInstance("Ed25519")
            verifier.initVerify(policy.publicKey)
            verifier.update(attestation.canonicalPayload())
            verifier.verify(sigBytes)
        }.getOrDefault(false)

        if (!sigValid) {
            return ProvenanceResult.Rejected(
                ProvenanceFailureCode.INVALID_SIGNATURE,
                "Cryptographic Ed25519 signature verification failed for OIDC provenance attestation.",
            )
        }

        return ProvenanceResult.Verified(
            repositoryUrl = manifest.repository,
            commitSha = attestation.commitSha.lowercase(),
            shortCommitSha = attestation.commitSha.lowercase().take(7),
            workflowRef = attestation.workflowRef,
            archiveSha256 = actualDigest,
        )
    }

    companion object {
        private val GIT_URL_PATTERN = Regex("""^https://(github\.com|gitlab\.com|codeberg\.org)/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(?:\.git)?/?$""")

        fun isValidGitRepoUrl(url: String): Boolean = GIT_URL_PATTERN.matches(url.trim())
    }
}
