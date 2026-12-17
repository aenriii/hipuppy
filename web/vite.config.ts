import { sveltekit } from '@sveltejs/kit/vite';
import { defineConfig } from 'vite';

export default defineConfig({
	plugins: [sveltekit()],
	server: {
		port: 5173,
		strictPort: true,
		fs: {
			allow: ['..']
		}
	},
	preview: {
		port: 5173,
		strictPort: true
	},
	worker: {
		format: 'es'
	},
	optimizeDeps: {
		exclude: ['$lib/core/generated/hipuppy_wasm.js']
	}
});
