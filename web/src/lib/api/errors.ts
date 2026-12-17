import { hasKey, t } from '$lib/i18n';

export class ApiError extends Error {
	readonly code: string;
	readonly status: number;
	readonly serverMessage: string;

	constructor(code: string, status: number, serverMessage = '') {
		super(`HTTP ${status} (${code}): ${serverMessage}`);
		this.name = 'ApiError';
		this.code = code;
		this.status = status;
		this.serverMessage = serverMessage;
	}
}

export class NetworkError extends Error {
	constructor(message = 'Network request failed') {
		super(message);
		this.name = 'NetworkError';
	}
}

export class PhotoTooLargeError extends Error {
	constructor() {
		super('Photo exceeds maximum blob size');
		this.name = 'PhotoTooLargeError';
	}
}

/**
 * Extracts a hipuppy-wasm core error prefix such as `"unlock: couldn't unlock that"` -> `"unlock"`.
 */
export function extractCoreErrorCode(message: string): string | null {
	const match = /^([a-z_]+):/.exec(message.trim());
	return match ? match[1] : null;
}

export function errorKeyForCode(code: string): string {
	const candidate = `error.${code}`;
	return hasKey(candidate) ? candidate : 'error.generic';
}

export function errorKeyForError(err: unknown): string {
	if (err instanceof PhotoTooLargeError) {
		return 'error.photo_too_large';
	}
	if (err instanceof ApiError) {
		return errorKeyForCode(err.code);
	}
	if (err instanceof NetworkError) {
		return 'error.network';
	}
	if (err instanceof TypeError) {
		// fetch() throws TypeError on network failures
		return 'error.network';
	}
	if (err instanceof Error) {
		const coreCode = extractCoreErrorCode(err.message);
		if (coreCode) {
			return errorKeyForCode(coreCode);
		}
	}
	if (typeof err === 'string') {
		const coreCode = extractCoreErrorCode(err);
		if (coreCode) {
			return errorKeyForCode(coreCode);
		}
	}
	return 'error.generic';
}

export function formatError(err: unknown): string {
	return t(errorKeyForError(err));
}
