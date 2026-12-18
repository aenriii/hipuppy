<script lang="ts">
	import { ApiError } from '$lib/api/errors';
	import type {
		AdminAuditOut,
		AdminMeOut,
		AdminReportOut,
		AdminStatsOut
	} from '$lib/api/types';
	import { copyToClipboard, formatTimestamp } from '$lib/components/helpers';
	import { ModerationKey } from '$lib/core';
	import { app } from '$lib/data/appContext.svelte';
	import { themeStore } from '$lib/theme/store.svelte';
	import { onDestroy, onMount } from 'svelte';

	type AdminTab = 'stats' | 'reports' | 'ban' | 'audit' | 'keygen';
	type ReportFilter = 'open' | 'actioned' | 'dismissed' | 'any';

	const SEED_SESSION_KEY = 'hipuppy_admin_mod_seed';
	const decoder = new TextDecoder();

	let authState = $state<'loading' | 'signed_out' | 'disabled' | 'authed'>('loading');
	let me = $state<AdminMeOut | null>(null);
	let tab = $state<AdminTab>('stats');
	let error = $state<string | null>(null);
	let notice = $state<string | null>(null);

	// Data
	let stats = $state<AdminStatsOut | null>(null);
	let reportFilter = $state<ReportFilter>('open');
	let reports = $state<AdminReportOut[]>([]);
	let auditRows = $state<AdminAuditOut[]>([]);
	let loadingData = $state(false);

	// Moderation key (in-memory only, optionally persisted in sessionStorage)
	let seedInput = $state('');
	let persistSeedInSession = $state(false);
	let modKey: ModerationKey | null = null;
	let loadedPubKey = $state<string | null>(null);
	let seedError = $state<string | null>(null);

	// Report resolution state
	let banChecks = $state<Record<string, boolean>>({});
	let resolvingId = $state<string | null>(null);

	// Ban/unban tool
	let banAccountId = $state('');
	let banBusy = $state(false);

	// Key generator tool
	let generatedSeed = $state<string | null>(null);
	let generatedPubKey = $state<string | null>(null);
	let showKeygenWhenSignedOut = $state(false);

	let keyMismatch = $derived(
		loadedPubKey !== null &&
			me !== null &&
			me.moderation_key !== null &&
			me.moderation_key !== loadedPubKey
	);

	function freeModKey() {
		if (modKey) {
			try {
				modKey.free();
			} catch {
				// ignore
			}
			modKey = null;
		}
		loadedPubKey = null;
	}

	function loadSeed(rawSeed: string, saveToSession: boolean) {
		seedError = null;
		const trimmed = rawSeed.trim();
		if (!trimmed) {
			seedError = 'Enter a moderation key seed.';
			return;
		}
		try {
			const parsed = ModerationKey.fromSeed(trimmed);
			freeModKey();
			modKey = parsed;
			loadedPubKey = parsed.publicKey();
			if (saveToSession && typeof sessionStorage !== 'undefined') {
				sessionStorage.setItem(SEED_SESSION_KEY, trimmed);
			}
			seedInput = '';
		} catch (err) {
			seedError = err instanceof Error ? err.message : 'Invalid moderation key seed';
		}
	}

	function clearLoadedSeed() {
		freeModKey();
		seedInput = '';
		seedError = null;
		if (typeof sessionStorage !== 'undefined') {
			sessionStorage.removeItem(SEED_SESSION_KEY);
		}
	}

	type Evidence = Record<string, unknown>;
	function openEvidence(
		sealed: string
	): { ok: true; data: Evidence | null; text: string } | { ok: false; error: string } {
		if (!modKey) {
			return { ok: false, error: 'Load moderation seed above to decrypt evidence.' };
		}
		try {
			const bytes = modKey.open('report', sealed);
			const raw = decoder.decode(bytes);
			try {
				const data = JSON.parse(raw);
				const obj = data && typeof data === 'object' && !Array.isArray(data) ? (data as Evidence) : null;
				return { ok: true, data: obj, text: JSON.stringify(data, null, 2) };
			} catch {
				return { ok: true, data: null, text: raw };
			}
		} catch (err) {
			return {
				ok: false,
				error: err instanceof Error ? err.message : 'Failed to decrypt evidence'
			};
		}
	}

	function generateModKey() {
		const k = ModerationKey.generate();
		try {
			generatedSeed = k.seed();
			generatedPubKey = k.publicKey();
		} finally {
			k.free();
		}
	}

	async function checkSession() {
		authState = 'loading';
		error = null;
		try {
			me = await app.adminApi.me();
			authState = 'authed';
			await loadTab('stats');
		} catch (err) {
			if (err instanceof ApiError && err.status === 401) {
				authState = 'signed_out';
			} else if (err instanceof ApiError && (err.status === 503 || err.code === 'admin_disabled')) {
				authState = 'disabled';
			} else {
				authState = 'signed_out';
				error = err instanceof Error ? err.message : String(err);
			}
		}
	}

	async function loadTab(next: AdminTab) {
		tab = next;
		error = null;
		notice = null;
		if (next === 'ban' || next === 'keygen') return;
		loadingData = true;
		try {
			if (next === 'stats') {
				stats = await app.adminApi.stats();
			} else if (next === 'reports') {
				reports = await app.adminApi.reports(reportFilter);
			} else if (next === 'audit') {
				auditRows = await app.adminApi.audit();
			}
		} catch (err) {
			if (err instanceof ApiError && err.status === 401) {
				authState = 'signed_out';
				me = null;
			} else {
				error = err instanceof Error ? err.message : String(err);
			}
		} finally {
			loadingData = false;
		}
	}

	async function reloadReports() {
		loadingData = true;
		error = null;
		try {
			reports = await app.adminApi.reports(reportFilter);
		} catch (err) {
			error = err instanceof Error ? err.message : String(err);
		} finally {
			loadingData = false;
		}
	}

	async function resolveReport(report: AdminReportOut, status: 'actioned' | 'dismissed') {
		resolvingId = report.id;
		error = null;
		notice = null;
		const shouldBan = Boolean(banChecks[report.id]) && Boolean(report.reported_id);
		try {
			await app.adminApi.resolveReport(report.id, status, shouldBan);
			notice = `Report ${status === 'actioned' ? 'actioned' : 'dismissed'}${shouldBan ? `; @${report.reported_username ?? report.reported_id} banned` : ''}.`;
			await reloadReports();
		} catch (err) {
			error = err instanceof Error ? err.message : String(err);
		} finally {
			resolvingId = null;
		}
	}

	async function toggleAccountBan(accountId: string, banned: boolean) {
		banBusy = true;
		error = null;
		notice = null;
		try {
			await app.adminApi.setBanned(accountId.trim(), banned);
			notice = `Account ${accountId.trim()} ${banned ? 'banned' : 'unbanned'}.`;
			if (tab === 'reports') {
				await reloadReports();
			}
		} catch (err) {
			error = err instanceof Error ? err.message : String(err);
		} finally {
			banBusy = false;
		}
	}

	async function adminLogout() {
		try {
			await app.adminApi.logout();
		} catch {
			// ignore
		}
		clearLoadedSeed();
		me = null;
		authState = 'signed_out';
	}

	const KNOWN_EVIDENCE = new Set(['category', 'note', 'context_id', 'actions', 'recent_completions', 'recent_checkins']);
	function list(e: Evidence, key: string): Record<string, unknown>[] {
		const v = e[key];
		return Array.isArray(v) ? (v.filter((x) => x && typeof x === 'object') as Record<string, unknown>[]) : [];
	}
	function str(v: unknown): string | null {
		return typeof v === 'string' && v.length > 0 ? v : null;
	}
	function extraKeys(e: Evidence): string[] {
		return Object.keys(e).filter((k) => !KNOWN_EVIDENCE.has(k));
	}

	function formatBytes(n: number): string {
		if (n < 1024) return `${n} B`;
		if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KiB`;
		if (n < 1024 * 1024 * 1024) return `${(n / (1024 * 1024)).toFixed(2)} MiB`;
		return `${(n / (1024 * 1024 * 1024)).toFixed(2)} GiB`;
	}

	onMount(() => {
		themeStore.init();
		if (typeof sessionStorage !== 'undefined') {
			const saved = sessionStorage.getItem(SEED_SESSION_KEY);
			if (saved) {
				persistSeedInSession = true;
				loadSeed(saved, false);
			}
		}
		void checkSession();
	});

	onDestroy(() => {
		freeModKey();
	});
</script>

{#snippet copyField(id: string, label: string, value: string)}
	<div class="field">
		<label class="field-label" for={id}>{label}</label>
		<div class="row">
			<input {id} class="input mono" readonly {value} />
			<button type="button" class="btn btn-outline btn-sm" onclick={() => copyToClipboard(value)}>Copy</button>
		</div>
	</div>
{/snippet}

{#snippet keygen()}
	<p class="muted small">
		Makes a fresh moderation keypair in this browser. Put the public key in
		<code class="mono">HIPUPPY_MODERATION_KEY</code> on the server and keep the seed in a password manager.
		The seed is shown once and never leaves this tab.
	</p>
	<div><button type="button" class="btn btn-primary" onclick={generateModKey}>Generate keypair</button></div>
	{#if generatedSeed && generatedPubKey}
		{@render copyField('kg-seed', 'Secret seed (save it now)', generatedSeed)}
		{@render copyField('kg-pub', 'Public key', generatedPubKey)}
		<div>
			<button type="button" class="btn btn-ghost btn-sm" onclick={() => { generatedSeed = null; generatedPubKey = null; }}>
				Clear from screen
			</button>
		</div>
	{/if}
{/snippet}

{#snippet evidenceView(e: Evidence)}
	<div class="stack-sm">
		{#if str(e.note)}
			<blockquote class="quote">“{str(e.note)}”</blockquote>
		{/if}
		{#if list(e, 'actions').length}
			<div class="ev-section">
				<h4>Tasks in this context</h4>
				<ul class="ev-list">
					{#each list(e, 'actions') as a, i (i)}
						<li><strong>{str(a.title) ?? '(untitled)'}</strong>{#if str(a.description)}<span class="muted"> · {str(a.description)}</span>{/if}</li>
					{/each}
				</ul>
			</div>
		{/if}
		{#if list(e, 'recent_completions').length}
			<div class="ev-section">
				<h4>Recent claims</h4>
				<ul class="ev-list">
					{#each list(e, 'recent_completions') as c, i (i)}
						<li>
							<span class="muted small ev-time">{str(c.created_at) ? formatTimestamp(str(c.created_at)!) : ''}</span>
							{#if str(c.note)}{str(c.note)}{:else}<span class="muted">no note</span>{/if}
							{#if str(c.void_reason)}<span class="pill pill-warning">voided: {str(c.void_reason)}</span>{/if}
						</li>
					{/each}
				</ul>
			</div>
		{/if}
		{#if list(e, 'recent_checkins').length}
			<div class="ev-section">
				<h4>Recent check-ins</h4>
				<ul class="ev-list">
					{#each list(e, 'recent_checkins') as c, i (i)}
						<li>
							<span class="muted small ev-time">{str(c.created_at) ? formatTimestamp(str(c.created_at)!) : ''}</span>
							<span class="pill">{str(c.mood) ?? '?'}</span>
							{#if str(c.note)}{str(c.note)}{/if}
						</li>
					{/each}
				</ul>
			</div>
		{/if}
		{#if extraKeys(e).length}
			<details>
				<summary class="small muted">Other fields ({extraKeys(e).join(', ')})</summary>
				<pre class="mono raw">{JSON.stringify(Object.fromEntries(extraKeys(e).map((k) => [k, e[k]])), null, 2)}</pre>
			</details>
		{/if}
	</div>
{/snippet}

<div class="admin-shell">
	<header class="topbar">
		<div class="stack-sm" style="gap: 2px;">
			<h1 class="title">hi puppy! admin</h1>
			{#if me}
				<span class="muted small">Signed in as <strong>{me.name ?? me.sub}</strong> <code class="mono">{me.sub}</code></span>
			{/if}
		</div>
		{#if authState === 'authed'}
			<button type="button" class="btn btn-outline btn-sm" onclick={adminLogout}>Sign out</button>
		{/if}
	</header>

	{#if error}
		<div class="card card-error small" role="alert">{error}</div>
	{/if}
	{#if notice}
		<div class="card card-primary small" role="status">{notice}</div>
	{/if}

	{#if authState === 'loading'}
		<div class="card"><span class="muted">Checking admin session…</span></div>
	{:else if authState === 'disabled'}
		<div class="card">
			<h2>Admin panel disabled</h2>
			<p class="muted">This server has no admin OIDC configured.</p>
		</div>
	{:else if authState === 'signed_out'}
		<div class="card signin">
			<h2>Moderators only</h2>
			<p class="muted">Sign in with an allow-listed id.loveh.art account. Nothing here can read user data; reports are decrypted in your browser with the moderation key.</p>
			<div><a href={app.adminApi.loginUrl} class="btn btn-primary">Sign in with id.loveh.art</a></div>
		</div>
		<div class="card">
			<button type="button" class="btn btn-ghost btn-sm" style="align-self: flex-start;" onclick={() => (showKeygenWhenSignedOut = !showKeygenWhenSignedOut)}>
				{showKeygenWhenSignedOut ? 'Hide' : 'Show'} moderation key generator
			</button>
			{#if showKeygenWhenSignedOut}{@render keygen()}{/if}
		</div>
	{:else if authState === 'authed' && me}
		<div class="tabs" role="tablist" aria-label="Admin sections">
			{#each [['stats', 'Stats'], ['reports', 'Reports'], ['ban', 'Bans'], ['audit', 'Audit log'], ['keygen', 'Moderation key']] as [id, label] (id)}
				<button type="button" role="tab" class="tab-btn" aria-selected={tab === id} onclick={() => loadTab(id as AdminTab)}>
					{label}{#if id === 'reports' && stats && stats.open_reports > 0}<span class="count">{stats.open_reports}</span>{/if}
				</button>
			{/each}
		</div>

		{#if keyMismatch}
			<div class="card card-error small" role="alert">
				The loaded seed's public key (<code class="mono">{loadedPubKey}</code>) doesn't match the server's
				(<code class="mono">{me.moderation_key}</code>). Reports sealed to the server's key won't open.
			</div>
		{/if}

		{#if tab === 'stats'}
			<section class="card">
				<div class="row-between">
					<h2>Totals</h2>
					<button type="button" class="btn btn-ghost btn-sm" onclick={() => loadTab('stats')} disabled={loadingData}>Refresh</button>
				</div>
				{#if loadingData && !stats}
					<span class="muted">Loading…</span>
				{:else if stats}
					<div class="stats-grid">
						{#each [['Accounts', stats.accounts], ['New this week', stats.accounts_7d], ['Contexts', stats.contexts], ['Solo contexts', stats.solo_contexts], ['Claims this week', stats.completions_7d], ['Open reports', stats.open_reports], ['Blobs', stats.blobs], ['Blob storage', formatBytes(stats.blob_bytes)]] as [label, val] (label)}
							<div class="stat" class:stat-alert={label === 'Open reports' && Number(val) > 0}>
								<span class="muted small">{label}</span>
								<span class="stat-val">{val}</span>
							</div>
						{/each}
					</div>
					<p class="muted small">Counts only. There is deliberately no way to look people up from here.</p>
				{/if}
			</section>
		{:else if tab === 'reports'}
			<section class="card">
				<div class="row-between">
					<h2>Moderation key</h2>
					{#if loadedPubKey}<span class="pill pill-success">loaded</span>{:else}<span class="pill pill-warning">not loaded</span>{/if}
				</div>
				{#if loadedPubKey}
					<div class="row-between">
						<span class="small muted">Public key <code class="mono">{loadedPubKey}</code></span>
						<button type="button" class="btn btn-danger-tonal btn-sm" onclick={clearLoadedSeed}>Forget seed</button>
					</div>
				{:else}
					<p class="small muted">Paste the seed to decrypt report evidence. It stays in this tab.</p>
					<form class="row-wrap" onsubmit={(e) => { e.preventDefault(); loadSeed(seedInput, persistSeedInSession); }}>
						<input class="input mono grow" type="password" placeholder="moderation seed" autocomplete="off" bind:value={seedInput} />
						<button type="submit" class="btn btn-primary">Load</button>
					</form>
					<label class="checkbox-row small"><input type="checkbox" bind:checked={persistSeedInSession} /><span>Keep until this tab closes</span></label>
					{#if seedError}<div class="card card-error small">{seedError}</div>{/if}
				{/if}
			</section>

			<section class="stack">
				<div class="row-between">
					<h2>Reports</h2>
					<div class="row">
						<select class="select" style="width: auto;" bind:value={reportFilter} onchange={() => reloadReports()} aria-label="Status">
							<option value="open">Open</option>
							<option value="actioned">Actioned</option>
							<option value="dismissed">Dismissed</option>
							<option value="any">All</option>
						</select>
						<button type="button" class="btn btn-ghost btn-sm" onclick={reloadReports} disabled={loadingData}>Refresh</button>
					</div>
				</div>

				{#if loadingData && reports.length === 0}
					<div class="card"><span class="muted">Loading…</span></div>
				{:else if reports.length === 0}
					<div class="card empty-state"><span class="muted">Nothing {reportFilter === 'any' ? 'here' : reportFilter} right now.</span></div>
				{:else}
					{#each reports as report (report.id)}
						<article class="card">
							<div class="row-between">
								<div class="row-wrap">
									<span class="pill pill-primary">{report.category.replace(/_/g, ' ')}</span>
									<span class="pill" class:pill-warning={report.status === 'open'}>{report.status}</span>
									{#if report.reported_banned}<span class="pill pill-error">banned</span>{/if}
								</div>
								<span class="muted small">{formatTimestamp(report.created_at)}</span>
							</div>
							<div>
								<span class="small muted">Reported account</span>
								<div>
									<strong>{report.reported_username ? `@${report.reported_username}` : '(deleted account)'}</strong>
									{#if report.reported_id}<code class="mono small muted"> {report.reported_id}</code>{/if}
								</div>
							</div>

							{#if report.sealed_evidence}
								{@const dec = openEvidence(report.sealed_evidence)}
								<div class="evidence">
									{#if !dec.ok}
										<span class="muted small">{dec.error}</span>
									{:else if dec.data}
										{@render evidenceView(dec.data)}
									{:else}
										<pre class="mono raw">{dec.text}</pre>
									{/if}
								</div>
							{:else}
								<span class="muted small">No evidence attached.</span>
							{/if}

							{#if report.resolved_at}
								<span class="muted small">Resolved {formatTimestamp(report.resolved_at)} by <code class="mono">{report.resolved_by ?? '?'}</code></span>
							{/if}

							<div class="divider"></div>
							{#if report.status === 'open'}
								<div class="row-between actions">
									{#if report.reported_id && !report.reported_banned}
										<label class="checkbox-row small">
											<input
												type="checkbox"
												checked={Boolean(banChecks[report.id])}
												onchange={(e) => (banChecks = { ...banChecks, [report.id]: (e.currentTarget as HTMLInputElement).checked })}
											/>
											<span>Also ban {report.reported_username ? `@${report.reported_username}` : 'this account'}</span>
										</label>
									{:else}<span></span>{/if}
									<div class="row">
										<button type="button" class="btn btn-ghost" disabled={resolvingId === report.id} onclick={() => resolveReport(report, 'dismissed')}>Dismiss</button>
										<button type="button" class={banChecks[report.id] ? 'btn btn-danger' : 'btn btn-primary'} disabled={resolvingId === report.id} onclick={() => resolveReport(report, 'actioned')}>
											{banChecks[report.id] ? 'Action and ban' : 'Mark actioned'}
										</button>
									</div>
								</div>
							{:else if report.reported_id && report.reported_banned}
								<div><button type="button" class="btn btn-outline btn-sm" disabled={banBusy} onclick={() => toggleAccountBan(report.reported_id!, false)}>Lift ban</button></div>
							{/if}
						</article>
					{/each}
				{/if}
			</section>
		{:else if tab === 'ban'}
			<section class="card">
				<h2>Ban or unban an account</h2>
				<p class="muted small">By account ID (shown on reports). A ban signs the account out everywhere and blocks sign-in; its data is kept until it is deleted.</p>
				<form class="row-wrap" onsubmit={(e) => { e.preventDefault(); if (banAccountId.trim()) void toggleAccountBan(banAccountId, true); }}>
					<input class="input mono grow" type="text" placeholder="account ID" required bind:value={banAccountId} disabled={banBusy} />
					<button type="button" class="btn btn-outline" disabled={banBusy || !banAccountId.trim()} onclick={() => toggleAccountBan(banAccountId, false)}>Unban</button>
					<button type="submit" class="btn btn-danger" disabled={banBusy || !banAccountId.trim()}>Ban</button>
				</form>
			</section>
		{:else if tab === 'audit'}
			<section class="card">
				<div class="row-between">
					<h2>Audit log</h2>
					<button type="button" class="btn btn-ghost btn-sm" onclick={() => loadTab('audit')} disabled={loadingData}>Refresh</button>
				</div>
				{#if loadingData && auditRows.length === 0}
					<span class="muted">Loading…</span>
				{:else if auditRows.length === 0}
					<span class="muted">No entries yet.</span>
				{:else}
					<div class="table-wrap">
						<table>
							<thead><tr><th>When</th><th>Admin</th><th>Action</th><th>Target</th><th>Details</th></tr></thead>
							<tbody>
								{#each auditRows as row (row.id)}
									<tr>
										<td class="nowrap">{formatTimestamp(row.created_at)}</td>
										<td><code class="mono">{row.admin_sub}</code></td>
										<td><span class="pill">{row.action.replace(/_/g, ' ')}</span></td>
										<td><code class="mono small">{row.target ?? '—'}</code></td>
										<td><code class="mono small">{row.details ? JSON.stringify(row.details) : '—'}</code></td>
									</tr>
								{/each}
							</tbody>
						</table>
					</div>
				{/if}
			</section>
		{:else if tab === 'keygen'}
			<section class="card">
				<h2>Moderation key</h2>
				{@render keygen()}
			</section>
		{/if}
	{/if}
</div>

<style>
	.admin-shell {
		max-width: 960px;
		margin: 0 auto;
		padding: 20px 20px 64px;
		display: flex;
		flex-direction: column;
		gap: 16px;
	}
	.title {
		margin: 0;
		font-size: 1.4rem;
	}
	h2 {
		margin: 0;
		font-size: 1.1rem;
	}
	h4 {
		margin: 0 0 4px;
		font-size: 0.85rem;
		color: var(--on-surface-variant);
		font-weight: 650;
	}
	.signin {
		max-width: 520px;
	}
	.tabs {
		align-self: flex-start;
	}
	.count {
		margin-left: 6px;
		padding: 0 7px;
		border-radius: var(--radius-pill);
		background: var(--error);
		color: var(--on-error);
		font-size: 0.75rem;
	}
	.grow {
		flex: 1;
		min-width: 220px;
	}
	.stats-grid {
		display: grid;
		grid-template-columns: repeat(auto-fill, minmax(160px, 1fr));
		gap: 10px;
	}
	.stat {
		display: flex;
		flex-direction: column;
		gap: 2px;
		padding: 12px 14px;
		border-radius: var(--radius-md);
		background: var(--surface-container);
	}
	.stat-alert {
		background: var(--error-container);
		color: var(--on-error-container);
	}
	.stat-val {
		font-size: 1.6rem;
		font-weight: 750;
	}
	.evidence {
		padding: 12px 14px;
		border-radius: var(--radius-md);
		background: var(--surface-container);
	}
	.quote {
		margin: 0;
		padding-left: 12px;
		border-left: 3px solid var(--primary);
		font-style: italic;
	}
	.ev-list {
		margin: 0;
		padding: 0;
		list-style: none;
		display: flex;
		flex-direction: column;
		gap: 4px;
	}
	.ev-list li {
		display: flex;
		gap: 8px;
		align-items: baseline;
		flex-wrap: wrap;
	}
	.ev-time {
		min-width: 150px;
	}
	.raw {
		margin: 6px 0 0;
		white-space: pre-wrap;
		word-break: break-word;
		font-size: 0.8rem;
	}
	.actions {
		flex-wrap: wrap;
	}
	.table-wrap {
		overflow-x: auto;
	}
	table {
		width: 100%;
		border-collapse: collapse;
		font-size: 0.88rem;
	}
	th,
	td {
		text-align: left;
		padding: 8px 10px;
		border-bottom: 1px solid var(--outline-variant);
		vertical-align: top;
	}
	th {
		color: var(--on-surface-variant);
		font-weight: 650;
	}
	.nowrap {
		white-space: nowrap;
	}
</style>
