import { describe, expect, it } from 'vitest';
import type { ActionRule } from '$lib/api/types';
import {
	MAX_POINT_DELTA,
	MAX_REWARD_COST,
	isValidUsername,
	normalizeUsername,
	validateActionRule,
	validateRewardRule
} from '$lib/data/rules';

function showerRule(): ActionRule {
	return {
		period: { kind: 'weekly', week_start: 'monday' },
		goal: { kind: 'at_least', count: 3 },
		per_completion: 2,
		period_success: 0,
		period_fail: -3,
		cap_per_period: null,
		proof: 'none',
		marker: 'sub'
	};
}

describe('rule validation', () => {
	it('accepts valid shower rule and at_most(0)', () => {
		expect(validateActionRule(showerRule())).toBeNull();
		expect(
			validateActionRule({
				...showerRule(),
				goal: { kind: 'at_most', count: 0 }
			})
		).toBeNull();
	});

	it('rejects goal without period and bonus without goal', () => {
		expect(
			validateActionRule({
				...showerRule(),
				period: { kind: 'none' }
			})
		).toBe('goal_without_period');

		expect(
			validateActionRule({
				...showerRule(),
				goal: { kind: 'none' }
			})
		).toBe('bonus_without_goal');
	});

	it('enforces point deltas, goal range, cap, and every-n-days interval', () => {
		expect(
			validateActionRule({
				...showerRule(),
				per_completion: MAX_POINT_DELTA + 1
			})
		).toBe('delta_too_large');

		expect(
			validateActionRule({
				...showerRule(),
				goal: { kind: 'at_least', count: 0 }
			})
		).toBe('goal_out_of_range');

		expect(
			validateActionRule({
				...showerRule(),
				cap_per_period: 2
			})
		).toBe('bad_cap');

		expect(
			validateActionRule({
				...showerRule(),
				cap_per_period: 0
			})
		).toBe('bad_cap');

		expect(
			validateActionRule({
				...showerRule(),
				period: { kind: 'every_n_days', n: 1, anchor: '2026-12-17' }
			})
		).toBe('bad_interval');

		expect(
			validateActionRule({
				...showerRule(),
				period: { kind: 'every_n_days', n: 367, anchor: '2026-12-17' }
			})
		).toBe('bad_interval');
	});

	it('validates reward rules', () => {
		expect(validateRewardRule({ cost: 0, max_claims: null })).toBe('bad_cost');
		expect(validateRewardRule({ cost: MAX_REWARD_COST + 1, max_claims: null })).toBe('bad_cost');
		expect(validateRewardRule({ cost: 5, max_claims: 0 })).toBe('bad_limit');
		expect(validateRewardRule({ cost: 5, max_claims: 1 })).toBeNull();
		expect(validateRewardRule({ cost: 5, max_claims: null })).toBeNull();
	});

	it('validates and normalizes usernames', () => {
		expect(normalizeUsername('  @Good_Pup  ')).toBe('good_pup');
		expect(isValidUsername('good_pup')).toBe(true);
		expect(isValidUsername('@good.pup99')).toBe(true);

		expect(isValidUsername('ab')).toBe(false);
		expect(isValidUsername('a'.repeat(21))).toBe(false);
		expect(isValidUsername('_leading')).toBe(false);
		expect(isValidUsername('trailing.')).toBe(false);
		expect(isValidUsername('double..dot')).toBe(false);
		expect(isValidUsername('double._sep')).toBe(false);
		expect(isValidUsername('admin')).toBe(false);
		expect(isValidUsername('my_hipuppy_fan')).toBe(false);
		expect(isValidUsername('püppy')).toBe(false);
	});
});
