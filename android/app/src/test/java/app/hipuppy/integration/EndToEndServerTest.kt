package app.hipuppy.integration

import app.hipuppy.api.ActionBodyPayload
import app.hipuppy.api.ActionRule
import app.hipuppy.api.ApiClient
import app.hipuppy.api.Goal
import app.hipuppy.api.Marker
import app.hipuppy.api.Period
import app.hipuppy.api.ProofRequirement
import app.hipuppy.api.RewardBodyPayload
import app.hipuppy.data.AuthRepository
import app.hipuppy.data.ContextRepository
import app.hipuppy.data.HomeRepository
import app.hipuppy.data.SettingsRepository
import app.hipuppy.reminders.NoOpReminderCoordinator
import app.hipuppy.secure.InMemoryCredentialStore
import app.hipuppy.session.SessionManager
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import uniffi.hipuppy_core.RecoveryCode
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Live integration test exercising the real ApiClient, SessionManager, repositories,
 * and native `hipuppy-core` (via JNA `libhipuppy_core.so`) against the running dev server.
 */
class EndToEndServerTest {

    private val baseUrl: String =
        System.getProperty("hipuppy.test.server.url") ?: "http://localhost:8787/v1"

    private class ClientStack(baseUrl: String) {
        val store = InMemoryCredentialStore()
        val session = SessionManager(store)
        val api = ApiClient(baseUrl = baseUrl, tokenProvider = session)
        val auth = AuthRepository(api, session, NoOpReminderCoordinator)
        val home = HomeRepository(api, session)
        val context = ContextRepository(api, session, NoOpReminderCoordinator)
        val settings = SettingsRepository(api, session, NoOpReminderCoordinator)
    }

    private fun isServerReachable(): Boolean {
        val client = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .build()
        return runCatching {
            val req = Request.Builder().url("$baseUrl/moderation-key").get().build()
            client.newCall(req).execute().use { it.code in 200..499 }
        }.getOrDefault(false)
    }

    @Test
    fun fullDomSubFlowAgainstRealServer() = runBlocking {
        assumeTrue("Dev server not reachable at $baseUrl; skipping integration test", isServerReachable())

        val suffix = UUID.randomUUID().toString().replace("-", "").take(8)
        val domUser = "dom_$suffix"
        val subUser = "sub_$suffix"
        val domEmail = "$domUser@example.test"
        val subEmail = "$subUser@example.test"
        val password = "very-cozy-test-password-123"

        val dom = ClientStack(baseUrl)
        val sub = ClientStack(baseUrl)

        try {
            // 1. Sign up both accounts with email + password + TOTP
            val domPending = dom.auth.startPasswordSignup(domEmail, password)
            val domTotp = computeTotp(domPending.totp.secret)
            val domRecovery = RecoveryCode.generate()
            dom.auth.finishPasswordSignup(domPending, domUser, domTotp, domRecovery)

            val subPending = sub.auth.startPasswordSignup(subEmail, password)
            val subTotp = computeTotp(subPending.totp.secret)
            val subRecovery = RecoveryCode.generate()
            sub.auth.finishPasswordSignup(subPending, subUser, subTotp, subRecovery)

            // 2. Dom looks up sub and sends a request with an encrypted note
            val lookedUpSub = dom.home.lookupUser(subUser)
            assertEquals(subUser, lookedUpSub.username)
            dom.home.sendRequest(lookedUpSub, role = "dom", message = "wanna be my good pup?")

            // 3. Sub reads inbox, verifies decrypted request note, and accepts
            val subRequests = sub.home.loadRequests()
            val incoming = subRequests.firstOrNull { it.raw.direction == "incoming" && it.raw.fromUsername == domUser }
            assertNotNull("Expected incoming request from $domUser", incoming)
            assertEquals("wanna be my good pup?", incoming!!.message)

            val createdCtx = sub.home.acceptRequest(incoming.raw, tz = "UTC")
            assertEquals("sub", createdCtx.role)
            val ctxId = createdCtx.id

            // 4. Dom loads home & context, sets meta, creates an action and a reward
            val domHome = dom.home.loadHome()
            assertTrue(domHome.contexts.any { it.context.id == ctxId })
            val domCtx = dom.api.getContext(ctxId)
            assertEquals("dom", domCtx.role)

            dom.context.updateMeta(ctxId) { meta ->
                meta.copy(v = 1, pointsName = "treats", petName = "good pup")
            }

            val actionRule = ActionRule(
                period = Period.Daily,
                goal = Goal.AtLeast(1),
                perCompletion = 5,
                periodSuccess = 0,
                periodFail = 0,
                capPerPeriod = null,
                proof = ProofRequirement.OPTIONAL,
                marker = Marker.SUB,
            )
            val action = dom.context.createAction(
                context = domCtx,
                rule = actionRule,
                body = ActionBodyPayload(v = 1, title = "drink water", description = "big glass"),
            )

            val reward = dom.context.createReward(
                context = domCtx,
                cost = 3L,
                maxClaims = 2,
                body = RewardBodyPayload(v = 1, title = "head pats", description = "lots of them"),
            )

            // 5. Sub loads context, verifies decrypted action/reward titles, completes action
            val subSnapBefore = sub.context.loadContext(ctxId)
            assertEquals("treats", subSnapBefore.meta.pointsName)
            assertEquals("drink water", subSnapBefore.actions.single().body.title)
            assertEquals("head pats", subSnapBefore.rewards.single().body.title)

            val compResp = sub.context.claimAction(
                context = subSnapBefore.context,
                actionId = action.raw.id,
                note = "all hydrated!",
                photoJpegBytes = null,
            )
            assertEquals(5L, compResp.balance)
            assertEquals(1L, compResp.periodCount)

            // 6. Sub redeems the reward and checks balance drops 5 -> 2
            val redResp = sub.context.redeemReward(
                context = subSnapBefore.context,
                rewardId = reward.raw.id,
                note = "please!",
            )
            assertEquals(2L, redResp.balance)

            // 7. Dom loads context, verifies completion note & fulfills redemption, checks final balance
            val domSnap = dom.context.loadContext(ctxId)
            assertEquals(2L, domSnap.context.balance)
            assertEquals("all hydrated!", domSnap.completions.first().body?.note)
            val pendingRedemption = domSnap.redemptions.first { it.raw.status == "claimed" }
            assertEquals("please!", pendingRedemption.body?.note)

            dom.context.fulfillRedemption(ctxId, pendingRedemption.raw.id)

            val finalSubSnap = sub.context.loadContext(ctxId)
            assertEquals(2L, finalSubSnap.context.balance)
            assertEquals("fulfilled", finalSubSnap.redemptions.first { it.raw.id == pendingRedemption.raw.id }.raw.status)
            assertTrue(finalSubSnap.ledger.size >= 2)

            // 8. Verify local decrypted export contains decrypted plaintext
            val exportJson = sub.settings.buildDecryptedExportJson()
            assertTrue(exportJson.contains("drink water"))
            assertTrue(exportJson.contains("head pats"))
            assertTrue(exportJson.contains("all hydrated!"))
        } finally {
            runCatching { dom.settings.deleteAccount(domUser) }
            runCatching { sub.settings.deleteAccount(subUser) }
        }
    }

    companion object {
        /** RFC 6238 TOTP (HMAC-SHA1, 6 digits, 30s period) from a Base32 secret. */
        fun computeTotp(base32Secret: String, unixSeconds: Long = System.currentTimeMillis() / 1000L): String {
            val key = decodeBase32(base32Secret)
            val step = unixSeconds / 30L
            val msg = ByteBuffer.allocate(8).putLong(step).array()
            val mac = Mac.getInstance("HmacSHA1")
            mac.init(SecretKeySpec(key, "HmacSHA1"))
            val hash = mac.doFinal(msg)
            val offset = hash[hash.size - 1].toInt() and 0x0F
            val binary = ((hash[offset].toInt() and 0x7F) shl 24) or
                ((hash[offset + 1].toInt() and 0xFF) shl 16) or
                ((hash[offset + 2].toInt() and 0xFF) shl 8) or
                (hash[offset + 3].toInt() and 0xFF)
            val otp = binary % 1_000_000
            return otp.toString().padStart(6, '0')
        }

        private fun decodeBase32(input: String): ByteArray {
            val clean = input.uppercase().replace("=", "").replace(" ", "").replace("-", "")
            val out = ArrayList<Byte>((clean.length * 5) / 8)
            var buffer = 0
            var bitsLeft = 0
            for (c in clean) {
                val value = when (c) {
                    in 'A'..'Z' -> c - 'A'
                    in '2'..'7' -> c - '2' + 26
                    else -> throw IllegalArgumentException("Invalid Base32 char: $c")
                }
                buffer = (buffer shl 5) or value
                bitsLeft += 5
                if (bitsLeft >= 8) {
                    bitsLeft -= 8
                    out.add(((buffer shr bitsLeft) and 0xFF).toByte())
                }
            }
            return out.toByteArray()
        }
    }
}
