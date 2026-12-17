import { prfSalt } from '$lib/core';

export interface PasskeyCeremonyResult {
	credentialJson: Record<string, unknown>;
	credentialIdB64: string;
	prfFirst: Uint8Array | null;
}

export function base64UrlEncode(bytes: Uint8Array | ArrayBuffer): string {
	const arr = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
	let binary = '';
	for (let i = 0; i < arr.length; i++) {
		binary += String.fromCharCode(arr[i]);
	}
	return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

export function base64UrlDecode(str: string): Uint8Array {
	const clean = str.replace(/-/g, '+').replace(/_/g, '/');
	const pad = (4 - (clean.length % 4)) % 4;
	const binary = atob(clean + '='.repeat(pad));
	const out = new Uint8Array(binary.length);
	for (let i = 0; i < binary.length; i++) {
		out[i] = binary.charCodeAt(i);
	}
	return out;
}

function toArrayBuffer(u8: Uint8Array): ArrayBuffer {
	const copy = new Uint8Array(u8.byteLength);
	copy.set(u8);
	return copy.buffer;
}

export function isWebAuthnSupported(): boolean {
	return (
		typeof window !== 'undefined' &&
		typeof navigator !== 'undefined' &&
		Boolean(navigator.credentials) &&
		typeof PublicKeyCredential !== 'undefined'
	);
}

interface RawDescriptor {
	id: string;
	type: PublicKeyCredentialType;
	transports?: AuthenticatorTransport[];
}

function extractPrfFirst(cred: PublicKeyCredential): Uint8Array | null {
	try {
		const ext = cred.getClientExtensionResults() as {
			prf?: { results?: { first?: ArrayBuffer | Uint8Array } };
		};
		const first = ext?.prf?.results?.first;
		if (!first) return null;
		return first instanceof Uint8Array ? new Uint8Array(first) : new Uint8Array(first);
	} catch {
		return null;
	}
}

/**
 * Runs `navigator.credentials.create` using webauthn-rs CreationChallengeResponse options,
 * requesting the PRF extension with `eval.first = prfSalt()`.
 */
export async function createPasskeyWithPrf(
	serverOptions: Record<string, unknown>
): Promise<PasskeyCeremonyResult> {
	if (!isWebAuthnSupported()) {
		throw new Error('passkey_failed: WebAuthn is not available in this browser');
	}
	const pkRaw = (serverOptions.publicKey ?? serverOptions) as Record<string, unknown>;
	const userRaw = pkRaw.user as Record<string, unknown>;
	const excludeRaw = (pkRaw.excludeCredentials as RawDescriptor[] | undefined) ?? [];

	const salt = toArrayBuffer(prfSalt());
	const publicKey: PublicKeyCredentialCreationOptions = {
		...(pkRaw as unknown as PublicKeyCredentialCreationOptions),
		challenge: toArrayBuffer(base64UrlDecode(String(pkRaw.challenge))),
		user: {
			...(userRaw as unknown as PublicKeyCredentialUserEntity),
			id: toArrayBuffer(base64UrlDecode(String(userRaw.id)))
		},
		excludeCredentials: excludeRaw.map((d) => ({
			...d,
			id: toArrayBuffer(base64UrlDecode(d.id))
		})),
		extensions: {
			...((pkRaw.extensions as Record<string, unknown> | undefined) ?? {}),
			prf: { eval: { first: salt } }
		} as AuthenticationExtensionsClientInputs
	};

	const cred = (await navigator.credentials.create({ publicKey })) as PublicKeyCredential | null;
	if (!cred) {
		throw new Error('passkey_failed: Passkey creation was cancelled');
	}

	const resp = cred.response as AuthenticatorAttestationResponse;
	const transports = typeof resp.getTransports === 'function' ? resp.getTransports() : undefined;
	const credentialJson: Record<string, unknown> = {
		id: cred.id,
		rawId: base64UrlEncode(cred.rawId),
		type: cred.type,
		response: {
			attestationObject: base64UrlEncode(resp.attestationObject),
			clientDataJSON: base64UrlEncode(resp.clientDataJSON),
			...(transports ? { transports } : {})
		},
		extensions: {}
	};

	return {
		credentialJson,
		credentialIdB64: cred.id || base64UrlEncode(cred.rawId),
		prfFirst: extractPrfFirst(cred)
	};
}

/**
 * Runs `navigator.credentials.get` using webauthn-rs RequestChallengeResponse options,
 * requesting the PRF extension with `eval.first = prfSalt()`.
 */
export async function getPasskeyWithPrf(
	serverOptions: Record<string, unknown>
): Promise<PasskeyCeremonyResult> {
	if (!isWebAuthnSupported()) {
		throw new Error('passkey_failed: WebAuthn is not available in this browser');
	}
	const pkRaw = (serverOptions.publicKey ?? serverOptions) as Record<string, unknown>;
	const allowRaw = (pkRaw.allowCredentials as RawDescriptor[] | undefined) ?? [];

	const salt = toArrayBuffer(prfSalt());
	const publicKey: PublicKeyCredentialRequestOptions = {
		...(pkRaw as unknown as PublicKeyCredentialRequestOptions),
		challenge: toArrayBuffer(base64UrlDecode(String(pkRaw.challenge))),
		allowCredentials: allowRaw.map((d) => ({
			...d,
			id: toArrayBuffer(base64UrlDecode(d.id))
		})),
		extensions: {
			...((pkRaw.extensions as Record<string, unknown> | undefined) ?? {}),
			prf: { eval: { first: salt } }
		} as AuthenticationExtensionsClientInputs
	};

	const cred = (await navigator.credentials.get({ publicKey })) as PublicKeyCredential | null;
	if (!cred) {
		throw new Error('passkey_failed: Passkey sign-in was cancelled');
	}

	const resp = cred.response as AuthenticatorAssertionResponse;
	const credentialJson: Record<string, unknown> = {
		id: cred.id,
		rawId: base64UrlEncode(cred.rawId),
		type: cred.type,
		response: {
			authenticatorData: base64UrlEncode(resp.authenticatorData),
			clientDataJSON: base64UrlEncode(resp.clientDataJSON),
			signature: base64UrlEncode(resp.signature),
			userHandle: resp.userHandle ? base64UrlEncode(resp.userHandle) : null
		},
		extensions: {}
	};

	return {
		credentialJson,
		credentialIdB64: cred.id || base64UrlEncode(cred.rawId),
		prfFirst: extractPrfFirst(cred)
	};
}
