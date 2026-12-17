<script lang="ts">
	import { goto } from '$app/navigation';
	import { page } from '$app/state';
	import { ApiError, formatError } from '$lib/api/errors';
	import type { PersonOut } from '$lib/api/types';
	import ErrorBanner from '$lib/components/ErrorBanner.svelte';
	import Icon from '$lib/components/Icon.svelte';
	import { toast } from '$lib/components/toast.svelte';
	import { app } from '$lib/data/appContext.svelte';
	import type { DecryptedRequest } from '$lib/data/homeRepo';
	import { normalizeUsername } from '$lib/data/rules';
	import { t } from '$lib/i18n';
	import { onMount } from 'svelte';

	let tab = $state<'inbox' | 'send'>(page.url.searchParams.get('tab') === 'send' ? 'send' : 'inbox');
	let requests = $state<DecryptedRequest[]>([]);
	let loading = $state(true);
	let busyId = $state<string | null>(null);
	let error = $state<string | null>(null);

	// Send request state
	let lookupInput = $state('');
	let lookingUp = $state(false);
	let foundPerson = $state<PersonOut | null>(null);
	let notFoundName = $state<string | null>(null);
	let role = $state<'dom' | 'sub'>('sub');
	let message = $state('');
	let sending = $state(false);

	let incoming = $derived(requests.filter((r) => r.raw.direction === 'incoming'));
	let outgoing = $derived(requests.filter((r) => r.raw.direction === 'outgoing'));

	async function load() {
		loading = true;
		error = null;
		try {
			requests = await app.home.loadRequests();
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

	async function doLookup(e: SubmitEvent) {
		e.preventDefault();
		error = null;
		notFoundName = null;
		foundPerson = null;
		const clean = normalizeUsername(lookupInput);
		if (!clean) return;
		lookingUp = true;
		try {
			foundPerson = await app.home.lookupUser(clean);
		} catch (err) {
			if (err instanceof ApiError && err.status === 404) {
				notFoundName = clean;
			} else {
				error = formatError(err);
			}
		} finally {
			lookingUp = false;
		}
	}

	async function doSend(e: SubmitEvent) {
		e.preventDefault();
		if (!foundPerson) return;
		error = null;
		sending = true;
		try {
			await app.home.sendRequest(foundPerson, role, message);
			toast.show(t('request.sent', { username: foundPerson.username }));
			foundPerson = null;
			lookupInput = '';
			message = '';
			tab = 'inbox';
			await load();
		} catch (err) {
			error = formatError(err);
		} finally {
			sending = false;
		}
	}

	async function accept(req: DecryptedRequest) {
		error = null;
		busyId = req.raw.id;
		try {
			const ctx = await app.home.acceptRequest(req.raw);
			await goto(`/contexts/${ctx.id}`);
		} catch (err) {
			error = formatError(err);
		} finally {
			busyId = null;
		}
	}

	async function deny(id: string) {
		error = null;
		busyId = id;
		try {
			await app.home.denyRequest(id);
			await load();
		} catch (err) {
			error = formatError(err);
		} finally {
			busyId = null;
		}
	}

	async function cancel(id: string) {
		error = null;
		busyId = id;
		try {
			await app.home.cancelRequest(id);
			await load();
		} catch (err) {
			error = formatError(err);
		} finally {
			busyId = null;
		}
	}

	async function block(username: string, id: string) {
		error = null;
		busyId = id;
		try {
			await app.home.blockUser(username);
			await load();
		} catch (err) {
			error = formatError(err);
		} finally {
			busyId = null;
		}
	}
</script>

<main class="app-shell">
	<header class="topbar">
		<div class="topbar-left">
			<a href="/" class="icon-btn" aria-label={t('common.back')}>
				<Icon name="back" size={22} />
			</a>
			<h1 class="topbar-title">{t('request.inbox_title')}</h1>
		</div>
	</header>

	<div class="tabs" role="tablist">
		<button
			type="button"
			role="tab"
			class="tab-btn"
			aria-selected={tab === 'inbox'}
			onclick={() => (tab = 'inbox')}
		>
			{t('request.tab_inbox')}
		</button>
		<button
			type="button"
			role="tab"
			class="tab-btn"
			aria-selected={tab === 'send'}
			onclick={() => (tab = 'send')}
		>
			{t('request.tab_send')}
		</button>
	</div>

	<ErrorBanner message={error} />

	{#if tab === 'inbox'}
		{#if loading}
			<div class="empty-state">
				<span class="spinner" aria-hidden="true"></span>
				<span>{t('common.loading')}</span>
			</div>
		{:else if incoming.length === 0 && outgoing.length === 0}
			<section class="card empty-state">
				<Icon name="mail" size={38} />
				<p style="margin: 0;">{t('request.empty')}</p>
				<button type="button" class="btn btn-primary" onclick={() => (tab = 'send')}>
					{t('home.new_request')}
				</button>
			</section>
		{:else}
			<div class="stack">
				{#each incoming as req (req.raw.id)}
					{@const fromUser = req.raw.from_username ?? '?'}
					<article class="card stack">
						<strong>
							{req.raw.from_role === 'dom'
								? t('request.incoming_dom', { username: fromUser })
								: t('request.incoming_sub', { username: fromUser })}
						</strong>
						{#if req.message}
							<p class="card-elevated small" style="margin: 0;">“{req.message}”</p>
						{/if}
						<div class="row-wrap">
							<button
								type="button"
								class="btn btn-primary btn-sm"
								disabled={busyId === req.raw.id}
								onclick={() => accept(req)}
							>
								{#if busyId === req.raw.id}<span class="spinner" aria-hidden="true"></span>{/if}
								<span>{t('request.accept')}</span>
							</button>
							<button
								type="button"
								class="btn btn-outline btn-sm"
								disabled={busyId === req.raw.id}
								onclick={() => deny(req.raw.id)}
							>
								{t('request.deny')}
							</button>
							{#if req.raw.from_username}
								<button
									type="button"
									class="btn btn-danger-tonal btn-sm"
									disabled={busyId === req.raw.id}
									onclick={() => block(req.raw.from_username!, req.raw.id)}
								>
									{t('request.block', { username: req.raw.from_username })}
								</button>
							{/if}
						</div>
					</article>
				{/each}

				{#each outgoing as req (req.raw.id)}
					{@const toUser = req.raw.to_username ?? '?'}
					<article class="card row-between">
						<div class="stack-sm">
							<strong>{t('request.outgoing', { username: toUser })}</strong>
							<span class="pill" style="align-self: flex-start;">
								{req.raw.from_role === 'dom' ? t('request.role_dom') : t('request.role_sub')}
							</span>
						</div>
						<button
							type="button"
							class="btn btn-outline btn-sm"
							disabled={busyId === req.raw.id}
							onclick={() => cancel(req.raw.id)}
						>
							{t('request.cancel')}
						</button>
					</article>
				{/each}
			</div>
		{/if}
	{:else}
		<section class="card stack">
			<h2 style="margin: 0; font-size: 1.2rem;">{t('request.title')}</h2>
			<form class="row" onsubmit={doLookup}>
				<div class="field" style="flex: 1;">
					<label class="sr-only" for="req-lookup">{t('request.username')}</label>
					<input
						id="req-lookup"
						class="input"
						type="text"
						autocapitalize="none"
						spellcheck="false"
						placeholder={t('request.username')}
						bind:value={lookupInput}
						disabled={lookingUp}
					/>
				</div>
				<button type="submit" class="btn btn-tonal" disabled={lookingUp || !lookupInput.trim()}>
					{#if lookingUp}<span class="spinner" aria-hidden="true"></span>{/if}
					<span>{t('request.lookup')}</span>
				</button>
			</form>

			{#if notFoundName}
				<p class="field-error" style="margin: 0;">
					{t('request.not_found', { username: notFoundName })}
				</p>
			{/if}

			{#if foundPerson}
				<div class="card-primary row">
					<Icon name="check" size={20} />
					<strong>{t('request.found', { username: foundPerson.username })}</strong>
				</div>

				<form class="stack" onsubmit={doSend}>
					<div class="stack-sm">
						<span class="field-label">{t('request.role_question')}</span>
						<div class="role-grid">
							<button
								type="button"
								class="card-elevated card-clickable"
								style={role === 'dom' ? 'border-color: var(--primary); background: var(--primary-container);' : ''}
								onclick={() => (role = 'dom')}
							>
								<strong>{t('request.role_dom')}</strong>
								<span class="small muted">{t('request.role_dom_hint')}</span>
							</button>
							<button
								type="button"
								class="card-elevated card-clickable"
								style={role === 'sub' ? 'border-color: var(--primary); background: var(--primary-container);' : ''}
								onclick={() => (role = 'sub')}
							>
								<strong>{t('request.role_sub')}</strong>
								<span class="small muted">{t('request.role_sub_hint')}</span>
							</button>
						</div>
					</div>

					<div class="field">
						<label for="req-msg">{t('request.message')} ({t('common.optional')})</label>
						<textarea
							id="req-msg"
							class="textarea"
							placeholder={t('request.message_hint')}
							bind:value={message}
							disabled={sending}
						></textarea>
					</div>

					<button type="submit" class="btn btn-primary btn-block" disabled={sending}>
						{#if sending}<span class="spinner" aria-hidden="true"></span>{/if}
						<span>{t('request.send')}</span>
					</button>
				</form>
			{/if}
		</section>
	{/if}
</main>

<style>
	.role-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
		gap: 10px;
	}
</style>
