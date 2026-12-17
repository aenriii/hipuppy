<script lang="ts">
	import { t } from '$lib/i18n';
	import { copyToClipboard } from './helpers';
	import Icon from './Icon.svelte';

	let {
		codeDisplay,
		busy = false,
		confirmLabel = t('recovery.saved'),
		onConfirmed
	}: {
		codeDisplay: string;
		busy?: boolean;
		confirmLabel?: string;
		onConfirmed: () => void;
	} = $props();

	let copied = $state(false);
	let lastGroupInput = $state('');
	let mismatch = $state(false);

	let lastGroup = $derived.by(() => {
		const parts = codeDisplay.split('-').filter(Boolean);
		return parts[parts.length - 1] ?? '';
	});

	async function doCopy() {
		if (await copyToClipboard(codeDisplay)) {
			copied = true;
			setTimeout(() => (copied = false), 2500);
		}
	}

	function handleSubmit(e: SubmitEvent) {
		e.preventDefault();
		const normalized = lastGroupInput.trim().toUpperCase().replace(/[^A-Z0-9]/g, '');
		const expected = lastGroup.trim().toUpperCase().replace(/[^A-Z0-9]/g, '');
		if (normalized !== expected) {
			mismatch = true;
			return;
		}
		mismatch = false;
		onConfirmed();
	}
</script>

<form class="stack" onsubmit={handleSubmit}>
	<p class="muted small" style="margin: 0;">{t('recovery.body')}</p>
	<p class="small" style="margin: 0;">{t('recovery.save_hint')}</p>

	<div class="code-box">
		<code class="mono code-text">{codeDisplay}</code>
		<button type="button" class="btn btn-tonal btn-sm" onclick={doCopy}>
			<Icon name="copy" size={16} />
			<span>{copied ? t('common.copied') : t('common.copy')}</span>
		</button>
	</div>

	<div class="field">
		<label for="recovery-confirm">{t('recovery.confirm_title')}</label>
		<input
			id="recovery-confirm"
			class="input mono"
			type="text"
			autocomplete="off"
			spellcheck="false"
			placeholder={lastGroup.replace(/./g, '•')}
			bind:value={lastGroupInput}
			oninput={() => (mismatch = false)}
			disabled={busy}
		/>
		{#if mismatch}
			<span class="field-error">{t('recovery.confirm_wrong')}</span>
		{/if}
	</div>

	<button type="submit" class="btn btn-primary btn-block" disabled={busy || !lastGroupInput.trim()}>
		{#if busy}
			<span class="spinner" aria-hidden="true"></span>
		{/if}
		<span>{confirmLabel}</span>
	</button>
</form>

<style>
	.code-box {
		background: var(--surface);
		border: 1.5px solid var(--outline-variant);
		border-radius: var(--radius-md);
		padding: 14px;
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: 10px;
	}
	.code-text {
		font-size: 1.08rem;
		font-weight: 700;
		letter-spacing: 0.06em;
		text-align: center;
		word-break: break-word;
		user-select: all;
	}
</style>
