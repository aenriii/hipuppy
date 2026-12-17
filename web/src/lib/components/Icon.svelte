<script lang="ts">
	export type IconName =
		// Action & treat icons (matching Android ActionIcons)
		| 'pets'
		| 'star'
		| 'heart'
		| 'sparkle'
		| 'water'
		| 'shower'
		| 'sleep'
		| 'meds'
		| 'food'
		| 'cafe'
		| 'exercise'
		| 'calm'
		| 'book'
		| 'music'
		| 'spa'
		| 'gift'
		| 'check'
		// UI icons
		| 'back'
		| 'settings'
		| 'mail'
		| 'plus'
		| 'copy'
		| 'close'
		| 'edit'
		| 'trash'
		| 'camera'
		| 'shield'
		| 'pause'
		| 'play'
		| 'key'
		| 'lock'
		| 'flag'
		| 'logout'
		| 'download'
		| 'palette'
		| 'refresh'
		| 'warning'
		| 'chevron_right'
		| 'person'
		| 'people';

	let {
		name,
		size = 20,
		label = ''
	}: {
		name: IconName | string;
		size?: number;
		label?: string;
	} = $props();

	const PATHS: Record<string, string> = {
		pets: 'M4.5 9.5a2 2 0 1 1 0-4 2 2 0 0 1 0 4zm4.5-3a2 2 0 1 1 0-4 2 2 0 0 1 0 4zm6 0a2 2 0 1 1 0-4 2 2 0 0 1 0 4zm4.5 3a2 2 0 1 1 0-4 2 2 0 0 1 0 4zM12 10.5c2.9 0 5.5 2.7 5.5 5.4 0 1.8-1.3 2.8-2.9 2.8-1 0-1.8-.4-2.6-.4s-1.6.4-2.6.4c-1.6 0-2.9-1-2.9-2.8 0-2.7 2.6-5.4 5.5-5.4z',
		star: 'M12 2.5l2.9 5.9 6.5.9-4.7 4.6 1.1 6.5L12 17.3l-5.8 3.1 1.1-6.5-4.7-4.6 6.5-.9L12 2.5z',
		heart: 'M12 20.5l-1.4-1.3C5.4 14.5 2 11.4 2 7.6 2 4.6 4.4 2.5 7.3 2.5c1.7 0 3.4.8 4.7 2.2 1.3-1.4 3-2.2 4.7-2.2 2.9 0 5.3 2.1 5.3 5.1 0 3.8-3.4 6.9-8.6 11.6L12 20.5z',
		sparkle: 'M12 2l2.1 6.1L20 10l-5.9 1.9L12 18l-2.1-6.1L4 10l5.9-1.9L12 2zm7 13l1 2.7L22.5 19 20 20l-1 2.5L18 20l-2.5-1 2.5-1.3 1-2.7z',
		water: 'M12 2.5C12 2.5 5 10.2 5 14.8 5 18.8 8.1 21.5 12 21.5s7-2.7 7-6.7C19 10.2 12 2.5 12 2.5z',
		shower: 'M7 7a5 5 0 0 1 10 0v1H7V7zm5-5a1 1 0 0 1 1 1v1h-2V3a1 1 0 0 1 1-1zM7 11h1.5v2H7v-2zm4.25 0h1.5v2h-1.5v-2zm4.25 0H17v2h-1.5v-2zM7 15h1.5v2H7v-2zm4.25 0h1.5v2h-1.5v-2zm4.25 0H17v2h-1.5v-2zM9 19h1.5v2H9v-2zm4.5 0H15v2h-1.5v-2z',
		sleep: 'M12.3 3.2a8.8 8.8 0 1 0 8.5 11.2 7 7 0 0 1-8.5-11.2z',
		meds: 'M4.5 12.5l8-8a4.2 4.2 0 1 1 6 6l-8 8a4.2 4.2 0 1 1-6-6zm4.5-1.7l4.2 4.2 3.8-3.8a2.2 2.2 0 1 0-3.1-3.1L9 10.8z',
		food: 'M6 3v7a2 2 0 0 0 2 2v9h2v-9a2 2 0 0 0 2-2V3h-2v5H8V3H6zm10 0c-1.7 0-3 1.8-3 4v4h2v10h2V3h-1z',
		cafe: 'M4 6h12v7a5 5 0 0 1-5 5H9a5 5 0 0 1-5-5V6zm12 2h2a2.5 2.5 0 0 1 0 5h-2V8zM4 20h14v2H4v-2z',
		exercise: 'M2 9h3v6H2V9zm4-2h3v10H6V7zm3 4h6v2H9v-2zm6-4h3v10h-3V7zm4 2h3v6h-3V9z',
		calm: 'M12 4a2.2 2.2 0 1 1 0 4.4A2.2 2.2 0 0 1 12 4zm-5 12c0-2.8 2.2-5 5-5s5 2.2 5 5h-2a3 3 0 0 0-6 0H7zm-2 2h14v2H5v-2z',
		book: 'M4 5.5A2.5 2.5 0 0 1 6.5 3H11v17H6.5A2.5 2.5 0 0 0 4 22V5.5zm16 0A2.5 2.5 0 0 0 17.5 3H13v17h4.5a2.5 2.5 0 0 1 2.5 2V5.5z',
		music: 'M12 3v10.55A4 4 0 1 0 14 17V7h5V3h-7z',
		spa: 'M12 3c2.5 3 4 5.5 4 8a4 4 0 0 1-8 0c0-2.5 1.5-5 4-8zm-7 9c2.5.4 4.5 1.7 5.8 3.6A5 5 0 0 1 5 12zm14 0a5 5 0 0 1-5.8 3.6c1.3-1.9 3.3-3.2 5.8-3.6zM6 19h12v2H6v-2z',
		gift: 'M20 7h-2.2A3 3 0 0 0 15 3a3 3 0 0 0-3 2.2A3 3 0 0 0 9 3a3 3 0 0 0-2.8 4H4a1 1 0 0 0-1 1v3h18V8a1 1 0 0 0-1-1zM4 13v7a1 1 0 0 0 1 1h6v-8H4zm9 8h6a1 1 0 0 0 1-1v-7h-7v8z',
		check: 'M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zm-1.2 14.2L6.6 12l1.4-1.4 2.8 2.8 5.4-5.4 1.4 1.4-6.8 6.8z',
		back: 'M15.4 16.6L10.8 12l4.6-4.6L14 6l-6 6 6 6 1.4-1.4z',
		settings: 'M19.4 13a7.9 7.9 0 0 0 0-2l2-1.5-2-3.4-2.4 1a7.4 7.4 0 0 0-1.7-1L15 3.5h-4l-.4 2.6a7.4 7.4 0 0 0-1.7 1l-2.4-1-2 3.4 2 1.5a7.9 7.9 0 0 0 0 2l-2 1.5 2 3.4 2.4-1a7.4 7.4 0 0 0 1.7 1l.4 2.6h4l.4-2.6a7.4 7.4 0 0 0 1.7-1l2.4 1 2-3.4-2-1.5zM13 15a3 3 0 1 1 0-6 3 3 0 0 1 0 6z',
		mail: 'M4 5h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2zm0 2v.4l8 4.8 8-4.8V7H4zm16 10V9.7l-7.5 4.5a1 1 0 0 1-1 0L4 9.7V17h16z',
		plus: 'M11 5h2v6h6v2h-6v6h-2v-6H5v-2h6V5z',
		copy: 'M8 7h10a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2zm0 2v10h10V9H8zM4 4a2 2 0 0 1 2-2h10v2H6v10H4V4z',
		close: 'M18.3 5.7L12 12l6.3 6.3-1.4 1.4L10.6 13.4 4.3 19.7 2.9 18.3 9.2 12 2.9 5.7 4.3 4.3l6.3 6.3 6.3-6.3 1.4 1.4z',
		edit: 'M3 17.2V21h3.8L17.9 9.9l-3.8-3.8L3 17.2zm17.7-10.1a1 1 0 0 0 0-1.4l-2.4-2.4a1 1 0 0 0-1.4 0l-1.9 1.9 3.8 3.8 1.9-1.9z',
		trash: 'M6 7h12v13a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V7zm3-4h6l1 2h4v2H4V5h4l1-2z',
		camera: 'M9 4l-1.5 2H4a2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-3.5L15 4H9zm3 5a4.5 4.5 0 1 1 0 9 4.5 4.5 0 0 1 0-9z',
		shield: 'M12 2l8 3.5v6c0 5-3.4 9.5-8 10.8-4.6-1.3-8-5.8-8-10.8v-6L12 2z',
		pause: 'M6 5h4v14H6V5zm8 0h4v14h-4V5z',
		play: 'M8 5v14l11-7L8 5z',
		key: 'M7 14a4 4 0 1 1 3.7-5.5H21v3h-2v2h-3v-2h-5.3A4 4 0 0 1 7 14zm0-6a2 2 0 1 0 0 4 2 2 0 0 0 0-4z',
		lock: 'M6 10V8a6 6 0 1 1 12 0v2h1a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2h1zm2 0h8V8a4 4 0 1 0-8 0v2z',
		flag: 'M5 3h2v18H5V3zm2 1h11l-2 4.5 2 4.5H7V4z',
		logout: 'M10 4H5a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h5v-2H5V6h5V4zm6.6 3.6L15.2 9l2.1 2H9v2h8.3l-2.1 2 1.4 1.4L21 12l-4.4-4.4z',
		download: 'M11 4h2v9.2l2.6-2.6L17 12l-5 5-5-5 1.4-1.4L11 13.2V4zM5 18h14v2H5v-2z',
		palette: 'M12 3a9 9 0 0 0 0 18h1.5a2 2 0 0 0 1.5-3.3 1.5 1.5 0 0 1 1.1-2.5H18a4 4 0 0 0 4-4c0-4.5-4.5-8.2-10-8.2zM7.5 11a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3zm3-3a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3zm4.5 1a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3zm2.5 3.5a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3z',
		refresh: 'M17.6 6.4A7.9 7.9 0 0 0 4 12h2a6 6 0 1 1 1.8 4.2L10 14H4v6l2.3-2.3A8 8 0 1 0 17.6 6.4z',
		warning: 'M12 3L2 20h20L12 3zm1 13h-2v-2h2v2zm0-4h-2V8h2v4z',
		chevron_right: 'M9.6 6L8.2 7.4l4.6 4.6-4.6 4.6L9.6 18l6-6-6-6z',
		person: 'M12 4a4 4 0 1 1 0 8 4 4 0 0 1 0-8zm-7 15a7 7 0 0 1 14 0v1H5v-1z',
		people: 'M9 5a3.5 3.5 0 1 1 0 7 3.5 3.5 0 0 1 0-7zm7 1.5a2.8 2.8 0 1 1 0 5.6 2.8 2.8 0 0 1 0-5.6zM3 18.5C3 15.5 6 14 9 14s6 1.5 6 4.5V20H3v-1.5zm13.5-3.8c2.4.4 4.5 1.6 4.5 3.8V20h-4v-1.5c0-1.4-.5-2.7-1.4-3.6l.9-.2z'
	};

	let pathD = $derived(PATHS[name] ?? PATHS.pets);
</script>

<svg
	width={size}
	height={size}
	viewBox="0 0 24 24"
	fill="currentColor"
	aria-hidden={label ? undefined : 'true'}
	aria-label={label || undefined}
	role={label ? 'img' : undefined}
	style="flex-shrink: 0; display: inline-block; vertical-align: middle;"
>
	<path d={pathD} />
</svg>
