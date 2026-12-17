import type { CredentialStore, StoredSessionMeta, TokenPair } from './types';

const DB_NAME = 'hipuppy_vault_v1';
const DB_VERSION = 1;
const STORE_KEYS = 'keys';
const STORE_RECORDS = 'records';
const WRAPPING_KEY_ID = 'device_aes_gcm';

interface EncryptedRecord {
	iv: Uint8Array;
	ct: ArrayBuffer;
}

const encoder = new TextEncoder();
const decoder = new TextDecoder();

function reqToPromise<T>(req: IDBRequest<T>): Promise<T> {
	return new Promise<T>((resolve, reject) => {
		req.onsuccess = () => resolve(req.result);
		req.onerror = () => reject(req.error ?? new Error('IndexedDB request failed'));
	});
}

function txDone(tx: IDBTransaction): Promise<void> {
	return new Promise<void>((resolve, reject) => {
		tx.oncomplete = () => resolve();
		tx.onerror = () => reject(tx.error ?? new Error('IndexedDB transaction failed'));
		tx.onabort = () => reject(tx.error ?? new Error('IndexedDB transaction aborted'));
	});
}

/**
 * Browser secret storage backed by IndexedDB + a non-extractable WebCrypto AES-GCM
 * CryptoKey stored as an opaque CryptoKey object in IndexedDB. Encrypts tokens,
 * session metadata, account root key, and cached context keys at rest.
 */
export class IndexedDbCredentialStore implements CredentialStore {
	private dbPromise: Promise<IDBDatabase> | null = null;
	private keyPromise: Promise<CryptoKey> | null = null;

	private openDb(): Promise<IDBDatabase> {
		if (!this.dbPromise) {
			this.dbPromise = new Promise<IDBDatabase>((resolve, reject) => {
				const req = indexedDB.open(DB_NAME, DB_VERSION);
				req.onupgradeneeded = () => {
					const db = req.result;
					if (!db.objectStoreNames.contains(STORE_KEYS)) {
						db.createObjectStore(STORE_KEYS);
					}
					if (!db.objectStoreNames.contains(STORE_RECORDS)) {
						db.createObjectStore(STORE_RECORDS);
					}
				};
				req.onsuccess = () => resolve(req.result);
				req.onerror = () => reject(req.error ?? new Error('Failed to open IndexedDB'));
			});
		}
		return this.dbPromise;
	}

	private async getOrCreateKey(): Promise<CryptoKey> {
		if (!this.keyPromise) {
			this.keyPromise = (async () => {
				const db = await this.openDb();
				const tx = db.transaction(STORE_KEYS, 'readonly');
				const existing = await reqToPromise<CryptoKey | undefined>(
					tx.objectStore(STORE_KEYS).get(WRAPPING_KEY_ID)
				);
				if (existing) return existing;

				const fresh = await crypto.subtle.generateKey(
					{ name: 'AES-GCM', length: 256 },
					false, // non-extractable
					['encrypt', 'decrypt']
				);
				const writeTx = db.transaction(STORE_KEYS, 'readwrite');
				writeTx.objectStore(STORE_KEYS).put(fresh, WRAPPING_KEY_ID);
				await txDone(writeTx);
				return fresh;
			})().catch((err) => {
				this.keyPromise = null;
				throw err;
			});
		}
		return this.keyPromise;
	}

	private async putEncrypted(recordKey: string, plaintext: Uint8Array): Promise<void> {
		const [db, key] = await Promise.all([this.openDb(), this.getOrCreateKey()]);
		const iv = crypto.getRandomValues(new Uint8Array(12));
		const ptBuf = new Uint8Array(plaintext).buffer;
		const ct = await crypto.subtle.encrypt(
			{ name: 'AES-GCM', iv, additionalData: encoder.encode(recordKey) },
			key,
			ptBuf
		);
		const record: EncryptedRecord = { iv, ct };
		const tx = db.transaction(STORE_RECORDS, 'readwrite');
		tx.objectStore(STORE_RECORDS).put(record, recordKey);
		await txDone(tx);
	}

	private async getDecrypted(recordKey: string): Promise<Uint8Array | null> {
		const [db, key] = await Promise.all([this.openDb(), this.getOrCreateKey()]);
		const tx = db.transaction(STORE_RECORDS, 'readonly');
		const record = await reqToPromise<EncryptedRecord | undefined>(
			tx.objectStore(STORE_RECORDS).get(recordKey)
		);
		if (!record) return null;
		try {
			const ivCopy = new Uint8Array(record.iv);
			const plain = await crypto.subtle.decrypt(
				{ name: 'AES-GCM', iv: ivCopy, additionalData: encoder.encode(recordKey) },
				key,
				record.ct
			);
			return new Uint8Array(plain);
		} catch {
			return null;
		}
	}

	private async deleteRecord(recordKey: string): Promise<void> {
		const db = await this.openDb();
		const tx = db.transaction(STORE_RECORDS, 'readwrite');
		tx.objectStore(STORE_RECORDS).delete(recordKey);
		await txDone(tx);
	}

	async getTokens(): Promise<TokenPair | null> {
		const bytes = await this.getDecrypted('tokens');
		if (!bytes) return null;
		try {
			return JSON.parse(decoder.decode(bytes)) as TokenPair;
		} catch {
			return null;
		}
	}

	async saveTokens(tokens: TokenPair): Promise<void> {
		await this.putEncrypted('tokens', encoder.encode(JSON.stringify(tokens)));
	}

	async getSessionMeta(): Promise<StoredSessionMeta | null> {
		const bytes = await this.getDecrypted('session_meta');
		if (!bytes) return null;
		try {
			return JSON.parse(decoder.decode(bytes)) as StoredSessionMeta;
		} catch {
			return null;
		}
	}

	async saveSessionMeta(meta: StoredSessionMeta): Promise<void> {
		await this.putEncrypted('session_meta', encoder.encode(JSON.stringify(meta)));
	}

	async getRootKey(): Promise<Uint8Array | null> {
		return this.getDecrypted('root_key');
	}

	async saveRootKey(rootKey: Uint8Array): Promise<void> {
		await this.putEncrypted('root_key', rootKey);
	}

	async getContextKey(contextId: string): Promise<Uint8Array | null> {
		return this.getDecrypted(`ctx:${contextId}`);
	}

	async saveContextKey(contextId: string, keyBytes: Uint8Array): Promise<void> {
		await this.putEncrypted(`ctx:${contextId}`, keyBytes);
	}

	async removeContextKey(contextId: string): Promise<void> {
		await this.deleteRecord(`ctx:${contextId}`);
	}

	async wipe(): Promise<void> {
		this.keyPromise = null;
		const db = await this.openDb();
		const tx = db.transaction([STORE_RECORDS, STORE_KEYS], 'readwrite');
		tx.objectStore(STORE_RECORDS).clear();
		tx.objectStore(STORE_KEYS).clear();
		await txDone(tx);
	}
}
