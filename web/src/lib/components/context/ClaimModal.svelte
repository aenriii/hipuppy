<script lang="ts">
	import { formatError } from '$lib/api/errors';
	import ErrorBanner from '$lib/components/ErrorBanner.svelte';
	import Icon from '$lib/components/Icon.svelte';
	import Modal from '$lib/components/Modal.svelte';
	import { blobMaxBytes } from '$lib/core';
	import type { DecryptedAction } from '$lib/data/contextRepo';
	import { prepareProofPhoto } from '$lib/data/image';
	import { t } from '$lib/i18n';
	import { onDestroy } from 'svelte';

	let {
		open,
		action = null,
		onClose,
		onSubmit
	}: {
		open: boolean;
		action: DecryptedAction | null;
		onClose: () => void;
		onSubmit: (note: string | null, photoBytes: Uint8Array | null) => Promise<void>;
	} = $props();

	let note = $state('');
	let photoBytes = $state<Uint8Array | null>(null);
	let previewUrl = $state<string | null>(null);
	let processingPhoto = $state(false);
	let busy = $state(false);
	let error = $state<string | null>(null);

	let proofMode = $derived(action?.raw.rule.proof ?? 'none');
	let needsPhoto = $derived(proofMode === 'required');
	let allowsPhoto = $derived(proofMode === 'optional' || proofMode === 'required');

	function clearPhoto() {
		if (previewUrl) {
			URL.revokeObjectURL(previewUrl);
			previewUrl = null;
		}
		photoBytes = null;
	}

	$effect(() => {
		if (!open) {
			clearPhoto();
			note = '';
			error = null;
			return;
		}
		error = null;
	});

	onDestroy(() => {
		clearPhoto();
	});

	async function onFilePicked(e: Event) {
		const input = e.currentTarget as HTMLInputElement;
		const file = input.files?.[0];
		if (!file) return;
		error = null;
		processingPhoto = true;
		try {
			const cleanBytes = await prepareProofPhoto(file, blobMaxBytes());
			clearPhoto();
			photoBytes = cleanBytes;
			const blob = new Blob([new Uint8Array(cleanBytes)], { type: 'image/jpeg' });
			previewUrl = URL.createObjectURL(blob);
		} catch (err) {
			clearPhoto();
			error = formatError(err);
		} finally {
			processingPhoto = false;
			input.value = '';
		}
	}

	async function handleSubmit(e: SubmitEvent) {
		e.preventDefault();
		error = null;
		if (needsPhoto && !photoBytes) {
			error = t('claim.photo_required');
			return;
		}
		busy = true;
		try {
			await onSubmit(note.trim() || null, photoBytes);
			clearPhoto();
			onClose();
		} catch (err) {
			error = formatError(err);
		} finally {
			busy = false;
		}
	}
</script>

<Modal {open} title={action ? action.body.title : t('claim.title')} {onClose}>
	<ErrorBanner message={error} />

	<form class="stack" onsubmit={handleSubmit}>
		<div class="field">
			<label for="claim-note">{t('claim.note')} ({t('common.optional')})</label>
			<textarea id="claim-note" class="textarea" bind:value={note} disabled={busy}></textarea>
		</div>

		{#if allowsPhoto}
			<div class="stack-sm">
				<span class="field-label">
					{t('claim.photo')}
					{#if needsPhoto}
						<span class="pill pill-warning" style="margin-left: 6px;">{t('action.proof_required')}</span>
					{/if}
				</span>
				<p class="small muted" style="margin: 0;">{t('claim.photo_private')}</p>

				{#if previewUrl}
					<div class="preview-wrap">
						<img src={previewUrl} alt={t('claim.photo_ready')} class="preview-img" />
						<button type="button" class="btn btn-danger-tonal btn-sm" onclick={clearPhoto} disabled={busy}>
							<Icon name="trash" size={15} />
							<span>{t('claim.remove_photo')}</span>
						</button>
					</div>
				{:else}
					<label class="btn btn-tonal" style="align-self: flex-start;">
						<Icon name="camera" size={18} />
						<span>{processingPhoto ? t('common.loading') : t('claim.choose_photo')}</span>
						<input
							type="file"
							accept="image/*"
							class="sr-only"
							onchange={onFilePicked}
							disabled={busy || processingPhoto}
						/>
					</label>
				{/if}
			</div>
		{/if}

		<div class="row-between" style="justify-content: flex-end; margin-top: 4px;">
			<button type="button" class="btn btn-ghost" onclick={onClose} disabled={busy}>
				{t('common.cancel')}
			</button>
			<button
				type="submit"
				class="btn btn-primary"
				disabled={busy || processingPhoto || (needsPhoto && !photoBytes)}
			>
				{#if busy}<span class="spinner" aria-hidden="true"></span>{/if}
				<span>{busy && photoBytes ? t('claim.uploading') : t('claim.submit')}</span>
			</button>
		</div>
	</form>
</Modal>

<style>
	.preview-wrap {
		display: flex;
		flex-direction: column;
		gap: 8px;
		align-items: flex-start;
	}
	.preview-img {
		max-width: 100%;
		max-height: 240px;
		border-radius: var(--radius-md);
		border: 1px solid var(--outline-variant);
		object-fit: contain;
	}
</style>
