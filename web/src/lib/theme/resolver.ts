import {
	THEME_ROLE_KEYS,
	type ColorMixRef,
	type ColorRef,
	type ResolvedThemeColors,
	type ThemePack,
	type ThemeRoleKey
} from './types';

export const HEX_REGEX = /^#[0-9a-fA-F]{6}$/;
export const PALETTE_NAME_REGEX = /^[a-z][a-z0-9_]{0,31}$/;
export const ACCENT_TOKEN = '$accent';

export class ThemeResolutionError extends Error {
	constructor(message: string) {
		super(message);
		this.name = 'ThemeResolutionError';
	}
}

export interface RgbColor {
	r: number;
	g: number;
	b: number;
}

export function parseHexColor(hex: string, context = 'color'): RgbColor {
	if (typeof hex !== 'string' || !HEX_REGEX.test(hex)) {
		throw new ThemeResolutionError(`Invalid hex color '${String(hex)}' in ${context} (expected #rrggbb)`);
	}
	return {
		r: Number.parseInt(hex.slice(1, 3), 16),
		g: Number.parseInt(hex.slice(3, 5), 16),
		b: Number.parseInt(hex.slice(5, 7), 16)
	};
}

export function rgbToHex(color: RgbColor): string {
	const toByte = (n: number) => Math.max(0, Math.min(255, Math.round(n))).toString(16).padStart(2, '0');
	return `#${toByte(color.r)}${toByte(color.g)}${toByte(color.b)}`;
}

/**
 * Linearly interpolates `a` toward `b` in sRGB channel space, where `t` in [0, 1]
 * is the weight of `b` (0 = all `a`, 1 = all `b`). Matches Android ThemeResolver.mixSrgb.
 */
export function mixSrgb(a: RgbColor, b: RgbColor, t: number): RgbColor {
	if (typeof t !== 'number' || Number.isNaN(t) || t < 0 || t > 1) {
		throw new ThemeResolutionError(`Mix factor t must be in [0, 1], got ${String(t)}`);
	}
	const clamp = (v: number) => Math.max(0, Math.min(255, Math.round(v)));
	return {
		r: clamp(a.r * (1 - t) + b.r * t),
		g: clamp(a.g * (1 - t) + b.g * t),
		b: clamp(a.b * (1 - t) + b.b * t)
	};
}

function validateStringRef(raw: unknown, context: string): string {
	if (typeof raw !== 'string') {
		throw new ThemeResolutionError(`Expected string color reference in ${context}`);
	}
	if (raw === ACCENT_TOKEN) return raw;
	if (raw.startsWith('#')) {
		if (!HEX_REGEX.test(raw)) {
			throw new ThemeResolutionError(`Invalid hex color reference '${raw}' in ${context} (expected #rrggbb)`);
		}
		return raw;
	}
	if (PALETTE_NAME_REGEX.test(raw)) {
		return raw;
	}
	throw new ThemeResolutionError(
		`Invalid color reference '${raw}' in ${context}: expected #rrggbb, palette name, or '${ACCENT_TOKEN}'`
	);
}

export function validateColorRef(ref: unknown, context = 'role'): ColorRef {
	if (typeof ref === 'string') {
		return validateStringRef(ref, context);
	}
	if (ref !== null && typeof ref === 'object' && !Array.isArray(ref)) {
		const keys = Object.keys(ref as Record<string, unknown>);
		if (keys.length !== 1 || keys[0] !== 'mix') {
			throw new ThemeResolutionError(
				`Mix ColorRef object in ${context} must contain only the 'mix' key, got: ${keys.join(', ')}`
			);
		}
		const mixVal = (ref as { mix: unknown }).mix;
		if (!Array.isArray(mixVal) || mixVal.length !== 3) {
			throw new ThemeResolutionError(`'mix' in ${context} must be a 3-element array [refA, refB, t]`);
		}
		const [a, b, t] = mixVal;
		if (typeof a !== 'string' || typeof b !== 'string') {
			throw new ThemeResolutionError(`Nested mixes are not allowed in ${context}`);
		}
		const refA = validateStringRef(a, `${context}.mix[0]`);
		const refB = validateStringRef(b, `${context}.mix[1]`);
		if (typeof t !== 'number' || Number.isNaN(t) || t < 0 || t > 1) {
			throw new ThemeResolutionError(`mix[2] in ${context} must be a number in [0, 1], got ${String(t)}`);
		}
		return { mix: [refA, refB, t] };
	}
	throw new ThemeResolutionError(`Unexpected ColorRef value in ${context}`);
}

function resolveStringRef(
	raw: string,
	roleName: string,
	packId: string,
	palette: Record<string, RgbColor>,
	accentColor: RgbColor
): RgbColor {
	validateStringRef(raw, `role '${roleName}' in pack '${packId}'`);
	if (raw === ACCENT_TOKEN) return accentColor;
	if (raw.startsWith('#')) {
		return parseHexColor(raw, `role '${roleName}' in pack '${packId}'`);
	}
	const color = palette[raw];
	if (!color) {
		throw new ThemeResolutionError(
			`Unknown palette color '${raw}' referenced by role '${roleName}' in pack '${packId}'`
		);
	}
	return color;
}

function resolveRef(
	ref: ColorRef,
	roleName: string,
	packId: string,
	palette: Record<string, RgbColor>,
	accentColor: RgbColor
): RgbColor {
	const validated = validateColorRef(ref, `role '${roleName}' in pack '${packId}'`);
	if (typeof validated === 'string') {
		return resolveStringRef(validated, roleName, packId, palette, accentColor);
	}
	const [refA, refB, t] = (validated as ColorMixRef).mix;
	const a = resolveStringRef(refA, roleName, packId, palette, accentColor);
	const b = resolveStringRef(refB, roleName, packId, palette, accentColor);
	return mixSrgb(a, b, t);
}

/**
 * Resolves all 40 semantic roles of a v1 themepack into `#rrggbb` hex strings.
 */
export function resolveThemePack(pack: ThemePack, accent: string = pack.default_accent): ResolvedThemeColors {
	if (pack.format !== 1) {
		throw new ThemeResolutionError(
			`Unsupported themepack format ${pack.format} in pack '${pack.id}' (expected 1)`
		);
	}
	if (!pack.accents.includes(accent)) {
		throw new ThemeResolutionError(
			`Unknown accent '${accent}' for pack '${pack.id}'. Available accents: ${pack.accents.join(', ')}`
		);
	}

	const parsedPalette: Record<string, RgbColor> = {};
	for (const [name, hex] of Object.entries(pack.palette)) {
		parsedPalette[name] = parseHexColor(hex, `palette['${name}'] in pack '${pack.id}'`);
	}

	const accentColor = parsedPalette[accent];
	if (!accentColor) {
		throw new ThemeResolutionError(
			`Accent '${accent}' is listed in accents but missing from palette of pack '${pack.id}'`
		);
	}

	const out = {} as ResolvedThemeColors;
	for (const roleKey of THEME_ROLE_KEYS) {
		const ref = pack.roles[roleKey];
		if (ref === undefined) {
			throw new ThemeResolutionError(`Missing required role '${roleKey}' in pack '${pack.id}'`);
		}
		out[roleKey] = rgbToHex(resolveRef(ref, roleKey, pack.id, parsedPalette, accentColor));
	}
	return out;
}

/**
 * Converts snake_case role names to CSS custom properties: e.g. `on_primary` -> `--on-primary`.
 */
export function roleToCssVar(role: ThemeRoleKey): string {
	return `--${role.replaceAll('_', '-')}`;
}

export function resolvedThemeToCssVars(resolved: ResolvedThemeColors): Record<string, string> {
	const vars: Record<string, string> = {};
	for (const role of THEME_ROLE_KEYS) {
		vars[roleToCssVar(role)] = resolved[role];
	}
	return vars;
}
