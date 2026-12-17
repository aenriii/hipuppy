import {
	BUNDLED_PACKS,
	DEFAULT_ACCENT,
	pickEffectivePack
} from './packs';
import { resolvedThemeToCssVars, resolveThemePack } from './resolver';
import type { ResolvedThemeColors, ThemePack, ThemeSelection } from './types';

const STORAGE_KEY = 'hipuppy_theme_v1';

function readStoredSelection(): ThemeSelection {
	if (typeof window === 'undefined' || !window.localStorage) {
		return { packId: null, accent: DEFAULT_ACCENT };
	}
	try {
		const raw = window.localStorage.getItem(STORAGE_KEY);
		if (!raw) return { packId: null, accent: DEFAULT_ACCENT };
		const parsed = JSON.parse(raw) as Partial<ThemeSelection>;
		return {
			packId: typeof parsed.packId === 'string' ? parsed.packId : null,
			accent: typeof parsed.accent === 'string' ? parsed.accent : DEFAULT_ACCENT
		};
	} catch {
		return { packId: null, accent: DEFAULT_ACCENT };
	}
}

function writeStoredSelection(sel: ThemeSelection): void {
	if (typeof window === 'undefined' || !window.localStorage) return;
	try {
		window.localStorage.setItem(STORAGE_KEY, JSON.stringify(sel));
	} catch {
		// Ignore quota / privacy mode errors
	}
}

class ThemeStore {
	selection = $state<ThemeSelection>({ packId: null, accent: DEFAULT_ACCENT });
	prefersDark = $state<boolean>(false);
	private initialized = false;

	get packs(): ThemePack[] {
		return BUNDLED_PACKS;
	}

	get activePack(): ThemePack {
		return pickEffectivePack(this.selection.packId, this.prefersDark);
	}

	get activeAccent(): string {
		const pack = this.activePack;
		return pack.accents.includes(this.selection.accent)
			? this.selection.accent
			: pack.default_accent;
	}

	get colors(): ResolvedThemeColors {
		return resolveThemePack(this.activePack, this.activeAccent);
	}

	init(): void {
		if (this.initialized || typeof window === 'undefined') return;
		this.initialized = true;
		this.selection = readStoredSelection();

		const mq = window.matchMedia?.('(prefers-color-scheme: dark)');
		if (mq) {
			this.prefersDark = mq.matches;
			const onChange = (e: MediaQueryListEvent) => {
				this.prefersDark = e.matches;
				this.applyToDom();
			};
			mq.addEventListener?.('change', onChange);
		}
		this.applyToDom();
	}

	setPack(packId: string | null): void {
		this.selection = { ...this.selection, packId };
		writeStoredSelection(this.selection);
		this.applyToDom();
	}

	setAccent(accent: string): void {
		this.selection = { ...this.selection, accent };
		writeStoredSelection(this.selection);
		this.applyToDom();
	}

	applyToDom(): void {
		if (typeof document === 'undefined') return;
		const pack = this.activePack;
		const resolved = this.colors;
		const vars = resolvedThemeToCssVars(resolved);
		const root = document.documentElement;
		for (const [k, v] of Object.entries(vars)) {
			root.style.setProperty(k, v);
		}
		root.dataset.theme = pack.id;
		root.dataset.dark = pack.dark ? 'true' : 'false';
		root.style.colorScheme = pack.dark ? 'dark' : 'light';
	}
}

export const themeStore = new ThemeStore();
