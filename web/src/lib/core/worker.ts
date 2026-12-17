/// <reference lib="webworker" />
import init, {
	PasswordLogin,
	PasswordRegistration,
	solvePow
} from './generated/hipuppy_wasm.js';

type WorkerRequest =
	| { id: number; op: 'solvePow'; challenge: string }
	| { id: number; op: 'passwordRegStart'; password: string }
	| { id: number; op: 'passwordRegFinish'; handleId: number; response: string }
	| { id: number; op: 'passwordRegDrop'; handleId: number }
	| { id: number; op: 'passwordLoginStart'; password: string }
	| { id: number; op: 'passwordLoginFinish'; handleId: number; response: string }
	| { id: number; op: 'passwordLoginDrop'; handleId: number };

type WorkerResponse =
	| { id: number; ok: true; result: unknown }
	| { id: number; ok: false; error: string };

let ready: Promise<void> | null = null;
let nextHandle = 1;
const regHandles = new Map<number, PasswordRegistration>();
const loginHandles = new Map<number, PasswordLogin>();

function ensureInit(): Promise<void> {
	if (!ready) {
		ready = init().then(() => undefined);
	}
	return ready;
}

self.onmessage = async (event: MessageEvent<WorkerRequest>) => {
	const msg = event.data;
	try {
		await ensureInit();
		switch (msg.op) {
			case 'solvePow': {
				const nonce = solvePow(msg.challenge);
				const res: WorkerResponse = { id: msg.id, ok: true, result: nonce };
				self.postMessage(res);
				break;
			}
			case 'passwordRegStart': {
				const reg = PasswordRegistration.start(msg.password);
				const handleId = nextHandle++;
				regHandles.set(handleId, reg);
				const res: WorkerResponse = {
					id: msg.id,
					ok: true,
					result: { handleId, request: reg.request() }
				};
				self.postMessage(res);
				break;
			}
			case 'passwordRegFinish': {
				const reg = regHandles.get(msg.handleId);
				regHandles.delete(msg.handleId);
				if (!reg) throw new Error('used: registration handle missing');
				try {
					const fin = reg.finish(msg.response);
					const exportKey = new Uint8Array(fin.exportKey);
					const message = fin.message;
					fin.free();
					const res: WorkerResponse = {
						id: msg.id,
						ok: true,
						result: { message, exportKey }
					};
					self.postMessage(res, [exportKey.buffer]);
				} finally {
					reg.free();
				}
				break;
			}
			case 'passwordRegDrop': {
				const reg = regHandles.get(msg.handleId);
				regHandles.delete(msg.handleId);
				reg?.free();
				const res: WorkerResponse = { id: msg.id, ok: true, result: null };
				self.postMessage(res);
				break;
			}
			case 'passwordLoginStart': {
				const login = PasswordLogin.start(msg.password);
				const handleId = nextHandle++;
				loginHandles.set(handleId, login);
				const res: WorkerResponse = {
					id: msg.id,
					ok: true,
					result: { handleId, request: login.request() }
				};
				self.postMessage(res);
				break;
			}
			case 'passwordLoginFinish': {
				const login = loginHandles.get(msg.handleId);
				loginHandles.delete(msg.handleId);
				if (!login) throw new Error('used: login handle missing');
				try {
					const fin = login.finish(msg.response);
					const exportKey = new Uint8Array(fin.exportKey);
					const message = fin.message;
					fin.free();
					const res: WorkerResponse = {
						id: msg.id,
						ok: true,
						result: { message, exportKey }
					};
					self.postMessage(res, [exportKey.buffer]);
				} finally {
					login.free();
				}
				break;
			}
			case 'passwordLoginDrop': {
				const login = loginHandles.get(msg.handleId);
				loginHandles.delete(msg.handleId);
				login?.free();
				const res: WorkerResponse = { id: msg.id, ok: true, result: null };
				self.postMessage(res);
				break;
			}
		}
	} catch (err) {
		const errorText = err instanceof Error ? err.message : String(err);
		const res: WorkerResponse = { id: msg.id, ok: false, error: errorText };
		self.postMessage(res);
	}
};
