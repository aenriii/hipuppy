<script lang="ts">
	import type { Snippet } from 'svelte';
	import { t } from '$lib/i18n';
	import Icon from './Icon.svelte';

	let {
		open,
		title,
		onClose,
		children
	}: {
		open: boolean;
		title: string;
		onClose: () => void;
		children: Snippet;
	} = $props();

	function handleKeydown(e: KeyboardEvent) {
		if (open && e.key === 'Escape') {
			e.stopPropagation();
			onClose();
		}
	}
</script>

<svelte:window onkeydown={handleKeydown} />

{#if open}
	<div
		class="modal-backdrop"
		role="presentation"
		onclick={(e) => {
			if (e.target === e.currentTarget) onClose();
		}}
	>
		<div class="modal-panel" role="dialog" aria-modal="true" aria-label={title}>
			<div class="row-between">
				<h2 class="modal-title">{title}</h2>
				<button type="button" class="icon-btn" aria-label={t('common.close')} onclick={onClose}>
					<Icon name="close" size={20} />
				</button>
			</div>
			<div class="modal-body">
				{@render children()}
			</div>
		</div>
	</div>
{/if}

<style>
	.modal-backdrop {
		position: fixed;
		inset: 0;
		z-index: 60;
		background: color-mix(in srgb, var(--scrim) 55%, transparent);
		display: flex;
		align-items: center;
		justify-content: center;
		padding: 16px;
	}
	.modal-panel {
		width: 100%;
		max-width: 500px;
		max-height: 90dvh;
		overflow-y: auto;
		background: var(--surface-container-high);
		color: var(--on-surface);
		border: 1px solid var(--outline-variant);
		border-radius: var(--radius-lg);
		padding: 20px;
		display: flex;
		flex-direction: column;
		gap: 14px;
		box-shadow: 0 18px 48px color-mix(in srgb, var(--shadow) 32%, transparent);
	}
	.modal-title {
		margin: 0;
		font-size: 1.2rem;
		font-weight: 750;
	}
	.modal-body {
		display: flex;
		flex-direction: column;
		gap: 14px;
	}
</style>
