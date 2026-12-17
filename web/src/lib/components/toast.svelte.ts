class ToastState {
	message = $state<string | null>(null);
	private timer: ReturnType<typeof setTimeout> | null = null;

	show(msg: string, durationMs = 3000): void {
		this.message = msg;
		if (this.timer) clearTimeout(this.timer);
		this.timer = setTimeout(() => {
			this.message = null;
			this.timer = null;
		}, durationMs);
	}
}

export const toast = new ToastState();
