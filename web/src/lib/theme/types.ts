export const THEME_ROLE_KEYS = [
	// Surfaces & neutrals (17)
	'background',
	'on_background',
	'surface',
	'surface_dim',
	'surface_bright',
	'surface_container_lowest',
	'surface_container_low',
	'surface_container',
	'surface_container_high',
	'surface_container_highest',
	'on_surface',
	'on_surface_variant',
	'outline',
	'outline_variant',
	'inverse_surface',
	'inverse_on_surface',
	'inverse_primary',

	// Accents & containers (12)
	'primary',
	'on_primary',
	'primary_container',
	'on_primary_container',
	'secondary',
	'on_secondary',
	'secondary_container',
	'on_secondary_container',
	'tertiary',
	'on_tertiary',
	'tertiary_container',
	'on_tertiary_container',

	// Status, rewards & effects (11)
	'error',
	'on_error',
	'error_container',
	'on_error_container',
	'success',
	'on_success',
	'warning',
	'on_warning',
	'points',
	'scrim',
	'shadow'
] as const;

export type ThemeRoleKey = (typeof THEME_ROLE_KEYS)[number];

export type ColorStringRef = string;

export interface ColorMixRef {
	mix: [ColorStringRef, ColorStringRef, number];
}

export type ColorRef = ColorStringRef | ColorMixRef;

export type ThemeRoles = Record<ThemeRoleKey, ColorRef>;

export interface ThemePack {
	$schema?: string;
	format: number;
	id: string;
	name: string;
	author: string;
	license: string;
	homepage?: string;
	version: string;
	dark: boolean;
	palette: Record<string, string>;
	accents: string[];
	default_accent: string;
	roles: ThemeRoles;
}

export type ResolvedThemeColors = Record<ThemeRoleKey, string>;

export interface ThemeSelection {
	/** null means follow prefers-color-scheme (catppuccin-latte / catppuccin-mocha). */
	packId: string | null;
	accent: string;
}
