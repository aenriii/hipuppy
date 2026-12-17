<script lang="ts">
	import { formatError } from '$lib/api/errors';
	import type {
		ActionBodyPayload,
		ActionRule,
		Goal,
		Marker,
		Period,
		ProofRequirement,
		WeekStart
	} from '$lib/api/types';
	import ErrorBanner from '$lib/components/ErrorBanner.svelte';
	import { ACTION_ICON_NAMES, todayIsoDate } from '$lib/components/helpers';
	import Icon from '$lib/components/Icon.svelte';
	import Modal from '$lib/components/Modal.svelte';
	import type { DecryptedAction } from '$lib/data/contextRepo';
	import { RULE_ERROR_KEYS, validateActionRule } from '$lib/data/rules';
	import { t } from '$lib/i18n';

	let {
		open,
		editing = null,
		onClose,
		onSave,
		onDelete
	}: {
		open: boolean;
		editing: DecryptedAction | null;
		onClose: () => void;
		onSave: (rule: ActionRule, body: ActionBodyPayload, active: boolean) => Promise<void>;
		onDelete?: (actionId: string) => Promise<void>;
	} = $props();

	let title = $state('');
	let description = $state('');
	let icon = $state<string>('pets');
	let periodKind = $state<Period['kind']>('daily');
	let weekStart = $state<WeekStart>('monday');
	let everyN = $state(3);
	let anchorDate = $state(todayIsoDate());
	let goalKind = $state<Goal['kind']>('none');
	let goalCount = $state(1);
	let perCompletion = $state(1);
	let periodSuccess = $state(0);
	let periodFail = $state(0);
	let capInput = $state('');
	let proof = $state<ProofRequirement>('none');
	let marker = $state<Marker>('sub');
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
			icon = editing.body.icon ?? 'pets';
			active = editing.raw.active;
			const r = editing.raw.rule;
			periodKind = r.period.kind;
			weekStart = r.period.kind === 'weekly' ? r.period.week_start : 'monday';
			everyN = r.period.kind === 'every_n_days' ? r.period.n : 3;
			anchorDate = r.period.kind === 'every_n_days' ? r.period.anchor : todayIsoDate();
			goalKind = r.goal.kind;
			goalCount = r.goal.kind === 'none' ? 1 : r.goal.count;
			perCompletion = r.per_completion;
			periodSuccess = r.period_success;
			periodFail = r.period_fail;
			capInput = r.cap_per_period !== null && r.cap_per_period !== undefined ? String(r.cap_per_period) : '';
			proof = r.proof;
			marker = r.marker;
		} else {
			title = '';
			description = '';
			icon = 'pets';
			periodKind = 'daily';
			weekStart = 'monday';
			everyN = 3;
			anchorDate = todayIsoDate();
			goalKind = 'none';
			goalCount = 1;
			perCompletion = 1;
			periodSuccess = 0;
			periodFail = 0;
			capInput = '';
			proof = 'none';
			marker = 'sub';
			active = true;
		}
	});

	function buildRule(): ActionRule {
		let period: Period;
		if (periodKind === 'weekly') {
			period = { kind: 'weekly', week_start: weekStart };
		} else if (periodKind === 'every_n_days') {
			period = { kind: 'every_n_days', n: Number(everyN), anchor: anchorDate || todayIsoDate() };
		} else {
			period = { kind: periodKind };
		}

		let goal: Goal;
		if (periodKind === 'none' || goalKind === 'none') {
			goal = { kind: 'none' };
		} else {
			goal = { kind: goalKind, count: Number(goalCount) };
		}

		const capTrim = capInput.trim();
		const cap = capTrim === '' ? null : Number(capTrim);

		return {
			period,
			goal,
			per_completion: Number(perCompletion),
			period_success: goal.kind === 'none' ? 0 : Number(periodSuccess),
			period_fail: goal.kind === 'none' ? 0 : Number(periodFail),
			cap_per_period: cap,
			proof,
			marker
		};
	}

	async function handleSubmit(e: SubmitEvent) {
		e.preventDefault();
		error = null;
		const cleanTitle = title.trim();
		if (!cleanTitle) {
			error = t('error.generic');
			return;
		}
		const rule = buildRule();
		const ruleErr = validateActionRule(rule);
		if (ruleErr) {
			error = t(RULE_ERROR_KEYS[ruleErr]);
			return;
		}
		busy = true;
		try {
			await onSave(
				rule,
				{
					v: 1,
					title: cleanTitle,
					description: description.trim() || null,
					icon,
					reminders: editing?.body.reminders ?? []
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

<Modal {open} title={editing ? t('action.edit') : t('action.new')} {onClose}>
	<ErrorBanner message={error} />

	<form class="stack" onsubmit={handleSubmit}>
		<div class="field">
			<label for="act-title">{t('action.title')}</label>
			<input
				id="act-title"
				class="input"
				type="text"
				placeholder={t('action.title_hint')}
				required
				bind:value={title}
				disabled={busy}
			/>
		</div>

		<div class="field">
			<label for="act-desc">{t('action.description')} ({t('common.optional')})</label>
			<textarea
				id="act-desc"
				class="textarea"
				bind:value={description}
				disabled={busy}
			></textarea>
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

		<div class="field">
			<label for="act-period">{t('action.schedule')}</label>
			<select id="act-period" class="select" bind:value={periodKind} disabled={busy}>
				<option value="none">{t('action.period_none')}</option>
				<option value="daily">{t('action.period_daily')}</option>
				<option value="weekly">{t('action.period_weekly')}</option>
				<option value="monthly">{t('action.period_monthly')}</option>
				<option value="every_n_days">{t('action.every_n_days')}</option>
			</select>
		</div>

		{#if periodKind === 'weekly'}
			<div class="field">
				<label for="act-weekstart">{t('action.week_starts')}</label>
				<select id="act-weekstart" class="select" bind:value={weekStart} disabled={busy}>
					<option value="monday">{t('action.week_monday')}</option>
					<option value="sunday">{t('action.week_sunday')}</option>
					<option value="saturday">{t('action.week_saturday')}</option>
				</select>
			</div>
		{:else if periodKind === 'every_n_days'}
			<div class="row">
				<div class="field" style="flex: 1;">
					<label for="act-n">{t('action.every_n_count')}</label>
					<input
						id="act-n"
						class="input"
						type="number"
						min="2"
						max="366"
						bind:value={everyN}
						disabled={busy}
					/>
				</div>
				<div class="field" style="flex: 1;">
					<label for="act-anchor">{t('action.anchor')}</label>
					<input id="act-anchor" class="input" type="date" bind:value={anchorDate} disabled={busy} />
				</div>
			</div>
		{/if}

		{#if periodKind !== 'none'}
			<div class="row">
				<div class="field" style="flex: 1;">
					<label for="act-goal">{t('action.goal')}</label>
					<select id="act-goal" class="select" bind:value={goalKind} disabled={busy}>
						<option value="none">{t('action.goal_none')}</option>
						<option value="at_least">{t('action.goal_at_least')}</option>
						<option value="at_most">{t('action.goal_at_most')}</option>
					</select>
				</div>
				{#if goalKind !== 'none'}
					<div class="field" style="width: 120px;">
						<label for="act-goal-count">{t('action.goal_count')}</label>
						<input
							id="act-goal-count"
							class="input"
							type="number"
							min={goalKind === 'at_least' ? 1 : 0}
							max="1000"
							bind:value={goalCount}
							disabled={busy}
						/>
					</div>
				{/if}
			</div>
		{/if}

		<div class="field">
			<label for="act-per">{t('action.points_each')}</label>
			<input
				id="act-per"
				class="input"
				type="number"
				min="-100000"
				max="100000"
				bind:value={perCompletion}
				disabled={busy}
			/>
		</div>

		{#if periodKind !== 'none' && goalKind !== 'none'}
			<div class="row">
				<div class="field" style="flex: 1;">
					<label for="act-succ">{t('action.points_success')}</label>
					<input
						id="act-succ"
						class="input"
						type="number"
						min="-100000"
						max="100000"
						bind:value={periodSuccess}
						disabled={busy}
					/>
				</div>
				<div class="field" style="flex: 1;">
					<label for="act-fail">{t('action.points_fail')}</label>
					<input
						id="act-fail"
						class="input"
						type="number"
						min="-100000"
						max="100000"
						bind:value={periodFail}
						disabled={busy}
					/>
				</div>
			</div>
		{/if}

		<div class="field">
			<label for="act-cap">{t('action.cap')} ({t('common.optional')})</label>
			<input
				id="act-cap"
				class="input"
				type="number"
				min="1"
				max="1000"
				placeholder="∞"
				bind:value={capInput}
				disabled={busy}
			/>
		</div>

		<div class="row">
			<div class="field" style="flex: 1;">
				<label for="act-proof">{t('action.proof')}</label>
				<select id="act-proof" class="select" bind:value={proof} disabled={busy}>
					<option value="none">{t('action.proof_none')}</option>
					<option value="optional">{t('action.proof_optional')}</option>
					<option value="required">{t('action.proof_required')}</option>
				</select>
			</div>
			<div class="field" style="flex: 1;">
				<label for="act-marker">{t('action.marker')}</label>
				<select id="act-marker" class="select" bind:value={marker} disabled={busy}>
					<option value="sub">{t('action.marker_sub')}</option>
					<option value="dom">{t('action.marker_dom')}</option>
					<option value="either">{t('action.marker_either')}</option>
				</select>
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
					<button type="button" class="btn btn-danger-tonal btn-sm" onclick={() => (confirmDelete = true)} disabled={busy}>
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
