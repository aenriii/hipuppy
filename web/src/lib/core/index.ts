import init, {
	initSync,
	Context,
	ModerationKey,
	NewContext,
	PasswordFinish,
	PasswordLogin,
	PasswordRegistration,
	RecoveryCode,
	SealedBlob,
	Vault,
	blobMaxBytes,
	blobOpen,
	blobSeal,
	newId,
	prfSalt,
	safetyNumber,
	sealBox,
	solvePow,
	verifyIdentity,
	type InitInput,
	type SyncInitInput
} from './generated/hipuppy_wasm.js';

export {
	Context,
	ModerationKey,
	NewContext,
	PasswordFinish,
	PasswordLogin,
	PasswordRegistration,
	RecoveryCode,
	SealedBlob,
	Vault,
	blobMaxBytes,
	blobOpen,
	blobSeal,
	newId,
	prfSalt,
	safetyNumber,
	sealBox,
	solvePow,
	verifyIdentity
};

let initPromise: Promise<void> | null = null;
let initialized = false;

export async function initCore(input?: InitInput): Promise<void> {
	if (initialized) return;
	if (!initPromise) {
		initPromise = (async () => {
			if (input !== undefined) {
				await init({ module_or_path: input });
			} else {
				await init();
			}
			initialized = true;
		})().catch((err) => {
			initPromise = null;
			throw err;
		});
	}
	await initPromise;
}

export function initCoreSync(wasmBytes: SyncInitInput): void {
	if (initialized) return;
	initSync({ module: wasmBytes });
	initialized = true;
}

export function isCoreInitialized(): boolean {
	return initialized;
}
