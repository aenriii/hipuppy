<script lang="ts">
	import { formatError } from '$lib/api/errors';
	import { BUILTIN_SPECIES, type BuiltinSpeciesKind, type Species } from '$lib/api/types';
	import ErrorBanner from '$lib/components/ErrorBanner.svelte';
	import { formatTimestamp } from '$lib/components/helpers';
	import Icon from '$lib/components/Icon.svelte';
	import Modal from '$lib/components/Modal.svelte';
	import RecoveryCodeCard from '$lib/components/RecoveryCodeCard.svelte';
	import ThemePicker from '$lib/components/ThemePicker.svelte';
	import { toast } from '$lib/components/toast.svelte';
	import { APP_VERSION, SOURCE_REPO_URL } from '$lib/config';
	import { RecoveryCode } from '$lib/core';
	import { app } from '$lib/data/appContext.svelte';
	import { isValidUsername, normalizeUsername } from '$lib/data/rules';
	import type { AccountOverview } from '$lib/data/settingsRepo';
	import { isWebAuthnSupported } from '$lib/data/webauthn';
	import { t } from '$lib/i18n';
	import { onDestroy, onMount } from 'svelte';

	let overview = $state<AccountOverview | null>(null);
	let loading = $state(true);
	let error = $state<string | null>(null);

	// Profile form
	let displayName = $state('');
	let pronouns = $state('');
	let bio = $state('');
	let speciesKind = $state<BuiltinSpeciesKind | 'custom'>('puppy');
	let customSpecies = $state('');
	let savingProfile = $state(false);

	// Username form
	let usernameInput = $state('');
	let savingUsername = $state(false);

	// Security
	let passkeyBusy = $state(false);
	let pwModal = $state(false);
	let newPassword = $state('');
	let confirmPassword = $state('');
	let signOutOthers = $state(false);
	let pwBusy = $state(false);

	// Recovery rotate
	let rotateModal = $state(false);
	let rotatingCode: RecoveryCode | null = null;
	let rotatingDisplay = $state('');
	let rotateBusy = $state(false);

	// Export & delete
	let exporting = $state(false);
	let deleteModal = $state(false);
	let deleteConfirm = $state('');
	let deleteBusy = $state(false);

	async function load() {
		loading = true;
		error = null;
		try {
			const data = await app.settings.loadAccountOverview();
			overview = data;
			displayName = data.profile.display_name ?? '';
			pronouns = data.profile.pronouns ?? '';
			bio = data.profile.bio ?? '';
			const sp = data.profile.species;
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
			usernameInput = data.me.username ?? '';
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

	onDestroy(() => {
		if (rotatingCode) {
			try {
				rotatingCode.free();
			} catch {
				// ignore
			}
			rotatingCode = null;
		}
	});

	async function saveProfile(e: SubmitEvent) {
		e.preventDefault();
		error = null;
		savingProfile = true;
		try {
			const species: Species =
				speciesKind === 'custom'
					? { kind: 'custom', custom: customSpecies.trim() || t('species.custom') }
					: { kind: speciesKind };
			await app.settings.saveProfile({
				v: 1,
				display_name: displayName.trim() || null,
				pronouns: pronouns.trim() || null,
				bio: bio.trim() || null,
				species
			});
			toast.show(t('settings.profile_saved'));
		} catch (err) {
			error = formatError(err);
		} finally {
			savingProfile = false;
		}
	}

	async function saveUsername(e: SubmitEvent) {
		e.preventDefault();
		error = null;
		if (!isValidUsername(usernameInput)) {
			error = t('error.bad_username');
			return;
		}
		savingUsername = true;
		try {
			await app.settings.updateUsername(usernameInput);
			toast.show(t('settings.username_saved'));
			await load();
		} catch (err) {
			error = formatError(err);
		} finally {
			savingUsername = false;
		}
	}

	async function addPasskey() {
		if (!isWebAuthnSupported()) {
			error = t('error.passkey_unsupported');
			return;
		}
		error = null;
		passkeyBusy = true;
		try {
			await app.settings.addPasskey();
			toast.show(t('settings.passkey_added'));
			await load();
		} catch (err) {
			error = formatError(err);
		} finally {
			passkeyBusy = false;
		}
	}

	async function removePasskey(id: string) {
		error = null;
		passkeyBusy = true;
		try {
			await app.settings.removePasskey(id);
			await load();
		} catch (err) {
			error = formatError(err);
		} finally {
			passkeyBusy = false;
		}
	}

	async function changePassword(e: SubmitEvent) {
		e.preventDefault();
		error = null;
		if (newPassword.length < 10) {
			error = t('password.too_short');
			return;
		}
		if (newPassword !== confirmPassword) {
			error = t('password.mismatch');
			return;
		}
		pwBusy = true;
		try {
			await app.settings.changePassword(newPassword, signOutOthers);
			pwModal = false;
			newPassword = '';
			confirmPassword = '';
			signOutOthers = false;
			toast.show(t('settings.password_changed'));
			await load();
		} catch (err) {
			error = formatError(err);
		} finally {
			pwBusy = false;
		}
	}

	function openRotateRecovery() {
		if (rotatingCode) {
			try {
				rotatingCode.free();
			} catch {
				// ignore
			}
		}
		rotatingCode = RecoveryCode.generate();
		rotatingDisplay = rotatingCode.display();
		rotateModal = true;
	}

	async function confirmRotateRecovery() {
		if (!rotatingCode) return;
		error = null;
		rotateBusy = true;
		try {
			await app.settings.rotateRecovery(rotatingCode);
			rotateModal = false;
			toast.show(t('settings.recovery_rotated'));
		} catch (err) {
			error = formatError(err);
		} finally {
			rotateBusy = false;
		}
	}

	async function endSession(id: string) {
		error = null;
		try {
			await app.settings.endSession(id);
			await load();
		} catch (err) {
			error = formatError(err);
		}
	}

	async function unblock(username: string) {
		error = null;
		try {
			await app.settings.unblockUser(username);
			await load();
		} catch (err) {
			error = formatError(err);
		}
	}

	async function downloadExport() {
		error = null;
		exporting = true;
		try {
			const jsonText = await app.settings.buildDecryptedExportJson();
			const blob = new Blob([jsonText], { type: 'application/json' });
			const url = URL.createObjectURL(blob);
			const a = document.createElement('a');
			const dateStr = new Date().toISOString().slice(0, 10);
			a.href = url;
			a.download = `hipuppy-export-${dateStr}.json`;
			document.body.appendChild(a);
			a.click();
			a.remove();
			URL.revokeObjectURL(url);
			toast.show(t('settings.export_saved'));
		} catch (err) {
			error = formatError(err);
		} finally {
			exporting = false;
		}
	}

	async function confirmDeleteAccount(e: SubmitEvent) {
		e.preventDefault();
		if (!overview?.me.username) return;
		const clean = normalizeUsername(deleteConfirm);
		if (clean !== overview.me.username) {
			error = t('error.generic');
			return;
		}
		deleteBusy = true;
		error = null;
		try {
			await app.settings.deleteAccount(overview.me.username);
			toast.show(t('settings.delete_done'));
		} catch (err) {
			error = formatError(err);
		} finally {
			deleteBusy = false;
		}
	}

	async function signOut() {
		await app.auth.signOut();
	}
</script>

<main class="app-shell">
	<header class="topbar">
		<div class="topbar-left">
			<a href="/" class="icon-btn" aria-label={t('common.back')}>
				<Icon name="back" size={22} />
			</a>
			<h1 class="topbar-title">{t('settings.title')}</h1>
		</div>
	</header>

	<ErrorBanner message={error} />

	<!-- Look and feel -->
	<section class="card stack">
		<div class="row">
			<Icon name="palette" size={20} />
			<h2 class="sec-heading">{t('settings.appearance')}</h2>
		</div>
		<ThemePicker />
	</section>

	{#if loading && !overview}
		<div class="empty-state">
			<span class="spinner" aria-hidden="true"></span>
			<span>{t('common.loading')}</span>
		</div>
	{:else if overview}
		<!-- Profile -->
		<section class="card stack">
			<h2 class="sec-heading">{t('settings.profile')}</h2>
			<form class="stack" onsubmit={saveProfile}>
				<div class="row">
					<div class="field" style="flex: 1;">
						<label for="prof-name">{t('settings.display_name')}</label>
						<input id="prof-name" class="input" type="text" bind:value={displayName} />
					</div>
					<div class="field" style="flex: 1;">
						<label for="prof-pron">{t('settings.pronouns')}</label>
						<input id="prof-pron" class="input" type="text" bind:value={pronouns} />
					</div>
				</div>
				<div class="field">
					<label for="prof-species">{t('meta.species')}</label>
					<select id="prof-species" class="select" bind:value={speciesKind}>
						{#each BUILTIN_SPECIES as sp}
							<option value={sp}>{t(`species.${sp}`)}</option>
						{/each}
						<option value="custom">{t('species.custom')}</option>
					</select>
				</div>
				{#if speciesKind === 'custom'}
					<div class="field">
						<label for="prof-custom-sp">{t('species.custom')}</label>
						<input id="prof-custom-sp" class="input" type="text" bind:value={customSpecies} />
					</div>
				{/if}
				<div class="field">
					<label for="prof-bio">{t('settings.bio')}</label>
					<textarea id="prof-bio" class="textarea" bind:value={bio}></textarea>
				</div>
				<button type="submit" class="btn btn-primary" style="align-self: flex-start;" disabled={savingProfile}>
					{#if savingProfile}<span class="spinner" aria-hidden="true"></span>{/if}
					<span>{t('common.save')}</span>
				</button>
			</form>
		</section>

		<!-- Username -->
		<section class="card stack">
			<h2 class="sec-heading">{t('settings.username')}</h2>
			<form class="row" onsubmit={saveUsername}>
				<div class="field" style="flex: 1;">
					<label class="sr-only" for="set-user">{t('settings.username')}</label>
					<input
						id="set-user"
						class="input"
						type="text"
						autocapitalize="none"
						spellcheck="false"
						bind:value={usernameInput}
					/>
				</div>
				<button
					type="submit"
					class="btn btn-tonal"
					disabled={savingUsername || !isValidUsername(usernameInput) || normalizeUsername(usernameInput) === overview.me.username}
				>
					{#if savingUsername}<span class="spinner" aria-hidden="true"></span>{/if}
					<span>{t('common.save')}</span>
				</button>
			</form>
			<span class="field-hint">{t('username.rules')}</span>
		</section>

		<!-- Security -->
		<section class="card stack">
			<h2 class="sec-heading">{t('settings.security')}</h2>

			<div class="stack-sm">
				<div class="row-between">
					<strong>{t('settings.passkeys')}</strong>
					<button
						type="button"
						class="btn btn-tonal btn-sm"
						onclick={addPasskey}
						disabled={passkeyBusy || !isWebAuthnSupported()}
					>
						<Icon name="key" size={16} />
						<span>{t('settings.add_passkey')}</span>
					</button>
				</div>
				<p class="small muted" style="margin: 0;">{t('settings.passkey_prf_note')}</p>
				{#if overview.passkeys.length === 0}
					<p class="small muted" style="margin: 0;">{t('settings.passkey_empty')}</p>
				{:else}
					{#each overview.passkeys as pk (pk.id)}
						<div class="row-between card-elevated" style="padding: 10px 12px;">
							<div class="stack-sm" style="gap: 2px;">
								<span class="small mono">{pk.credential.slice(0, 16)}…</span>
								<span class="small muted">{formatTimestamp(pk.created_at)}</span>
							</div>
							<button
								type="button"
								class="btn btn-danger-tonal btn-sm"
								disabled={passkeyBusy}
								onclick={() => removePasskey(pk.id)}
							>
								{t('common.delete')}
							</button>
						</div>
					{/each}
				{/if}
			</div>

			<hr class="divider" />

			<div class="row-wrap">
				<button type="button" class="btn btn-outline btn-sm" onclick={() => (pwModal = true)}>
					<Icon name="lock" size={16} />
					<span>{t('settings.change_password')}</span>
				</button>
				<button type="button" class="btn btn-outline btn-sm" onclick={openRotateRecovery}>
					<Icon name="shield" size={16} />
					<span>{t('recovery.rotate')}</span>
				</button>
			</div>

			<hr class="divider" />

			<div class="stack-sm">
				<strong>{t('settings.sessions')}</strong>
				{#each overview.sessions as sess (sess.id)}
					<div class="row-between card-elevated" style="padding: 10px 12px;">
						<div class="stack-sm" style="gap: 2px;">
							<div class="row">
								<strong class="small">{sess.platform}</strong>
								{#if sess.current}
									<span class="pill pill-primary">{t('settings.this_device')}</span>
								{/if}
							</div>
							<span class="small muted">{formatTimestamp(sess.last_seen_at)}</span>
						</div>
						{#if !sess.current}
							<button
								type="button"
								class="btn btn-outline btn-sm"
								onclick={() => endSession(sess.id)}
							>
								{t('settings.sign_out_device')}
							</button>
						{/if}
					</div>
				{/each}
			</div>
		</section>

		<!-- Blocks -->
		<section class="card stack">
			<h2 class="sec-heading">{t('block.list')}</h2>
			{#if overview.blocks.length === 0}
				<p class="small muted" style="margin: 0;">{t('settings.blocks_empty')}</p>
			{:else}
				{#each overview.blocks as blockedUser (blockedUser)}
					<div class="row-between card-elevated" style="padding: 10px 12px;">
						<strong>@{blockedUser}</strong>
						<button type="button" class="btn btn-outline btn-sm" onclick={() => unblock(blockedUser)}>
							{t('block.unblock')}
						</button>
					</div>
				{/each}
			{/if}
		</section>

		<!-- Privacy: export & delete -->
		<section class="card stack">
			<h2 class="sec-heading">{t('settings.privacy')}</h2>
			<p class="small muted" style="margin: 0;">{t('settings.export_body')}</p>
			<div class="row-wrap">
				<button type="button" class="btn btn-tonal btn-sm" onclick={downloadExport} disabled={exporting}>
					{#if exporting}<span class="spinner" aria-hidden="true"></span>{/if}
					<Icon name="download" size={16} />
					<span>{t('settings.export')}</span>
				</button>
				<button type="button" class="btn btn-danger-tonal btn-sm" onclick={() => (deleteModal = true)}>
					<Icon name="trash" size={16} />
					<span>{t('settings.delete')}</span>
				</button>
			</div>
		</section>

		<!-- Sign out & About -->
		<section class="card stack">
			<div class="row-between">
				<h2 class="sec-heading">{t('settings.about')}</h2>
				<span class="small muted">{t('settings.version', { version: APP_VERSION })}</span>
			</div>
			<p class="small muted" style="margin: 0;">
				{t('settings.source')}
				<a href={SOURCE_REPO_URL} target="_blank" rel="noopener noreferrer">{SOURCE_REPO_URL}</a>
			</p>
			<hr class="divider" />
			<button type="button" class="btn btn-outline" style="align-self: flex-start;" onclick={signOut}>
				<Icon name="logout" size={18} />
				<span>{t('settings.sign_out')}</span>
			</button>
		</section>
	{/if}
</main>

<!-- Change password modal -->
<Modal open={pwModal} title={t('settings.change_password')} onClose={() => (pwModal = false)}>
	<form class="stack" onsubmit={changePassword}>
		<div class="field">
			<label for="cp-new">{t('settings.password_new')}</label>
			<input
				id="cp-new"
				class="input"
				type="password"
				autocomplete="new-password"
				minlength="10"
				required
				bind:value={newPassword}
				disabled={pwBusy}
			/>
			<span class="field-hint">{t('password.too_short')}</span>
		</div>
		<div class="field">
			<label for="cp-confirm">{t('password.confirm')}</label>
			<input
				id="cp-confirm"
				class="input"
				type="password"
				autocomplete="new-password"
				required
				bind:value={confirmPassword}
				disabled={pwBusy}
			/>
		</div>
		<label class="checkbox-row">
			<input type="checkbox" bind:checked={signOutOthers} disabled={pwBusy} />
			<span class="small">{t('settings.password_sign_out_others')}</span>
		</label>
		{#if pwBusy}
			<p class="small muted" style="margin: 0;">{t('password.stretching')}</p>
		{/if}
		<div class="row-between" style="justify-content: flex-end;">
			<button type="button" class="btn btn-ghost" onclick={() => (pwModal = false)} disabled={pwBusy}>
				{t('common.cancel')}
			</button>
			<button type="submit" class="btn btn-primary" disabled={pwBusy || !newPassword}>
				{#if pwBusy}<span class="spinner" aria-hidden="true"></span>{/if}
				<span>{t('common.save')}</span>
			</button>
		</div>
	</form>
</Modal>

<!-- Rotate recovery modal -->
<Modal open={rotateModal} title={t('settings.recovery_new_title')} onClose={() => (rotateModal = false)}>
	<p class="small muted" style="margin: 0;">{t('recovery.rotate_body')}</p>
	{#if rotatingDisplay}
		<RecoveryCodeCard
			codeDisplay={rotatingDisplay}
			busy={rotateBusy}
			confirmLabel={t('recovery.rotate')}
			onConfirmed={confirmRotateRecovery}
		/>
	{/if}
</Modal>

<!-- Delete account modal -->
<Modal open={deleteModal} title={t('settings.delete')} onClose={() => (deleteModal = false)}>
	{#if overview}
		<form class="stack" onsubmit={confirmDeleteAccount}>
			<p class="small" style="margin: 0;">
				{t('settings.delete_body', { username: overview.me.username ?? '' })}
			</p>
			<div class="field">
				<label class="sr-only" for="del-confirm">{t('username.label')}</label>
				<input
					id="del-confirm"
					class="input"
					type="text"
					placeholder={`@${overview.me.username ?? ''}`}
					required
					bind:value={deleteConfirm}
					disabled={deleteBusy}
				/>
			</div>
			<div class="row-between" style="justify-content: flex-end;">
				<button type="button" class="btn btn-ghost" onclick={() => (deleteModal = false)}>
					{t('common.cancel')}
				</button>
				<button
					type="submit"
					class="btn btn-danger"
					disabled={deleteBusy || normalizeUsername(deleteConfirm) !== overview.me.username}
				>
					{#if deleteBusy}<span class="spinner" aria-hidden="true"></span>{/if}
					<span>{t('settings.delete')}</span>
				</button>
			</div>
		</form>
	{/if}
</Modal>

<style>
	.sec-heading {
		margin: 0;
		font-size: 1.12rem;
		font-weight: 750;
	}
</style>
