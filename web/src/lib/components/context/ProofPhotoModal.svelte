<script lang="ts">
	import { formatError } from '$lib/api/errors';
	import type { BlobRef } from '$lib/api/types';
	import ErrorBanner from '$lib/components/ErrorBanner.svelte';
	import Modal from '$lib/components/Modal.svelte';
	import { app } from '$lib/data/appContext.svelte';
	import { t } from '$lib/i18n';
	import { onDestroy } from 'svelte';

	let {
		blobRef = null,
		onClose
	}: {
		blobRef: BlobRef | null;
		onClose: () => void;
	} = $props();

	let imageUrl = $state<string | null>(null);
	let loading = $state(false);
	let error = $state<string | null>(null);

	function cleanup() {
		if (imageUrl) {
			URL.revokeObjectURL(imageUrl);
			imageUrl = null;
		}
	}

	$effect(() => {
		const ref = blobRef;
		cleanup();
		error = null;
		if (!ref) return;

		let cancelled = false;
		loading = true;
		app.context
			.loadBlobImage(ref)
			.then((bytes) => {
				if (cancelled) return;
				const blob = new Blob([new Uint8Array(bytes)], { type: ref.mime || 'image/jpeg' });
				imageUrl = URL.createObjectURL(blob);
			})
			.catch((err) => {
				if (!cancelled) error = formatError(err);
			})
			.finally(() => {
				if (!cancelled) loading = false;
			});

		return () => {
			cancelled = true;
		};
	});

	onDestroy(cleanup);
</script>

<Modal open={blobRef !== null} title={t('history.view_photo')} {onClose}>
	<ErrorBanner message={error} />
	{#if loading}
		<div class="empty-state">
			<span class="spinner" aria-hidden="true"></span>
			<span>{t('common.loading')}</span>
		</div>
	{:else if imageUrl}
		<img src={imageUrl} alt={t('history.view_photo')} class="proof-img" />
	{/if}
</Modal>

<style>
	.proof-img {
		max-width: 100%;
		max-height: 70dvh;
		border-radius: var(--radius-md);
		object-fit: contain;
	}
</style>
