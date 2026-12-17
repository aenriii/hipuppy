function normalizeOrigin(raw: string): string {
	let trimmed = raw.trim().replace(/\/+$/, '');
	if (trimmed.endsWith('/v1')) {
		trimmed = trimmed.slice(0, -3);
	}
	return trimmed;
}

export function getApiOrigin(): string {
	const envBase = import.meta.env?.VITE_API_BASE as string | undefined;
	if (envBase && envBase.trim().length > 0) {
		return normalizeOrigin(envBase);
	}
	if (import.meta.env?.PROD) {
		return 'https://api.hipuppy.app';
	}
	return 'http://localhost:8787';
}

export function getV1BaseUrl(origin = getApiOrigin()): string {
	return `${normalizeOrigin(origin)}/v1`;
}

export function getAdminBaseUrl(origin = getApiOrigin()): string {
	return `${normalizeOrigin(origin)}/admin/api`;
}

export const SOURCE_REPO_URL = 'https://github.com/aenriii/hipuppy';
export const APP_VERSION = '0.1.0';
