<script lang="ts">
	import { t } from '$lib/i18n';
	import { themeStore } from '$lib/theme/store.svelte';

	let activePack = $derived(themeStore.activePack);
	let activeAccent = $derived(themeStore.activeAccent);
</script>

<div class="stack">
	<div class="stack-sm">
		<span class="field-label">{t('settings.theme')}</span>
		<div class="chip-row" role="group" aria-label={t('settings.theme')}>
			<button
				type="button"
				class="chip"
				aria-pressed={themeStore.selection.packId === null}
				onclick={() => themeStore.setPack(null)}
			>
				{t('settings.theme_system')}
			</button>
			{#each themeStore.packs as pack}
				<button
					type="button"
					class="chip"
					aria-pressed={themeStore.selection.packId === pack.id}
					onclick={() => themeStore.setPack(pack.id)}
				>
					<span class="swatch-dot" style="background: {pack.palette.base}; border-color: {pack.palette.text};"></span>
					<span>{pack.name}</span>
				</button>
			{/each}
		</div>
	</div>

	<div class="stack-sm">
		<span class="field-label">{t('settings.accent')}</span>
		<div class="accent-grid" role="group" aria-label={t('settings.accent')}>
			{#each activePack.accents as accentName}
				{@const hex = activePack.palette[accentName]}
				<button
					type="button"
					class="accent-btn"
					class:selected={activeAccent === accentName}
					aria-label={accentName}
					aria-pressed={activeAccent === accentName}
					title={accentName}
					style="--swatch: {hex};"
					onclick={() => themeStore.setAccent(accentName)}
				>
					<span class="accent-circle"></span>
					<span class="accent-name">{accentName}</span>
				</button>
			{/each}
		</div>
	</div>
</div>

<style>
	.swatch-dot {
		width: 12px;
		height: 12px;
		border-radius: 50%;
		border: 1.5px solid;
		display: inline-block;
	}
	.accent-grid {
		display: grid;
		grid-template-columns: repeat(auto-fill, minmax(92px, 1fr));
		gap: 8px;
	}
	.accent-btn {
		display: flex;
		align-items: center;
		gap: 7px;
		padding: 7px 10px;
		border-radius: var(--radius-md);
		border: 1.5px solid var(--outline-variant);
		background: var(--surface);
		color: var(--on-surface);
		font-size: 0.84rem;
		font-weight: 600;
		text-align: left;
	}
	.accent-btn.selected {
		border-color: var(--swatch);
		background: color-mix(in srgb, var(--swatch) 18%, var(--surface));
	}
	.accent-circle {
		width: 16px;
		height: 16px;
		border-radius: 50%;
		background: var(--swatch);
		flex-shrink: 0;
	}
	.accent-name {
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}
</style>
