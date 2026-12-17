<script lang="ts">
	import Icon from './Icon.svelte';

	let { message }: { message: string | null | undefined } = $props();
</script>

{#if message}
	<div class="card-error" role="alert">
		<Icon name="warning" size={18} />
		<span>{message}</span>
	</div>
{/if}
