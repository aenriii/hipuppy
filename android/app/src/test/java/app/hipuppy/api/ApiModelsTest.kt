package app.hipuppy.api

import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiModelsTest {

    @Test
    fun accountBundleMatchesDocsExample() {
        val sample = """
            {
              "username": "jane",
              "public_identity": {"sign": "abc", "enc": "def", "binding": "ghi"},
              "sealed_identity": "jkl",
              "recovery_pk": "mno",
              "wraps": [
                {"unlocker": "recovery", "wrapped": "w1"},
                {"unlocker": "password", "wrapped": "w2"}
              ],
              "age_confirmed": true,
              "terms_version": 1,
              "platform": "android"
            }
        """.trimIndent()

        val decoded = HiPuppyJson.decodeFromString(AccountBundleDto.serializer(), sample)
        assertEquals("jane", decoded.username)
        assertEquals(2, decoded.wraps.size)
        assertEquals("recovery", decoded.wraps[0].unlocker)
        assertNull(decoded.wraps[0].credential)
        assertTrue(decoded.ageConfirmed)
        assertEquals(1, decoded.termsVersion)
        assertEquals("android", decoded.platform)

        val reencoded = HiPuppyJson.encodeToString(AccountBundleDto.serializer(), decoded)
        val decodedAgain = HiPuppyJson.decodeFromString(AccountBundleDto.serializer(), reencoded)
        assertEquals(decoded, decodedAgain)
    }

    @Test
    fun sessionOutMatchesDocsExample() {
        val sample = """
            {
              "access_token": "tok_a",
              "access_expires_at": "2026-12-17T18:00:00Z",
              "refresh_token": "tok_r",
              "refresh_expires_at": "2027-01-17T18:00:00Z",
              "session_id": "01940000-0000-7000-8000-000000000001",
              "keys": {
                "account_id": "01940000-0000-7000-8000-000000000002",
                "public_identity": {"sign": "s", "enc": "e", "binding": "b"},
                "sealed_identity": "si",
                "wraps": [{"unlocker": "password", "credential": null, "wrapped": "ww"}]
              }
            }
        """.trimIndent()

        val session = HiPuppyJson.decodeFromString(SessionOut.serializer(), sample)
        assertEquals("tok_a", session.accessToken)
        assertEquals("tok_r", session.refreshToken)
        assertEquals(1, session.keys.wraps.size)
        assertEquals(session, HiPuppyJson.decodeFromString(SessionOut.serializer(), HiPuppyJson.encodeToString(session)))
    }

    @Test
    fun contextOutMatchesDocsExample() {
        val sample = """
            {
              "id": "01940000-0000-7000-8000-000000000010",
              "role": "dom",
              "dom_id": "01940000-0000-7000-8000-000000000001",
              "sub_id": "01940000-0000-7000-8000-000000000002",
              "partner": {
                "account_id": "01940000-0000-7000-8000-000000000002",
                "username": "john",
                "public_identity": {"sign": "s", "enc": "e", "binding": "b"}
              },
              "status": "active",
              "tz": "America/Indiana/Indianapolis",
              "balance": 12,
              "created_at": "2026-12-17T17:00:00Z",
              "paused_at": null,
              "sealed_key": {"enc": "k1", "ct": "k2", "sig": "k3"},
              "key_sealer_id": "01940000-0000-7000-8000-000000000002",
              "sealed_meta": "meta_ct",
              "meta_version": 3,
              "sealed_limits": null,
              "limits_version": 0,
              "limits_ack_version": 0
            }
        """.trimIndent()

        val ctx = HiPuppyJson.decodeFromString(ContextOut.serializer(), sample)
        assertEquals("dom", ctx.role)
        assertTrue(ctx.isDom)
        assertEquals("john", ctx.partner?.username)
        assertEquals(12L, ctx.balance)
        assertEquals(3, ctx.metaVersion)
        assertEquals(ctx, HiPuppyJson.decodeFromString(ContextOut.serializer(), HiPuppyJson.encodeToString(ctx)))
    }

    @Test
    fun actionRuleMatchesDocsExampleAndAllPeriodVariants() {
        val sample = """
            {
              "period": {"kind": "weekly", "week_start": "monday"},
              "goal": {"kind": "at_least", "count": 3},
              "per_completion": 2,
              "period_success": 0,
              "period_fail": -3,
              "cap_per_period": null,
              "proof": "optional",
              "marker": "sub"
            }
        """.trimIndent()

        val rule = HiPuppyJson.decodeFromString(ActionRule.serializer(), sample)
        assertEquals(Period.Weekly(WeekStart.MONDAY), rule.period)
        assertEquals(Goal.AtLeast(3), rule.goal)
        assertEquals(2, rule.perCompletion)
        assertEquals(-3, rule.periodFail)
        assertEquals(ProofRequirement.OPTIONAL, rule.proof)
        assertEquals(Marker.SUB, rule.marker)

        val encoded = HiPuppyJson.encodeToString(ActionRule.serializer(), rule)
        assertEquals(rule, HiPuppyJson.decodeFromString(ActionRule.serializer(), encoded))

        val everyN = ActionRule(
            period = Period.EveryNDays(n = 3, anchor = "2026-12-10"),
            goal = Goal.AtMost(1),
            perCompletion = -1,
            periodSuccess = 4,
            periodFail = -2,
            capPerPeriod = 2,
            proof = ProofRequirement.REQUIRED,
            marker = Marker.EITHER,
        )
        val everyNJson = HiPuppyJson.encodeToString(ActionRule.serializer(), everyN)
        assertTrue(everyNJson.contains("\"kind\":\"every_n_days\""))
        assertTrue(everyNJson.contains("\"kind\":\"at_most\""))
        assertEquals(everyN, HiPuppyJson.decodeFromString(ActionRule.serializer(), everyNJson))
    }

    @Test
    fun payloadsIgnoreUnknownFieldsAndRoundTripCustomSpecies() {
        val metaJson = """{"v":1,"pet_name":"bun","from_the_future":true}"""
        val meta = HiPuppyJson.decodeFromString(ContextMetaPayload.serializer(), metaJson)
        assertEquals("bun", meta.petName)
        assertEquals(Species.PUPPY, meta.subSpecies)

        val custom = Species.custom("axolotl")
        val customJson = HiPuppyJson.encodeToString(Species.serializer(), custom)
        assertEquals("""{"kind":"custom","custom":"axolotl"}""", customJson)
        assertEquals(custom, HiPuppyJson.decodeFromString(Species.serializer(), customJson))

        val foxJson = HiPuppyJson.encodeToString(Species.serializer(), Species.FOX)
        assertEquals("""{"kind":"fox"}""", foxJson)
    }
}
