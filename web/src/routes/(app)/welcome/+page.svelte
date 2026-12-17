<script lang="ts">
	import { formatError } from '$lib/api/errors';
	import ErrorBanner from '$lib/components/ErrorBanner.svelte';
	import { copyToClipboard } from '$lib/components/helpers';
	import Icon from '$lib/components/Icon.svelte';
	import Modal from '$lib/components/Modal.svelte';
	import RecoveryCodeCard from '$lib/components/RecoveryCodeCard.svelte';
	import ThemePicker from '$lib/components/ThemePicker.svelte';
	import { RecoveryCode } from '$lib/core';
	import { app } from '$lib/data/appContext.svelte';
	import type { PendingPasswordSignup } from '$lib/data/authRepo';
	import { isValidUsername, normalizeUsername } from '$lib/data/rules';
	import { isWebAuthnSupported, type PasskeyCeremonyResult } from '$lib/data/webauthn';
	import { t } from '$lib/i18n';
	import QRCode from 'qrcode';
	import { onDestroy } from 'svelte';

	type Step =
		| 'welcome'
		| 'age'
		| 'age_declined'
		| 'terms'
		| 'method'
		| 'password_input'
		| 'totp'
		| 'username'
		| 'recovery';

	type Method = 'passkey' | 'password';

	let step = $state<Step>('welcome');
	let method = $state<Method>('passkey');
	let termsAccepted = $state(false);
	let showTermsModal = $state(false);
	let showThemeModal = $state(false);

	let email = $state('');
	let password = $state('');
	let confirmPassword = $state('');
	let totpCode = $state('');
	let totpQrSvg = $state<string>('');
	let copiedSecret = $state(false);
	let username = $state('');

	let pendingPassword = $state<PendingPasswordSignup | null>(null);
	let pendingPasskeyCeremony = $state<string | null>(null);
	let pendingPasskeyResult = $state<PasskeyCeremonyResult | null>(null);

	let recoveryCodeObj: RecoveryCode | null = null;
	let recoveryDisplay = $state('');

	let busy = $state(false);
	let statusText = $state<string | null>(null);
	let error = $state<string | null>(null);

	let passkeySupported = $derived(isWebAuthnSupported());
	let cleanUsername = $derived(normalizeUsername(username));
	let usernameValid = $derived(isValidUsername(username));

	function ensureRecoveryCode(): RecoveryCode {
		if (!recoveryCodeObj) {
			recoveryCodeObj = RecoveryCode.generate();
			recoveryDisplay = recoveryCodeObj.display();
		}
		return recoveryCodeObj;
	}

	onDestroy(() => {
		if (recoveryCodeObj) {
			try {
				recoveryCodeObj.free();
			} catch {
				// ignore
			}
			recoveryCodeObj = null;
		}
	});

	async function startPasswordFlow(e: SubmitEvent) {
		e.preventDefault();
		error = null;
		if (password.length < 10) {
			error = t('password.too_short');
			return;
		}
		if (password !== confirmPassword) {
			error = t('password.mismatch');
			return;
		}
		busy = true;
		statusText = t('common.loading');
		try {
			const pending = await app.auth.startPasswordSignup(email, password);
			pendingPassword = pending;
			totpQrSvg = await QRCode.toString(pending.totp.uri, {
				type: 'svg',
				margin: 1,
				width: 220
			});
			step = 'totp';
		} catch (err) {
			error = formatError(err);
		} finally {
			busy = false;
			statusText = null;
		}
	}

	function continueFromTotp(e: SubmitEvent) {
		e.preventDefault();
		error = null;
		const digits = totpCode.replace(/\s+/g, '');
		if (!/^\d{6}$/.test(digits)) {
			error = t('totp.wrong');
			return;
		}
		totpCode = digits;
		step = 'username';
	}

	async function continueFromUsername(e: SubmitEvent) {
		e.preventDefault();
		error = null;
		if (!usernameValid) {
			error = t('error.bad_username');
			return;
		}

		if (method === 'password') {
			ensureRecoveryCode();
			step = 'recovery';
			return;
		}

		// Passkey signup: solve PoW in worker + create passkey with PRF
		if (!passkeySupported) {
			error = t('error.passkey_unsupported');
			return;
		}
		busy = true;
		statusText = t('pow.working');
		try {
			const started = await app.auth.startPasskeySignup(cleanUsername);
			statusText = t('common.loading');
			const credResult = await app.auth.runPasskeyCreate(started.options);
			pendingPasskeyCeremony = started.ceremony;
			pendingPasskeyResult = credResult;
			ensureRecoveryCode();
			step = 'recovery';
		} catch (err) {
			error = formatError(err);
		} finally {
			busy = false;
			statusText = null;
		}
	}

	async function finishSignup() {
		error = null;
		const rc = ensureRecoveryCode();
		busy = true;
		try {
			if (method === 'password') {
				if (!pendingPassword) {
					error = t('error.ceremony_expired');
					step = 'password_input';
					return;
				}
				statusText = t('password.stretching');
				await app.auth.finishPasswordSignup(pendingPassword, cleanUsername, totpCode, rc);
			} else {
				if (!pendingPasskeyCeremony || !pendingPasskeyResult) {
					error = t('error.ceremony_expired');
					step = 'username';
					return;
				}
				statusText = t('common.loading');
				await app.auth.finishPasskeySignup(
					pendingPasskeyCeremony,
					cleanUsername,
					pendingPasskeyResult,
					rc
				);
			}
		} catch (err) {
			error = formatError(err);
			// If TOTP code expired while writing down recovery code, let user re-enter TOTP
			if (err && typeof err === 'object' && 'code' in err && err.code === 'bad_totp') {
				step = 'totp';
			}
		} finally {
			busy = false;
			statusText = null;
		}
	}

	async function copyManualSecret() {
		if (!pendingPassword) return;
		if (await copyToClipboard(pendingPassword.totp.secret)) {
			copiedSecret = true;
			setTimeout(() => (copiedSecret = false), 2500);
		}
	}
</script>

<main class="auth-shell">
	<div class="row-between">
		{#if step !== 'welcome'}
			<button
				type="button"
				class="btn btn-ghost btn-sm"
				disabled={busy}
				onclick={() => {
					error = null;
					if (step === 'age' || step === 'age_declined') step = 'welcome';
					else if (step === 'terms') step = 'age';
					else if (step === 'method') step = 'terms';
					else if (step === 'password_input') step = 'method';
					else if (step === 'totp') step = 'password_input';
					else if (step === 'username') step = method === 'password' ? 'totp' : 'method';
					else if (step === 'recovery') step = 'username';
				}}
			>
				<Icon name="back" size={18} />
				<span>{t('common.back')}</span>
			</button>
		{:else}
			<span></span>
		{/if}
		<button
			type="button"
			class="icon-btn"
			aria-label={t('settings.appearance')}
			onclick={() => (showThemeModal = true)}
		>
			<Icon name="palette" size={20} />
		</button>
	</div>

	<ErrorBanner message={error} />

	{#if statusText}
		<div class="card-primary row">
			<span class="spinner" aria-hidden="true"></span>
			<span>{statusText}</span>
		</div>
	{/if}

	{#if step === 'welcome'}
		<section class="card stack-lg">
			<div class="stack-sm" style="text-align: center; align-items: center;">
				<div class="hero-icon">
					<Icon name="pets" size={38} />
				</div>
				<h1 style="margin: 0; font-size: 1.8rem;">{t('welcome.title')}</h1>
				<p class="muted" style="margin: 0; font-weight: 600;">{t('app.tagline')}</p>
			</div>

			<p style="margin: 0;">{t('welcome.body')}</p>
			<div class="card-elevated row" style="align-items: flex-start;">
				<Icon name="shield" size={20} />
				<p class="small muted" style="margin: 0;">{t('welcome.private')}</p>
			</div>

			<div class="stack">
				<button type="button" class="btn btn-primary btn-block" onclick={() => (step = 'age')}>
					{t('welcome.create')}
				</button>
				<a href="/signin" class="btn btn-outline btn-block">
					{t('welcome.sign_in')}
				</a>
			</div>
		</section>
	{:else if step === 'age'}
		<section class="card stack">
			<h1 style="margin: 0; font-size: 1.45rem;">{t('age.title')}</h1>
			<p style="margin: 0;">{t('age.body')}</p>
			<div class="stack" style="margin-top: 8px;">
				<button type="button" class="btn btn-primary btn-block" onclick={() => (step = 'terms')}>
					{t('age.confirm')}
				</button>
				<button type="button" class="btn btn-outline btn-block" onclick={() => (step = 'age_declined')}>
					{t('age.decline')}
				</button>
			</div>
		</section>
	{:else if step === 'age_declined'}
		<section class="card stack" style="text-align: center;">
			<h1 style="margin: 0; font-size: 1.4rem;">{t('age.title')}</h1>
			<p style="margin: 0;">{t('age.declined')}</p>
			<button type="button" class="btn btn-tonal btn-block" onclick={() => (step = 'welcome')}>
				{t('common.back')}
			</button>
		</section>
	{:else if step === 'terms'}
		<section class="card stack">
			<h1 style="margin: 0; font-size: 1.45rem;">{t('terms.title')}</h1>
			<ul class="terms-list">
				<li>{t('terms.point_consent')}</li>
				<li>{t('terms.point_private')}</li>
				<li>{t('terms.point_safe')}</li>
			</ul>
			<button type="button" class="btn btn-ghost btn-sm" style="align-self: flex-start;" onclick={() => (showTermsModal = true)}>
				{t('terms.read')}
			</button>
			<label class="checkbox-row">
				<input type="checkbox" bind:checked={termsAccepted} />
				<span class="small">{t('terms.accept')}</span>
			</label>
			<button
				type="button"
				class="btn btn-primary btn-block"
				disabled={!termsAccepted}
				onclick={() => (step = 'method')}
			>
				{t('common.continue')}
			</button>
		</section>
	{:else if step === 'method'}
		<section class="card stack">
			<h1 style="margin: 0; font-size: 1.45rem;">{t('signup.method.title')}</h1>
			<button
				type="button"
				class="card-elevated card-clickable"
				disabled={!passkeySupported}
				onclick={() => {
					method = 'passkey';
					error = null;
					step = 'username';
				}}
			>
				<div class="row">
					<Icon name="key" size={22} />
					<div class="stack-sm" style="gap: 2px;">
						<strong>{t('signup.method.passkey')}</strong>
						<span class="small muted">
							{passkeySupported ? t('signup.method.passkey_hint') : t('error.passkey_unsupported')}
						</span>
					</div>
				</div>
			</button>

			<button
				type="button"
				class="card-elevated card-clickable"
				onclick={() => {
					method = 'password';
					error = null;
					step = 'password_input';
				}}
			>
				<div class="row">
					<Icon name="lock" size={22} />
					<div class="stack-sm" style="gap: 2px;">
						<strong>{t('signup.method.password')}</strong>
						<span class="small muted">{t('signup.method.password_hint')}</span>
					</div>
				</div>
			</button>
		</section>
	{:else if step === 'password_input'}
		<section class="card stack">
			<h1 style="margin: 0; font-size: 1.45rem;">{t('password.title')}</h1>
			<p class="small muted" style="margin: 0;">{t('password.never_sent')}</p>
			<form class="stack" onsubmit={startPasswordFlow}>
				<div class="field">
					<label for="su-email">{t('password.email')}</label>
					<input
						id="su-email"
						class="input"
						type="email"
						autocomplete="email"
						required
						bind:value={email}
						disabled={busy}
					/>
				</div>
				<div class="field">
					<label for="su-pw">{t('password.password')}</label>
					<input
						id="su-pw"
						class="input"
						type="password"
						autocomplete="new-password"
						minlength="10"
						required
						bind:value={password}
						disabled={busy}
					/>
					<span class="field-hint">{t('password.too_short')}</span>
				</div>
				<div class="field">
					<label for="su-pw2">{t('password.confirm')}</label>
					<input
						id="su-pw2"
						class="input"
						type="password"
						autocomplete="new-password"
						required
						bind:value={confirmPassword}
						disabled={busy}
					/>
				</div>
				<button type="submit" class="btn btn-primary btn-block" disabled={busy || !email || !password}>
					{#if busy}<span class="spinner" aria-hidden="true"></span>{/if}
					<span>{t('common.continue')}</span>
				</button>
			</form>
		</section>
	{:else if step === 'totp' && pendingPassword}
		<section class="card stack">
			<h1 style="margin: 0; font-size: 1.45rem;">{t('totp.title')}</h1>
			<p class="small muted" style="margin: 0;">{t('totp.body')}</p>

			{#if totpQrSvg}
				<div class="qr-box" aria-label={t('totp.title')}>
					{@html totpQrSvg}
				</div>
			{/if}

			<div class="stack-sm">
				<span class="small muted">{t('totp.manual')}</span>
				<div class="row-between card-elevated" style="padding: 10px 12px;">
					<code class="mono small" style="word-break: break-all;">{pendingPassword.totp.secret}</code>
					<button type="button" class="btn btn-tonal btn-sm" onclick={copyManualSecret}>
						<Icon name="copy" size={15} />
						<span>{copiedSecret ? t('common.copied') : t('common.copy')}</span>
					</button>
				</div>
			</div>

			<form class="stack" onsubmit={continueFromTotp}>
				<div class="field">
					<label for="su-totp">{t('totp.code')}</label>
					<input
						id="su-totp"
						class="input mono"
						type="text"
						inputmode="numeric"
						autocomplete="one-time-code"
						maxlength="6"
						placeholder="000000"
						required
						bind:value={totpCode}
					/>
				</div>
				<button type="submit" class="btn btn-primary btn-block">
					{t('common.continue')}
				</button>
			</form>
		</section>
	{:else if step === 'username'}
		<section class="card stack">
			<h1 style="margin: 0; font-size: 1.45rem;">{t('username.title')}</h1>
			<p class="small muted" style="margin: 0;">{t('username.body')}</p>
			<form class="stack" onsubmit={continueFromUsername}>
				<div class="field">
					<label for="su-username">{t('username.label')}</label>
					<input
						id="su-username"
						class="input"
						type="text"
						autocomplete="username"
						autocapitalize="none"
						spellcheck="false"
						placeholder="@puppy"
						required
						bind:value={username}
						disabled={busy}
					/>
					<span class="field-hint">{t('username.rules')}</span>
					{#if username.trim().length > 0 && !usernameValid}
						<span class="field-error">{t('error.bad_username')}</span>
					{/if}
				</div>
				<button type="submit" class="btn btn-primary btn-block" disabled={busy || !usernameValid}>
					{#if busy}<span class="spinner" aria-hidden="true"></span>{/if}
					<span>{t('common.continue')}</span>
				</button>
			</form>
		</section>
	{:else if step === 'recovery'}
		<section class="card stack">
			<h1 style="margin: 0; font-size: 1.45rem;">{t('recovery.title')}</h1>
			<RecoveryCodeCard
				codeDisplay={recoveryDisplay}
				{busy}
				onConfirmed={finishSignup}
			/>
		</section>
	{/if}
</main>

<Modal open={showTermsModal} title={t('terms.title')} onClose={() => (showTermsModal = false)}>
	<p class="small" style="margin: 0;">{t('terms.point_consent')}</p>
	<p class="small" style="margin: 0;">{t('terms.point_private')}</p>
	<p class="small" style="margin: 0;">{t('terms.point_safe')}</p>
	<p class="small muted" style="margin: 0;">{t('welcome.private')}</p>
	<button type="button" class="btn btn-primary" onclick={() => (showTermsModal = false)}>
		{t('common.close')}
	</button>
</Modal>

<Modal open={showThemeModal} title={t('settings.appearance')} onClose={() => (showThemeModal = false)}>
	<ThemePicker />
</Modal>

<style>
	.hero-icon {
		width: 68px;
		height: 68px;
		border-radius: 22px;
		background: var(--primary-container);
		color: var(--on-primary-container);
		display: inline-flex;
		align-items: center;
		justify-content: center;
	}
	.terms-list {
		margin: 0;
		padding-left: 20px;
		display: flex;
		flex-direction: column;
		gap: 8px;
	}
	.qr-box {
		align-self: center;
		background: #ffffff;
		padding: 12px;
		border-radius: var(--radius-md);
		border: 1px solid var(--outline-variant);
		line-height: 0;
	}
	.qr-box :global(svg) {
		width: 200px;
		height: 200px;
		display: block;
	}
</style>
