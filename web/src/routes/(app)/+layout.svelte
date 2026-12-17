<script lang="ts">
	import '$lib/styles/app.css';
	import { goto } from '$app/navigation';
	import { page } from '$app/state';
	import ErrorBanner from '$lib/components/ErrorBanner.svelte';
	import Toast from '$lib/components/Toast.svelte';
	import { app } from '$lib/data/appContext.svelte';
	import { t } from '$lib/i18n';
	import { themeStore } from '$lib/theme/store.svelte';
	import { onMount, type Snippet } from 'svelte';

	let { children }: { children: Snippet } = $props();

	onMount(() => {
		themeStore.init();
		void app.boot();
	});

	$effect(() => {
		if (!app.coreReady) return;
		const status = app.sessionState.status;
		if (status === 'loading') return;

		const path = page.url.pathname;
		const isPublicAuthRoute = path === '/welcome' || path === '/signin';
		const isUnlockRoute = path === '/unlock';

		if (status === 'signed_out' && !isPublicAuthRoute) {
			goto('/welcome', { replaceState: true });
		} else if (status === 'locked' && !isUnlockRoute) {
			goto('/unlock', { replaceState: true });
		} else if (status === 'unlocked' && (isPublicAuthRoute || isUnlockRoute)) {
			goto('/', { replaceState: true });
		}
	});
</script>

{#if app.bootError}
	<main class="auth-shell">
		<div class="card">
			<h1 class="topbar-title">{t('app.name')}</h1>
			<ErrorBanner message={app.bootError} />
			<button type="button" class="btn btn-primary" onclick={() => window.location.reload()}>
				{t('common.retry')}
			</button>
		</div>
	</main>
{:else if app.sessionState.status === 'loading'}
	<main class="auth-shell" style="align-items: center;">
		<div class="row">
			<span class="spinner" aria-hidden="true"></span>
			<span class="muted">{t('common.loading')}</span>
		</div>
	</main>
{:else}
	{@render children()}
{/if}

<Toast />
