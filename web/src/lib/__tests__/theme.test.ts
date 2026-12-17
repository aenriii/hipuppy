import { describe, expect, it } from 'vitest';
import { BUNDLED_PACKS, getPackById } from '$lib/theme/packs';
import {
	HEX_REGEX,
	ThemeResolutionError,
	mixSrgb,
	parseHexColor,
	resolvedThemeToCssVars,
	resolveThemePack,
	rgbToHex,
	validateColorRef
} from '$lib/theme/resolver';
import { THEME_ROLE_KEYS, type ThemePack } from '$lib/theme/types';

describe('theme resolver', () => {
	it('bundles all 4 Catppuccin packs', () => {
		expect(BUNDLED_PACKS.map((p) => p.id)).toEqual([
			'catppuccin-latte',
			'catppuccin-frappe',
			'catppuccin-macchiato',
			'catppuccin-mocha'
		]);
	});

	it('resolves all 4 Catppuccin packs for every accent to valid #rrggbb for all 40 roles', () => {
		expect(THEME_ROLE_KEYS).toHaveLength(40);
		for (const pack of BUNDLED_PACKS) {
			expect(pack.format).toBe(1);
			expect(pack.accents.length).toBeGreaterThan(0);
			expect(pack.accents).toContain(pack.default_accent);

			for (const accent of pack.accents) {
				const resolved = resolveThemePack(pack, accent);
				for (const role of THEME_ROLE_KEYS) {
					expect(resolved[role]).toMatch(HEX_REGEX);
				}
				expect(resolved.primary).toBe(pack.palette[accent].toLowerCase());

				const cssVars = resolvedThemeToCssVars(resolved);
				expect(Object.keys(cssVars)).toHaveLength(40);
				expect(cssVars['--primary']).toBe(resolved.primary);
				expect(cssVars['--on-primary']).toBe(resolved.on_primary);
				expect(cssVars['--surface-container-highest']).toBe(resolved.surface_container_highest);
			}
		}
	});

	it('interpolates linear sRGB channels matching Android ThemeEngineTest', () => {
		const black = parseHexColor('#000000');
		const white = parseHexColor('#ffffff');

		const mid = mixSrgb(black, white, 0.5);
		expect(Math.abs(mid.r - 0x80)).toBeLessThanOrEqual(1);
		expect(Math.abs(mid.g - 0x80)).toBeLessThanOrEqual(1);
		expect(Math.abs(mid.b - 0x80)).toBeLessThanOrEqual(1);
		expect(rgbToHex(mid)).toBe('#808080');

		expect(mixSrgb(black, white, 0)).toEqual(black);
		expect(mixSrgb(black, white, 1)).toEqual(white);

		const red = parseHexColor('#ff0000');
		const quarterRed = mixSrgb(black, red, 0.25);
		expect(Math.abs(quarterRed.r - 64)).toBeLessThanOrEqual(1);
		expect(quarterRed.g).toBe(0);
		expect(quarterRed.b).toBe(0);
	});

	it('validates all four ColorRef forms and rejects invalid inputs', () => {
		expect(validateColorRef('#f5c2e7')).toBe('#f5c2e7');
		expect(validateColorRef('subtext0')).toBe('subtext0');
		expect(validateColorRef('$accent')).toBe('$accent');
		expect(validateColorRef({ mix: ['base', '$accent', 0.3] })).toEqual({
			mix: ['base', '$accent', 0.3]
		});

		// Nested mix forbidden
		expect(() =>
			validateColorRef({ mix: [{ mix: ['base', 'text', 0.5] }, 'base', 0.5] })
		).toThrow(ThemeResolutionError);

		// Factor out of range
		expect(() => validateColorRef({ mix: ['#000000', '#ffffff', 1.5] })).toThrow(
			ThemeResolutionError
		);

		// Invalid hex length
		expect(() => validateColorRef('#fff')).toThrow(ThemeResolutionError);

		// Extra keys in mix object
		expect(() => validateColorRef({ mix: ['#000000', '#ffffff', 0.5], extra: true })).toThrow(
			ThemeResolutionError
		);
	});

	it('throws clear errors on unknown palette name, nested mix palette, and unknown accent', () => {
		const mocha = getPackById('catppuccin-mocha')!;

		const badRole: ThemePack = {
			...mocha,
			roles: { ...mocha.roles, background: 'does_not_exist' }
		};
		expect(() => resolveThemePack(badRole)).toThrow(/does_not_exist.*background/);

		const badMix: ThemePack = {
			...mocha,
			roles: { ...mocha.roles, primary_container: { mix: ['ghost_color', '$accent', 0.3] } }
		};
		expect(() => resolveThemePack(badMix)).toThrow(/ghost_color/);

		expect(() => resolveThemePack(mocha, 'chartreuse')).toThrow(/chartreuse/);
	});
});
