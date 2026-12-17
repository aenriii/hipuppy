import { describe, expect, it } from 'vitest';
import {
	ApiError,
	NetworkError,
	PhotoTooLargeError,
	errorKeyForCode,
	errorKeyForError,
	extractCoreErrorCode,
	formatError
} from '$lib/api/errors';
import { t } from '$lib/i18n';

describe('API and core error mapping', () => {
	it('maps known API error codes to localized messages', () => {
		expect(errorKeyForCode('bad_totp')).toBe('error.bad_totp');
		expect(errorKeyForCode('stale')).toBe('error.stale');
		expect(errorKeyForCode('insufficient_points')).toBe('error.insufficient_points');
		expect(errorKeyForCode('last_login_method')).toBe('error.last_login_method');
		expect(formatError(new ApiError('bad_totp', 400))).toBe(t('error.bad_totp'));
	});

	it('falls back to error.generic for unknown API codes', () => {
		expect(errorKeyForCode('totally_unknown_code')).toBe('error.generic');
		expect(formatError(new ApiError('totally_unknown_code', 400))).toBe(t('error.generic'));
	});

	it('maps core wasm error message prefixes', () => {
		expect(extractCoreErrorCode("unlock: couldn't unlock that")).toBe('unlock');
		expect(extractCoreErrorCode('signature: signature check failed')).toBe('signature');
		expect(extractCoreErrorCode('plain error without prefix')).toBeNull();

		expect(errorKeyForError(new Error("unlock: couldn't unlock that"))).toBe('error.unlock');
		expect(errorKeyForError(new Error('signature: signature check failed'))).toBe(
			'error.signature'
		);
		expect(errorKeyForError(new Error('used: already used'))).toBe('error.generic');
	});

	it('maps network and photo size errors', () => {
		expect(errorKeyForError(new NetworkError())).toBe('error.network');
		expect(errorKeyForError(new TypeError('Failed to fetch'))).toBe('error.network');
		expect(errorKeyForError(new PhotoTooLargeError())).toBe('error.photo_too_large');
	});
});
