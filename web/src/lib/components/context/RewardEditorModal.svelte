<script lang="ts">
	import { formatError } from '$lib/api/errors';
	import type { RewardBodyPayload } from '$lib/api/types';
	import ErrorBanner from '$lib/components/ErrorBanner.svelte';
	import { ACTION_ICON_NAMES } from '$lib/components/helpers';
	import Icon from '$lib/components/Icon.svelte';
	import Modal from '$lib/components/Modal.svelte';
	import type { DecryptedReward } from '$lib/data/contextRepo';
	import { RULE_ERROR_KEYS, validateRewardRule } from '$lib/data/rules';
	import { t } from '$lib/i18n';

	let {
		open,
		editing = null,
		onClose,
		onSave,
		onDelete
	}: {
		open: boolean;
		editing: DecryptedReward | null;
		onClose: () => void;
		onSave: (
			cost: number,
			maxClaims: number | null,
			body: RewardBodyPayload,
			active: boolean
		) => Promise<void>;
		onDelete?: (rewardId: string) => Promise<void>;
	} = $props();

	let title = $state('');
	let description = $state('');
	let icon = $state('gift');
	let cost = $state(5);
	let maxClaimsInput = $state('');
	let active = $state(true);

	let busy = $state(false);
	let confirmDelete = $state(false);
	let error = $state<string | null>(null);

	$effect(() => {
		if (!open) return;
		error = null;
		confirmDelete = false;
		if (editing) {
			title = editing.body.title;
			description = editing.body.description ?? '';
			icon = editing.body.icon ?? 'gift';
			cost = editing.raw.cost;
			maxClaimsInput =
				editing.raw.max_claims !== null && editing.raw.max_claims !== undefined
					? String(editing.raw.max_claims)
					: '';
			active = editing.raw.active;
		} else {
			title = '';
			description = '';
			icon = 'gift';
			cost = 5;
			maxClaimsInput = '';
			active = true;
		}
	});

	async function handleSubmit(e: SubmitEvent) {
		e.preventDefault();
		error = null;
		const cleanTitle = title.trim();
		if (!cleanTitle) {
			error = t('error.generic');
			return;
		}
		const maxTrim = maxClaimsInput.trim();
		const maxClaims = maxTrim === '' ? null : Number(maxTrim);
		const ruleErr = validateRewardRule({ cost: Number(cost), max_claims: maxClaims });
		if (ruleErr) {
			error = t(RULE_ERROR_KEYS[ruleErr]);
			return;
		}
		busy = true;
		try {
			await onSave(
				Number(cost),
				maxClaims,
				{
					v: 1,
					title: cleanTitle,
					description: description.trim() || null,
					icon
				},
				active
			);
			onClose();
		} catch (err) {
			error = formatError(err);
		} finally {
			busy = false;
		}
	}

	async function handleDelete() {
		if (!editing || !onDelete) return;
		busy = true;
		error = null;
		try {
			await onDelete(editing.raw.id);
			onClose();
		} catch (err) {
			error = formatError(err);
		} finally {
			busy = false;
		}
	}
</script>

<Modal {open} title={editing ? t('reward.edit') : t('reward.new')} {onClose}>
	<ErrorBanner message={error} />

	<form class="stack" onsubmit={handleSubmit}>
		<div class="field">
			<label for="rew-title">{t('reward.title')}</label>
			<input
				id="rew-title"
				class="input"
				type="text"
				placeholder={t('reward.title_hint')}
				required
				bind:value={title}
				disabled={busy}
			/>
		</div>

		<div class="field">
			<label for="rew-desc">{t('reward.description')} ({t('common.optional')})</label>
			<textarea id="rew-desc" class="textarea" bind:value={description} disabled={busy}></textarea>
		</div>

		<div class="field">
			<span class="field-label">{t('action.icon')}</span>
			<div class="chip-row">
				{#each ACTION_ICON_NAMES as iconName}
					<button
						type="button"
						class="chip"
						aria-label={iconName}
						aria-pressed={icon === iconName}
						onclick={() => (icon = iconName)}
					>
						<Icon name={iconName} size={18} />
					</button>
				{/each}
			</div>
		</div>

		<div class="row">
			<div class="field" style="flex: 1;">
				<label for="rew-cost">{t('reward.cost')}</label>
				<input
					id="rew-cost"
					class="input"
					type="number"
					min="1"
					max="10000000"
					required
					bind:value={cost}
					disabled={busy}
				/>
			</div>
			<div class="field" style="flex: 1;">
				<label for="rew-limit">{t('reward.limit')}</label>
				<input
					id="rew-limit"
					class="input"
					type="number"
					min="1"
					placeholder={t('reward.unlimited')}
					bind:value={maxClaimsInput}
					disabled={busy}
				/>
			</div>
		</div>

		{#if editing}
			<label class="checkbox-row">
				<input type="checkbox" bind:checked={active} disabled={busy} />
				<span>{t('action.active')}</span>
			</label>
		{/if}

		<div class="row-between" style="margin-top: 6px;">
			{#if editing && onDelete}
				{#if confirmDelete}
					<button type="button" class="btn btn-danger btn-sm" onclick={handleDelete} disabled={busy}>
						{t('common.delete')}
					</button>
				{:else}
					<button
						type="button"
						class="btn btn-danger-tonal btn-sm"
						onclick={() => (confirmDelete = true)}
						disabled={busy}
					>
						<Icon name="trash" size={16} />
						<span>{t('common.delete')}</span>
					</button>
				{/if}
			{:else}
				<span></span>
			{/if}
			<div class="row">
				<button type="button" class="btn btn-ghost" onclick={onClose} disabled={busy}>
					{t('common.cancel')}
				</button>
				<button type="submit" class="btn btn-primary" disabled={busy || !title.trim()}>
					{#if busy}<span class="spinner" aria-hidden="true"></span>{/if}
					<span>{t('common.save')}</span>
				</button>
			</div>
		</div>
	</form>
</Modal>
