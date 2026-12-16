import path from "node:path";
import { fileURLToPath } from "node:url";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vite";

const __dirname = path.dirname(fileURLToPath(import.meta.url));

/** filex build: only the viewer host, emitted into the Android app's assets. */
export default defineConfig({
	plugins: [react()],
	base: "./",
	define: { "import.meta.env.VITE_APP_VERSION": JSON.stringify("filex") },
	resolve: { alias: { "@": path.resolve(__dirname, "./src") } },
	css: { modules: { localsConvention: "camelCaseOnly" } },
	worker: { format: "es" },
	publicDir: false,
	build: {
		target: "chrome89",
		outDir: path.resolve(__dirname, "../app/src/main/assets/viewer"),
		emptyOutDir: true,
		chunkSizeWarningLimit: 4000,
		rollupOptions: { input: path.resolve(__dirname, "filex.html") },
	},
});
