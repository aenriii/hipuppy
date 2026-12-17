<script lang="ts">
	import { formatError } from '$lib/api/errors';
	import ErrorBanner from '$lib/components/ErrorBanner.svelte';
	import Icon from '$lib/components/Icon.svelte';
	import { app } from '$lib/data/appContext.svelte';
	import { isWebAuthnSupported } from '$lib/data/webauthn';
	import { t } from '$lib/i18n';

	let recoveryCode = $state('');
	let busy = $state(false);
	let error = $state<string | null>(null);

	let username = $derived(
		app.sessionState.status === 'locked' ? app.sessionState.username : null
	);

	async function unlockPasskey() {
		if (!username) return;
		error = null;
		busy = true;
		try {
			await app.auth.unlockWithPasskey(username);
		} catch (err) {
			error = formatError(err);
		} finally {
			busy = false;
		}
	}

	async function unlockRecovery(e: SubmitEvent) {
		e.preventDefault();
		error = null;
		busy = true;
		try {
			await app.auth.unlockWithRecovery(recoveryCode);
		} catch (err) {
			error = formatError(err);
		} finally {
			busy = false;
		}
	}

	async function signOut() {
		busy = true;
		await app.auth.signOut();
		busy = false;
	}
</script>

<main class="auth-shell">
	<section class="card stack">
		<div class="row">
			<Icon name="lock" size={24} />
			<h1 style="margin: 0; font-size: 1.45rem;">{t('unlock.title')}</h1>
		</div>
		<p class="small muted" style="margin: 0;">{t('unlock.body')}</p>

		<ErrorBanner message={error} />

		{#if username && isWebAuthnSupported()}
			<button type="button" class="btn btn-tonal btn-block" onclick={unlockPasskey} disabled={busy}>
				<Icon name="key" size={18} />
				<span>{t('unlock.with_passkey')}</span>
			</button>
			<hr class="divider" />
		{/if}

		<form class="stack" onsubmit={unlockRecovery}>
			<div class="field">
				<label for="ul-recovery">{t('signin.recovery_code')}</label>
				<input
					id="ul-recovery"
					class="input mono"
					type="text"
					autocomplete="off"
					spellcheck="false"
					required
					bind:value={recoveryCode}
					disabled={busy}
				/>
			</div>
			<button type="submit" class="btn btn-primary btn-block" disabled={busy || !recoveryCode.trim()}>
				{#if busy}<span class="spinner" aria-hidden="true"></span>{/if}
				<span>{t('unlock.with_recovery')}</span>
			</button>
		</form>

		<button type="button" class="btn btn-ghost btn-sm" onclick={signOut} disabled={busy}>
			<Icon name="logout" size={16} />
			<span>{t('settings.sign_out')}</span>
		</button>
	</section>
</main>
