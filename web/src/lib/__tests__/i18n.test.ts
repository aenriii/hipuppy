import { describe, expect, it } from 'vitest';
import { hasKey, t, translate, type MessageDict } from '$lib/i18n';

describe('i18n helper', () => {
	it('returns simple strings and substitutes placeholders', () => {
		expect(t('app.name')).toBe('hi puppy!');
		expect(t('username.available', { username: 'barks' })).toBe('@barks is all yours');
		expect(t('action.progress', { done: 2, goal: 3 })).toBe('2 of 3');
		expect(t('reward.claim_confirm', { count: 5, points: 'treats', title: 'head pats' })).toBe(
			'spend 5 treats on head pats?'
		);
	});

	it('leaves unknown placeholders intact and returns missing keys verbatim', () => {
		expect(t('username.available', {})).toBe('@{username} is all yours');
		expect(t('nonexistent.key')).toBe('nonexistent.key');
		expect(hasKey('app.name')).toBe(true);
		expect(hasKey('nonexistent.key')).toBe(false);
	});

	it('handles plurals with explicit zero taking precedence for count === 0', () => {
		expect(t('context.balance', { count: 0, points: 'puppy points' })).toBe('no puppy points yet');
		expect(t('context.balance', { count: 1, points: 'puppy points' })).toBe('1 puppy points');
		expect(t('context.balance', { count: 7, points: 'puppy points' })).toBe('7 puppy points');

		expect(t('action.goal_summary_at_most', { count: 0 })).toBe('not at all');
		expect(t('action.goal_summary_at_most', { count: 1 })).toBe('no more than once');
		expect(t('action.goal_summary_at_most', { count: 4 })).toBe('no more than 4 times');

		expect(t('reward.remaining', { count: 0 })).toBe('all claimed');
		expect(t('reward.remaining', { count: 1 })).toBe('1 left');
		expect(t('reward.remaining', { count: 3 })).toBe('3 left');
	});

	it('falls back to CLDR other when zero branch is absent', () => {
		expect(t('home.requests', { count: 0 })).toBe('0 requests waiting');
		expect(t('home.requests', { count: 1 })).toBe('1 request waiting');
		expect(t('home.requests', { count: 2 })).toBe('2 requests waiting');
	});

	it('supports custom dictionary translation', () => {
		const dict: MessageDict = {
			treats: { zero: 'none', one: 'one {kind}', other: '{count} {kind}s' }
		};
		expect(translate(dict, 'treats', { count: 0, kind: 'biscuit' })).toBe('none');
		expect(translate(dict, 'treats', { count: 1, kind: 'biscuit' })).toBe('one biscuit');
		expect(translate(dict, 'treats', { count: 3, kind: 'biscuit' })).toBe('3 biscuits');
	});
});
