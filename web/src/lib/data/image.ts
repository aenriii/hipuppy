import { PhotoTooLargeError } from '$lib/api/errors';

/** Matches crates/crypto/src/blob.rs BUCKETS. */
export const BLOB_BUCKETS = [
	64 * 1024,
	256 * 1024,
	1024 * 1024,
	4 * 1024 * 1024,
	10 * 1024 * 1024
] as const;

/** XChaCha20-Poly1305 overhead (24-byte nonce + 16-byte tag = 40) + 8-byte length header. */
export const BLOB_AEAD_OVERHEAD = 40;
export const BLOB_HEADER_BYTES = 8;
export const BLOB_MAX_PLAINTEXT =
	BLOB_BUCKETS[BLOB_BUCKETS.length - 1] - BLOB_AEAD_OVERHEAD - BLOB_HEADER_BYTES;

export const MAX_PHOTO_DIMENSION = 2048;
export const DEFAULT_JPEG_QUALITY = 0.85;

/**
 * Returns the padded ciphertext bucket size for a given plaintext byte length,
 * or null if the plaintext exceeds the maximum bucket capacity.
 */
export function bucketForPlaintext(plaintextLen: number): number | null {
	if (!Number.isInteger(plaintextLen) || plaintextLen < 0) return null;
	const needed = plaintextLen + BLOB_HEADER_BYTES + BLOB_AEAD_OVERHEAD;
	for (const bucket of BLOB_BUCKETS) {
		if (needed <= bucket) return bucket;
	}
	return null;
}

export function isValidBucketSize(byteLen: number): boolean {
	return (BLOB_BUCKETS as readonly number[]).includes(byteLen);
}

/**
 * Pure dimension calculation keeping aspect ratio with longest edge <= maxEdge.
 */
export function computeScaledDimensions(
	width: number,
	height: number,
	maxEdge = MAX_PHOTO_DIMENSION
): { width: number; height: number } {
	const w = Math.max(1, Math.round(width));
	const h = Math.max(1, Math.round(height));
	const longest = Math.max(w, h);
	if (longest <= maxEdge) {
		return { width: w, height: h };
	}
	const ratio = maxEdge / longest;
	return {
		width: Math.max(1, Math.round(w * ratio)),
		height: Math.max(1, Math.round(h * ratio))
	};
}

/**
 * Pure JPEG metadata stripper matching Android's ImageSanitizer.stripJpegMetadata.
 * Removes APP1..APP15 (EXIF, GPS, XMP, ICC, IPTC) and COM (0xFE) segments while
 * preserving SOI, APP0 (JFIF), tables, frame headers, scan data, and EOI.
 */
export function stripJpegMetadata(bytes: Uint8Array): Uint8Array {
	if (bytes.length < 4 || bytes[0] !== 0xff || bytes[1] !== 0xd8) {
		return bytes;
	}
	const chunks: Uint8Array[] = [new Uint8Array([0xff, 0xd8])];
	let pos = 2;

	while (pos < bytes.length) {
		if (bytes[pos] !== 0xff) {
			chunks.push(bytes.subarray(pos));
			break;
		}
		while (pos < bytes.length && bytes[pos] === 0xff) {
			pos++;
		}
		if (pos >= bytes.length) break;
		const marker = bytes[pos++];

		if (marker === 0xd9) {
			chunks.push(new Uint8Array([0xff, 0xd9]));
			break;
		}
		if (marker === 0xda) {
			chunks.push(new Uint8Array([0xff, 0xda]));
			chunks.push(bytes.subarray(pos));
			break;
		}
		if ((marker >= 0xd0 && marker <= 0xd7) || marker === 0x01) {
			chunks.push(new Uint8Array([0xff, marker]));
			continue;
		}
		if (pos + 2 > bytes.length) break;
		const length = (bytes[pos] << 8) | bytes[pos + 1];
		if (length < 2 || pos + length > bytes.length) break;

		const isMetadata = (marker >= 0xe1 && marker <= 0xef) || marker === 0xfe;
		if (!isMetadata) {
			chunks.push(new Uint8Array([0xff, marker]));
			chunks.push(bytes.subarray(pos, pos + length));
		}
		pos += length;
	}

	const total = chunks.reduce((acc, c) => acc + c.length, 0);
	const out = new Uint8Array(total);
	let offset = 0;
	for (const c of chunks) {
		out.set(c, offset);
		offset += c.length;
	}
	return out;
}

/**
 * Browser-only: decodes an uploaded image File, draws onto a canvas scaled to
 * <= 2048px (stripping EXIF/location metadata), re-encodes to JPEG at q=0.85
 * (falling back to 0.72 and 0.58 if needed), strips any residual APP/COM segments,
 * and ensures length <= maxBytes.
 */
export async function prepareProofPhoto(file: Blob, maxBytes: number): Promise<Uint8Array> {
	const bitmap = await loadImageForCanvas(file);
	try {
		const { width, height } = computeScaledDimensions(bitmap.width, bitmap.height, MAX_PHOTO_DIMENSION);
		const canvas = document.createElement('canvas');
		canvas.width = width;
		canvas.height = height;
		const ctx = canvas.getContext('2d');
		if (!ctx) {
			throw new Error('Could not obtain 2D canvas context');
		}
		ctx.drawImage(bitmap.source, 0, 0, width, height);

		for (const quality of [DEFAULT_JPEG_QUALITY, 0.72, 0.58]) {
			const blob = await new Promise<Blob | null>((resolve) =>
				canvas.toBlob((b) => resolve(b), 'image/jpeg', quality)
			);
			if (!blob) continue;
			const raw = new Uint8Array(await blob.arrayBuffer());
			const clean = stripJpegMetadata(raw);
			if (clean.byteLength <= maxBytes) {
				return clean;
			}
		}
		throw new PhotoTooLargeError();
	} finally {
		bitmap.cleanup();
	}
}

async function loadImageForCanvas(
	file: Blob
): Promise<{ source: CanvasImageSource; width: number; height: number; cleanup: () => void }> {
	if (typeof createImageBitmap === 'function') {
		const bmp = await createImageBitmap(file);
		return {
			source: bmp,
			width: bmp.width,
			height: bmp.height,
			cleanup: () => bmp.close()
		};
	}
	const url = URL.createObjectURL(file);
	try {
		const img = await new Promise<HTMLImageElement>((resolve, reject) => {
			const el = new Image();
			el.onload = () => resolve(el);
			el.onerror = () => reject(new Error('Could not decode image'));
			el.src = url;
		});
		return {
			source: img,
			width: img.naturalWidth,
			height: img.naturalHeight,
			cleanup: () => URL.revokeObjectURL(url)
		};
	} catch (err) {
		URL.revokeObjectURL(url);
		throw err;
	}
}
