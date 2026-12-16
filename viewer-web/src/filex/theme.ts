/**
 * filex passes its Material You colours in the URL; Paperwren's themes are CSS variables,
 * so the viewer is re-coloured to look like the rest of filex (no paper textures, filex font).
 */
const hex = (v: string | null) => (v && /^[0-9a-fA-F]{6}$/.test(v) ? `#${v}` : null);

export function applyFilexTheme(params: URLSearchParams): "plain-light" | "plain-dark" {
	const dark = params.get("dark") === "1";
	const theme = dark ? "plain-dark" : "plain-light";
	// Seed Paperwren's own settings so it resolves the same theme (dark-aware drawing, page colour).
	try {
		const key = "paperwren.settings_v2";
		const cur = JSON.parse(localStorage.getItem(key) ?? "{}") ?? {};
		cur.theme = theme;
		// Clean reading: bars float over the document, slide away while scrolling
		// and come back on a tap or a scroll back up.
		cur.readingBars = "scroll";
		localStorage.setItem(key, JSON.stringify(cur));
		localStorage.setItem("paperwren.theme-hint", theme);
	} catch {
		// no storage: Paperwren falls back to its default and our colours still apply
	}
	document.documentElement.dataset.theme = theme;
	document.documentElement.classList.add("filex");
	const c = (k: string) => hex(params.get(k));
	const vars: Record<string, string | null> = {
		"--bg": c("surface"),
		"--surface": c("surfaceLow"),
		"--surface-2": c("surfaceMid"),
		"--surface-3": c("surfaceHigh"),
		"--line": c("outlineVariant"),
		"--line-strong": c("outline"),
		"--line-control": c("outline"),
		"--text": c("onSurface"),
		"--text-2": c("onSurfaceVariant"),
		"--text-3": c("onSurfaceVariant"),
		"--accent": c("primary"),
		"--accent-hover": c("primary"),
		"--accent-soft": c("primaryContainer"),
		"--on-accent": c("onPrimary"),
		"--danger": c("error"),
		"--canvas": c("surfaceMid"),
		"--brand-dark": c("primary"),
	};
	const decl = Object.entries(vars)
		.filter(([, v]) => v)
		.map(([k, v]) => `${k}:${v} !important;`)
		.join("");
	const style = document.createElement("style");
	style.id = "filex-theme";
	style.textContent =
		`html[data-theme],html[data-theme] body{${decl}color-scheme:${dark ? "dark" : "light"};` +
		`--font:Roboto,"Google Sans","Noto Sans",system-ui,sans-serif !important;` +
		`--page-bg:var(--bg) !important;--safe-top:0px !important;--safe-bottom:0px !important;` +
		`--safe-left:0px !important;--safe-right:0px !important}` +
		`html,body,#root{height:100%;margin:0;background:var(--bg)}` +
		`.filex-msg{display:flex;flex-direction:column;align-items:center;justify-content:center;height:100%;gap:12px;` +
		`padding:32px;text-align:center;font-family:var(--font);color:var(--text)}` +
		// The "page breaks may differ" note: a quiet line, not a bordered box eating the top of the page.
		`html.filex [data-testid=doc-layout-notice]{border:0 !important;background:transparent !important;` +
		`box-shadow:none !important;font-size:12px !important;opacity:.7;text-align:center;` +
		`margin:2px 12px 0 !important;padding:4px 8px !important;min-height:0 !important}`;
	document.head.appendChild(style);
	return theme;
}
