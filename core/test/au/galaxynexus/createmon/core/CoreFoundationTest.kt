/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.core

import au.galaxynexus.createmon.core.model.AdvancedSettings
import au.galaxynexus.createmon.core.model.GameSettings
import au.galaxynexus.createmon.core.model.LauncherSettings
import au.galaxynexus.createmon.core.model.LauncherSettingsValidator
import au.galaxynexus.createmon.core.model.MemoryAdviceLevel
import au.galaxynexus.createmon.core.model.MemoryRecommendationEngine
import au.galaxynexus.createmon.core.model.ReleaseChannel
import au.galaxynexus.createmon.core.model.ValidationSeverity
import au.galaxynexus.createmon.core.security.LogRedactor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CoreFoundationTest {
    @Test
    fun `memory recommendation presets follow Createmon RAM tiers and preserve OS headroom`() {
        val ram8 = MemoryRecommendationEngine.recommend(8192)
        assertEquals(4096, ram8.recommendedMb)
        assertEquals(MemoryAdviceLevel.WARNING, ram8.adviceLevel)

        val ram12 = MemoryRecommendationEngine.recommend(12288)
        assertTrue(ram12.recommendedMb in 5120..6144)

        val ram16 = MemoryRecommendationEngine.recommend(16384)
        assertTrue(ram16.recommendedMb in 6144..8192)

        val ram24 = MemoryRecommendationEngine.recommend(24576)
        assertTrue(ram24.recommendedMb in 8192..10240)

        val ram32 = MemoryRecommendationEngine.recommend(32768)
        assertTrue(ram32.recommendedMb in 8192..12288)
        assertTrue(ram32.recommendedMb <= 32768 - 2048)
    }

    @Test
    fun `settings validator rejects over-allocation and unconfirmed experimental channel`() {
        val risky = LauncherSettings(
            game = GameSettings(allocatedMemoryMb = 15360, additionalJvmArgs = "-Xmx12G"),
            advanced = AdvancedSettings(
                releaseChannel = ReleaseChannel.EXPERIMENTAL,
                optedIntoNonStableChannels = false,
            ),
        )
        val issues = LauncherSettingsValidator.validate(risky, totalSystemRamMb = 16384)
        assertTrue(issues.any { it.field == "game.allocatedMemoryMb" && it.severity == ValidationSeverity.ERROR })
        assertTrue(issues.any { it.field == "game.additionalJvmArgs" && it.severity == ValidationSeverity.WARNING })
        assertTrue(issues.any { it.field == "advanced.releaseChannel" && it.severity == ValidationSeverity.ERROR })
    }

    @Test
    fun `log redactor scrubs tokens, JWTs, OAuth codes, XBL tokens, JSON secrets, and user home paths`() {
        val raw = """
            Launching --username PlayerOne --accessToken secret_mc_token_123 --accessToken=alt_token_456 --xuid 99999
            Authorization: Bearer super_secret_bearer_token
            {"access_token":"abc123","refresh_token":"xyz789","Token":"xbl_secret_tok","identityToken":"XBL3.0 x=uhs;xsts_secret"}
            Callback http://localhost:51234/callback?code=oauth_code_secret_99&state=oauth_csrf_state_777
            Form code_verifier=pkce_verifier_secret_888&grant_type=authorization_code
            JWT eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.signaturePartHere
            Path C:\Users\Player\AppData\Roaming\ModrinthApp\profiles\Createmon
            Unix /home/playerone/.local/share/createmon
        """.trimIndent()

        val redacted = LogRedactor.redact(raw, redactUserPaths = true)
        assertFalse(redacted.contains("secret_mc_token_123"))
        assertFalse(redacted.contains("alt_token_456"))
        assertFalse(redacted.contains("super_secret_bearer_token"))
        assertFalse(redacted.contains("abc123"))
        assertFalse(redacted.contains("xyz789"))
        assertFalse(redacted.contains("xbl_secret_tok"))
        assertFalse(redacted.contains("xsts_secret"))
        assertFalse(redacted.contains("oauth_code_secret_99"))
        assertFalse(redacted.contains("oauth_csrf_state_777"))
        assertFalse(redacted.contains("pkce_verifier_secret_888"))
        assertFalse(redacted.contains("signaturePartHere"))
        assertFalse(redacted.contains("C:\\Users\\Player"))
        assertFalse(redacted.contains("/home/playerone"))
        assertTrue(redacted.contains("<USER_HOME>"))
        assertTrue(redacted.contains("[REDACTED]"))
    }

    @Test
    fun `build info declares GPL-3_0-or-later and mandatory Minecraft disclaimer`() {
        assertEquals("GPL-3.0-or-later", au.galaxynexus.createmon.core.model.LauncherBuildInfo.LICENSE_SPDX)
        assertTrue(au.galaxynexus.createmon.core.model.LauncherBuildInfo.MINECRAFT_DISCLAIMER.contains("NOT AN OFFICIAL MINECRAFT PRODUCT"))
        assertTrue(au.galaxynexus.createmon.core.model.LauncherBuildInfo.SOURCE_REPOSITORY_URL.startsWith("https://github.com/createmon-adventures/"))
        assertEquals("Createmon Trainer", au.galaxynexus.createmon.core.model.TrainerRank.CREATEMON_TRAINER.displayName)
    }
}
