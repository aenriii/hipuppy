import type { ContextMetaPayload, Mood, Period, Species } from '$lib/api/types';
import { t } from '$lib/i18n';
import type { IconName } from './Icon.svelte';

export const ACTION_ICON_NAMES: IconName[] = [
	'pets',
	'star',
	'heart',
	'sparkle',
	'water',
	'shower',
	'sleep',
	'meds',
	'food',
	'cafe',
	'exercise',
	'calm',
	'book',
	'music',
	'spa',
	'gift',
	'check'
];

/** What points are called; pass `count` to get the singular form for ±1. */
export function pointsLabel(meta: ContextMetaPayload | undefined, count?: number): string {
	const name = meta?.points_name?.trim();
	if (count !== undefined && Math.abs(count) === 1) {
		const one = meta?.points_name_one?.trim();
		if (one) return one;
		return name ? name : t('context.points_default_one');
	}
	return name ? name : t('context.points_default');
}

export function domTitleLabel(meta: ContextMetaPayload | undefined): string {
	const title = meta?.dom_title?.trim();
	return title && title.length > 0 ? title : t('meta.dom_default');
}

export function petNameLabel(meta: ContextMetaPayload | undefined): string {
	const pet = meta?.pet_name?.trim();
	return pet && pet.length > 0 ? pet : t('claim.pet_default');
}

export function formatBalance(balance: number, meta: ContextMetaPayload | undefined): string {
	const points = pointsLabel(meta, balance);
	const glyph = meta?.points_glyph?.trim();
	const core = t('context.balance', { count: balance, points });
	return glyph ? `${glyph} ${core}` : core;
}

export function formatPraise(meta: ContextMetaPayload | undefined): string {
	const pet = petNameLabel(meta);
	const custom = meta?.praise?.trim();
	if (custom && custom.length > 0) {
		return custom.replaceAll('{pet}', pet);
	}
	return t('claim.praise_default', { pet });
}

export function speciesLabel(species: Species | undefined): string {
	if (!species) return t('species.puppy');
	if (species.kind === 'custom') {
		return species.custom?.trim() || t('species.custom');
	}
	return t(`species.${species.kind}`);
}

export function moodLabel(mood: Mood): string {
	return t(`checkin.mood_${mood}`);
}

export function periodLabel(period: Period): string {
	switch (period.kind) {
		case 'none':
			return t('action.period_none');
		case 'daily':
			return t('action.period_daily');
		case 'weekly':
			return t('action.period_weekly');
		case 'monthly':
			return t('action.period_monthly');
		case 'every_n_days':
			return t('action.period_every_n', { count: period.n });
	}
}

export function formatTimestamp(iso: string): string {
	try {
		const date = new Date(iso);
		if (Number.isNaN(date.getTime())) return iso;
		return new Intl.DateTimeFormat(undefined, {
			dateStyle: 'medium',
			timeStyle: 'short'
		}).format(date);
	} catch {
		return iso;
	}
}

export function todayIsoDate(): string {
	const d = new Date();
	const y = d.getFullYear();
	const m = String(d.getMonth() + 1).padStart(2, '0');
	const day = String(d.getDate()).padStart(2, '0');
	return `${y}-${m}-${day}`;
}

export async function copyToClipboard(text: string): Promise<boolean> {
	try {
		await navigator.clipboard.writeText(text);
		return true;
	} catch {
		return false;
	}
}
