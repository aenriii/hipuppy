import { describe, expect, it } from 'vitest';
import {
	BLOB_BUCKETS,
	BLOB_MAX_PLAINTEXT,
	bucketForPlaintext,
	computeScaledDimensions,
	isValidBucketSize,
	stripJpegMetadata
} from '$lib/data/image';

describe('image sizing, JPEG stripping, and blob buckets', () => {
	it('maps plaintext sizes into the expected padded buckets', () => {
		expect(bucketForPlaintext(0)).toBe(64 * 1024);
		expect(bucketForPlaintext(1024)).toBe(64 * 1024);
		expect(bucketForPlaintext(65_536)).toBe(256 * 1024);
		expect(bucketForPlaintext(300_000)).toBe(1024 * 1024);
		expect(bucketForPlaintext(3_000_000)).toBe(4 * 1024 * 1024);
		expect(bucketForPlaintext(BLOB_MAX_PLAINTEXT)).toBe(10 * 1024 * 1024);
		expect(bucketForPlaintext(BLOB_MAX_PLAINTEXT + 1)).toBeNull();
		expect(bucketForPlaintext(-1)).toBeNull();
	});

	it('recognizes valid bucket sizes only', () => {
		for (const b of BLOB_BUCKETS) {
			expect(isValidBucketSize(b)).toBe(true);
		}
		expect(isValidBucketSize(12345)).toBe(false);
	});

	it('scales dimensions down without upscaling', () => {
		expect(computeScaledDimensions(800, 600, 2048)).toEqual({ width: 800, height: 600 });
		expect(computeScaledDimensions(4096, 2048, 2048)).toEqual({ width: 2048, height: 1024 });
		expect(computeScaledDimensions(1000, 4000, 2048)).toEqual({ width: 512, height: 2048 });
	});

	it('strips APP1 (EXIF) and COM segments from a JPEG while keeping APP0 and scan data', () => {
		const jpegWithMeta = new Uint8Array([
			0xff, 0xd8, // SOI
			0xff, 0xe0, 0x00, 0x06, 0x4a, 0x46, 0x49, 0x46, // APP0 (keep)
			0xff, 0xe1, 0x00, 0x08, 0x45, 0x78, 0x69, 0x66, 0x00, 0x00, // APP1 EXIF (strip)
			0xff, 0xfe, 0x00, 0x05, 0x47, 0x50, 0x53, // COM (strip)
			0xff, 0xda, 0x00, 0x04, 0x11, 0x22, 0x33, 0x44, // SOS + entropy data (keep)
			0xff, 0xd9 // EOI
		]);

		const clean = stripJpegMetadata(jpegWithMeta);
		expect(Array.from(clean)).toEqual([
			0xff, 0xd8,
			0xff, 0xe0, 0x00, 0x06, 0x4a, 0x46, 0x49, 0x46,
			0xff, 0xda, 0x00, 0x04, 0x11, 0x22, 0x33, 0x44,
			0xff, 0xd9
		]);
	});
});
