import type { ThemePack } from './types';

const packModules = import.meta.glob<ThemePack>('../../../../themes/packs/*.json', {
	eager: true,
	import: 'default'
});

const PACK_ORDER = [
	'catppuccin-latte',
	'catppuccin-frappe',
	'catppuccin-macchiato',
	'catppuccin-mocha'
];

export const DEFAULT_LIGHT_PACK_ID = 'catppuccin-latte';
export const DEFAULT_DARK_PACK_ID = 'catppuccin-mocha';
export const DEFAULT_ACCENT = 'mauve';

export const BUNDLED_PACKS: ThemePack[] = Object.values(packModules).sort((a, b) => {
	const ia = PACK_ORDER.indexOf(a.id);
	const ib = PACK_ORDER.indexOf(b.id);
	if (ia !== -1 && ib !== -1) return ia - ib;
	if (ia !== -1) return -1;
	if (ib !== -1) return 1;
	return a.name.localeCompare(b.name);
});

export function getPackById(id: string): ThemePack | undefined {
	return BUNDLED_PACKS.find((p) => p.id === id);
}

export function pickEffectivePack(packId: string | null, prefersDark: boolean): ThemePack {
	if (packId) {
		const exact = getPackById(packId);
		if (exact) return exact;
	}
	const fallbackId = prefersDark ? DEFAULT_DARK_PACK_ID : DEFAULT_LIGHT_PACK_ID;
	return getPackById(fallbackId) ?? BUNDLED_PACKS[0];
}
