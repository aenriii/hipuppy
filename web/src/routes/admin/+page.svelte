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

	function openEvidence(sealed: string): { ok: true; text: string } | { ok: false; error: string } {
		if (!modKey) {
			return { ok: false, error: 'Load moderation seed above to decrypt evidence.' };
		}
		try {
			const bytes = modKey.open('report', sealed);
			const raw = decoder.decode(bytes);
			try {
				return { ok: true, text: JSON.stringify(JSON.parse(raw), null, 2) };
			} catch {
				return { ok: true, text: raw };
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
			notice = `Report ${report.id} marked ${status}${shouldBan ? ' (account banned)' : ''}.`;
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

	function formatBytes(n: number): string {
		if (n < 1024) return `${n} B`;
		if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KiB`;
		if (n < 1024 * 1024 * 1024) return `${(n / (1024 * 1024)).toFixed(2)} MiB`;
		return `${(n / (1024 * 1024 * 1024)).toFixed(2)} GiB`;
	}

	onMount(() => {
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

<div class="container">
	<header class="header">
		<div>
			<h1>hi puppy! Admin</h1>
			{#if me}
				<div class="meta">
					Signed in as <strong>{me.name ?? me.sub}</strong> (<code>{me.sub}</code>)
				</div>
			{/if}
		</div>
		{#if authState === 'authed'}
			<button type="button" class="btn" onclick={adminLogout}>Sign out</button>
		{/if}
	</header>

	{#if error}
		<div class="banner banner-err" role="alert">{error}</div>
	{/if}
	{#if notice}
		<div class="banner banner-ok" role="status">{notice}</div>
	{/if}

	{#if authState === 'loading'}
		<div class="panel">Checking admin session…</div>
	{:else if authState === 'disabled'}
		<div class="panel">
			<h2>Admin panel disabled</h2>
			<p>The API server does not have admin OIDC configured (<code>admin_disabled</code>).</p>
		</div>
	{:else if authState === 'signed_out'}
		<div class="panel">
			<h2>Authentication required</h2>
			<p>Sign in with your authorized admin account to access moderation tools.</p>
			<a href={app.adminApi.loginUrl} class="btn btn-primary">sign in with id.loveh.art</a>
		</div>

		<div class="panel">
			<button
				type="button"
				class="btn"
				onclick={() => (showKeygenWhenSignedOut = !showKeygenWhenSignedOut)}
			>
				{showKeygenWhenSignedOut ? 'Hide' : 'Show'} moderation key generator
			</button>
			{#if showKeygenWhenSignedOut}
				<div class="keygen-block">
					<p>
						Generates a fresh X25519 moderation keypair locally in your browser. Put
						<code>publicKey</code> in <code>HIPUPPY_MODERATION_KEY</code> on the server, and save
						<code>seed</code> in a password manager (shown once).
					</p>
					<button type="button" class="btn btn-primary" onclick={generateModKey}>
						Generate moderation key
					</button>
					{#if generatedSeed && generatedPubKey}
						<div class="kv">
							<label for="so-seed"><strong>Secret seed (save once, never send to server):</strong></label>
							<div class="copy-row">
								<input id="so-seed" class="input mono" readonly value={generatedSeed} />
								<button type="button" class="btn" onclick={() => copyToClipboard(generatedSeed!)}>Copy</button>
							</div>
							<label for="so-pub"><strong>Public key (HIPUPPY_MODERATION_KEY):</strong></label>
							<div class="copy-row">
								<input id="so-pub" class="input mono" readonly value={generatedPubKey} />
								<button type="button" class="btn" onclick={() => copyToClipboard(generatedPubKey!)}>Copy</button>
							</div>
							<button
								type="button"
								class="btn"
								onclick={() => {
									generatedSeed = null;
									generatedPubKey = null;
								}}
							>
								Clear generated key
							</button>
						</div>
					{/if}
				</div>
			{/if}
		</div>
	{:else if authState === 'authed' && me}
		<nav class="nav" aria-label="Admin sections">
			<button type="button" class="nav-btn" class:active={tab === 'stats'} onclick={() => loadTab('stats')}>
				Stats
			</button>
			<button type="button" class="nav-btn" class:active={tab === 'reports'} onclick={() => loadTab('reports')}>
				Reports
			</button>
			<button type="button" class="nav-btn" class:active={tab === 'ban'} onclick={() => loadTab('ban')}>
				Ban / Unban
			</button>
			<button type="button" class="nav-btn" class:active={tab === 'audit'} onclick={() => loadTab('audit')}>
				Audit Log
			</button>
			<button type="button" class="nav-btn" class:active={tab === 'keygen'} onclick={() => loadTab('keygen')}>
				Generate Moderation Key
			</button>
		</nav>

		{#if keyMismatch}
			<div class="banner banner-warn" role="alert">
				<strong>Warning:</strong> The loaded moderation seed's public key
				(<code>{loadedPubKey}</code>) does not match the server's configured
				<code>moderation_key</code> (<code>{me.moderation_key}</code>). Evidence sealed to the
				server's current key cannot be opened with this seed.
			</div>
		{/if}

		<!-- STATS -->
		{#if tab === 'stats'}
			<section class="panel">
				<div class="panel-head">
					<h2>Aggregate Stats</h2>
					<button type="button" class="btn" onclick={() => loadTab('stats')} disabled={loadingData}>
						Refresh
					</button>
				</div>
				{#if loadingData && !stats}
					<p>Loading…</p>
				{:else if stats}
					<div class="stats-grid">
						<div class="stat"><div class="stat-label">Accounts</div><div class="stat-val">{stats.accounts}</div></div>
						<div class="stat"><div class="stat-label">Accounts (7d)</div><div class="stat-val">{stats.accounts_7d}</div></div>
						<div class="stat"><div class="stat-label">Contexts</div><div class="stat-val">{stats.contexts}</div></div>
						<div class="stat"><div class="stat-label">Solo contexts</div><div class="stat-val">{stats.solo_contexts}</div></div>
						<div class="stat"><div class="stat-label">Completions (7d)</div><div class="stat-val">{stats.completions_7d}</div></div>
						<div class="stat"><div class="stat-label">Open reports</div><div class="stat-val">{stats.open_reports}</div></div>
						<div class="stat"><div class="stat-label">Blobs</div><div class="stat-val">{stats.blobs}</div></div>
						<div class="stat"><div class="stat-label">Blob storage</div><div class="stat-val">{formatBytes(stats.blob_bytes)}</div></div>
					</div>
				{/if}
			</section>

		<!-- REPORTS -->
		{:else if tab === 'reports'}
			<section class="panel">
				<h2>Moderation Key (Local Decryption Only)</h2>
				<p class="meta">
					Server <code>moderation_key</code>:
					<code>{me.moderation_key ?? '(not configured)'}</code>
				</p>
				{#if loadedPubKey}
					<div class="key-status">
						<div>
							Loaded key public key: <code>{loadedPubKey}</code>
						</div>
						<button type="button" class="btn btn-danger" onclick={clearLoadedSeed}>
							Clear seed from memory
						</button>
					</div>
				{:else}
					<form
						class="seed-form"
						onsubmit={(e) => {
							e.preventDefault();
							loadSeed(seedInput, persistSeedInSession);
						}}
					>
						<input
							class="input mono"
							type="password"
							placeholder="Paste base64url moderation seed (stays in browser only)"
							bind:value={seedInput}
						/>
						<label class="inline-check">
							<input type="checkbox" bind:checked={persistSeedInSession} />
							<span>Keep in sessionStorage</span>
						</label>
						<button type="submit" class="btn btn-primary">Load seed</button>
					</form>
					{#if seedError}
						<div class="banner banner-err">{seedError}</div>
					{/if}
				{/if}
			</section>

			<section class="panel">
				<div class="panel-head">
					<h2>Reports Queue</h2>
					<div class="filter-row">
						<label for="rep-status">Status:</label>
						<select
							id="rep-status"
							class="input"
							bind:value={reportFilter}
							onchange={() => reloadReports()}
						>
							<option value="open">open</option>
							<option value="actioned">actioned</option>
							<option value="dismissed">dismissed</option>
							<option value="any">any</option>
						</select>
						<button type="button" class="btn" onclick={reloadReports} disabled={loadingData}>
							Refresh
						</button>
					</div>
				</div>

				{#if loadingData && reports.length === 0}
					<p>Loading…</p>
				{:else if reports.length === 0}
					<p class="meta">No reports match status "{reportFilter}".</p>
				{:else}
					<div class="report-list">
						{#each reports as report (report.id)}
							<article class="report-card">
								<div class="report-head">
									<div>
										<strong>{report.category}</strong>
										<span class="badge">{report.status}</span>
										{#if report.reported_banned}
											<span class="badge badge-danger">BANNED</span>
										{/if}
									</div>
									<span class="meta">{formatTimestamp(report.created_at)}</span>
								</div>

								<div class="meta">
									Report ID: <code>{report.id}</code>
									{#if report.reported_username}
										| Reported: <strong>@{report.reported_username}</strong>
									{/if}
									{#if report.reported_id}
										(<code>{report.reported_id}</code>)
									{/if}
								</div>

								{#if report.resolved_at}
									<div class="meta">
										Resolved at {formatTimestamp(report.resolved_at)} by <code>{report.resolved_by ?? '?'}</code>
									</div>
								{/if}

								{#if report.sealed_evidence}
									{@const dec = openEvidence(report.sealed_evidence)}
									<div class="evidence-box">
										<strong>Decrypted evidence:</strong>
										{#if dec.ok}
											<pre>{dec.text}</pre>
										{:else}
											<p class="meta">{dec.error}</p>
										{/if}
									</div>
								{:else}
									<p class="meta">No attached evidence.</p>
								{/if}

								<div class="report-actions">
									{#if report.status === 'open'}
										{#if report.reported_id}
											<label class="inline-check">
												<input
													type="checkbox"
													checked={Boolean(banChecks[report.id])}
													onchange={(e) => {
														banChecks = {
															...banChecks,
															[report.id]: (e.currentTarget as HTMLInputElement).checked
														};
													}}
												/>
												<span>Ban reported account</span>
											</label>
										{/if}
										<button
											type="button"
											class="btn btn-danger"
											disabled={resolvingId === report.id}
											onclick={() => resolveReport(report, 'actioned')}
										>
											Resolve: Actioned
										</button>
										<button
											type="button"
											class="btn"
											disabled={resolvingId === report.id}
											onclick={() => resolveReport(report, 'dismissed')}
										>
											Resolve: Dismissed
										</button>
									{/if}

									{#if report.reported_id}
										<button
											type="button"
											class="btn"
											disabled={banBusy}
											onclick={() => toggleAccountBan(report.reported_id!, !report.reported_banned)}
										>
											{report.reported_banned ? 'Unban account' : 'Ban account'}
										</button>
									{/if}
								</div>
							</article>
						{/each}
					</div>
				{/if}
			</section>

		<!-- BAN / UNBAN -->
		{:else if tab === 'ban'}
			<section class="panel">
				<h2>Ban / Unban Account</h2>
				<p class="meta">Enter an account UUID to ban or unban it immediately.</p>
				<form
					class="ban-form"
					onsubmit={(e) => {
						e.preventDefault();
						if (banAccountId.trim()) void toggleAccountBan(banAccountId, true);
					}}
				>
					<input
						class="input mono"
						type="text"
						placeholder="Account UUID (e.g. 0194...)"
						required
						bind:value={banAccountId}
						disabled={banBusy}
					/>
					<button type="submit" class="btn btn-danger" disabled={banBusy || !banAccountId.trim()}>
						Ban
					</button>
					<button
						type="button"
						class="btn"
						disabled={banBusy || !banAccountId.trim()}
						onclick={() => toggleAccountBan(banAccountId, false)}
					>
						Unban
					</button>
				</form>
			</section>

		<!-- AUDIT LOG -->
		{:else if tab === 'audit'}
			<section class="panel">
				<div class="panel-head">
					<h2>Audit Log (last 500 actions)</h2>
					<button type="button" class="btn" onclick={() => loadTab('audit')} disabled={loadingData}>
						Refresh
					</button>
				</div>
				{#if loadingData && auditRows.length === 0}
					<p>Loading…</p>
				{:else if auditRows.length === 0}
					<p class="meta">No audit entries yet.</p>
				{:else}
					<div class="table-wrap">
						<table>
							<thead>
								<tr>
									<th>Time</th>
									<th>Admin</th>
									<th>Action</th>
									<th>Target</th>
									<th>Details</th>
								</tr>
							</thead>
							<tbody>
								{#each auditRows as row (row.id)}
									<tr>
										<td>{formatTimestamp(row.created_at)}</td>
										<td><code>{row.admin_sub}</code></td>
										<td><strong>{row.action}</strong></td>
										<td><code>{row.target ?? '—'}</code></td>
										<td><code>{row.details ? JSON.stringify(row.details) : '—'}</code></td>
									</tr>
								{/each}
							</tbody>
						</table>
					</div>
				{/if}
			</section>

		<!-- GENERATE MODERATION KEY -->
		{:else if tab === 'keygen'}
			<section class="panel">
				<h2>Generate Moderation Key</h2>
				<p>
					Generates a fresh X25519 moderation keypair locally in the browser using
					<code>ModerationKey.generate()</code>. The seed never leaves this browser. Put the public
					key in server config (<code>HIPUPPY_MODERATION_KEY</code>).
				</p>
				<button type="button" class="btn btn-primary" onclick={generateModKey}>
					Generate new keypair
				</button>

				{#if generatedSeed && generatedPubKey}
					<div class="kv">
						<label for="kg-seed"><strong>Secret seed (shown once — save in password manager):</strong></label>
						<div class="copy-row">
							<input id="kg-seed" class="input mono" readonly value={generatedSeed} />
							<button type="button" class="btn" onclick={() => copyToClipboard(generatedSeed!)}>Copy seed</button>
						</div>

						<label for="kg-pub"><strong>Public key (for server config HIPUPPY_MODERATION_KEY):</strong></label>
						<div class="copy-row">
							<input id="kg-pub" class="input mono" readonly value={generatedPubKey} />
							<button type="button" class="btn" onclick={() => copyToClipboard(generatedPubKey!)}>Copy public key</button>
						</div>

						<button
							type="button"
							class="btn"
							onclick={() => {
								generatedSeed = null;
								generatedPubKey = null;
							}}
						>
							Hide / Clear
						</button>
					</div>
				{/if}
			</section>
		{/if}
	{/if}
</div>

<style>
	.container {
		max-width: 1120px;
		margin: 0 auto;
		display: flex;
		flex-direction: column;
		gap: 16px;
	}
	.header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 12px;
		border-bottom: 1px solid #d0d7de;
		padding-bottom: 12px;
	}
	h1 {
		margin: 0;
		font-size: 20px;
	}
	h2 {
		margin: 0 0 8px 0;
		font-size: 16px;
	}
	.meta {
		color: #57606a;
		font-size: 13px;
	}
	.panel {
		background: #ffffff;
		border: 1px solid #d0d7de;
		border-radius: 4px;
		padding: 16px;
		display: flex;
		flex-direction: column;
		gap: 12px;
	}
	.panel-head {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 12px;
		flex-wrap: wrap;
	}
	.nav {
		display: flex;
		flex-wrap: wrap;
		gap: 6px;
	}
	.nav-btn {
		padding: 7px 12px;
		border: 1px solid #d0d7de;
		background: #ffffff;
		color: #14181f;
		border-radius: 4px;
		cursor: pointer;
		font-weight: 500;
	}
	.nav-btn.active {
		background: #1f2328;
		color: #ffffff;
		border-color: #1f2328;
	}
	.btn {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		padding: 6px 12px;
		border: 1px solid #d0d7de;
		border-radius: 4px;
		background: #f6f8fa;
		color: #1f2328;
		text-decoration: none;
		cursor: pointer;
		font-size: 13px;
		font-weight: 500;
		align-self: flex-start;
	}
	.btn:hover:not(:disabled) {
		background: #eaeef2;
	}
	.btn:disabled {
		opacity: 0.55;
		cursor: not-allowed;
	}
	.btn-primary {
		background: #0969da;
		border-color: #0969da;
		color: #ffffff;
	}
	.btn-primary:hover:not(:disabled) {
		background: #0550ae;
	}
	.btn-danger {
		background: #cf222e;
		border-color: #cf222e;
		color: #ffffff;
	}
	.btn-danger:hover:not(:disabled) {
		background: #a40e26;
	}
	.input {
		padding: 6px 10px;
		border: 1px solid #d0d7de;
		border-radius: 4px;
		background: #ffffff;
		color: #14181f;
		font-size: 13px;
	}
	.mono {
		font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
	}
	.banner {
		padding: 10px 14px;
		border-radius: 4px;
		border: 1px solid;
		font-size: 13px;
	}
	.banner-err {
		background: #ffebe9;
		border-color: #cf222e;
		color: #82071e;
	}
	.banner-warn {
		background: #fff8c5;
		border-color: #d4a72c;
		color: #4d2d00;
	}
	.banner-ok {
		background: #dafbe1;
		border-color: #2da44e;
		color: #116329;
	}
	.stats-grid {
		display: grid;
		grid-template-columns: repeat(auto-fill, minmax(170px, 1fr));
		gap: 10px;
	}
	.stat {
		border: 1px solid #d0d7de;
		border-radius: 4px;
		padding: 10px 12px;
		background: #f6f8fa;
	}
	.stat-label {
		font-size: 12px;
		color: #57606a;
	}
	.stat-val {
		font-size: 22px;
		font-weight: 700;
		margin-top: 2px;
	}
	.seed-form,
	.ban-form,
	.filter-row,
	.copy-row {
		display: flex;
		align-items: center;
		gap: 8px;
		flex-wrap: wrap;
	}
	.seed-form .input,
	.ban-form .input,
	.copy-row .input {
		flex: 1;
		min-width: 240px;
	}
	.key-status {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 10px;
		flex-wrap: wrap;
		background: #f6f8fa;
		padding: 10px;
		border-radius: 4px;
		border: 1px solid #d0d7de;
	}
	.inline-check {
		display: inline-flex;
		align-items: center;
		gap: 6px;
		font-size: 13px;
	}
	.report-list {
		display: flex;
		flex-direction: column;
		gap: 12px;
	}
	.report-card {
		border: 1px solid #d0d7de;
		border-radius: 4px;
		padding: 12px;
		display: flex;
		flex-direction: column;
		gap: 8px;
	}
	.report-head {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 8px;
		flex-wrap: wrap;
	}
	.report-actions {
		display: flex;
		align-items: center;
		gap: 8px;
		flex-wrap: wrap;
		padding-top: 4px;
	}
	.badge {
		display: inline-block;
		margin-left: 6px;
		padding: 2px 6px;
		border-radius: 3px;
		font-size: 12px;
		background: #eaeef2;
		color: #1f2328;
	}
	.badge-danger {
		background: #ffebe9;
		color: #cf222e;
	}
	.evidence-box {
		background: #f6f8fa;
		border: 1px solid #d0d7de;
		padding: 8px 10px;
		border-radius: 4px;
	}
	.evidence-box pre {
		margin: 6px 0 0 0;
		white-space: pre-wrap;
		word-break: break-word;
		font-size: 12px;
	}
	.kv {
		display: flex;
		flex-direction: column;
		gap: 8px;
		margin-top: 10px;
	}
	.keygen-block {
		display: flex;
		flex-direction: column;
		gap: 10px;
	}
	.table-wrap {
		overflow-x: auto;
	}
	table {
		width: 100%;
		border-collapse: collapse;
		font-size: 13px;
	}
	th,
	td {
		text-align: left;
		padding: 8px 10px;
		border-bottom: 1px solid #d0d7de;
		vertical-align: top;
	}
	th {
		background: #f6f8fa;
		font-weight: 600;
	}
</style>
