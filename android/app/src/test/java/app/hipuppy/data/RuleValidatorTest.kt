package app.hipuppy.data

import app.hipuppy.api.ActionRule
import app.hipuppy.api.Goal
import app.hipuppy.api.Marker
import app.hipuppy.api.Period
import app.hipuppy.api.ProofRequirement
import app.hipuppy.api.RewardRule
import app.hipuppy.api.WeekStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleValidatorTest {

    private fun showerRule() = ActionRule(
        period = Period.Weekly(WeekStart.MONDAY),
        goal = Goal.AtLeast(3),
        perCompletion = 2,
        periodSuccess = 0,
        periodFail = -3,
        capPerPeriod = null,
        proof = ProofRequirement.NONE,
        marker = Marker.SUB,
    )

    @Test
    fun showerRuleIsValid() {
        assertNull(RuleValidator.validateActionRule(showerRule()))
    }

    @Test
    fun goalNeedsPeriod() {
        val rule = showerRule().copy(period = Period.None)
        assertEquals(RuleValidationError.GOAL_WITHOUT_PERIOD, RuleValidator.validateActionRule(rule))
    }

    @Test
    fun bonusNeedsGoal() {
        val rule = showerRule().copy(goal = Goal.None)
        assertEquals(RuleValidationError.BONUS_WITHOUT_GOAL, RuleValidator.validateActionRule(rule))
    }

    @Test
    fun capBelowAtLeastGoalIsRejected() {
        val rule = showerRule().copy(capPerPeriod = 2)
        assertEquals(RuleValidationError.BAD_CAP, RuleValidator.validateActionRule(rule))
    }

    @Test
    fun zeroCapIsRejected() {
        val rule = showerRule().copy(capPerPeriod = 0)
        assertEquals(RuleValidationError.BAD_CAP, RuleValidator.validateActionRule(rule))
    }

    @Test
    fun atMostZeroIsAllowedWhileAtLeastZeroIsRejected() {
        val atMostZero = showerRule().copy(goal = Goal.AtMost(0))
        assertNull(RuleValidator.validateActionRule(atMostZero))

        val atLeastZero = showerRule().copy(goal = Goal.AtLeast(0))
        assertEquals(RuleValidationError.GOAL_OUT_OF_RANGE, RuleValidator.validateActionRule(atLeastZero))
    }

    @Test
    fun everyNDaysBoundsChecked() {
        val tooSmall = showerRule().copy(period = Period.EveryNDays(1, "2026-12-10"))
        assertEquals(RuleValidationError.BAD_INTERVAL, RuleValidator.validateActionRule(tooSmall))

        val tooBig = showerRule().copy(period = Period.EveryNDays(367, "2026-12-10"))
        assertEquals(RuleValidationError.BAD_INTERVAL, RuleValidator.validateActionRule(tooBig))

        val ok = showerRule().copy(period = Period.EveryNDays(3, "2026-12-10"))
        assertNull(RuleValidator.validateActionRule(ok))
    }

    @Test
    fun deltaBoundsChecked() {
        val tooLarge = showerRule().copy(perCompletion = RuleValidator.MAX_POINT_DELTA + 1)
        assertEquals(RuleValidationError.DELTA_TOO_LARGE, RuleValidator.validateActionRule(tooLarge))
    }

    @Test
    fun rewardValidationMatchesRust() {
        assertEquals(RuleValidationError.BAD_COST, RuleValidator.validateRewardRule(RewardRule(0, null)))
        assertEquals(RuleValidationError.BAD_COST, RuleValidator.validateRewardRule(RewardRule(-5, null)))
        assertEquals(RuleValidationError.BAD_LIMIT, RuleValidator.validateRewardRule(RewardRule(5, 0)))
        assertNull(RuleValidator.validateRewardRule(RewardRule(5, 1)))
        assertNull(RuleValidator.validateRewardRule(RewardRule(5, null)))
    }

    @Test
    fun usernameValidationMatchesRust() {
        assertTrue(RuleValidator.isValidUsername("@Jane_Doe"))
        assertTrue(RuleValidator.isValidUsername("kitty.cat9"))
        assertFalse(RuleValidator.isValidUsername("ab"))
        assertFalse(RuleValidator.isValidUsername("_jane"))
        assertFalse(RuleValidator.isValidUsername("ja..ne"))
        assertFalse(RuleValidator.isValidUsername("admin"))
        assertFalse(RuleValidator.isValidUsername("real_hipuppy"))
    }
}
