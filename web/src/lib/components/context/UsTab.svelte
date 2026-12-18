<script lang="ts">
	import { goto } from '$app/navigation';
	import { formatError } from '$lib/api/errors';
	import {
		BUILTIN_SPECIES,
		MOODS,
		REPORT_CATEGORIES,
		isContextDom,
		isContextPaused,
		isContextSolo,
		isContextSub,
		type BuiltinSpeciesKind,
		type Mood,
		type ReportCategory,
		type Species
	} from '$lib/api/types';
	import ErrorBanner from '$lib/components/ErrorBanner.svelte';
	import {
		copyToClipboard,
		domTitleLabel,
		formatTimestamp,
		moodLabel
	} from '$lib/components/helpers';
	import Icon from '$lib/components/Icon.svelte';
	import Modal from '$lib/components/Modal.svelte';
	import { toast } from '$lib/components/toast.svelte';
	import { app } from '$lib/data/appContext.svelte';
	import type { ContextSnapshot } from '$lib/data/contextRepo';
	import { t } from '$lib/i18n';

	let {
		snapshot,
		onReload
	}: {
		snapshot: ContextSnapshot;
		onReload: () => Promise<void>;
	} = $props();

	let ctx = $derived(snapshot.context);
	let isDom = $derived(isContextDom(ctx));
	let isSub = $derived(isContextSub(ctx));
	let isSolo = $derived(isContextSolo(ctx));
	let isPaused = $derived(isContextPaused(ctx));
	let partnerName = $derived(ctx.partner?.username ?? '?');

	let error = $state<string | null>(null);

	// Meta form state
	let pointsName = $state('');
	let pointsNameOne = $state('');
	let pointsGlyph = $state('');
	let petName = $state('');
	let domTitle = $state('');
	let praise = $state('');
	let speciesKind = $state<BuiltinSpeciesKind | 'custom'>('puppy');
	let customSpecies = $state('');
	let tzInput = $state('');
	let savingMeta = $state(false);

	// Limits state
	let hardLimits = $state<string[]>([]);
	let softLimits = $state<string[]>([]);
	let limitsNotes = $state('');
	let newHard = $state('');
	let newSoft = $state('');
	let savingLimits = $state(false);
	let ackingLimits = $state(false);

	// Check-in state
	let selectedMood = $state<Mood>('good');
	let checkinNote = $state('');
	let sendingCheckin = $state(false);

	// Modals
	let pauseModal = $state(false);
	let leaveModal = $state(false);
	let safetyModal = $state(false);
	let reportModal = $state(false);
	let blockModal = $state(false);

	let safetyDigits = $state<string | null>(null);
	let reportCategory = $state<ReportCategory>('harassment');
	let reportIncludeHistory = $state(false);
	let reportNote = $state('');
	let actionBusy = $state(false);

	$effect(() => {
		const m = snapshot.meta;
		pointsName = m.points_name ?? '';
		pointsNameOne = m.points_name_one ?? '';
		pointsGlyph = m.points_glyph ?? '';
		petName = m.pet_name ?? '';
		domTitle = m.dom_title ?? '';
		praise = m.praise ?? '';
		const sp = m.sub_species;
		if (sp && sp.kind === 'custom') {
			speciesKind = 'custom';
			customSpecies = sp.custom;
		} else if (sp) {
			speciesKind = sp.kind;
			customSpecies = '';
		} else {
			speciesKind = 'puppy';
			customSpecies = '';
		}
		tzInput = snapshot.context.tz;

		hardLimits = [...(snapshot.limits.hard ?? [])];
		softLimits = [...(snapshot.limits.soft ?? [])];
		limitsNotes = snapshot.limits.notes ?? '';
	});

	let limitsNeedAck = $derived(
		isDom && !isSolo && ctx.limits_version > 0 && ctx.limits_ack_version < ctx.limits_version
	);

	async function saveMeta(e: SubmitEvent) {
		e.preventDefault();
		error = null;
		savingMeta = true;
		try {
			const species: Species =
				speciesKind === 'custom'
					? { kind: 'custom', custom: customSpecies.trim() || t('species.custom') }
					: { kind: speciesKind };
			await app.context.updateMeta(ctx.id, (cur) => ({
				...cur,
				v: 1,
				points_name: pointsName.trim() || null,
				points_name_one: pointsNameOne.trim() || null,
				points_glyph: pointsGlyph.trim() || null,
				pet_name: petName.trim() || null,
				dom_title: domTitle.trim() || null,
				praise: praise.trim() || null,
				sub_species: species
			}));
			if (isDom && tzInput.trim() && tzInput.trim() !== ctx.tz) {
				await app.context.updateTimezone(ctx.id, tzInput.trim());
			}
			toast.show(t('meta.saved'));
			await onReload();
		} catch (err) {
			error = formatError(err);
		} finally {
			savingMeta = false;
		}
	}

	function addHardLimit() {
		const val = newHard.trim();
		if (!val) return;
		hardLimits = [...hardLimits, val];
		newHard = '';
	}

	function addSoftLimit() {
		const val = newSoft.trim();
		if (!val) return;
		softLimits = [...softLimits, val];
		newSoft = '';
	}

	async function saveLimits(e: SubmitEvent) {
		e.preventDefault();
		error = null;
		savingLimits = true;
		try {
			await app.context.updateLimits(ctx.id, () => ({
				v: 1,
				hard: hardLimits,
				soft: softLimits,
				notes: limitsNotes.trim() || null
			}));
			toast.show(t('limits.saved'));
			await onReload();
		} catch (err) {
			error = formatError(err);
		} finally {
			savingLimits = false;
		}
	}

	async function ackLimits() {
		error = null;
		ackingLimits = true;
		try {
			await app.context.ackLimits(ctx.id, ctx.limits_version);
			toast.show(t('limits.acked'));
			await onReload();
		} catch (err) {
			error = formatError(err);
		} finally {
			ackingLimits = false;
		}
	}

	async function submitCheckin(e: SubmitEvent) {
		e.preventDefault();
		error = null;
		sendingCheckin = true;
		try {
			await app.context.addCheckIn(ctx, selectedMood, checkinNote);
			checkinNote = '';
			toast.show(t('checkin.sent'));
			await onReload();
		} catch (err) {
			error = formatError(err);
		} finally {
			sendingCheckin = false;
		}
	}

	async function togglePause() {
		error = null;
		actionBusy = true;
		try {
			if (isPaused) {
				await app.context.resumeContext(ctx.id);
			} else {
				await app.context.pauseContext(ctx.id);
				pauseModal = false;
			}
			await onReload();
		} catch (err) {
			error = formatError(err);
		} finally {
			actionBusy = false;
		}
	}

	async function doLeave() {
		error = null;
		actionBusy = true;
		try {
			await app.context.leaveContext(ctx.id);
			leaveModal = false;
			await goto('/', { replaceState: true });
		} catch (err) {
			error = formatError(err);
		} finally {
			actionBusy = false;
		}
	}

	function openSafety() {
		safetyDigits = app.context.computeSafetyNumber(ctx);
		safetyModal = true;
	}

	async function doReport(e: SubmitEvent) {
		e.preventDefault();
		error = null;
		actionBusy = true;
		try {
			await app.context.submitReport(snapshot, reportCategory, reportIncludeHistory, reportNote);
			reportModal = false;
			reportNote = '';
			reportIncludeHistory = false;
			toast.show(t('report.sent'));
		} catch (err) {
			error = formatError(err);
		} finally {
			actionBusy = false;
		}
	}

	async function doBlock() {
		if (!ctx.partner?.username) return;
		error = null;
		actionBusy = true;
		try {
			await app.home.blockUser(ctx.partner.username);
			blockModal = false;
			toast.show(t('block.confirm'));
		} catch (err) {
			error = formatError(err);
		} finally {
			actionBusy = false;
		}
	}
</script>

<div class="stack">
	<ErrorBanner message={error} />

	<!-- Check-ins -->
	<section class="card stack">
		<h2 class="sec-heading">{t('checkin.title')}</h2>
		<p class="small muted" style="margin: 0;">{t('checkin.body')}</p>
		<form class="stack" onsubmit={submitCheckin}>
			<div class="chip-row" role="group" aria-label={t('checkin.title')}>
				{#each MOODS as m}
					<button
						type="button"
						class="chip"
						aria-pressed={selectedMood === m}
						onclick={() => (selectedMood = m)}
					>
						{moodLabel(m)}
					</button>
				{/each}
			</div>
			<div class="field">
				<label for="ci-note">{t('checkin.note')} ({t('common.optional')})</label>
				<input id="ci-note" class="input" type="text" bind:value={checkinNote} disabled={sendingCheckin} />
			</div>
			<button type="submit" class="btn btn-tonal" style="align-self: flex-start;" disabled={sendingCheckin}>
				{#if sendingCheckin}<span class="spinner" aria-hidden="true"></span>{/if}
				<span>{t('common.save')}</span>
			</button>
		</form>

		{#if snapshot.checkins.length > 0}
			<hr class="divider" />
			<div class="stack-sm">
				{#each snapshot.checkins.slice(0, 8) as ci (ci.raw.id)}
					{@const isMine = ci.raw.account_id === app.session.currentAccountId()}
					{@const who = isMine ? (app.session.currentUsername() ?? 'me') : partnerName}
					<div class="card-elevated stack-sm" style="padding: 10px 12px;">
						<div class="row-between">
							<strong class="small">
								{t('checkin.partner', { username: who, mood: moodLabel(ci.body.mood) })}
							</strong>
							<span class="small muted">{formatTimestamp(ci.raw.created_at)}</span>
						</div>
						{#if ci.body.note}
							<p class="small" style="margin: 0;">{ci.body.note}</p>
						{/if}
					</div>
				{/each}
			</div>
		{/if}
	</section>

	<!-- Limits -->
	<section class="card stack">
		<div class="row-between">
			<h2 class="sec-heading">{t('limits.title')}</h2>
			{#if ctx.limits_version > 0 && !isSolo}
				{#if ctx.limits_ack_version >= ctx.limits_version}
					<span class="pill pill-success">{t('limits.acked')}</span>
				{:else if isDom}
					<span class="pill pill-warning">{t('limits.unacked')}</span>
				{/if}
			{/if}
		</div>
		<p class="small muted" style="margin: 0;">
			{isSub
				? t('limits.body_sub', { title: domTitleLabel(snapshot.meta) })
				: t('limits.body_dom')}
		</p>

		{#if isSub}
			<form class="stack" onsubmit={saveLimits}>
				<div class="stack-sm">
					<span class="field-label">{t('limits.hard')}</span>
					{#each hardLimits as item, idx}
						<div class="row-between card-elevated" style="padding: 8px 12px;">
							<span class="small">{item}</span>
							<button
								type="button"
								class="icon-btn"
								aria-label={t('common.delete')}
								onclick={() => (hardLimits = hardLimits.filter((_, i) => i !== idx))}
							>
								<Icon name="close" size={16} />
							</button>
						</div>
					{/each}
					<div class="row">
						<input
							class="input"
							type="text"
							placeholder={t('limits.add')}
							bind:value={newHard}
							onkeydown={(e) => {
								if (e.key === 'Enter') {
									e.preventDefault();
									addHardLimit();
								}
							}}
						/>
						<button type="button" class="btn btn-tonal btn-sm" onclick={addHardLimit}>
							<Icon name="plus" size={16} />
						</button>
					</div>
				</div>

				<div class="stack-sm">
					<span class="field-label">{t('limits.soft')}</span>
					{#each softLimits as item, idx}
						<div class="row-between card-elevated" style="padding: 8px 12px;">
							<span class="small">{item}</span>
							<button
								type="button"
								class="icon-btn"
								aria-label={t('common.delete')}
								onclick={() => (softLimits = softLimits.filter((_, i) => i !== idx))}
							>
								<Icon name="close" size={16} />
							</button>
						</div>
					{/each}
					<div class="row">
						<input
							class="input"
							type="text"
							placeholder={t('limits.add')}
							bind:value={newSoft}
							onkeydown={(e) => {
								if (e.key === 'Enter') {
									e.preventDefault();
									addSoftLimit();
								}
							}}
						/>
						<button type="button" class="btn btn-tonal btn-sm" onclick={addSoftLimit}>
							<Icon name="plus" size={16} />
						</button>
					</div>
				</div>

				<div class="field">
					<label for="lim-notes">{t('limits.notes')}</label>
					<textarea id="lim-notes" class="textarea" bind:value={limitsNotes}></textarea>
				</div>

				<button type="submit" class="btn btn-primary" style="align-self: flex-start;" disabled={savingLimits}>
					{#if savingLimits}<span class="spinner" aria-hidden="true"></span>{/if}
					<span>{t('common.save')}</span>
				</button>
			</form>
		{:else}
			{#if hardLimits.length > 0}
				<div class="stack-sm">
					<span class="field-label">{t('limits.hard')}</span>
					<ul class="plain-list">
						{#each hardLimits as h}<li>{h}</li>{/each}
					</ul>
				</div>
			{/if}
			{#if softLimits.length > 0}
				<div class="stack-sm">
					<span class="field-label">{t('limits.soft')}</span>
					<ul class="plain-list">
						{#each softLimits as s}<li>{s}</li>{/each}
					</ul>
				</div>
			{/if}
			{#if limitsNotes}
				<p class="small" style="margin: 0;">{limitsNotes}</p>
			{/if}
			{#if hardLimits.length === 0 && softLimits.length === 0 && !limitsNotes}
				<p class="small muted" style="margin: 0;">{t('history.empty')}</p>
			{/if}
			{#if limitsNeedAck}
				<button type="button" class="btn btn-primary" style="align-self: flex-start;" onclick={ackLimits} disabled={ackingLimits}>
					{#if ackingLimits}<span class="spinner" aria-hidden="true"></span>{/if}
					<span>{t('limits.ack')}</span>
				</button>
			{/if}
		{/if}
	</section>

	<!-- Meta ("how we play") -->
	<section class="card stack">
		<h2 class="sec-heading">{t('meta.title')}</h2>
		<form class="stack" onsubmit={saveMeta}>
			<div class="row">
				<div class="field" style="flex: 2;">
					<label for="meta-pts">{t('meta.points_name')}</label>
					<input id="meta-pts" class="input" type="text" placeholder={t('context.points_default')} bind:value={pointsName} />
				</div>
				<div class="field" style="flex: 2;">
					<label for="meta-pts-one">{t('meta.points_name_one')}</label>
					<input id="meta-pts-one" class="input" type="text" placeholder={t('context.points_default_one')} bind:value={pointsNameOne} />
				</div>
				<div class="field" style="flex: 1;">
					<label for="meta-glyph">{t('meta.points_glyph')}</label>
					<input id="meta-glyph" class="input" type="text" placeholder="🦴" bind:value={pointsGlyph} />
				</div>
			</div>

			<div class="row">
				<div class="field" style="flex: 1;">
					<label for="meta-pet">{t('meta.pet_name')}</label>
					<input id="meta-pet" class="input" type="text" placeholder={t('claim.pet_default')} bind:value={petName} />
				</div>
				<div class="field" style="flex: 1;">
					<label for="meta-dom">{t('meta.dom_title')}</label>
					<input id="meta-dom" class="input" type="text" placeholder={t('meta.dom_default')} bind:value={domTitle} />
				</div>
			</div>

			<div class="field">
				<label for="meta-praise">{t('meta.praise')}</label>
				<input id="meta-praise" class="input" type="text" placeholder={t('meta.praise_placeholder')} bind:value={praise} />
				<span class="field-hint">{t('meta.praise_hint', { pet: '{pet}' })}</span>
			</div>

			<div class="field">
				<label for="meta-species">{t('meta.species')}</label>
				<select id="meta-species" class="select" bind:value={speciesKind}>
					{#each BUILTIN_SPECIES as sp}
						<option value={sp}>{t(`species.${sp}`)}</option>
					{/each}
					<option value="custom">{t('species.custom')}</option>
				</select>
			</div>

			{#if speciesKind === 'custom'}
				<div class="field">
					<label for="meta-custom-sp">{t('species.custom')}</label>
					<input id="meta-custom-sp" class="input" type="text" bind:value={customSpecies} />
				</div>
			{/if}

			{#if isDom}
				<div class="field">
					<label for="meta-tz">{t('meta.timezone')}</label>
					<input id="meta-tz" class="input mono" type="text" bind:value={tzInput} />
					<span class="field-hint">{t('meta.tz_hint')}</span>
				</div>
			{:else}
				<p class="small muted" style="margin: 0;">{t('meta.timezone')}: <span class="mono">{ctx.tz}</span></p>
			{/if}

			<button type="submit" class="btn btn-primary" style="align-self: flex-start;" disabled={savingMeta}>
				{#if savingMeta}<span class="spinner" aria-hidden="true"></span>{/if}
				<span>{t('common.save')}</span>
			</button>
		</form>
	</section>

	<!-- Safety & space controls -->
	<section class="card stack">
		<div class="row-wrap">
			{#if isPaused}
				<button type="button" class="btn btn-primary btn-sm" onclick={togglePause} disabled={actionBusy}>
					<Icon name="play" size={16} />
					<span>{t('pause.resume')}</span>
				</button>
			{:else}
				<button type="button" class="btn btn-tonal btn-sm" onclick={() => (pauseModal = true)} disabled={actionBusy}>
					<Icon name="pause" size={16} />
					<span>{t('pause.action')}</span>
				</button>
			{/if}

			{#if !isSolo && ctx.partner}
				<button type="button" class="btn btn-outline btn-sm" onclick={openSafety}>
					<Icon name="shield" size={16} />
					<span>{t('safety.title')}</span>
				</button>
				<button type="button" class="btn btn-outline btn-sm" onclick={() => (reportModal = true)}>
					<Icon name="flag" size={16} />
					<span>{t('report.action')}</span>
				</button>
				{#if ctx.partner.username}
					<button type="button" class="btn btn-danger-tonal btn-sm" onclick={() => (blockModal = true)}>
						{t('request.block', { username: ctx.partner.username })}
					</button>
				{/if}
			{/if}

			<button type="button" class="btn btn-danger btn-sm" onclick={() => (leaveModal = true)}>
				<Icon name="logout" size={16} />
				<span>{t('leave.action')}</span>
			</button>
		</div>
	</section>
</div>

<Modal open={pauseModal} title={t('pause.title')} onClose={() => (pauseModal = false)}>
	<p class="small muted" style="margin: 0;">{t('pause.body')}</p>
	<div class="row-between" style="justify-content: flex-end;">
		<button type="button" class="btn btn-ghost" onclick={() => (pauseModal = false)}>{t('common.cancel')}</button>
		<button type="button" class="btn btn-primary" onclick={togglePause} disabled={actionBusy}>
			{t('pause.action')}
		</button>
	</div>
</Modal>

<Modal open={leaveModal} title={t('leave.title')} onClose={() => (leaveModal = false)}>
	<p class="small muted" style="margin: 0;">{t('leave.body')}</p>
	<div class="row-between" style="justify-content: flex-end;">
		<button type="button" class="btn btn-ghost" onclick={() => (leaveModal = false)}>{t('common.cancel')}</button>
		<button type="button" class="btn btn-danger" onclick={doLeave} disabled={actionBusy}>
			{t('leave.confirm')}
		</button>
	</div>
</Modal>

<Modal open={safetyModal} title={t('safety.title')} onClose={() => (safetyModal = false)}>
	<p class="small muted" style="margin: 0;">{t('safety.body', { username: partnerName })}</p>
	{#if safetyDigits}
		<div class="card-elevated mono safety-box">{safetyDigits}</div>
		<button
			type="button"
			class="btn btn-tonal btn-sm"
			style="align-self: flex-start;"
			onclick={async () => {
				if (safetyDigits && (await copyToClipboard(safetyDigits))) {
					toast.show(t('common.copied'));
				}
			}}
		>
			<Icon name="copy" size={15} />
			<span>{t('common.copy')}</span>
		</button>
	{/if}
</Modal>

<Modal open={reportModal} title={t('report.title', { username: partnerName })} onClose={() => (reportModal = false)}>
	<p class="small muted" style="margin: 0;">{t('report.body')}</p>
	<form class="stack" onsubmit={doReport}>
		<div class="field">
			<label for="rep-cat">{t('report.action')}</label>
			<select id="rep-cat" class="select" bind:value={reportCategory}>
				{#each REPORT_CATEGORIES as cat}
					<option value={cat}>{t(`report.category_${cat}`)}</option>
				{/each}
			</select>
		</div>
		<label class="checkbox-row">
			<input type="checkbox" bind:checked={reportIncludeHistory} />
			<span class="small">{t('report.include')}</span>
		</label>
		<div class="field">
			<label for="rep-note">{t('checkin.note')} ({t('common.optional')})</label>
			<textarea id="rep-note" class="textarea" bind:value={reportNote}></textarea>
		</div>
		<div class="row-between" style="justify-content: flex-end;">
			<button type="button" class="btn btn-ghost" onclick={() => (reportModal = false)}>{t('common.cancel')}</button>
			<button type="submit" class="btn btn-danger" disabled={actionBusy}>
				{#if actionBusy}<span class="spinner" aria-hidden="true"></span>{/if}
				<span>{t('report.action')}</span>
			</button>
		</div>
	</form>
</Modal>

<Modal open={blockModal} title={t('block.title', { username: partnerName })} onClose={() => (blockModal = false)}>
	<p class="small muted" style="margin: 0;">{t('block.body')}</p>
	<div class="row-between" style="justify-content: flex-end;">
		<button type="button" class="btn btn-ghost" onclick={() => (blockModal = false)}>{t('common.cancel')}</button>
		<button type="button" class="btn btn-danger" onclick={doBlock} disabled={actionBusy}>
			{t('block.confirm')}
		</button>
	</div>
</Modal>

<style>
	.sec-heading {
		margin: 0;
		font-size: 1.15rem;
		font-weight: 750;
	}
	.plain-list {
		margin: 0;
		padding-left: 20px;
		display: flex;
		flex-direction: column;
		gap: 4px;
		font-size: 0.92rem;
	}
	.safety-box {
		font-size: 1.05rem;
		font-weight: 700;
		letter-spacing: 0.08em;
		line-height: 1.8;
		text-align: center;
		word-spacing: 0.5em;
		user-select: all;
	}
</style>
