import { PasswordLogin, PasswordRegistration, solvePow as solvePowSync } from './index';

export interface PasswordStartHandle {
	handleId: number;
	request: string;
}

export interface PasswordFinishResult {
	message: string;
	exportKey: Uint8Array;
}

export interface SlowCryptoRunner {
	solvePow(challenge: string): Promise<number>;
	passwordRegStart(password: string): Promise<PasswordStartHandle>;
	passwordRegFinish(handleId: number, response: string): Promise<PasswordFinishResult>;
	passwordRegDrop(handleId: number): Promise<void>;
	passwordLoginStart(password: string): Promise<PasswordStartHandle>;
	passwordLoginFinish(handleId: number, response: string): Promise<PasswordFinishResult>;
	passwordLoginDrop(handleId: number): Promise<void>;
}

/**
 * Direct in-process fallback used in Node/Vitest where Web Workers are unavailable.
 */
class DirectSlowCryptoRunner implements SlowCryptoRunner {
	private nextId = 1;
	private regs = new Map<number, PasswordRegistration>();
	private logins = new Map<number, PasswordLogin>();

	async solvePow(challenge: string): Promise<number> {
		return solvePowSync(challenge);
	}

	async passwordRegStart(password: string): Promise<PasswordStartHandle> {
		const reg = PasswordRegistration.start(password);
		const handleId = this.nextId++;
		this.regs.set(handleId, reg);
		return { handleId, request: reg.request() };
	}

	async passwordRegFinish(handleId: number, response: string): Promise<PasswordFinishResult> {
		const reg = this.regs.get(handleId);
		this.regs.delete(handleId);
		if (!reg) throw new Error('used: registration handle missing');
		try {
			const fin = reg.finish(response);
			const result = { message: fin.message, exportKey: new Uint8Array(fin.exportKey) };
			fin.free();
			return result;
		} finally {
			reg.free();
		}
	}

	async passwordRegDrop(handleId: number): Promise<void> {
		const reg = this.regs.get(handleId);
		this.regs.delete(handleId);
		reg?.free();
	}

	async passwordLoginStart(password: string): Promise<PasswordStartHandle> {
		const login = PasswordLogin.start(password);
		const handleId = this.nextId++;
		this.logins.set(handleId, login);
		return { handleId, request: login.request() };
	}

	async passwordLoginFinish(handleId: number, response: string): Promise<PasswordFinishResult> {
		const login = this.logins.get(handleId);
		this.logins.delete(handleId);
		if (!login) throw new Error('used: login handle missing');
		try {
			const fin = login.finish(response);
			const result = { message: fin.message, exportKey: new Uint8Array(fin.exportKey) };
			fin.free();
			return result;
		} finally {
			login.free();
		}
	}

	async passwordLoginDrop(handleId: number): Promise<void> {
		const login = this.logins.get(handleId);
		this.logins.delete(handleId);
		login?.free();
	}
}

/**
 * Browser Web Worker runner so Argon2id (64 MiB) and PoW never block the main UI thread.
 */
class WorkerSlowCryptoRunner implements SlowCryptoRunner {
	private worker: Worker | null = null;
	private nextReqId = 1;
	private pending = new Map<
		number,
		{ resolve: (value: unknown) => void; reject: (err: Error) => void }
	>();

	private getWorker(): Worker {
		if (!this.worker) {
			const w = new Worker(new URL('./worker.ts', import.meta.url), { type: 'module' });
			w.onmessage = (ev: MessageEvent<{ id: number; ok: boolean; result?: unknown; error?: string }>) => {
				const msg = ev.data;
				const entry = this.pending.get(msg.id);
				if (!entry) return;
				this.pending.delete(msg.id);
				if (msg.ok) {
					entry.resolve(msg.result);
				} else {
					entry.reject(new Error(msg.error ?? 'generic: worker failed'));
				}
			};
			w.onerror = (ev) => {
				const err = new Error(ev.message || 'generic: crypto worker error');
				for (const entry of this.pending.values()) {
					entry.reject(err);
				}
				this.pending.clear();
				this.worker = null;
			};
			this.worker = w;
		}
		return this.worker;
	}

	private call<T>(payload: Record<string, unknown>): Promise<T> {
		const id = this.nextReqId++;
		return new Promise<T>((resolve, reject) => {
			this.pending.set(id, {
				resolve: resolve as (v: unknown) => void,
				reject
			});
			this.getWorker().postMessage({ ...payload, id });
		});
	}

	solvePow(challenge: string): Promise<number> {
		return this.call<number>({ op: 'solvePow', challenge });
	}

	passwordRegStart(password: string): Promise<PasswordStartHandle> {
		return this.call<PasswordStartHandle>({ op: 'passwordRegStart', password });
	}

	passwordRegFinish(handleId: number, response: string): Promise<PasswordFinishResult> {
		return this.call<PasswordFinishResult>({ op: 'passwordRegFinish', handleId, response });
	}

	passwordRegDrop(handleId: number): Promise<void> {
		return this.call<void>({ op: 'passwordRegDrop', handleId });
	}

	passwordLoginStart(password: string): Promise<PasswordStartHandle> {
		return this.call<PasswordStartHandle>({ op: 'passwordLoginStart', password });
	}

	passwordLoginFinish(handleId: number, response: string): Promise<PasswordFinishResult> {
		return this.call<PasswordFinishResult>({ op: 'passwordLoginFinish', handleId, response });
	}

	passwordLoginDrop(handleId: number): Promise<void> {
		return this.call<void>({ op: 'passwordLoginDrop', handleId });
	}
}

export function createSlowCryptoRunner(): SlowCryptoRunner {
	if (typeof Worker !== 'undefined') {
		return new WorkerSlowCryptoRunner();
	}
	return new DirectSlowCryptoRunner();
}
