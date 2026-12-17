package app.hipuppy.data

import androidx.annotation.StringRes
import app.hipuppy.R
import app.hipuppy.api.ActionRule
import app.hipuppy.api.Goal
import app.hipuppy.api.Period
import app.hipuppy.api.RewardRule
import kotlin.math.abs

enum class RuleValidationError(@param:StringRes val stringRes: Int) {
    GOAL_WITHOUT_PERIOD(R.string.error_rule_goal_without_period),
    BONUS_WITHOUT_GOAL(R.string.error_rule_bonus_without_goal),
    DELTA_TOO_LARGE(R.string.error_rule_delta_too_large),
    GOAL_OUT_OF_RANGE(R.string.error_rule_goal_out_of_range),
    BAD_CAP(R.string.error_rule_bad_cap),
    BAD_INTERVAL(R.string.error_rule_bad_interval),
    BAD_COST(R.string.error_rule_bad_cost),
    BAD_LIMIT(R.string.error_rule_bad_limit),
}

object RuleValidator {
    const val MAX_POINT_DELTA = 100_000
    const val MAX_GOAL_COUNT = 1_000
    const val MAX_REWARD_COST = 10_000_000L

    private val RESERVED_USERNAMES = setOf(
        "admin", "administrator", "root", "system", "support", "help", "staff", "mod", "moderator",
        "official", "security", "abuse", "hipuppy", "hi_puppy", "hi.puppy", "puppy", "api", "www",
        "mail", "noreply", "no_reply", "null", "undefined", "anonymous", "everyone", "here", "me",
        "settings", "about", "privacy", "terms", "legal", "login", "signup", "register",
    )

    fun validateActionRule(rule: ActionRule): RuleValidationError? {
        for (d in listOf(rule.perCompletion, rule.periodSuccess, rule.periodFail)) {
            if (abs(d.toLong()) > MAX_POINT_DELTA.toLong()) {
                return RuleValidationError.DELTA_TOO_LARGE
            }
        }
        if (rule.period is Period.EveryNDays) {
            if (rule.period.n !in 2..366) {
                return RuleValidationError.BAD_INTERVAL
            }
        }
        when (val goal = rule.goal) {
            is Goal.None -> {
                if (rule.periodSuccess != 0 || rule.periodFail != 0) {
                    return RuleValidationError.BONUS_WITHOUT_GOAL
                }
            }
            is Goal.AtLeast -> {
                if (rule.period is Period.None) {
                    return RuleValidationError.GOAL_WITHOUT_PERIOD
                }
                if (goal.count < 1 || goal.count > MAX_GOAL_COUNT) {
                    return RuleValidationError.GOAL_OUT_OF_RANGE
                }
            }
            is Goal.AtMost -> {
                if (rule.period is Period.None) {
                    return RuleValidationError.GOAL_WITHOUT_PERIOD
                }
                if (goal.count < 0 || goal.count > MAX_GOAL_COUNT) {
                    return RuleValidationError.GOAL_OUT_OF_RANGE
                }
            }
        }
        val cap = rule.capPerPeriod
        if (cap != null) {
            if (cap <= 0 || cap > MAX_GOAL_COUNT) {
                return RuleValidationError.BAD_CAP
            }
            if (rule.goal is Goal.AtLeast && cap < rule.goal.count) {
                return RuleValidationError.BAD_CAP
            }
        }
        return null
    }

    fun validateRewardRule(rule: RewardRule): RuleValidationError? {
        if (rule.cost <= 0L || rule.cost > MAX_REWARD_COST) {
            return RuleValidationError.BAD_COST
        }
        if (rule.maxClaims != null && rule.maxClaims <= 0) {
            return RuleValidationError.BAD_LIMIT
        }
        return null
    }

    fun normalizeUsername(raw: String): String =
        raw.trim().removePrefix("@").lowercase()

    fun isValidUsername(raw: String): Boolean {
        val s = raw.trim().removePrefix("@")
        if (s.any { it.code > 127 }) return false
        val lc = s.lowercase()
        if (lc.length !in 3..20) return false
        if (!lc.all { it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '.' }) return false
        val first = lc.first()
        val last = lc.last()
        if (!(first in 'a'..'z' || first in '0'..'9')) return false
        if (!(last in 'a'..'z' || last in '0'..'9')) return false
        for (i in 0 until lc.length - 1) {
            val a = lc[i]
            val b = lc[i + 1]
            if ((a == '.' || a == '_') && (b == '.' || b == '_')) return false
        }
        if (lc in RESERVED_USERNAMES || "hipuppy" in lc) return false
        return true
    }
}
