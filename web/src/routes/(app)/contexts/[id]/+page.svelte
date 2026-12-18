<script lang="ts">
	import { page } from '$app/state';
	import { formatError } from '$lib/api/errors';
	import {
		isContextDom,
		isContextPaused,
		isContextSolo,
		isContextSub,
		type ActionBodyPayload,
		type ActionCloseOut,
		type ActionRule,
		type BlobRef,
		type RewardBodyPayload
	} from '$lib/api/types';
	import ActionEditorModal from '$lib/components/context/ActionEditorModal.svelte';
	import ClaimModal from '$lib/components/context/ClaimModal.svelte';
	import ProofPhotoModal from '$lib/components/context/ProofPhotoModal.svelte';
	import RewardEditorModal from '$lib/components/context/RewardEditorModal.svelte';
	import UsTab from '$lib/components/context/UsTab.svelte';
	import ErrorBanner from '$lib/components/ErrorBanner.svelte';
	import {
		domTitleLabel,
		formatBalance,
		formatPraise,
		formatTimestamp,
		periodLabel,
		pointsLabel
	} from '$lib/components/helpers';
	import Icon from '$lib/components/Icon.svelte';
	import Modal from '$lib/components/Modal.svelte';
	import { toast } from '$lib/components/toast.svelte';
	import { app } from '$lib/data/appContext.svelte';
	import type {
		ContextSnapshot,
		DecryptedAction,
		DecryptedCompletion,
		DecryptedLedgerEntry,
		DecryptedRedemption,
		DecryptedReward
	} from '$lib/data/contextRepo';
	import { t } from '$lib/i18n';
	import { onMount } from 'svelte';

	type Tab = 'tasks' | 'treats' | 'history' | 'us';

	let contextId = $derived(page.params.id ?? '');
	let tab = $state<Tab>('tasks');
	let snapshot = $state<ContextSnapshot | null>(null);
	let loading = $state(true);
	let error = $state<string | null>(null);

	// Modals & editors
	let actionEditorOpen = $state(false);
	let editingAction = $state<DecryptedAction | null>(null);
	let claimingAction = $state<DecryptedAction | null>(null);

	let praiseMoment = $state<{ message: string; delta: number } | null>(null);

	let actionHistoryTitle = $state<string | null>(null);
	let actionHistoryRows = $state<ActionCloseOut[]>([]);
	let actionHistoryLoading = $state(false);

	let rewardEditorOpen = $state(false);
	let editingReward = $state<DecryptedReward | null>(null);
	let redeemingReward = $state<DecryptedReward | null>(null);
	let redeemNote = $state('');
	let redeemBusy = $state(false);

	let voidingCompletion = $state<DecryptedCompletion | null>(null);
	let voidReason = $state('');
	let voidBusy = $state(false);

	let decliningRedemption = $state<DecryptedRedemption | null>(null);
	let declineReason = $state('');
	let declineBusy = $state(false);

	let adjustModalOpen = $state(false);
	let adjustMode = $state<'give' | 'take'>('give');
	let adjustAmount = $state(1);
	let adjustNote = $state('');
	let adjustBusy = $state(false);

	let viewingBlob = $state<BlobRef | null>(null);

	let ctx = $derived(snapshot?.context ?? null);
	let isDom = $derived(ctx ? isContextDom(ctx) : false);
	let isSub = $derived(ctx ? isContextSub(ctx) : false);
	let isSolo = $derived(ctx ? isContextSolo(ctx) : false);
	let isPaused = $derived(ctx ? isContextPaused(ctx) : false);

	let actionTitles = $derived.by(() => {
		const m = new Map<string, string>();
		for (const a of snapshot?.actions ?? []) m.set(a.raw.id, a.body.title);
		return m;
	});

	let rewardTitles = $derived.by(() => {
		const m = new Map<string, string>();
		for (const r of snapshot?.rewards ?? []) m.set(r.raw.id, r.body.title);
		return m;
	});

	let pendingRedemptions = $derived(
		(snapshot?.redemptions ?? []).filter((r) => r.raw.status === 'claimed')
	);

	async function load() {
		if (!contextId) return;
		loading = true;
		error = null;
		try {
			snapshot = await app.context.loadContext(contextId);
		} catch (err) {
			error = formatError(err);
		} finally {
			loading = false;
		}
	}

	onMount(() => {
		if (app.sessionState.status === 'unlocked') {
			void load();
		}
	});

	function canClaim(action: DecryptedAction): boolean {
		if (!ctx || isPaused || !action.raw.active || !action.raw.current.can_complete) return false;
		const marker = action.raw.rule.marker;
		if (marker === 'either') return true;
		if (marker === 'sub') return isSub;
		if (marker === 'dom') return isDom;
		return false;
	}

	function goalSummary(rule: ActionRule): string | null {
		if (rule.goal.kind === 'at_least') {
			return t('action.goal_summary_at_least', { count: rule.goal.count });
		}
		if (rule.goal.kind === 'at_most') {
			return t('action.goal_summary_at_most', { count: rule.goal.count });
		}
		return null;
	}

	async function saveAction(rule: ActionRule, body: ActionBodyPayload, active: boolean) {
		if (!ctx) return;
		if (editingAction) {
			await app.context.updateAction(ctx, editingAction.raw.id, { rule, body, active });
		} else {
			await app.context.createAction(ctx, rule, body);
		}
		await load();
	}

	async function deleteAction(actionId: string) {
		if (!ctx) return;
		await app.context.deleteAction(ctx.id, actionId);
		await load();
	}

	async function submitClaim(note: string | null, photoBytes: Uint8Array | null) {
		if (!ctx || !claimingAction || !snapshot) return;
		const delta = claimingAction.raw.rule.per_completion;
		const isSlip = claimingAction.raw.rule.goal.kind === 'at_most';
		await app.context.claimAction(ctx, claimingAction.raw.id, note, photoBytes);
		// Logging a slip under a limit isn't a praise moment.
		praiseMoment = isSlip ? null : { message: formatPraise(snapshot.meta), delta };
		await load();
	}

	async function openActionHistory(action: DecryptedAction) {
		if (!ctx) return;
		actionHistoryTitle = action.body.title;
		actionHistoryRows = [];
		actionHistoryLoading = true;
		try {
			actionHistoryRows = await app.context.actionHistory(ctx.id, action.raw.id);
		} catch (err) {
			error = formatError(err);
		} finally {
			actionHistoryLoading = false;
		}
	}

	async function saveReward(
		cost: number,
		maxClaims: number | null,
		body: RewardBodyPayload,
		active: boolean
	) {
		if (!ctx) return;
		if (editingReward) {
			await app.context.updateReward(ctx, editingReward.raw.id, cost, maxClaims, body, active);
		} else {
			await app.context.createReward(ctx, cost, maxClaims, body);
		}
		await load();
	}

	async function deleteReward(rewardId: string) {
		if (!ctx) return;
		await app.context.deleteReward(ctx.id, rewardId);
		await load();
	}

	async function confirmRedeem(e: SubmitEvent) {
		e.preventDefault();
		if (!ctx || !redeemingReward || !snapshot) return;
		redeemBusy = true;
		error = null;
		try {
			await app.context.redeemReward(ctx, redeemingReward.raw.id, redeemNote);
			toast.show(t('reward.claimed', { title: domTitleLabel(snapshot.meta) }));
			redeemingReward = null;
			redeemNote = '';
			await load();
		} catch (err) {
			error = formatError(err);
		} finally {
			redeemBusy = false;
		}
	}

	async function fulfill(redemptionId: string) {
		if (!ctx) return;
		error = null;
		try {
			await app.context.fulfillRedemption(ctx.id, redemptionId);
			await load();
		} catch (err) {
			error = formatError(err);
		}
	}

	async function submitDecline(e: SubmitEvent) {
		e.preventDefault();
		if (!ctx || !decliningRedemption) return;
		declineBusy = true;
		error = null;
		try {
			await app.context.declineRedemption(ctx, decliningRedemption.raw.id, declineReason);
			decliningRedemption = null;
			declineReason = '';
			await load();
		} catch (err) {
			error = formatError(err);
		} finally {
			declineBusy = false;
		}
	}

	async function submitVoid(e: SubmitEvent) {
		e.preventDefault();
		if (!ctx || !voidingCompletion) return;
		voidBusy = true;
		error = null;
		try {
			await app.context.voidCompletion(ctx, voidingCompletion.raw.id, voidReason);
			voidingCompletion = null;
			voidReason = '';
			toast.show(t('void.done'));
			await load();
		} catch (err) {
			error = formatError(err);
		} finally {
			voidBusy = false;
		}
	}

	async function submitAdjust(e: SubmitEvent) {
		e.preventDefault();
		if (!ctx) return;
		const abs = Math.abs(Math.floor(Number(adjustAmount)));
		if (!abs) return;
		const delta = adjustMode === 'give' ? abs : -abs;
		adjustBusy = true;
		error = null;
		try {
			await app.context.adjustPoints(ctx, delta, adjustNote);
			adjustModalOpen = false;
			adjustAmount = 1;
			adjustNote = '';
			await load();
		} catch (err) {
			error = formatError(err);
		} finally {
			adjustBusy = false;
		}
	}

	function ledgerLabel(entry: DecryptedLedgerEntry): string {
		const domTitle = domTitleLabel(snapshot?.meta);
		const ref = entry.raw.ref_id;
		const compActionId = ref
			? snapshot?.completions.find((c) => c.raw.id === ref)?.raw.action_id
			: undefined;
		const redRewardId = ref
			? snapshot?.redemptions.find((r) => r.raw.id === ref)?.raw.reward_id
			: undefined;
		const actTitle = (compActionId ? actionTitles.get(compActionId) : undefined) ?? (ref ? actionTitles.get(ref) : undefined) ?? 'task';
		const rewTitle = (redRewardId ? rewardTitles.get(redRewardId) : undefined) ?? (ref ? rewardTitles.get(ref) : undefined) ?? 'treat';

		switch (entry.raw.reason) {
			case 'completion':
				return t('history.completion', { title: actTitle });
			case 'void':
				return t('history.voided', { title: actTitle });
			case 'period_success':
				return t('history.period_success', { title: actTitle });
			case 'period_fail':
				return t('history.period_fail', { title: actTitle });
			case 'redemption':
				return t('history.redemption', { title: rewTitle });
			case 'refund':
				return t('history.refund', { title: rewTitle });
			case 'manual':
				return entry.raw.delta >= 0
					? t('history.manual_give', { title: domTitle })
					: t('history.manual_take', { title: domTitle });
			default:
				return entry.raw.reason;
		}
	}
</script>

<main class="app-shell">
	<header class="topbar">
		<div class="topbar-left">
			<a href="/" class="icon-btn" aria-label={t('common.back')}>
				<Icon name="back" size={22} />
			</a>
			<div class="stack-sm" style="gap: 2px; min-width: 0;">
				<h1 class="topbar-title">
					{#if ctx}
						{isSolo ? t('solo.title') : `@${ctx.partner?.username ?? '?'}`}
					{:else}
						{t('common.loading')}
					{/if}
				</h1>
				{#if ctx && snapshot}
					<span class="small muted">{formatBalance(ctx.balance, snapshot.meta)}</span>
				{/if}
			</div>
		</div>
		<div class="topbar-actions">
			<button
				type="button"
				class="icon-btn"
				aria-label={t('common.retry')}
				onclick={load}
				disabled={loading}
			>
				<Icon name="refresh" size={20} />
			</button>
		</div>
	</header>

	<ErrorBanner message={error} />

	{#if isPaused}
		<div class="card-secondary row">
			<Icon name="pause" size={20} />
			<span class="small">{t('context.paused_banner')}</span>
		</div>
	{/if}

	<div class="tabs" role="tablist">
		<button type="button" role="tab" class="tab-btn" aria-selected={tab === 'tasks'} onclick={() => (tab = 'tasks')}>
			{t('context.tab_tasks')}
		</button>
		<button type="button" role="tab" class="tab-btn" aria-selected={tab === 'treats'} onclick={() => (tab = 'treats')}>
			{t('context.tab_treats')}
		</button>
		<button type="button" role="tab" class="tab-btn" aria-selected={tab === 'history'} onclick={() => (tab = 'history')}>
			{t('context.tab_history')}
		</button>
		<button type="button" role="tab" class="tab-btn" aria-selected={tab === 'us'} onclick={() => (tab = 'us')}>
			{t('context.tab_us')}
		</button>
	</div>

	{#if loading && !snapshot}
		<div class="empty-state">
			<span class="spinner" aria-hidden="true"></span>
			<span>{t('common.loading')}</span>
		</div>
	{:else if snapshot && ctx}
		<!-- TASKS TAB -->
		{#if tab === 'tasks'}
			<div class="stack">
				{#if isDom}
					<button
						type="button"
						class="btn btn-primary"
						style="align-self: flex-start;"
						onclick={() => {
							editingAction = null;
							actionEditorOpen = true;
						}}
					>
						<Icon name="plus" size={18} />
						<span>{t('action.new')}</span>
					</button>
				{/if}

				{#if snapshot.actions.length === 0}
					<div class="card empty-state">
						<Icon name="pets" size={38} />
						<p class="small" style="margin: 0;">
							{isDom
								? t('context.no_tasks_dom')
								: t('context.no_tasks_sub', { title: domTitleLabel(snapshot.meta) })}
						</p>
					</div>
				{:else}
					{#each snapshot.actions as action (action.raw.id)}
						{@const rule = action.raw.rule}
						{@const goalText = goalSummary(rule)}
						{@const goalNum = rule.goal.kind === 'none' ? null : rule.goal.count}
						<article class="card stack" style={!action.raw.active ? 'opacity: 0.62;' : ''}>
							<div class="row-between" style="align-items: flex-start;">
								<div class="row" style="align-items: flex-start;">
									<div class="item-icon">
										<Icon name={action.body.icon ?? 'pets'} size={22} />
									</div>
									<div class="stack-sm" style="gap: 3px;">
										<strong>{action.body.title}</strong>
										{#if action.body.description}
											<p class="small muted" style="margin: 0;">{action.body.description}</p>
										{/if}
										<div class="row-wrap" style="margin-top: 2px;">
											<span class="pill">{periodLabel(rule.period)}</span>
											{#if goalText}
												<span class="pill">{goalText}</span>
											{/if}
											{#if rule.per_completion !== 0}
												<span class="pill pill-points">
													{rule.per_completion > 0 ? `+${rule.per_completion}` : rule.per_completion}
													{pointsLabel(snapshot.meta, rule.per_completion)}
												</span>
											{/if}
											{#if action.raw.streak > 0}
												<span class="pill pill-success">
													{t('action.streak', { count: action.raw.streak })}
												</span>
											{/if}
											{#if rule.proof === 'required'}
												<span class="pill pill-warning">{t('action.proof_required')}</span>
											{/if}
										</div>
									</div>
								</div>

								{#if isDom}
									<button
										type="button"
										class="icon-btn"
										aria-label={t('action.edit')}
										onclick={() => {
											editingAction = action;
											actionEditorOpen = true;
										}}
									>
										<Icon name="edit" size={18} />
									</button>
								{/if}
							</div>

							{#if action.raw.rule.goal.kind === 'at_most'}
								{@const limit = action.raw.rule.goal.count}
								{@const done = action.raw.current.count}
								<span class="small muted">
									{done === 0
										? t('action.limit_clean')
										: limit === 0
											? t('action.limit_slips', { count: done })
											: t('action.limit_used', { done, goal: limit })}
								</span>
							{:else if goalNum !== null && goalNum > 0}
								{@const pct = Math.min(100, Math.round((action.raw.current.count / goalNum) * 100))}
								<div class="stack-sm" style="gap: 4px;">
									<div class="row-between small muted">
										<span>{t('action.progress', { done: action.raw.current.count, goal: goalNum })}</span>
										<span>{pct}%</span>
									</div>
									<div class="progress-track">
										<div class="progress-fill" style="width: {pct}%;"></div>
									</div>
								</div>
							{:else if action.raw.current.count > 0}
								<span class="small muted">{t('action.done_times', { count: action.raw.current.count })}</span>
							{/if}

							<div class="row-between">
								<button
									type="button"
									class="btn btn-ghost btn-sm"
									onclick={() => openActionHistory(action)}
								>
									{t('action.history')}
								</button>

								{#if !action.raw.current.can_complete}
									<span class="small muted">{t('action.cap_reached')}</span>
								{:else if canClaim(action) && action.raw.rule.goal.kind === 'at_most'}
									<button type="button" class="btn btn-tonal btn-sm" onclick={() => (claimingAction = action)}>
										<span>{t('action.claim_slip')}</span>
									</button>
								{:else if canClaim(action)}
									<button
										type="button"
										class="btn btn-primary btn-sm"
										onclick={() => (claimingAction = action)}
									>
										<Icon name="check" size={16} />
										<span>{t('claim.title')}</span>
									</button>
								{/if}
							</div>
						</article>
					{/each}
				{/if}
			</div>

		<!-- TREATS TAB -->
		{:else if tab === 'treats'}
			<div class="stack">
				{#if pendingRedemptions.length > 0}
					<section class="stack-sm">
						{#each pendingRedemptions as red (red.raw.id)}
							{@const rewTitle = rewardTitles.get(red.raw.reward_id) ?? 'treat'}
							<article class="card-primary stack">
								<div class="row-between">
									<div class="stack-sm" style="gap: 2px;">
										<strong>{rewTitle}</strong>
										<span class="small">
											{isDom
												? t('reward.pending_dom')
												: t('reward.pending', { title: domTitleLabel(snapshot.meta) })}
										</span>
									</div>
									<span class="pill pill-points">{t('reward.price', { count: red.raw.cost, points: pointsLabel(snapshot.meta, red.raw.cost) })}</span>
								</div>
								{#if red.body?.note}
									<p class="small" style="margin: 0;">“{red.body.note}”</p>
								{/if}
								{#if isDom}
									<div class="row-wrap">
										<button
											type="button"
											class="btn btn-primary btn-sm"
											onclick={() => fulfill(red.raw.id)}
										>
											{t('reward.fulfill')}
										</button>
										<button
											type="button"
											class="btn btn-outline btn-sm"
											onclick={() => {
												decliningRedemption = red;
												declineReason = '';
											}}
										>
											{t('reward.decline')}
										</button>
									</div>
								{/if}
							</article>
						{/each}
					</section>
				{/if}

				{#if isDom}
					<button
						type="button"
						class="btn btn-primary"
						style="align-self: flex-start;"
						onclick={() => {
							editingReward = null;
							rewardEditorOpen = true;
						}}
					>
						<Icon name="plus" size={18} />
						<span>{t('reward.new')}</span>
					</button>
				{/if}

				{#if snapshot.rewards.length === 0}
					<div class="card empty-state">
						<Icon name="gift" size={38} />
						<p class="small" style="margin: 0;">
							{isDom ? t('context.no_treats_dom') : t('context.no_treats_sub')}
						</p>
					</div>
				{:else}
					{#each snapshot.rewards as reward (reward.raw.id)}
						{@const remaining =
							reward.raw.max_claims !== null && reward.raw.max_claims !== undefined
								? Math.max(0, reward.raw.max_claims - reward.raw.claimed_count)
								: null}
						{@const soldOut = remaining === 0}
						{@const shortfall = Math.max(0, reward.raw.cost - ctx.balance)}
						{@const canRedeem = isSub && !isPaused && reward.raw.active && !soldOut && shortfall === 0}
						<article class="card stack" style={!reward.raw.active ? 'opacity: 0.62;' : ''}>
							<div class="row-between" style="align-items: flex-start;">
								<div class="row" style="align-items: flex-start;">
									<div class="item-icon">
										<Icon name={reward.body.icon ?? 'gift'} size={22} />
									</div>
									<div class="stack-sm" style="gap: 3px;">
										<strong>{reward.body.title}</strong>
										{#if reward.body.description}
											<p class="small muted" style="margin: 0;">{reward.body.description}</p>
										{/if}
										<div class="row-wrap" style="margin-top: 2px;">
											<span class="pill pill-points">
												{t('reward.price', { count: reward.raw.cost, points: pointsLabel(snapshot.meta, reward.raw.cost) })}
											</span>
											{#if remaining !== null}
												<span class="pill">
													{t('reward.remaining', { count: remaining })}
												</span>
											{/if}
										</div>
									</div>
								</div>

								{#if isDom}
									<button
										type="button"
										class="icon-btn"
										aria-label={t('reward.edit')}
										onclick={() => {
											editingReward = reward;
											rewardEditorOpen = true;
										}}
									>
										<Icon name="edit" size={18} />
									</button>
								{/if}
							</div>

							{#if isSub}
								<div class="row-between" style="justify-content: flex-end;">
									{#if shortfall > 0 && !soldOut}
										<span class="small muted">{t('reward.not_enough', { count: shortfall })}</span>
									{/if}
									<button
										type="button"
										class="btn btn-primary btn-sm"
										disabled={!canRedeem}
										onclick={() => {
											redeemingReward = reward;
											redeemNote = '';
										}}
									>
										{t('reward.claim')}
									</button>
								</div>
							{/if}
						</article>
					{/each}
				{/if}
			</div>

		<!-- HISTORY TAB -->
		{:else if tab === 'history'}
			<div class="stack">
				{#if isDom && !isPaused}
					<button
						type="button"
						class="btn btn-tonal"
						style="align-self: flex-start;"
						onclick={() => {
							adjustMode = 'give';
							adjustAmount = 1;
							adjustNote = '';
							adjustModalOpen = true;
						}}
					>
						<Icon name="sparkle" size={18} />
						<span>{t('context.adjust_points')}</span>
					</button>
				{/if}

				{#if snapshot.completions.length > 0}
					<section class="stack-sm">
						<h2 class="small muted" style="margin: 0; font-weight: 700;">{t('context.tab_tasks')}</h2>
						{#each snapshot.completions.slice(0, 20) as comp (comp.raw.id)}
							{@const actTitle = actionTitles.get(comp.raw.action_id) ?? 'task'}
							{@const voided = Boolean(comp.raw.voided_at)}
							<article class="card stack-sm" style={voided ? 'opacity: 0.65;' : ''}>
								<div class="row-between">
									<strong style={voided ? 'text-decoration: line-through;' : ''}>{actTitle}</strong>
									<span class="small muted">{formatTimestamp(comp.raw.created_at)}</span>
								</div>
								{#if comp.body?.note}
									<p class="small" style="margin: 0;">{comp.body.note}</p>
								{/if}
								{#if voided}
									<span class="pill pill-error" style="align-self: flex-start;">
										{comp.voidReason
											? t('history.voided_reason', { reason: comp.voidReason })
											: t('void.done')}
									</span>
								{/if}
								<div class="row-wrap">
									{#each comp.body?.proof ?? [] as blobRef (blobRef.id)}
										<button
											type="button"
											class="btn btn-tonal btn-sm"
											onclick={() => (viewingBlob = blobRef)}
										>
											<Icon name="camera" size={15} />
											<span>{t('history.view_photo')}</span>
										</button>
									{/each}
									{#if isDom && !voided && !isPaused}
										<button
											type="button"
											class="btn btn-outline btn-sm"
											onclick={() => {
												voidingCompletion = comp;
												voidReason = '';
											}}
										>
											{t('void.action')}
										</button>
									{/if}
								</div>
							</article>
						{/each}
					</section>
				{/if}

				<section class="stack-sm">
					<h2 class="small muted" style="margin: 0; font-weight: 700;">{t('history.title')}</h2>
					{#if snapshot.ledger.length === 0}
						<div class="card empty-state">
							<p class="small" style="margin: 0;">{t('history.empty')}</p>
						</div>
					{:else}
						{#each snapshot.ledger as entry (entry.raw.id)}
							<div class="card row-between" style="padding: 12px 16px;">
								<div class="stack-sm" style="gap: 2px;">
									<strong class="small">{ledgerLabel(entry)}</strong>
									{#if entry.note}
										<span class="small muted">{entry.note}</span>
									{/if}
									<span class="small muted">{formatTimestamp(entry.raw.created_at)}</span>
								</div>
								<span
									class="pill"
									class:pill-success={entry.raw.delta > 0}
									class:pill-error={entry.raw.delta < 0}
								>
									{entry.raw.delta > 0 ? `+${entry.raw.delta}` : entry.raw.delta}
								</span>
							</div>
						{/each}
					{/if}
				</section>
			</div>

		<!-- US TAB -->
		{:else if tab === 'us'}
			<UsTab {snapshot} onReload={load} />
		{/if}
	{/if}
</main>

<!-- Modals -->
<ActionEditorModal
	open={actionEditorOpen}
	editing={editingAction}
	onClose={() => (actionEditorOpen = false)}
	onSave={saveAction}
	onDelete={deleteAction}
/>

<RewardEditorModal
	open={rewardEditorOpen}
	editing={editingReward}
	onClose={() => (rewardEditorOpen = false)}
	onSave={saveReward}
	onDelete={deleteReward}
/>

<ClaimModal
	open={claimingAction !== null}
	action={claimingAction}
	onClose={() => (claimingAction = null)}
	onSubmit={submitClaim}
/>

<ProofPhotoModal blobRef={viewingBlob} onClose={() => (viewingBlob = null)} />

<!-- Praise moment modal -->
<Modal open={praiseMoment !== null} title={praiseMoment?.message ?? ''} onClose={() => (praiseMoment = null)}>
	{#if praiseMoment && snapshot}
		<div class="stack" style="align-items: center; text-align: center; padding: 12px 0;">
			<div class="praise-badge">
				<Icon name="sparkle" size={38} />
			</div>
			{#if praiseMoment.delta > 0}
				<strong style="font-size: 1.2rem;">
					{t('claim.points_gained', {
						count: praiseMoment.delta,
						points: pointsLabel(snapshot.meta, praiseMoment.delta)
					})}
				</strong>
			{:else if praiseMoment.delta < 0}
				<strong style="font-size: 1.2rem;">
					{t('claim.points_lost', {
						count: Math.abs(praiseMoment.delta),
						points: pointsLabel(snapshot.meta, praiseMoment.delta)
					})}
				</strong>
			{/if}
			<button type="button" class="btn btn-primary" onclick={() => (praiseMoment = null)}>
				{t('common.done')}
			</button>
		</div>
	{/if}
</Modal>

<!-- Action closed periods history modal -->
<Modal
	open={actionHistoryTitle !== null}
	title={`${actionHistoryTitle ?? ''} — ${t('action.history')}`}
	onClose={() => (actionHistoryTitle = null)}
>
	{#if actionHistoryLoading}
		<div class="empty-state">
			<span class="spinner" aria-hidden="true"></span>
		</div>
	{:else if actionHistoryRows.length === 0}
		<p class="small muted" style="margin: 0;">{t('action.no_history')}</p>
	{:else}
		<div class="stack-sm">
			{#each actionHistoryRows as row (row.period_key)}
				<div class="row-between card-elevated" style="padding: 10px 12px;">
					<div class="stack-sm" style="gap: 2px;">
						<strong class="small mono">{row.period_key}</strong>
						<span class="small muted">{t('action.done_times', { count: row.count })}</span>
					</div>
					<div class="row">
						<span
							class="pill"
							class:pill-success={row.outcome === 'success'}
							class:pill-error={row.outcome === 'fail'}
						>
							{row.outcome === 'success'
								? t('action.outcome_success')
								: row.outcome === 'fail'
									? t('action.outcome_fail')
									: t('action.outcome_neutral')}
						</span>
						{#if row.delta !== 0}
							<span class="pill pill-points">{row.delta > 0 ? `+${row.delta}` : row.delta}</span>
						{/if}
					</div>
				</div>
			{/each}
		</div>
	{/if}
</Modal>

<!-- Redeem confirmation modal -->
<Modal
	open={redeemingReward !== null}
	title={redeemingReward?.body.title ?? ''}
	onClose={() => (redeemingReward = null)}
>
	{#if redeemingReward && snapshot}
		<form class="stack" onsubmit={confirmRedeem}>
			<p class="small" style="margin: 0;">
				{t('reward.claim_confirm', {
					count: redeemingReward.raw.cost,
					points: pointsLabel(snapshot.meta, redeemingReward.raw.cost),
					title: redeemingReward.body.title
				})}
			</p>
			<div class="field">
				<label for="red-note">{t('reward.note')} ({t('common.optional')})</label>
				<input id="red-note" class="input" type="text" bind:value={redeemNote} disabled={redeemBusy} />
			</div>
			<div class="row-between" style="justify-content: flex-end;">
				<button type="button" class="btn btn-ghost" onclick={() => (redeemingReward = null)}>
					{t('common.cancel')}
				</button>
				<button type="submit" class="btn btn-primary" disabled={redeemBusy}>
					{#if redeemBusy}<span class="spinner" aria-hidden="true"></span>{/if}
					<span>{t('reward.claim')}</span>
				</button>
			</div>
		</form>
	{/if}
</Modal>

<!-- Void completion modal -->
<Modal open={voidingCompletion !== null} title={t('void.title')} onClose={() => (voidingCompletion = null)}>
	<form class="stack" onsubmit={submitVoid}>
		<p class="small muted" style="margin: 0;">{t('void.body')}</p>
		<div class="field">
			<label for="void-reason">{t('void.reason')}</label>
			<input id="void-reason" class="input" type="text" bind:value={voidReason} disabled={voidBusy} />
		</div>
		<div class="row-between" style="justify-content: flex-end;">
			<button type="button" class="btn btn-ghost" onclick={() => (voidingCompletion = null)}>
				{t('common.cancel')}
			</button>
			<button type="submit" class="btn btn-danger" disabled={voidBusy}>
				{#if voidBusy}<span class="spinner" aria-hidden="true"></span>{/if}
				<span>{t('void.action')}</span>
			</button>
		</div>
	</form>
</Modal>

<!-- Decline redemption modal -->
<Modal open={decliningRedemption !== null} title={t('reward.decline')} onClose={() => (decliningRedemption = null)}>
	<form class="stack" onsubmit={submitDecline}>
		<p class="small muted" style="margin: 0;">{t('reward.decline_body')}</p>
		<div class="field">
			<label for="dec-reason">{t('void.reason')}</label>
			<input id="dec-reason" class="input" type="text" bind:value={declineReason} disabled={declineBusy} />
		</div>
		<div class="row-between" style="justify-content: flex-end;">
			<button type="button" class="btn btn-ghost" onclick={() => (decliningRedemption = null)}>
				{t('common.cancel')}
			</button>
			<button type="submit" class="btn btn-danger" disabled={declineBusy}>
				{#if declineBusy}<span class="spinner" aria-hidden="true"></span>{/if}
				<span>{t('reward.decline')}</span>
			</button>
		</div>
	</form>
</Modal>

<!-- Manual points adjustment modal -->
<Modal open={adjustModalOpen} title={t('context.adjust_points')} onClose={() => (adjustModalOpen = false)}>
	<form class="stack" onsubmit={submitAdjust}>
		<div class="tabs" role="tablist">
			<button
				type="button"
				role="tab"
				class="tab-btn"
				aria-selected={adjustMode === 'give'}
				onclick={() => (adjustMode = 'give')}
			>
				{t('points.give')}
			</button>
			<button
				type="button"
				role="tab"
				class="tab-btn"
				aria-selected={adjustMode === 'take'}
				onclick={() => (adjustMode = 'take')}
			>
				{t('points.take')}
			</button>
		</div>
		<div class="field">
			<label for="adj-amt">{t('points.amount')}</label>
			<input
				id="adj-amt"
				class="input"
				type="number"
				min="1"
				max="100000"
				required
				bind:value={adjustAmount}
				disabled={adjustBusy}
			/>
		</div>
		<div class="field">
			<label for="adj-note">{t('points.note')} ({t('common.optional')})</label>
			<input id="adj-note" class="input" type="text" bind:value={adjustNote} disabled={adjustBusy} />
		</div>
		<div class="row-between" style="justify-content: flex-end;">
			<button type="button" class="btn btn-ghost" onclick={() => (adjustModalOpen = false)}>
				{t('common.cancel')}
			</button>
			<button type="submit" class="btn btn-primary" disabled={adjustBusy}>
				{#if adjustBusy}<span class="spinner" aria-hidden="true"></span>{/if}
				<span>{t('common.save')}</span>
			</button>
		</div>
	</form>
</Modal>

<style>
	.item-icon {
		width: 40px;
		height: 40px;
		border-radius: 14px;
		background: var(--primary-container);
		color: var(--on-primary-container);
		display: inline-flex;
		align-items: center;
		justify-content: center;
		flex-shrink: 0;
	}
	.praise-badge {
		width: 68px;
		height: 68px;
		border-radius: 50%;
		background: var(--primary-container);
		color: var(--on-primary-container);
		display: inline-flex;
		align-items: center;
		justify-content: center;
	}
</style>
