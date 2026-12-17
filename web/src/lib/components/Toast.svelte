<script lang="ts">
	import { toast } from './toast.svelte';
</script>

{#if toast.message}
	<div class="toast-wrap" role="status" aria-live="polite">
		<div class="toast-pill">{toast.message}</div>
	</div>
{/if}

<style>
	.toast-wrap {
		position: fixed;
		bottom: 24px;
		left: 50%;
		transform: translateX(-50%);
		z-index: 80;
		pointer-events: none;
		padding: 0 16px;
		max-width: 92vw;
	}
	.toast-pill {
		background: var(--inverse-surface);
		color: var(--inverse-on-surface);
		padding: 10px 18px;
		border-radius: var(--radius-pill);
		font-weight: 650;
		font-size: 0.92rem;
		box-shadow: 0 10px 30px color-mix(in srgb, var(--shadow) 35%, transparent);
		text-align: center;
	}
</style>
