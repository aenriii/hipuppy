<script lang="ts">
	import '$lib/styles/app.css';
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

<div>
	{#if bootErr}
		<div class="admin-box admin-err">Failed to initialize crypto core: {bootErr}</div>
	{:else if !ready}
		<div class="admin-box">Loading admin panel…</div>
	{:else}
		{@render children()}
	{/if}
</div>

<style>
	.admin-box {
		max-width: 960px;
		margin: 24px auto;
		padding: 16px;
	}
	.admin-err {
		color: var(--error);
	}
</style>
