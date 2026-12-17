import enStrings from './en.json';

export type PluralEntry = {
	zero?: string;
	one?: string;
	two?: string;
	few?: string;
	many?: string;
	other: string;
};

export type MessageEntry = string | PluralEntry;
export type MessageDict = Record<string, MessageEntry>;

const messages: MessageDict = enStrings as MessageDict;
const pluralRules = new Intl.PluralRules('en');

export type TranslateArgs = Record<string, string | number | null | undefined>;

export function hasKey(key: string, dict: MessageDict = messages): boolean {
	return Object.prototype.hasOwnProperty.call(dict, key);
}

/**
 * Translates a message key with `{name}` substitution and CLDR plural selection.
 * For plural objects, `"zero"` means `count === 0` and takes precedence when present.
 */
export function translate(
	dict: MessageDict,
	key: string,
	args?: TranslateArgs
): string {
	const entry = dict[key];
	if (entry === undefined) {
		return key;
	}

	let template: string;
	if (typeof entry === 'string') {
		template = entry;
	} else {
		const rawCount = args?.count;
		const count = typeof rawCount === 'number' ? rawCount : Number(rawCount ?? 0);
		if (count === 0 && entry.zero !== undefined) {
			template = entry.zero;
		} else {
			const category = pluralRules.select(Math.abs(count));
			template = entry[category] ?? entry.other;
		}
	}

	if (!args) {
		return template;
	}

	return template.replace(/\{([a-zA-Z0-9_]+)\}/g, (match, name: string) => {
		const val = args[name];
		return val === undefined || val === null ? match : String(val);
	});
}

export function t(key: string, args?: TranslateArgs): string {
	return translate(messages, key, args);
}
