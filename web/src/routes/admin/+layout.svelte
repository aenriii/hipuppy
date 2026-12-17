<script lang="ts">
	import { initCore } from '$lib/core';
	import { onMount, type Snippet } from 'svelte';

	let { children }: { children: Snippet } = $props();
	let ready = $state(false);
	let bootErr = $state<string | null>(null);

	onMount(() => {
		initCore()
			.then(() => {
				ready = true;
			})
			.catch((err) => {
				bootErr = err instanceof Error ? err.message : String(err);
			});
	});
</script>

<div class="admin-root">
	{#if bootErr}
		<div class="admin-box admin-err">Failed to initialize crypto core: {bootErr}</div>
	{:else if !ready}
		<div class="admin-box">Loading admin panel…</div>
	{:else}
		{@render children()}
	{/if}
</div>

<style>
	:global(body) {
		margin: 0;
	}
	.admin-root {
		min-height: 100dvh;
		background: #f5f6f8;
		color: #14181f;
		font-family: system-ui, -apple-system, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif;
		font-size: 14px;
		line-height: 1.5;
		padding: 20px;
		box-sizing: border-box;
	}
	.admin-root :global(*),
	.admin-root :global(*::before),
	.admin-root :global(*::after) {
		box-sizing: border-box;
	}
	.admin-box {
		max-width: 1100px;
		margin: 24px auto;
		background: #ffffff;
		border: 1px solid #d0d7de;
		padding: 16px;
		border-radius: 4px;
	}
	.admin-err {
		border-color: #cf222e;
		background: #ffebe9;
		color: #82071e;
	}
</style>
