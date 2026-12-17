<script lang="ts">
	import { formatError } from '$lib/api/errors';
	import ErrorBanner from '$lib/components/ErrorBanner.svelte';
	import Icon from '$lib/components/Icon.svelte';
	import { app } from '$lib/data/appContext.svelte';
	import { isWebAuthnSupported } from '$lib/data/webauthn';
	import { t } from '$lib/i18n';

	type Mode = 'passkey' | 'password' | 'recovery';

	let mode = $state<Mode>(isWebAuthnSupported() ? 'passkey' : 'password');
	let username = $state('');
	let email = $state('');
	let password = $state('');
	let totpCode = $state('');
	let recoveryCode = $state('');

	let busy = $state(false);
	let statusText = $state<string | null>(null);
	let error = $state<string | null>(null);

	async function submitPasskey(e: SubmitEvent) {
		e.preventDefault();
		error = null;
		if (!isWebAuthnSupported()) {
			error = t('error.passkey_unsupported');
			return;
		}
		busy = true;
		statusText = t('common.loading');
		try {
			await app.auth.loginWithPasskey(username);
		} catch (err) {
			error = formatError(err);
		} finally {
			busy = false;
			statusText = null;
		}
	}

	async function submitPassword(e: SubmitEvent) {
		e.preventDefault();
		error = null;
		busy = true;
		statusText = t('password.stretching');
		try {
			await app.auth.loginWithPassword(email, password, totpCode);
		} catch (err) {
			error = formatError(err);
		} finally {
			busy = false;
			statusText = null;
		}
	}

	async function submitRecovery(e: SubmitEvent) {
		e.preventDefault();
		error = null;
		busy = true;
		statusText = t('common.loading');
		try {
			await app.auth.loginWithRecovery(username, recoveryCode);
		} catch (err) {
			error = formatError(err);
		} finally {
			busy = false;
			statusText = null;
		}
	}
</script>

<main class="auth-shell">
	<div class="row-between">
		<a href="/welcome" class="btn btn-ghost btn-sm">
			<Icon name="back" size={18} />
			<span>{t('common.back')}</span>
		</a>
	</div>

	<section class="card stack">
		<h1 style="margin: 0; font-size: 1.5rem;">{t('signin.title')}</h1>

		<div class="tabs" role="tablist">
			<button
				type="button"
				role="tab"
				class="tab-btn"
				aria-selected={mode === 'passkey'}
				onclick={() => {
					mode = 'passkey';
					error = null;
				}}
			>
				{t('signup.method.passkey')}
			</button>
			<button
				type="button"
				role="tab"
				class="tab-btn"
				aria-selected={mode === 'password'}
				onclick={() => {
					mode = 'password';
					error = null;
				}}
			>
				{t('password.email')}
			</button>
			<button
				type="button"
				role="tab"
				class="tab-btn"
				aria-selected={mode === 'recovery'}
				onclick={() => {
					mode = 'recovery';
					error = null;
				}}
			>
				{t('signin.recovery_code')}
			</button>
		</div>

		<ErrorBanner message={error} />

		{#if statusText}
			<div class="card-primary row">
				<span class="spinner" aria-hidden="true"></span>
				<span>{statusText}</span>
			</div>
		{/if}

		{#if mode === 'passkey'}
			<form class="stack" onsubmit={submitPasskey}>
				<div class="field">
					<label for="si-pk-user">{t('signin.username')}</label>
					<input
						id="si-pk-user"
						class="input"
						type="text"
						autocomplete="username webauthn"
						autocapitalize="none"
						spellcheck="false"
						required
						bind:value={username}
						disabled={busy}
					/>
				</div>
				<button type="submit" class="btn btn-primary btn-block" disabled={busy || !username.trim()}>
					{#if busy}<span class="spinner" aria-hidden="true"></span>{/if}
					<Icon name="key" size={18} />
					<span>{t('signin.passkey')}</span>
				</button>
			</form>
		{:else if mode === 'password'}
			<form class="stack" onsubmit={submitPassword}>
				<div class="field">
					<label for="si-email">{t('password.email')}</label>
					<input
						id="si-email"
						class="input"
						type="email"
						autocomplete="email"
						required
						bind:value={email}
						disabled={busy}
					/>
				</div>
				<div class="field">
					<label for="si-pw">{t('password.password')}</label>
					<input
						id="si-pw"
						class="input"
						type="password"
						autocomplete="current-password"
						required
						bind:value={password}
						disabled={busy}
					/>
				</div>
				<div class="field">
					<label for="si-totp">{t('totp.code')}</label>
					<input
						id="si-totp"
						class="input mono"
						type="text"
						inputmode="numeric"
						autocomplete="one-time-code"
						maxlength="6"
						placeholder="000000"
						required
						bind:value={totpCode}
						disabled={busy}
					/>
				</div>
				<button
					type="submit"
					class="btn btn-primary btn-block"
					disabled={busy || !email || !password || !totpCode}
				>
					{#if busy}<span class="spinner" aria-hidden="true"></span>{/if}
					<span>{t('signin.password')}</span>
				</button>
			</form>
		{:else}
			<form class="stack" onsubmit={submitRecovery}>
				<p class="small muted" style="margin: 0;">{t('signin.recovery_body')}</p>
				<div class="field">
					<label for="si-rec-user">{t('signin.username')}</label>
					<input
						id="si-rec-user"
						class="input"
						type="text"
						autocapitalize="none"
						spellcheck="false"
						required
						bind:value={username}
						disabled={busy}
					/>
				</div>
				<div class="field">
					<label for="si-rec-code">{t('signin.recovery_code')}</label>
					<input
						id="si-rec-code"
						class="input mono"
						type="text"
						autocomplete="off"
						spellcheck="false"
						required
						bind:value={recoveryCode}
						disabled={busy}
					/>
				</div>
				<button
					type="submit"
					class="btn btn-primary btn-block"
					disabled={busy || !username.trim() || !recoveryCode.trim()}
				>
					{#if busy}<span class="spinner" aria-hidden="true"></span>{/if}
					<span>{t('signin.recovery')}</span>
				</button>
			</form>
		{/if}
	</section>
</main>
