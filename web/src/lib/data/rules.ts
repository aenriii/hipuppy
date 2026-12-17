import type { ActionRule, RewardRule } from '$lib/api/types';

export const MAX_POINT_DELTA = 100_000;
export const MAX_GOAL_COUNT = 1_000;
export const MAX_REWARD_COST = 10_000_000;

export type RuleValidationError =
	| 'goal_without_period'
	| 'bonus_without_goal'
	| 'delta_too_large'
	| 'goal_out_of_range'
	| 'bad_cap'
	| 'bad_interval'
	| 'bad_cost'
	| 'bad_limit';

export const RULE_ERROR_KEYS: Record<RuleValidationError, string> = {
	goal_without_period: 'error.rule_goal_without_period',
	bonus_without_goal: 'error.rule_bonus_without_goal',
	delta_too_large: 'error.rule_delta_too_large',
	goal_out_of_range: 'error.rule_goal_out_of_range',
	bad_cap: 'error.rule_bad_cap',
	bad_interval: 'error.rule_bad_interval',
	bad_cost: 'error.rule_bad_cost',
	bad_limit: 'error.rule_bad_limit'
};

const RESERVED_USERNAMES = new Set([
	'admin',
	'administrator',
	'root',
	'system',
	'support',
	'help',
	'staff',
	'mod',
	'moderator',
	'official',
	'security',
	'abuse',
	'hipuppy',
	'hi_puppy',
	'hi.puppy',
	'puppy',
	'api',
	'www',
	'mail',
	'noreply',
	'no_reply',
	'null',
	'undefined',
	'anonymous',
	'everyone',
	'here',
	'me',
	'settings',
	'about',
	'privacy',
	'terms',
	'legal',
	'login',
	'signup',
	'register'
]);

/**
 * Exact port of crates/model/src/rules.rs ActionRule::validate.
 */
export function validateActionRule(rule: ActionRule): RuleValidationError | null {
	for (const d of [rule.per_completion, rule.period_success, rule.period_fail]) {
		if (!Number.isInteger(d) || Math.abs(d) > MAX_POINT_DELTA) {
			return 'delta_too_large';
		}
	}

	if (rule.period.kind === 'every_n_days') {
		if (!Number.isInteger(rule.period.n) || rule.period.n < 2 || rule.period.n > 366) {
			return 'bad_interval';
		}
	}

	if (rule.goal.kind === 'none') {
		if (rule.period_success !== 0 || rule.period_fail !== 0) {
			return 'bonus_without_goal';
		}
	} else if (rule.goal.kind === 'at_least') {
		if (rule.period.kind === 'none') {
			return 'goal_without_period';
		}
		if (!Number.isInteger(rule.goal.count) || rule.goal.count < 1 || rule.goal.count > MAX_GOAL_COUNT) {
			return 'goal_out_of_range';
		}
	} else if (rule.goal.kind === 'at_most') {
		if (rule.period.kind === 'none') {
			return 'goal_without_period';
		}
		if (!Number.isInteger(rule.goal.count) || rule.goal.count < 0 || rule.goal.count > MAX_GOAL_COUNT) {
			return 'goal_out_of_range';
		}
	}

	if (rule.cap_per_period !== null && rule.cap_per_period !== undefined) {
		const cap = rule.cap_per_period;
		if (!Number.isInteger(cap) || cap <= 0 || cap > MAX_GOAL_COUNT) {
			return 'bad_cap';
		}
		if (rule.goal.kind === 'at_least' && cap < rule.goal.count) {
			return 'bad_cap';
		}
	}

	return null;
}

/**
 * Exact port of crates/model/src/rules.rs RewardRule::validate.
 */
export function validateRewardRule(rule: RewardRule): RuleValidationError | null {
	if (!Number.isInteger(rule.cost) || rule.cost <= 0 || rule.cost > MAX_REWARD_COST) {
		return 'bad_cost';
	}
	if (
		rule.max_claims !== null &&
		rule.max_claims !== undefined &&
		(!Number.isInteger(rule.max_claims) || rule.max_claims <= 0)
	) {
		return 'bad_limit';
	}
	return null;
}

export function normalizeUsername(raw: string): string {
	const trimmed = raw.trim();
	const withoutAt = trimmed.startsWith('@') ? trimmed.slice(1) : trimmed;
	return withoutAt.toLowerCase();
}

export function isValidUsername(raw: string): boolean {
	const trimmed = raw.trim();
	const s = trimmed.startsWith('@') ? trimmed.slice(1) : trimmed;
	for (let i = 0; i < s.length; i++) {
		if (s.charCodeAt(i) > 127) return false;
	}
	const lc = s.toLowerCase();
	if (lc.length < 3 || lc.length > 20) return false;
	if (!/^[a-z0-9_.]+$/.test(lc)) return false;
	if (!/^[a-z0-9]/.test(lc) || !/[a-z0-9]$/.test(lc)) return false;
	if (/[._]{2}/.test(lc)) return false;
	if (RESERVED_USERNAMES.has(lc) || lc.includes('hipuppy')) return false;
	return true;
}
