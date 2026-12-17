<script lang="ts">
	import { goto } from '$app/navigation';
	import { formatError } from '$lib/api/errors';
	import { isContextPaused, isContextSolo } from '$lib/api/types';
	import ErrorBanner from '$lib/components/ErrorBanner.svelte';
	import { formatBalance } from '$lib/components/helpers';
	import Icon from '$lib/components/Icon.svelte';
	import Modal from '$lib/components/Modal.svelte';
	import { app } from '$lib/data/appContext.svelte';
	import type { HomeSnapshot } from '$lib/data/homeRepo';
	import { t } from '$lib/i18n';
	import { onMount } from 'svelte';

	let snapshot = $state<HomeSnapshot | null>(null);
	let loading = $state(true);
	let error = $state<string | null>(null);
	let soloModalOpen = $state(false);
	let creatingSolo = $state(false);

	let postRecoveryPrompt = $derived(
		app.sessionState.status === 'unlocked' && app.sessionState.postRecoveryPrompt
	);

	async function load() {
		loading = true;
		error = null;
		try {
			snapshot = await app.home.loadHome();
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

	async function dismissNotice(id: string) {
		try {
			await app.home.dismissNotice(id);
			if (snapshot) {
				snapshot = {
					...snapshot,
					notices: snapshot.notices.filter((n) => n.id !== id)
				};
			}
		} catch (err) {
			error = formatError(err);
		}
	}

	async function startSolo() {
		creatingSolo = true;
		error = null;
		try {
			const ctx = await app.home.createSolo();
			soloModalOpen = false;
			await goto(`/contexts/${ctx.id}`);
		} catch (err) {
			error = formatError(err);
		} finally {
			creatingSolo = false;
		}
	}

	function roleLabel(role: string): string {
		if (role === 'dom') return t('home.role_dom');
		if (role === 'sub') return t('home.role_sub');
		return t('home.role_solo');
	}
</script>

<main class="app-shell">
	<header class="topbar">
		<div class="topbar-left">
			<Icon name="pets" size={26} />
			<h1 class="topbar-title">{t('home.title')}</h1>
		</div>
		<div class="topbar-actions">
			<a href="/requests" class="icon-btn" aria-label={t('request.inbox_title')}>
				<Icon name="mail" size={22} />
				{#if snapshot && snapshot.incomingRequestCount > 0}
					<span class="badge-dot">{snapshot.incomingRequestCount}</span>
				{/if}
			</a>
			<button
				type="button"
				class="icon-btn"
				aria-label={t('common.retry')}
				onclick={load}
				disabled={loading}
			>
				<Icon name="refresh" size={20} />
			</button>
			<a href="/settings" class="icon-btn" aria-label={t('settings.title')}>
				<Icon name="settings" size={22} />
			</a>
		</div>
	</header>

	<ErrorBanner message={error} />

	{#if postRecoveryPrompt}
		<section class="card-primary">
			<div class="stack-sm">
				<strong>{t('signin.post_recovery_title')}</strong>
				<p class="small" style="margin: 0;">{t('signin.post_recovery_body')}</p>
			</div>
			<div class="row-wrap">
				<a
					href="/settings"
					class="btn btn-primary btn-sm"
					onclick={() => app.session.dismissPostRecoveryPrompt()}
				>
					{t('settings.security')}
				</a>
				<button
					type="button"
					class="btn btn-ghost btn-sm"
					onclick={() => app.session.dismissPostRecoveryPrompt()}
				>
					{t('signin.skip')}
				</button>
			</div>
		</section>
	{/if}

	{#if snapshot && snapshot.incomingRequestCount > 0}
		<a href="/requests" class="card-secondary card-clickable" style="text-decoration: none;">
			<div class="row-between">
				<div class="row">
					<Icon name="mail" size={20} />
					<strong>{t('home.requests', { count: snapshot.incomingRequestCount })}</strong>
				</div>
				<Icon name="chevron_right" size={20} />
			</div>
		</a>
	{/if}

	{#if snapshot && snapshot.notices.length > 0}
		<section class="stack-sm" aria-label={t('home.notices')}>
			{#each snapshot.notices as notice (notice.id)}
				<div class="card row-between">
					<span class="small">
						{notice.kind === 'partner_left' ? t('leave.partner_left') : notice.kind}
					</span>
					<button
						type="button"
						class="btn btn-ghost btn-sm"
						onclick={() => dismissNotice(notice.id)}
					>
						{t('common.close')}
					</button>
				</div>
			{/each}
		</section>
	{/if}

	{#if loading && !snapshot}
		<div class="empty-state">
			<span class="spinner" aria-hidden="true"></span>
			<span>{t('common.loading')}</span>
		</div>
	{:else if snapshot && snapshot.contexts.length === 0}
		<section class="card empty-state">
			<Icon name="pets" size={44} />
			<h2 style="margin: 0; font-size: 1.2rem; color: var(--on-surface);">{t('home.empty_title')}</h2>
			<p class="small" style="margin: 0; max-width: 340px;">{t('home.empty_body')}</p>
			<div class="row-wrap" style="justify-content: center; margin-top: 8px;">
				<a href="/requests?tab=send" class="btn btn-primary">
					<Icon name="people" size={18} />
					<span>{t('home.new_request')}</span>
				</a>
				<button type="button" class="btn btn-tonal" onclick={() => (soloModalOpen = true)}>
					<Icon name="person" size={18} />
					<span>{t('home.new_solo')}</span>
				</button>
			</div>
		</section>
	{:else if snapshot}
		<section class="stack" aria-label={t('home.title')}>
			{#each snapshot.contexts as item (item.context.id)}
				{@const ctx = item.context}
				<a
					href={`/contexts/${ctx.id}`}
					class="card card-clickable"
					style="text-decoration: none; color: inherit;"
				>
					<div class="row-between">
						<div class="stack-sm" style="min-width: 0;">
							<div class="row" style="gap: 8px;">
								<Icon name={isContextSolo(ctx) ? 'person' : 'pets'} size={20} />
								<strong style="font-size: 1.08rem;">
									{#if isContextSolo(ctx)}
										{t('solo.title')}
									{:else}
										@{ctx.partner?.username ?? '?'}
									{/if}
								</strong>
							</div>
							<div class="row-wrap">
								<span class="pill pill-primary">{roleLabel(ctx.role)}</span>
								{#if isContextPaused(ctx)}
									<span class="pill pill-warning">{t('home.paused')}</span>
								{/if}
							</div>
						</div>
						<div class="row" style="gap: 6px;">
							<span class="pill pill-points">{formatBalance(ctx.balance, item.meta)}</span>
							<Icon name="chevron_right" size={20} />
						</div>
					</div>
				</a>
			{/each}
		</section>

		<div class="row-wrap" style="margin-top: 4px;">
			<a href="/requests?tab=send" class="btn btn-primary">
				<Icon name="people" size={18} />
				<span>{t('home.new_request')}</span>
			</a>
			<button type="button" class="btn btn-tonal" onclick={() => (soloModalOpen = true)}>
				<Icon name="person" size={18} />
				<span>{t('home.new_solo')}</span>
			</button>
		</div>
	{/if}
</main>

<Modal open={soloModalOpen} title={t('solo.title')} onClose={() => (soloModalOpen = false)}>
	<p class="small muted" style="margin: 0;">{t('solo.body')}</p>
	<div class="row-between" style="justify-content: flex-end;">
		<button type="button" class="btn btn-ghost" onclick={() => (soloModalOpen = false)}>
			{t('common.cancel')}
		</button>
		<button type="button" class="btn btn-primary" onclick={startSolo} disabled={creatingSolo}>
			{#if creatingSolo}<span class="spinner" aria-hidden="true"></span>{/if}
			<span>{t('solo.start')}</span>
		</button>
	</div>
</Modal>
