import { defineConfig } from 'vitest/config';
import { svelte } from '@sveltejs/vite-plugin-svelte';
import { resolve } from 'node:path';

export default defineConfig({
	plugins: [svelte()],
	resolve: {
		alias: {
			$lib: resolve(__dirname, 'src/lib')
		}
	},
	server: {
		fs: {
			allow: ['..']
		}
	},
	test: {
		include: ['src/**/*.test.ts'],
		environment: 'node',
		testTimeout: 30000
	}
});
